-- =====================================================================================================
-- #1026 — WALKING OVER TO LOOK AT A SNARE COST EXACTLY WHAT FORTY-FIVE MINUTES OF FISHING COST.
--
-- V309 gave FISH and CHECK_TRAP the same labour, and V310 gave them honest, very different durations:
--
--   intent       duration   labor_energy   labor_hygiene
--   FISH           45 min         6              3
--   SET_TRAP       35 min         6              3
--   CHECK_TRAP     10 min         6              3        <- the same effort as the other two
--
-- So the duration already knew that checking a trap is a short act, and the effort did not. #1026 asks for
-- "zero or negligible additional labor cost and brief time" for a look, and the whole point of a trap is
-- that it works while the Chronicle does something else. Charging a day's fishing effort to glance at a
-- snare is the game taking back with one hand what the trap gave with the other.
--
-- WHAT A LOOK ACTUALLY IS: walking the line and seeing what is in it. The WALKING is already paid for —
-- travel and passive physiology are accounted separately, which #1026 is explicit about — so what is left
-- is bending down and looking. One energy, one hygiene: not free, because kneeling in the wet by a trap
-- costs something, and not nothing either, because this project does not hand out free acts.
--
-- SET_TRAP IS LEFT WHERE IT IS. Setting a trap is real work: siting it, bending the spring, baiting, and
-- covering the sign. It is nearer to fishing than to looking, and 6 is right for it.
--
-- FISH IS LEFT WHERE IT IS TOO. Deliberately working the water for forty-five minutes should cost what it
-- costs. #1026 does not ask for fishing to be cheaper; it asks for checking not to be fishing.
--
-- The harvest/reset half of #1026 — a separate cost for lifting a catch out, and for rebaiting — needs the
-- passive-catch lifecycle that ticket describes, and is not attempted here. This migration is only the one
-- line that was plainly wrong.
-- =====================================================================================================

UPDATE activity_impact SET labor_energy = 1, labor_hygiene = 1 WHERE intent_key = 'CHECK_TRAP';

-- The relationship, not the numbers: a look must cost less than working the water, and no act may become
-- free. If someone later rebalances FISH downward, this still holds the shape of it.
DO $$
DECLARE look_energy INT; fish_energy INT; look_minutes INT;
BEGIN
    SELECT labor_energy, duration_minutes INTO look_energy, look_minutes
      FROM activity_impact WHERE intent_key = 'CHECK_TRAP';
    SELECT labor_energy INTO fish_energy FROM activity_impact WHERE intent_key = 'FISH';

    IF look_energy IS NULL OR fish_energy IS NULL THEN
        RAISE EXCEPTION 'V490: CHECK_TRAP or FISH has no activity_impact row to compare';
    END IF;
    IF look_energy >= fish_energy THEN
        RAISE EXCEPTION 'V490: checking a trap (% energy) must cost less than fishing it (% energy)', look_energy, fish_energy;
    END IF;
    IF look_energy < 1 THEN
        RAISE EXCEPTION 'V490: no act in this world is free; checking a trap came out at % energy', look_energy;
    END IF;
    IF look_minutes > 15 THEN
        RAISE EXCEPTION 'V490: a look at a trap should be brief; this one takes % minutes', look_minutes;
    END IF;
END $$;
