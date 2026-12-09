-- #987 — EXERTION BECOMES A RATE, AND A SHORT JOB STOPS BEING ROUNDED AWAY.
--
-- Measured over all 158 costed activity_impact cards before touching anything:
--
--   labor  1  (judge the light, check the fire)   15.0 energy/hour
--   labor  2  (inspect, read, observe, listen)    12.0
--   labor  6  (crafting, cooking, gathering)      14.4
--   labor 12  (felling, mining, building)         18.0
--   sedentary+light mean 15.3/h, heavy mean 22.6/h -- a ratio of 1.48x
--
-- An hour of looking at the sky cost 15 points and an hour of felling trees cost 18, because the charge was
-- flat per ACTION and an action's duration rises with its tier, very nearly cancelling the tier out. And the
-- mean was 17.9 points per waking hour against a best possible 16.65 per sleeping hour, so no body could
-- break even however it was played. That is the "compounding deterioration cycle" the report describes.
--
-- com.devosphere.draugr.chronicle.Exertion now charges the tier's rate for the job's duration. This migration
-- supplies the two things that change requires.

-- ---------------------------------------------------------------------------------------------------------
-- 1. A CARRY, so a ten-minute job is not free.
--
-- At the corrected rates a sedentary ten-minute job costs a third of a point, and energy_level is an integer
-- on a 0-100 scale. Rounded per action that is zero, and a hundred small jobs would cost a body nothing --
-- replacing one defect with a worse one. The remainder is kept instead, exactly as starvation, reserves,
-- nutrition and illness already keep theirs, and spends as soon as it reaches a whole point.
-- ---------------------------------------------------------------------------------------------------------
ALTER TABLE chronicle_physiology
    ADD COLUMN labour_carry REAL NOT NULL DEFAULT 0;

COMMENT ON COLUMN chronicle_physiology.labour_carry IS
    'Fractional energy owed from work already done but not yet whole enough to spend (#987). The fifth carry '
    'on this table, and the same pattern as the other four: integrate() holds the remainder so that a long '
    'run of small jobs costs what the jobs cost, rather than nothing at all.';

-- ---------------------------------------------------------------------------------------------------------
-- 2. ONE CARD CORRECTED, BECAUSE A RATE MODEL EXPOSES WHAT A FLAT CHARGE HID.
--
-- #1026 asks that a trap line be priced in order: a look is cheapest, then resetting, then emptying, then
-- building from nothing. Under the flat charge that ordering came straight from labor_energy (1, 3, 4, 6)
-- and the durations were never consulted. Under a rate it is rate x duration, and the catalogue said:
--
--   RESET_TRAP   labour 3, 20 minutes
--   EMPTY_TRAP   labour 4, 15 minutes
--
-- Those are the same amount of work. The old ordering held only because the longer job's extra five minutes
-- were free, which is the very thing this change stops being true.
--
-- So the cards are corrected rather than the ordering abandoned. Emptying a trap is handling a dead animal,
-- clearing and rebaiting the trigger and resetting it -- genuinely more intense per minute than walking a
-- line and re-setting a sprung one, and MODERATE is where the catalogue puts that kind of handling work
-- everywhere else (COOK_MEAT, HARVEST_CROP, GATHER_BRANCHES are all 6). The shorter job is now dearer
-- because it is harder, which is what #1026 meant and what a flat charge could not express.
--
-- SET_TRAP moves 6 -> 7 with it. #1026's own test reads labor_energy DIRECTLY and requires the four acts to
-- be strictly ordered by it, so leaving both at 6 would have made emptying a trap and building one from
-- nothing the same grade of work. Both stay in the MODERATE band, so this changes no rate -- only which of
-- the two the catalogue calls the harder, and building from nothing is plainly it.
-- ---------------------------------------------------------------------------------------------------------
UPDATE activity_impact SET labor_energy = 6 WHERE intent_key = 'EMPTY_TRAP' AND labor_energy = 4;
UPDATE activity_impact SET labor_energy = 7 WHERE intent_key = 'SET_TRAP'   AND labor_energy = 6;

-- ---------------------------------------------------------------------------------------------------------
-- GUARDS.
-- ---------------------------------------------------------------------------------------------------------
DO $$
DECLARE wrong INT;
BEGIN
    -- #1026's ordering, stated as the arithmetic the game now actually does: rate x duration, strictly
    -- increasing across the four acts of a trap line. The rate bands are Exertion's and are repeated here
    -- deliberately -- if either side moves without the other, this fails rather than drifting quietly.
    WITH priced AS (
        SELECT intent_key,
               CASE WHEN labor_energy <= 0 THEN 0
                    WHEN labor_energy <= 2 THEN 2
                    WHEN labor_energy <= 5 THEN 4
                    WHEN labor_energy <= 8 THEN 7
                    ELSE 12 END * (duration_minutes / 60.0) AS cost
          FROM activity_impact
         WHERE intent_key IN ('CHECK_TRAP', 'RESET_TRAP', 'EMPTY_TRAP', 'SET_TRAP')
    )
    SELECT count(*) INTO wrong FROM priced a JOIN priced b ON TRUE
     WHERE (a.intent_key, b.intent_key) IN
           (('CHECK_TRAP','RESET_TRAP'), ('RESET_TRAP','EMPTY_TRAP'), ('EMPTY_TRAP','SET_TRAP'))
       AND a.cost >= b.cost;
    IF wrong > 0 THEN
        RAISE EXCEPTION 'V509: % pairs of the trap line are no longer priced in order (#1026)', wrong;
    END IF;

    -- AND BY THE GRADE ITSELF, which is the other half of the same promise: #1026's test reads labor_energy
    -- directly, so the two orderings must agree or one of them is lying about the same four acts.
    SELECT count(*) INTO wrong FROM activity_impact a JOIN activity_impact b ON TRUE
     WHERE (a.intent_key, b.intent_key) IN
           (('CHECK_TRAP','RESET_TRAP'), ('RESET_TRAP','EMPTY_TRAP'), ('EMPTY_TRAP','SET_TRAP'))
       AND a.labor_energy >= b.labor_energy;
    IF wrong > 0 THEN
        RAISE EXCEPTION 'V509: % pairs of the trap line are no longer graded in order (#1026)', wrong;
    END IF;
END $$;

DO $$
DECLARE dear INT; per_hour NUMERIC;
BEGIN
    -- THE WHOLE POINT: no way of working may outrun what sleep can repay. The best hour of sleep this world
    -- offers returns 9 * 1.85 = 16.65, so every tier must sit below that -- otherwise a Chronicle can again
    -- be driven into a hole it cannot sleep its way out of, which is what #987 was opened about.
    SELECT max(CASE WHEN labor_energy <= 0 THEN 0
                    WHEN labor_energy <= 2 THEN 2
                    WHEN labor_energy <= 5 THEN 4
                    WHEN labor_energy <= 8 THEN 7
                    ELSE 12 END) INTO per_hour FROM activity_impact;
    IF per_hour >= 16.65 THEN
        RAISE EXCEPTION 'V509: the dearest hour of work (%) is one no night of sleep can repay', per_hour;
    END IF;

    -- And the classification must still be a classification: something has to be in the heavy tier, or the
    -- grading is decoration.
    SELECT count(*) INTO dear FROM activity_impact WHERE labor_energy >= 10;
    IF dear = 0 THEN
        RAISE EXCEPTION 'V509: nothing in the catalogue is heavy work any more';
    END IF;
END $$;
