-- Оценка сжатия гипертаблиц TimescaleDB для load-10k (ДМ18, реш. 764). Запуск в одноразовом контейнере образа стенда:
--   docker run -d --name rf-compress -e POSTGRES_PASSWORD=<любой> timescale/timescaledb:2.31.0-pg17
--   docker exec -i rf-compress psql -U postgres -v ON_ERROR_STOP=1 <tools/load/compression_estimate.sql
-- Данные — синтетические по профилю load-10k (`tools/load/scenarios/load-10k.yaml`): :devices устройств × 1 сутки,
-- телеметрия раз в 30 с с полным payload jsonb (как у симулятора с полями Д), 3 цели проб раз в 60 с. Значения
-- показателей случайные (шум сжимается хуже реальных рядов) — оценка консервативная. Схема и настройки сжатия — как в
-- V1, V9 и V11.
\set devices 100
CREATE EXTENSION IF NOT EXISTS timescaledb;
DROP TABLE IF EXISTS telemetry, probe_results;
CREATE TABLE telemetry (
    device_id varchar(64) NOT NULL, ts timestamptz NOT NULL, seq bigint NOT NULL, battery_level smallint,
    charging boolean, temp_c double precision, thermal varchar(16), rssi integer, free_mb bigint, avail_mb bigint,
    fg_app varchar(255), payload jsonb NOT NULL, PRIMARY KEY (device_id, ts));
CREATE TABLE probe_results (
    device_id varchar(64) NOT NULL, ts timestamptz NOT NULL, target varchar(64) NOT NULL, ok boolean NOT NULL,
    status integer, error varchar(32), total_ms bigint NOT NULL, dns_ms bigint, connect_ms bigint, tls_ms bigint,
    ttfb_ms bigint, PRIMARY KEY (device_id, ts, target));
CREATE INDEX probe_results_target_ts_idx ON probe_results (target, ts);
SELECT create_hypertable('telemetry', by_range('ts', INTERVAL '1 day'));
SELECT create_hypertable('probe_results', by_range('ts', INTERVAL '1 day'));

INSERT INTO telemetry
SELECT 'sim-' || lpad(d::text, 5, '0'), t, s, lvl, lvl < 50, temp, 'NONE', rssi, free, avail, fg,
       jsonb_build_object(
           'ts', (extract(epoch FROM t) * 1000)::bigint, 'seq', s,
           'battery', jsonb_build_object('level', lvl, 'charging', lvl < 50, 'plugged', 'ac', 'tempC', temp),
           'thermal', jsonb_build_object('status', 'NONE'),
           'net', jsonb_build_object('type', 'wifi', 'rssi', rssi, 'validated', true, 'ssid', 'LOAD-Kitchen'),
           'storage', jsonb_build_object('freeMb', free), 'memory', jsonb_build_object('availMb', avail),
           'uptimeSec', s * 30, 'foregroundApp', fg,
           'apps', jsonb_build_array(jsonb_build_object('pkg', fg, 'versionName', '1.0.0', 'versionCode', 1)),
           'light', jsonb_build_object('lux', round((random() * 500)::numeric, 1)))
FROM generate_series(1, :devices) d,
     generate_series(0, 2879) s,
     LATERAL (SELECT '2026-12-01'::timestamptz + make_interval(secs => s * 30 + d % 30) AS t,
                     (20 + (s / 40 + d) % 80)::smallint AS lvl,
                     round((30 + random() * 6)::numeric, 1)::double precision AS temp,
                     -50 - (random() * 25)::int AS rssi,
                     20000 - s / 10 AS free, 900 + (random() * 600)::bigint AS avail,
                     CASE WHEN (s / 120 + d) % 5 = 0 THEN 'com.example.kds' ELSE 'com.example.pos' END AS fg) v;

INSERT INTO probe_results (device_id, ts, target, ok, status, total_ms)
SELECT 'sim-' || lpad(d::text, 5, '0'), '2026-12-01'::timestamptz + make_interval(secs => m * 60 + d % 60), tg,
       random() > 0.01, 200, 40 + (random() * 360)::bigint
FROM generate_series(1, :devices) d, generate_series(0, 1439) m, unnest(ARRAY['api', 'kds', 'gateway']) tg;

ANALYZE telemetry;
ANALYZE probe_results;
CREATE TEMP TABLE before AS
SELECT h, (SELECT total_bytes FROM hypertable_detailed_size(h::regclass)) AS bytes,
       (SELECT count(*) FROM telemetry) AS tel_rows, (SELECT count(*) FROM probe_results) AS probe_rows
FROM unnest(ARRAY['telemetry', 'probe_results']) h;

ALTER TABLE telemetry SET (timescaledb.compress, timescaledb.compress_segmentby = 'device_id',
                           timescaledb.compress_orderby = 'ts DESC');
ALTER TABLE probe_results SET (timescaledb.compress, timescaledb.compress_segmentby = 'device_id',
                               timescaledb.compress_orderby = 'ts DESC, target');
SELECT count(compress_chunk(c)) FROM show_chunks('telemetry') c;
SELECT count(compress_chunk(c)) FROM show_chunks('probe_results') c;

SELECT b.h AS hypertable,
       pg_size_pretty(b.bytes) AS before,
       pg_size_pretty(s.after_compression_total_bytes) AS after,
       round(b.bytes::numeric / NULLIF(s.after_compression_total_bytes, 0), 1) AS ratio,
       round(b.bytes::numeric / CASE b.h WHEN 'telemetry' THEN b.tel_rows ELSE b.probe_rows END) AS bytes_per_row_before,
       round(s.after_compression_total_bytes::numeric
             / CASE b.h WHEN 'telemetry' THEN b.tel_rows ELSE b.probe_rows END, 1) AS bytes_per_row_after
FROM before b, LATERAL hypertable_compression_stats(b.h::regclass) s;
