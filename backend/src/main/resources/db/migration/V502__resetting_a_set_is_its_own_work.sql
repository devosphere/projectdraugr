-- =====================================================================================================
-- #1026 — RESETTING A SET IS ITS OWN WORK, AND THE BAIT IN IT WAS BEING SPENT FOR NOTHING.
--
-- The last item on #1026: "apply modest, separate costs when actually resetting or rebaiting. Preserve
-- reusable traps and fixed weirs. Do not charge full construction again to reuse an existing trap."
--
-- Writing the act turned up the reason it matters. setTrap CONSUMES a bait item — items.consumeOne, a real
-- worm or scrap out of the pack — writes it to placed_trap.baited_with, and tells the player "you build the
-- snare and set it across the run, baited". checkTrap then SELECTS baited_with and never reads it: the row
-- mapper takes columns 1, 2, 3, 5 and 6 and steps straight over 4. So the bait improved nothing, and a
-- Chronicle who baited a trap had paid for a word in a sentence.
--
-- That is this project's declared-but-ignored seam exactly: data declares a capability and no code reads it.
-- With nothing reading the bait there was also nothing for a rebaiting act to BE, which is why item 5 could
-- not simply be given a cost card and called done.
--
-- SO THE LOOP IS CLOSED IN THE SERVICE, AND THIS IS THE CARD FOR THE ACT THAT CLOSES IT:
--
--   bait raises what the set takes  ->  a catch carries the bait off with it  ->  the set wants rebaiting
--
--   CHECK_TRAP   10 min   1 energy   1 hygiene     a look along the line               (V490)
--   RESET_TRAP   20 min   3 energy   1 hygiene     re-arming and rebaiting a set       (here)
--   EMPTY_TRAP   15 min   4 energy   2 hygiene     lifting the catch out               (V494)
--   SET_TRAP     35 min   6 energy   3 hygiene     siting, building, baiting, hiding
--
-- WHY RESET SITS WHERE IT DOES. Dearer than a look, because bending a sapling back, re-seating a trigger
-- and laying fresh bait is real handling. Cheaper than emptying, because there is no dead weight to lift
-- and nothing to get down into a pit after — and cleaner, which is the hygiene difference. Far cheaper than
-- setting, which is the ticket's point: the siting is chosen, the hole is dug, the materials are spent, and
-- none of that is paid twice.
-- =====================================================================================================

INSERT INTO activity_impact (intent_key, duration_minutes, labor_energy, labor_hygiene, capability_domain, skill_key, notes)
VALUES ('RESET_TRAP', 20, 3, 1, 'AIM', 'HUNTING',
        'Re-arming a set that is already sited and built, and laying fresh bait in it: bending the sapling '
        || 'back, re-seating the trigger, recovering a pit after it has been emptied. Dearer than a look '
        || 'because it is handling; cheaper and cleaner than emptying because there is no dead weight to '
        || 'lift; far cheaper than setting, because the siting, the digging and the materials are not paid '
        || 'for twice. Practises HUNTING like the three acts beside it: a trapper learns the line by '
        || 'working it.')
ON CONFLICT (intent_key) DO UPDATE
   SET duration_minutes = EXCLUDED.duration_minutes,
       labor_energy     = EXCLUDED.labor_energy,
       labor_hygiene    = EXCLUDED.labor_hygiene,
       capability_domain = EXCLUDED.capability_domain,
       skill_key        = EXCLUDED.skill_key,
       notes            = EXCLUDED.notes;

-- V494 held the ordering of its three as a RELATIONSHIP rather than as four numbers, so a later rebalance
-- could not quietly put the defect back. The fourth act joins the same claim: a look is the cheapest thing
-- a trapper does, resetting is handling without weight, emptying is handling with it, and setting a new
-- set from nothing is the dearest of the four. No act in this world is free.
DO $$
DECLARE look INT; reset INT; emptied INT; setting INT;
BEGIN
    SELECT labor_energy INTO look    FROM activity_impact WHERE intent_key = 'CHECK_TRAP';
    SELECT labor_energy INTO reset   FROM activity_impact WHERE intent_key = 'RESET_TRAP';
    SELECT labor_energy INTO emptied FROM activity_impact WHERE intent_key = 'EMPTY_TRAP';
    SELECT labor_energy INTO setting FROM activity_impact WHERE intent_key = 'SET_TRAP';

    IF look IS NULL OR reset IS NULL OR emptied IS NULL OR setting IS NULL THEN
        RAISE EXCEPTION 'V502: one of CHECK_TRAP, RESET_TRAP, EMPTY_TRAP or SET_TRAP has no activity_impact row';
    END IF;
    IF NOT (look < reset AND reset < emptied AND emptied < setting) THEN
        RAISE EXCEPTION 'V502: a look (%) must cost less than a reset (%), a reset less than emptying (%), '
                        'and emptying less than setting (%)', look, reset, emptied, setting;
    END IF;
    IF look < 1 THEN
        RAISE EXCEPTION 'V502: no act in this world is free; a look came out at %', look;
    END IF;
    -- And resetting must never cost MORE time than building from nothing, which is the ticket's own words:
    -- "do not charge full construction again to reuse an existing trap".
    IF (SELECT duration_minutes FROM activity_impact WHERE intent_key='RESET_TRAP')
       >= (SELECT duration_minutes FROM activity_impact WHERE intent_key='SET_TRAP') THEN
        RAISE EXCEPTION 'V502: reusing a set must not take as long as building one';
    END IF;
END $$;
