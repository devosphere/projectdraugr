-- #1133 slice 2 (EPIC #1131): a practised eye finds more of what is there.
--
-- Foraging and quarrying now wire SUCCESS: the gatherers that share the gathering bonus (fibre, berries, dry
-- branches, field stone, clay) seek more from the ground in proportion to the profile's SUCCESS bound -- at
-- mastery a quarter more for a forager and fifteen percent more for a quarrier, of an ordinary find of two.
-- Every one of those gatherers still takes from the ground's own stock, within the pack's room and any amount
-- the player stated, so the skill cannot make material: it only stops the novice walking past it.
--
-- Status stays PENDING for both: their WASTE is not yet wired, and V531's CHECK keeps the status honest.

UPDATE skill_performance_profile
   SET wired_metrics = ARRAY['TIME', 'ENERGY', 'SUCCESS']::VARCHAR(10)[]
 WHERE skill_key IN ('FORAGING', 'QUARRYING');

DO $$
DECLARE wired INT;
BEGIN
    SELECT COUNT(*) INTO wired FROM skill_performance_profile
     WHERE 'SUCCESS' = ANY (wired_metrics) AND skill_key IN ('FORAGING', 'QUARRYING') AND status = 'PENDING';
    IF wired <> 2 THEN
        RAISE EXCEPTION 'V532 expected FORAGING and QUARRYING to wire SUCCESS and stay PENDING, found %', wired;
    END IF;
END $$;
