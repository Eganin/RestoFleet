-- RestoFleet, этап «диплом», ДМ4: новые правила (реш. 619, 656) — тревоги R-11, R-12 и инцидент деградации R-10.
ALTER TABLE alerts DROP CONSTRAINT alerts_rule_id_check;
ALTER TABLE alerts ADD CONSTRAINT alerts_rule_id_check
    CHECK (rule_id IN ('R-01', 'R-02', 'R-03', 'R-04', 'R-05', 'R-06', 'R-11', 'R-12'));
ALTER TABLE incidents DROP CONSTRAINT incidents_kind_check;
ALTER TABLE incidents ADD CONSTRAINT incidents_kind_check
    CHECK (kind IN ('restaurant_network', 'backend_global', 'backend_local', 'degradation'));
ALTER TABLE incidents DROP CONSTRAINT incidents_rule_id_check;
ALTER TABLE incidents ADD CONSTRAINT incidents_rule_id_check CHECK (rule_id IN ('R-07', 'R-08', 'R-09', 'R-10'));
-- R-10: p95 полного времени успешных проб цели ресторана за 5 мин (percentile_cont по сырым данным)
CREATE INDEX IF NOT EXISTS probe_results_target_ts_idx ON probe_results (target, ts);
