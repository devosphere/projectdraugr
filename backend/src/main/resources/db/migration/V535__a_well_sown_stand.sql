-- #1133 slice 5 (EPIC #1131): a well-sown stand comes up fuller -- and the six land skills are wired.
--
-- 1. FARMING wires SUCCESS. Seed set at an even depth and spacing, covered and firmed, establishes more of
--    itself: the sower's share (the profile's 0.20 of headroom at mastery, read through the curve when the seed
--    goes in) is kept on the stand and read at the harvest. It fills the stand; it cannot save a late reaping.
ALTER TABLE crop_stand ADD COLUMN established_share REAL NOT NULL DEFAULT 0
    CHECK (established_share >= 0 AND established_share <= 0.40);

-- The status CHECK (V531) holds row by row, and turning a bound into N/A changes what the status must be in
-- the same row; it is lifted for the reclassification and restored, unchanged, once status is recomputed.
ALTER TABLE skill_performance_profile DROP CONSTRAINT skill_performance_status_follows_the_wiring;

-- 2. Four metrics the world has no outcome for. #1132 gave every land skill a bound for every metric it might
--    one day touch; wiring them showed four with nothing in the world to improve. Inventing an accident, a
--    navigation failure or a damage model only so a number has something to act on is the "catalogue token"
--    this project refuses. So each becomes N/A with the reason written in the row, exactly as hauling's were,
--    and it can be given a bound again the day the world models the outcome:
--      LOGGING SUCCESS  -- usable timber from a tree is WASTE (V534); a felling accident is not modelled.
--      WAYFARING SUCCESS -- route choice is the TIME the walk takes (V531); getting lost is not modelled.
--      FORAGING WASTE   -- gatherers take whole, sound units; bruised or rejected forage is not modelled,
--                          and finding more of what is there is SUCCESS (V532).
--      QUARRYING WASTE  -- stone and clay are taken whole; shattered or unsuitable stone is not modelled,
--                          and finding suitable stone is SUCCESS (V532).
UPDATE skill_performance_profile SET success_at_mastery = NULL,
       success_na = 'Usable timber from a tree is its WASTE (V534); a felling accident is not modelled, so there is no outcome for a controlled fall to improve.'
 WHERE skill_key = 'LOGGING';
UPDATE skill_performance_profile SET success_at_mastery = NULL,
       success_na = 'Route choice is the TIME a walk takes (V531); getting lost is not modelled, so there is no navigation outcome to improve.'
 WHERE skill_key = 'WAYFARING';
UPDATE skill_performance_profile SET waste_kept_at_mastery = NULL,
       waste_na = 'Gatherers take whole, sound units; bruised or rejected forage is not modelled. Finding more of what is there is SUCCESS (V532).'
 WHERE skill_key = 'FORAGING';
UPDATE skill_performance_profile SET waste_kept_at_mastery = NULL,
       waste_na = 'Stone and clay are taken whole; shattered or unsuitable stone is not modelled. Finding suitable stone is SUCCESS (V532).'
 WHERE skill_key = 'QUARRYING';

UPDATE skill_performance_profile SET wired_metrics = ARRAY['TIME', 'ENERGY', 'WASTE', 'SUCCESS']::VARCHAR(10)[]
 WHERE skill_key = 'FARMING';

-- 3. Status follows the wiring (V531's CHECK). All six land skills are now WIRED.
UPDATE skill_performance_profile SET status = CASE WHEN
        (success_at_mastery IS NULL OR 'SUCCESS' = ANY (wired_metrics))
    AND (energy_at_mastery IS NULL OR 'ENERGY' = ANY (wired_metrics))
    AND (time_at_mastery IS NULL OR 'TIME' = ANY (wired_metrics))
    AND (waste_kept_at_mastery IS NULL OR 'WASTE' = ANY (wired_metrics))
    THEN 'WIRED' ELSE 'PENDING' END
 WHERE wired_by = 1133;

ALTER TABLE skill_performance_profile ADD CONSTRAINT skill_performance_status_follows_the_wiring
    CHECK ((status = 'WIRED') = (
            (success_at_mastery IS NULL OR 'SUCCESS' = ANY (wired_metrics))
        AND (energy_at_mastery IS NULL OR 'ENERGY' = ANY (wired_metrics))
        AND (time_at_mastery IS NULL OR 'TIME' = ANY (wired_metrics))
        AND (waste_kept_at_mastery IS NULL OR 'WASTE' = ANY (wired_metrics))));

DO $$
DECLARE wired INT;
BEGIN
    SELECT COUNT(*) INTO wired FROM skill_performance_profile WHERE wired_by = 1133 AND status = 'WIRED';
    IF wired <> 6 THEN
        RAISE EXCEPTION 'V535 expected all six #1133 skills WIRED, found %', wired;
    END IF;
END $$;
