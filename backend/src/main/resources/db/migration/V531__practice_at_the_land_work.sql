-- #1133 (EPIC #1131): practice reaches the time and effort of land work, by metric.
--
-- V530 gave each skill one status, PENDING or WIRED. A skill is wired metric by metric, though: #1133's first
-- slice wires active TIME and ENERGY for its six skills at the one place every act's span and exertion are
-- decided, while SUCCESS and WASTE need each resolver (gather, fell, quarry, farm) in turn. One flag for four
-- metrics would claim either too much or too little, so the wiring is now recorded per metric, and the status
-- is DERIVED from it: WIRED exactly when every metric the profile improves is wired, and never otherwise.
--
-- The reader (SkillPerformanceService.wiredFor) applies a metric only when it is listed here, so a profile
-- can never take effect ahead of the code that is tested to apply it, and a wired metric cannot quietly lack a
-- bound (the CHECK refuses a wired metric whose profile value is N/A).

ALTER TABLE skill_performance_profile ADD COLUMN wired_metrics VARCHAR(10)[] NOT NULL DEFAULT '{}';

ALTER TABLE skill_performance_profile ADD CONSTRAINT skill_performance_wired_metrics_known
    CHECK (wired_metrics <@ ARRAY['SUCCESS', 'ENERGY', 'TIME', 'WASTE']::VARCHAR(10)[]);

ALTER TABLE skill_performance_profile ADD CONSTRAINT skill_performance_wired_metric_has_a_bound
    CHECK (NOT ('SUCCESS' = ANY (wired_metrics) AND success_at_mastery IS NULL)
       AND NOT ('ENERGY'  = ANY (wired_metrics) AND energy_at_mastery IS NULL)
       AND NOT ('TIME'    = ANY (wired_metrics) AND time_at_mastery IS NULL)
       AND NOT ('WASTE'   = ANY (wired_metrics) AND waste_kept_at_mastery IS NULL));

UPDATE skill_performance_profile SET wired_metrics = ARRAY['TIME', 'ENERGY']::VARCHAR(10)[]
 WHERE skill_key IN ('FORAGING', 'LOGGING', 'QUARRYING', 'FARMING', 'HAULING', 'WAYFARING');

UPDATE skill_performance_profile SET status = CASE WHEN
        (success_at_mastery IS NULL OR 'SUCCESS' = ANY (wired_metrics))
    AND (energy_at_mastery IS NULL OR 'ENERGY' = ANY (wired_metrics))
    AND (time_at_mastery IS NULL OR 'TIME' = ANY (wired_metrics))
    AND (waste_kept_at_mastery IS NULL OR 'WASTE' = ANY (wired_metrics))
    THEN 'WIRED' ELSE 'PENDING' END;

ALTER TABLE skill_performance_profile ADD CONSTRAINT skill_performance_status_follows_the_wiring
    CHECK ((status = 'WIRED') = (
            (success_at_mastery IS NULL OR 'SUCCESS' = ANY (wired_metrics))
        AND (energy_at_mastery IS NULL OR 'ENERGY' = ANY (wired_metrics))
        AND (time_at_mastery IS NULL OR 'TIME' = ANY (wired_metrics))
        AND (waste_kept_at_mastery IS NULL OR 'WASTE' = ANY (wired_metrics))));

DO $$
DECLARE wired INT;
BEGIN
    SELECT COUNT(*) INTO wired FROM skill_performance_profile WHERE 'TIME' = ANY (wired_metrics);
    IF wired <> 6 THEN
        RAISE EXCEPTION 'V531 expected six skills with TIME wired, found %', wired;
    END IF;
END $$;
