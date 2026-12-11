-- V500: illness is accrued by the hour, not by the action (#1060)
--
-- Chronicle 58 died of Systemic Illness in one day and seventeen minutes. The cause was not a sickness
-- the body had caught: it was arithmetic. Every illness pressure was rounded UP to a whole point per
-- tick --
--
--     int illnessPressure = (hygiene <= 10 ? (int) Math.ceil(hours * .4) : 0) + ...
--
-- -- and every resolved action ticks the body. A Chronicle living in a smoky, unvented hut with no water
-- to wash in therefore paid one whole illness point for low hygiene and one for the smoke on EVERY
-- action, however short. Ten five-minute acts in an hour cost twenty points; the same hour spent on one
-- long act cost one. The body was being charged for being asked questions.
--
-- The other counters in this service already know better. starvation_severity, energy_reserves and
-- nutrition each keep a fractional carry and accrue through integrate(), so a quantity measured per
-- hour comes out the same whether the hour arrives in one piece or in twelve. illness_severity was the
-- last one still rounding, and it is the one that kills at a hundred.
--
-- This column is the carry illness was missing. Nothing else is needed: the pressures lose their
-- Math.ceil and the sum goes through integrate() like the rest.
ALTER TABLE chronicle_physiology
    ADD COLUMN IF NOT EXISTS illness_carry NUMERIC(6,4) NOT NULL DEFAULT 0;

COMMENT ON COLUMN chronicle_physiology.illness_carry IS
    'Fractional illness not yet accrued as a whole point (#1060). Illness is a rate per hour; without a '
    'carry, every pressure was rounded up to a whole point on every tick and a body paid per ACTION '
    'rather than per hour. Dropped to zero at either bound, as the other carries are.';

-- A body part-way to its next whole point starts from nothing rather than from a fraction it cannot be
-- shown to have earned. There is no way to recover a carry that was never recorded, and guessing one
-- would be inventing sickness.
UPDATE chronicle_physiology SET illness_carry = 0 WHERE illness_carry IS DISTINCT FROM 0;
