-- #1134 slice 3 (EPIC #1131): a well-placed set.
--
-- HUNTING wires SUCCESS, where the world decides a hunter's outcome and skill does not already reach it.
--
-- 1. THE FIGHT IS ALREADY SKILLED, AND IS LEFT ALONE. #954 lifts a hunt's contest (capability + tactic + roll
--    against the animal's resistance) by `trained` = 0.60 weapon discipline + 0.25 HUNTING + 0.15 TRACKING,
--    at most +15 of the tactic. That is hunting's success at closing with an animal, audited and retained; a
--    second curve on the same contest would count the same practice twice.
--
-- 2. A SET TRAP. Reading the run, siting the set across it and tuning the trigger are the trapper's skill, and
--    the chance a set has taken something by the time it is looked at (chanceOfACatch: hours standing, bait) is
--    where it shows. The setter's share of the headroom (the profile's 0.25 at mastery, through the curve) is
--    read WHEN THE SET GOES IN and kept on the set, so it is never re-read by whoever checks it (#1026: looking is
--    not catching), and a reset keeps the siting it was built with. It stays under the ceiling the set already
--    has, bare (70) or baited (85): skill never makes a set certain nor does bait's work.
--
-- 3. A SNARE ACROSS A RUN (the immediate snare) takes 45 in a hundred; the same share lifts it, under 85.
ALTER TABLE placed_trap ADD COLUMN placement_share REAL NOT NULL DEFAULT 0
    CHECK (placement_share >= 0 AND placement_share <= 0.40);

UPDATE skill_performance_profile SET wired_metrics = ARRAY['TIME', 'ENERGY', 'SUCCESS']::VARCHAR(10)[]
 WHERE skill_key = 'HUNTING';
