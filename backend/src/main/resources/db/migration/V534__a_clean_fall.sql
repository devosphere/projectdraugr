-- #1133 slice 4 (EPIC #1131): a clean fall keeps the timber a poor one splits.
--
-- Logging now wires WASTE. A felled tree gives between its flora_drop yield_min and yield_max logs; the draw has
-- always been a bare random number, and the shortfall below yield_max is timber a poor fall loses -- the butt
-- split, the trunk hung up in a neighbour, the top shattered on rock. That shortfall is the feller's: the profile
-- says a master still loses 0.60 of it, so a practised feller keeps up to two-fifths of what a novice would lose.
-- Never more wood than the tree holds (yield_max), and a young tree still gives its one pole.
--
-- Status stays PENDING: logging's SUCCESS is not yet wired.

UPDATE skill_performance_profile
   SET wired_metrics = ARRAY['TIME', 'ENERGY', 'WASTE']::VARCHAR(10)[]
 WHERE skill_key = 'LOGGING';

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM skill_performance_profile
                    WHERE skill_key = 'LOGGING' AND 'WASTE' = ANY (wired_metrics) AND status = 'PENDING') THEN
        RAISE EXCEPTION 'V534 expected LOGGING to wire WASTE and stay PENDING';
    END IF;
END $$;
