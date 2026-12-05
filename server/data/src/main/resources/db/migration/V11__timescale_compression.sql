-- Этап Д, ДМ18 (KD-4; реш. 721, 764): сжатие гипертаблиц TimescaleDB. Без него при 10 000 устройств БД растёт на
-- ≈ 41 ГиБ/сутки (docs/experiments/load-10k.md), а хранение сырых 30 сут (V9) не помещается на диск VPS.
--
-- Сырые ряды сегментируются по устройству (запросы истории и досылка идут по device_id), внутри — по времени.
-- telemetry и probe_results переходят на часовые чанки (действует для новых чанков; при 10 000 устройств час ≈ 1,7 ГиБ,
-- сутки не помещались бы в память Postgres) и сжимаются через 2 ч — несжатыми остаются последние ≈ 3 ч. Поздние
-- записи (досылка буфера агента) вставляются и в сжатые чанки, ON CONFLICT DO NOTHING ingest работает.
-- events и probe_agg_1m малы — суточные чанки, сжатие через 1 и 2 сут (probe_agg_1m пишется за текущую минуту).
-- Часовые агрегаты (V10, хранение 1 год) сжимаются через 30 сут — позже окна обновления (7 сут).
--
-- Первым — все блокировки сразу (реш. 771): на живой БД задания обновления агрегатов V10 читают гипертаблицы, и
-- захват блокировок по ходу миграции давал взаимоблокировку (deadlock) с ними. LOCK представлений агрегатов
-- блокирует и их таблицы материализации.
LOCK TABLE telemetry, probe_results, events, probe_agg_1m, probe_1h, telemetry_1h IN ACCESS EXCLUSIVE MODE;

SELECT set_chunk_time_interval('telemetry', INTERVAL '1 hour');
SELECT set_chunk_time_interval('probe_results', INTERVAL '1 hour');

ALTER TABLE telemetry SET (timescaledb.compress, timescaledb.compress_segmentby = 'device_id',
                           timescaledb.compress_orderby = 'ts DESC');
ALTER TABLE probe_results SET (timescaledb.compress, timescaledb.compress_segmentby = 'device_id',
                               timescaledb.compress_orderby = 'ts DESC, target');
ALTER TABLE events SET (timescaledb.compress, timescaledb.compress_segmentby = 'device_id',
                        timescaledb.compress_orderby = 'ts DESC, id');
ALTER TABLE probe_agg_1m SET (timescaledb.compress, timescaledb.compress_segmentby = 'restaurant_id, target',
                              timescaledb.compress_orderby = 'bucket DESC');

SELECT add_compression_policy('telemetry', compress_after => INTERVAL '2 hours',
                              schedule_interval => INTERVAL '30 minutes');
SELECT add_compression_policy('probe_results', compress_after => INTERVAL '2 hours',
                              schedule_interval => INTERVAL '30 minutes');
SELECT add_compression_policy('events', compress_after => INTERVAL '1 day');
SELECT add_compression_policy('probe_agg_1m', compress_after => INTERVAL '2 days');

ALTER MATERIALIZED VIEW probe_1h SET (timescaledb.compress = true);
ALTER MATERIALIZED VIEW telemetry_1h SET (timescaledb.compress = true);
SELECT add_compression_policy('probe_1h', compress_after => INTERVAL '30 days');
SELECT add_compression_policy('telemetry_1h', compress_after => INTERVAL '30 days');
