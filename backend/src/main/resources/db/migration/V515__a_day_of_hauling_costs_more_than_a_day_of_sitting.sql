-- #1042 requirement 5 — THE EARLY-GAME SUPPLY TRIP, AND WHAT IT COSTS TO EAT.
--
-- Requirement 5 asks for the early-game supply-trip balance to be reassessed "together with recovery, cold
-- exposure and food consumption rather than on its own". Measured against the shipped model before changing
-- anything, food consumption turned out not to be in the balance at all.
--
-- WORK COSTS WATER AND NEVER FOOD. ChroniclePhysiologyService.applyLabor writes energy_level, labour_carry,
-- hygiene_level, wetness_level and hours_without_water. It does not touch energy_reserves, stomach_kcal or
-- hours_without_food, and its own comment says so in as many words: "Work is charged separately by the act
-- that did it". The separate charge is fatigue. The store that food fills is drawn down by basal upkeep, the
-- cold and illness — by being alive, never by what the body did.
--
-- So the two halves of one question disagree, and the disagreement is visible inside a single method: four
-- lines apart, heavy work makes a Chronicle sweat (wetness +3) and thirst sooner (+0.5 h), and does not make
-- them one calorie hungrier. A sixteen-hour day of hauling stone up a mountainside costs exactly the food
-- that sixteen hours of sitting by the fire costs: 0.65 reserve points an hour, 10.4 points, 1,144 kcal.
--
-- WHAT THIS CHANGES. The energy a piece of work already costs becomes a food cost too, at one rate, read
-- from the charge applyLabor has already finished computing — so the tier, the duration, the load on the
-- back and the heat of the air are all in it, because they are all already in the energy figure. Nothing is
-- re-authored and no card changes.
--
-- THE RATE IS DERIVED, NOT INVENTED. WORK_RESERVE_POINTS_PER_ENERGY = 0.14, which is set so that a full
-- working day costs about what being alive for a day costs:
--
--     sixteen waking hours of moderate work   = 16 h * 7/h  = 112 energy
--     a day of basal upkeep                   = 24 h * 0.65 =  15.6 reserve points
--     15.6 / 112                              =   0.139
--
-- That is the real figure it ought to be: 1,716 kcal of basal upkeep and about as much again for a hard
-- day's foraging, for ~3,400 kcal — which is what a working forager eats. A heavy hour costs 1.68 points
-- (185 kcal above upkeep) and a moderate hour 0.98 (108 kcal). Exertion owns the arithmetic as a pure
-- static, the way the tier rates already are, so WhatAHaulCostsToEatTest can hold the figures to account
-- without a database.
--
-- THE SIXTH CARRY. energy_reserves is a smallint and a twenty-minute gather costs 0.33 of a point, so
-- rounding per action would make a hundred small jobs free — the same defect V509 fixed for energy, and the
-- same answer. reserves_carry already exists and belongs to the metabolic sweep; labour must not race it
-- for the remainder, so this is its own column. Sixth carry on this table, same pattern as the other five.

ALTER TABLE chronicle_physiology
    ADD COLUMN labour_reserve_carry REAL NOT NULL DEFAULT 0;

COMMENT ON COLUMN chronicle_physiology.labour_reserve_carry IS
    'The fraction of a reserve point that work has cost but not yet spent, so small jobs are not free. '
    'Kept apart from reserves_carry, which is the metabolic sweep''s own remainder: two writers sharing one '
    'carry would each lose the other''s fraction. See V515 and Exertion.reservePointsFor.';

-- NO GUARD BLOCK HERE, AND THAT IS A FINDING RATHER THAN AN OMISSION.
--
-- Two were written and both were DELETED, because neither could be made to fail -- and a check that cannot
-- fail is a check that lies about what it is protecting. Each was broken deliberately on a throwaway
-- database first:
--
--   (a) "labour and metabolism must each keep their own reserve remainder" -- counted the two carry columns
--       and raised if either was missing. It can never raise: the COMMENT ON COLUMN above names
--       labour_reserve_carry, so a run without that column dies on the comment four lines earlier with
--       Postgres's own error. Broken by folding the new column into reserves_carry, and the failure came
--       back as `column "labour_reserve_carry" ... does not exist`, never as the guard's own message. And
--       the thing it was really written against -- some LATER migration merging the two carries -- is not a
--       state this migration's own runtime can observe at all.
--
--   (b) "every labouring act must declare what it costs" -- raised on any activity_impact row with a NULL
--       labor_energy. It can never raise either: that column is NOT NULL in the schema. Forcing the state
--       took dropping the constraint first, and the insert was then refused three times over, by notes, by
--       capability_domain, and finally by labor_energy itself. A guard whose precondition is the dismantling
--       of a constraint already guarding the same thing adds nothing but the appearance of care.
--
-- The checks that CAN fail are in the suite, where they belong: WhatAHaulCostsToEatTest holds the derived
-- rate to the reasoning that produced it with no database, and ADayOfHaulingIntegrationTest drives the real
-- stack and asserts the food store actually moves -- which is the assertion that would have caught this
-- defect, and that no SQL guard here could have made.
