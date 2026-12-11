-- #1050 — THE TIME INTEGRATION HAS TO KNOW WHICH HOURS WERE SLEPT.
--
-- `advanceTo` adds the whole elapsed span to sleep_debt_hours because it has no way to know any of it was
-- slept, and the clock is advanced by a sleep's own duration before the SLEEP branch runs. So an eight-hour
-- night accrued eight hours of fresh debt and then paid recovery against it. Compensating inside the sleep
-- — a bigger coefficient, or handing the hours straight back — leaves the awake/asleep accounting exactly
-- as wrong and only hides it, which is what the ticket rules out. The tick needs the fact.
--
-- So the SLEEP action declares the window it is about to sleep through BEFORE it advances the clock, and the
-- tick accrues debt for the AWAKE part of the span only. The window is self-clearing: once the tick has
-- passed asleep_until it is wiped, so an interrupted or fatal sleep cannot leave a stale window suppressing
-- a later day's wakefulness.
ALTER TABLE chronicle_physiology
    ADD COLUMN asleep_from  TIMESTAMPTZ,
    ADD COLUMN asleep_until TIMESTAMPTZ;

COMMENT ON COLUMN chronicle_physiology.asleep_from IS
    'Start of the span this body is asleep through, declared by the SLEEP action before the clock advances '
    '(#1050). NULL whenever the body is awake. The metabolic tick accrues sleep debt only for the part of '
    'its span that falls OUTSIDE [asleep_from, asleep_until), and clears both columns once it has passed '
    'asleep_until.';
COMMENT ON COLUMN chronicle_physiology.asleep_until IS
    'End of the declared sleep span (#1050). See asleep_from.';

-- #1049 — A SHORTFALL IS NOT YET AN INJURY.
--
-- Uncovered expenditure damaged tissue the instant it appeared: one interval where digestion had not quite
-- kept up with upkeep was recorded as starvation, and the damage does not come back off by itself. The
-- ticket asks for "an explicit configurable accumulated uncovered-deficit/grace measure" so that ordinary
-- gaps between meals and a night's sleep are tolerated while sustained deprivation still does harm.
--
-- This column is that measure, in reserve points. Uncovered expenditure accumulates into it; hours whose
-- upkeep IS covered pay it back down. Tissue damage accrues only for the part of it past the grace
-- threshold, so the first few points of shortfall are a hungry night and not a wound.
ALTER TABLE chronicle_physiology
    ADD COLUMN uncovered_deficit_points NUMERIC(8,4) NOT NULL DEFAULT 0
        CHECK (uncovered_deficit_points >= 0);

COMMENT ON COLUMN chronicle_physiology.uncovered_deficit_points IS
    'Accumulated expenditure that the body had no energy to cover, in reserve points (#1049). Grows by the '
    'uncovered part of each interval and is paid back down while upkeep is covered. Starvation tissue '
    'damage accrues only for the portion above ChroniclePhysiologyService.DEFICIT_GRACE_POINTS, so a brief '
    'digestion shortfall is tolerated and sustained deprivation is not.';

-- AND A BODY THAT ALREADY CARRIES THE DAMAGE HAS ALREADY SPENT ITS GRACE.
--
-- The column is new, so every existing body would start with a full grace — including one at 98/100
-- starvation that has eaten nothing for weeks, which would be handed a free night it has not earned. The
-- accumulated shortfall is the memory of deprivation, and starvation severity IS that memory for every save
-- written before this column existed, so it is where the backfill comes from.
--
-- Bodies with no damage keep the zero they were defaulted: a body that has been covering its upkeep has its
-- whole grace, which is the case the grace exists for.
UPDATE chronicle_physiology
   SET uncovered_deficit_points = LEAST(100, starvation_severity)
 WHERE starvation_severity > 0;
