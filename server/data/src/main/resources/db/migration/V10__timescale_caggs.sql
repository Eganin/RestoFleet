-- Этап Д (ДМ5, FR-BE-13, FR-BE-38; реш. 621, 657): часовые continuous aggregates, хранение 1 год.
-- Вне транзакции (V10__timescale_caggs.sql.conf). Реальное время включено (materialized_only = false): последний,
-- ещё не материализованный час берётся из сырых данных. Обновление — каждые 30 мин за последние 7 сут
-- (меньше хранения сырых 30 сут: удалённые чанки агрегат не трогают).
--
-- probe_1h: ресторан × цель × час. Ресторан — текущий у устройства (JOIN devices; перенос устройства между
-- ресторанами в Д не поддерживается). le_<N> — успешные пробы с total_ms ≤ N: по ним p95 за длинные интервалы
-- (percentile_cont в агрегате не суммируется, Toolkit в образе нет — точность ± корзина).
CREATE MATERIALIZED VIEW probe_1h
WITH (timescaledb.continuous, timescaledb.materialized_only = false) AS
SELECT d.restaurant_id,
       p.target,
       time_bucket(INTERVAL '1 hour', p.ts)                     AS bucket,
       count(*)                                                 AS samples,
       count(*) FILTER (WHERE p.ok)                             AS ok,
       sum(p.total_ms) FILTER (WHERE p.ok)                      AS sum_ms,
       max(p.total_ms) FILTER (WHERE p.ok)                      AS max_ms,
       count(*) FILTER (WHERE p.ok AND p.total_ms <= 100)       AS le_100,
       count(*) FILTER (WHERE p.ok AND p.total_ms <= 250)       AS le_250,
       count(*) FILTER (WHERE p.ok AND p.total_ms <= 500)       AS le_500,
       count(*) FILTER (WHERE p.ok AND p.total_ms <= 1000)      AS le_1000,
       count(*) FILTER (WHERE p.ok AND p.total_ms <= 2000)      AS le_2000,
       count(*) FILTER (WHERE p.ok AND p.total_ms <= 5000)      AS le_5000
FROM probe_results p
JOIN devices d ON p.device_id = d.id
GROUP BY d.restaurant_id, p.target, time_bucket(INTERVAL '1 hour', p.ts)
WITH NO DATA;

-- telemetry_1h: устройство × час — средние заряд и температура, минимум свободного места.
CREATE MATERIALIZED VIEW telemetry_1h
WITH (timescaledb.continuous, timescaledb.materialized_only = false) AS
SELECT device_id,
       time_bucket(INTERVAL '1 hour', ts) AS bucket,
       count(*)                           AS samples,
       avg(battery_level)                 AS battery_avg,
       avg(temp_c)                        AS temp_avg,
       min(free_mb)                       AS free_mb_min
FROM telemetry
GROUP BY device_id, time_bucket(INTERVAL '1 hour', ts)
WITH NO DATA;

SELECT add_continuous_aggregate_policy('probe_1h', start_offset => INTERVAL '7 days',
                                       end_offset => INTERVAL '1 hour', schedule_interval => INTERVAL '30 minutes');
SELECT add_continuous_aggregate_policy('telemetry_1h', start_offset => INTERVAL '7 days',
                                       end_offset => INTERVAL '1 hour', schedule_interval => INTERVAL '30 minutes');

SELECT add_retention_policy('probe_1h', drop_after => INTERVAL '1 year');
SELECT add_retention_policy('telemetry_1h', drop_after => INTERVAL '1 year');
