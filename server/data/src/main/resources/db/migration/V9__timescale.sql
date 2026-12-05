-- Этап Д (ДМ5, FR-BE-13; реш. 621, 657): сырые ряды — гипертаблицы TimescaleDB с суточными чанками и хранением
-- 30 сут. Первичные ключи гипертаблицы обязаны включать колонку времени: у telemetry, probe_results и probe_agg_1m
-- она уже в ключе, у events ключ становится (id, ts). Данные П переносятся в чанки (migrate_data).
CREATE EXTENSION IF NOT EXISTS timescaledb;

ALTER TABLE events DROP CONSTRAINT events_pkey;
ALTER TABLE events ADD PRIMARY KEY (id, ts);

SELECT create_hypertable('telemetry', by_range('ts', INTERVAL '1 day'), migrate_data => true);
SELECT create_hypertable('probe_results', by_range('ts', INTERVAL '1 day'), migrate_data => true);
SELECT create_hypertable('events', by_range('ts', INTERVAL '1 day'), migrate_data => true);
SELECT create_hypertable('probe_agg_1m', by_range('bucket', INTERVAL '1 day'), migrate_data => true);

SELECT add_retention_policy('telemetry', drop_after => INTERVAL '30 days');
SELECT add_retention_policy('probe_results', drop_after => INTERVAL '30 days');
SELECT add_retention_policy('events', drop_after => INTERVAL '30 days');
SELECT add_retention_policy('probe_agg_1m', drop_after => INTERVAL '30 days');
