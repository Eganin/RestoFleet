-- Этап Д, ДМ18 (RV-20; реш. 771): агрегаты V10 созданы WITH NO DATA, а политика обновляет только последние 7 сут —
-- история старше (данные практики после migrate_data, досылка старых буферов) в probe_1h/telemetry_1h не попала бы
-- никогда, а через 30 сут сырые удаляются. Разовое обновление всей истории до now − 1 ч. Вне транзакции
-- (V13__timescale_caggs_backfill.sql.conf): refresh_continuous_aggregate в транзакции не вызывается.
CALL refresh_continuous_aggregate('probe_1h', NULL, now() - INTERVAL '1 hour');
CALL refresh_continuous_aggregate('telemetry_1h', NULL, now() - INTERVAL '1 hour');
