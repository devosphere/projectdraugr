-- #1133 slice 3 (EPIC #1131): the reaper's hands keep some of what a late stand would lose.
--
-- Farming now wires WASTE. A stand reaped past its clean window shatters: the harvest has always cut it to half
-- (no fewer than two heads). The shattering is the stand's; how much of it is lost AS IT IS CUT is the reaper's,
-- and a practised hand cutting a brittle stand into a cloth keeps some of it. The profile's bound says a master
-- still loses 0.60 of that loss, so at most two-fifths of it is saved -- never the full stand back, and nothing
-- at all for a stand reaped in time, which loses nothing to save.
--
-- Status stays PENDING: farming's SUCCESS (sowing, tending, harvesting well) is not yet wired.

UPDATE skill_performance_profile
   SET wired_metrics = ARRAY['TIME', 'ENERGY', 'WASTE']::VARCHAR(10)[]
 WHERE skill_key = 'FARMING';

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM skill_performance_profile
                    WHERE skill_key = 'FARMING' AND 'WASTE' = ANY (wired_metrics) AND status = 'PENDING') THEN
        RAISE EXCEPTION 'V533 expected FARMING to wire WASTE and stay PENDING';
    END IF;
END $$;
