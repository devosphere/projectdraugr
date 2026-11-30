-- =====================================================================================================
-- #1026 — EMPTYING A TRAP IS ITS OWN WORK, so it has its own card.
--
-- V490 made LOOKING cheap (1 energy, 10 minutes) because a glance along the trap line is not forty-five
-- minutes of fishing. That was only half the correction: checking a trap also HARVESTED it, so the cheap
-- act was doing the expensive thing. V493 split the two — a look records what the trap holds, and emptying
-- it is a separate act against that record — and this is the cost of the half that does real work.
--
-- WHAT EMPTYING ACTUALLY IS: lifting a hare out of a snare, hauling a funnel trap up out of the water and
-- shaking it out, getting down into a pit after something, cutting a bird out of a net. Handling, weight
-- and awkwardness. Dearer than a look by a long way; cheaper than building the set, because the siting and
-- the trigger work are already done.
--
--   CHECK_TRAP   10 min   1 energy   1 hygiene     a look along the line            (V490)
--   EMPTY_TRAP   15 min   4 energy   2 hygiene     lifting the catch out            (here)
--   SET_TRAP     35 min   6 energy   3 hygiene     siting, bending, baiting, hiding
--   FISH         45 min   6 energy   3 hygiene     working the water yourself
--
-- The hygiene cost is deliberate and not padding: handling a dead animal out of a pit or a wet net is the
-- dirtiest thing on that list for its length.
-- =====================================================================================================

-- capability_domain AIM, the same as the three acts beside it: a trap line is aim work, and the
-- trapper who sets well empties well. It practises HUNTING, as SET_TRAP and CHECK_TRAP do (V472): every
-- card must decide whether it teaches a skill, and a trapper learns the line by working it.
INSERT INTO activity_impact (intent_key, duration_minutes, labor_energy, labor_hygiene, capability_domain, skill_key, notes)
VALUES ('EMPTY_TRAP', 15, 4, 2, 'AIM', 'HUNTING',
        'Taking the catch out of a set that is holding one: lifting a hare from a snare, hauling a funnel '
        || 'trap up and shaking it out, getting down into a pit, cutting a bird free of a net. Handling and '
        || 'weight. Dearer than a look because it is real work, cheaper than setting because the siting and '
        || 'the trigger are already done. The hygiene cost is the dirtiest on that list for its length.')
ON CONFLICT (intent_key) DO UPDATE
   SET duration_minutes = EXCLUDED.duration_minutes,
       labor_energy     = EXCLUDED.labor_energy,
       labor_hygiene    = EXCLUDED.labor_hygiene,
       capability_domain = EXCLUDED.capability_domain,
       skill_key        = EXCLUDED.skill_key,
       notes           = EXCLUDED.notes;

-- THE ORDERING IS THE CLAIM, not the four numbers: a look must cost less than emptying, emptying less than
-- setting, and no act may be free. Held as a relationship so a later rebalance of any one of them cannot
-- quietly put the defect back.
DO $$
DECLARE look INT; emptied INT; setting INT;
BEGIN
    SELECT labor_energy INTO look    FROM activity_impact WHERE intent_key = 'CHECK_TRAP';
    SELECT labor_energy INTO emptied FROM activity_impact WHERE intent_key = 'EMPTY_TRAP';
    SELECT labor_energy INTO setting FROM activity_impact WHERE intent_key = 'SET_TRAP';

    IF look IS NULL OR emptied IS NULL OR setting IS NULL THEN
        RAISE EXCEPTION 'V494: one of CHECK_TRAP, EMPTY_TRAP or SET_TRAP has no activity_impact row';
    END IF;
    IF NOT (look < emptied AND emptied < setting) THEN
        RAISE EXCEPTION 'V494: a look (%) must cost less than emptying (%), and emptying less than setting (%)',
            look, emptied, setting;
    END IF;
    IF look < 1 THEN
        RAISE EXCEPTION 'V494: no act in this world is free; a look came out at %', look;
    END IF;
END $$;
