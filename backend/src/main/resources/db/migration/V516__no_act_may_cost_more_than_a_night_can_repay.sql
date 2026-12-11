-- #987 requirement 3 onward — THE PER-SYSTEM SWEEP, and it found exactly one card.
--
-- V509 made the exertion tier a RATE instead of a flat per-action charge, which fixed the whole catalogue at
-- once: heavy became 6x sedentary rather than 1.48x, and every tier came under what an hour of good sleep
-- repays. What it could not fix is a card whose DURATION was authored while duration was free.
--
-- Swept all 180 activity_impact cards through the shipped rate model and ranked them by what they now cost:
--
--     WORK_FOR_PEOPLE      72.0 energy   (12 / 360 min)
--     FELL_TREE            12.0 energy   (12 /  60 min)
--     BUILD_TOOL_SHED      12.0 energy   (12 /  60 min)
--     CLEAR_LAND           12.0 energy   (12 /  60 min)
--     CRAFT_NET            10.5 energy   ( 6 /  90 min)
--
-- ONE ACT COSTS SIX TIMES WHAT THE NEXT MOST EXPENSIVE ACT IN THE GAME COSTS. Its duration is 360 minutes
-- and the next longest working card is 90. Under a flat charge that was harmless -- six hours cost the same
-- twelve points as a ten-minute confrontation -- so nobody had reason to look at it. Under a rate it is the
-- single most expensive thing a Chronicle can do, by a factor of six.
--
-- AND IT IS THE ONLY CARD IN THE CATALOGUE A NIGHT'S SLEEP CANNOT REPAY. The target agreed on #987 is that
-- six hours of sleep should carry roughly eight hours of moderate activity; six hours of ordinary,
-- unsheltered sleep returns 6 * 9 = 54 energy. Checked against every costed card:
--
--     acts costing more than 54 energy: 1
--
-- So one act of working for a people took a body from 100 to 28 -- past SPENT_BELOW (30), into the Exhausted
-- band -- and no full night of ordinary sleep could undo it. That is precisely the compounding deterioration
-- #987 was opened about, surviving in one card after the general fix.
--
-- THE TIER WAS THE ERROR, NOT THE DURATION. The card's own notes say what the act is: "A day at a people's
-- weirs and nets: hauling, gutting and carrying beside them." That is varied day labour, not six hours of
-- continuous felling, and 360 minutes is the authored MEANING of the act -- a day's work for a community,
-- which the agreement and contact mechanics are built around. It was authored in V353, long before V509 made
-- the tier a rate.
--
-- So labor_energy goes 12 -> 8: the TOP of the MODERATE band, so the card still says this is the hardest
-- moderate work there is, and the rate stops claiming it is six hours of felling. Six hours at 7/hour is 42
-- energy, repayable by about five hours of ordinary sleep with room to spare.
--
-- Nothing else in the sweep moved. Travel and carrying -- which #987 names, and #1042 touches -- are already
-- right: JUDGE_HAULAGE (3/10), MOVE (6/30) and TRAVEL (6/5) are all in band, and travel's real duration comes
-- from terrain_going through the clock rather than from the card, which #1107 settled.

UPDATE activity_impact SET labor_energy = 8 WHERE intent_key = 'WORK_FOR_PEOPLE';

DO $$
DECLARE
    ruinous TEXT;
    worst   NUMERIC;
BEGIN
    -- NO ACT MAY COST MORE ENERGY THAN A NIGHT OF ORDINARY SLEEP CAN REPAY.
    --
    -- The whole of #987 is this one sustainability property, and until now it was asserted only of the TIERS
    -- (SleepSustainsTheDayTest) and never of the CARDS -- which is how a card at six times the next cost
    -- survived the fix. A tier that is affordable per hour says nothing about a card that runs for six.
    --
    -- 54 is derived, not picked: six hours at Exertion.ORDINARY_SLEEP_PER_HOUR (9), the unsheltered figure,
    -- because a Chronicle who cannot yet build a bed is exactly the one this ticket is about. The rate
    -- thresholds below are V509's, restated here because a migration cannot call Java -- and if they ever
    -- diverge, SleepSustainsTheDayTest fails on the Java side and this fails on the data side.
    WITH costed AS (
        SELECT intent_key,
               CASE WHEN labor_energy <= 0 THEN 0
                    WHEN labor_energy <= 2 THEN 2
                    WHEN labor_energy <= 5 THEN 4
                    WHEN labor_energy <= 8 THEN 7
                    ELSE 12 END * duration_minutes / 60.0 AS costs
          FROM activity_impact
         WHERE duration_minutes IS NOT NULL
    )
    SELECT string_agg(intent_key || ' (' || round(costs, 1) || ')', ', ' ORDER BY costs DESC), max(costs)
      INTO ruinous, worst
      FROM costed
     WHERE costs > 6 * 9;

    IF ruinous IS NOT NULL THEN
        RAISE EXCEPTION 'V516: no act may cost more than a night of ordinary sleep can repay (54), but these do: %', ruinous;
    END IF;

    SELECT max(CASE WHEN labor_energy <= 0 THEN 0 WHEN labor_energy <= 2 THEN 2
                    WHEN labor_energy <= 5 THEN 4 WHEN labor_energy <= 8 THEN 7
                    ELSE 12 END * duration_minutes / 60.0)
      INTO worst FROM activity_impact WHERE duration_minutes IS NOT NULL;

    RAISE NOTICE 'V516: OK -- the dearest act in the game now costs % energy, against the 54 a night of ordinary sleep repays', round(worst, 1);
END $$;
