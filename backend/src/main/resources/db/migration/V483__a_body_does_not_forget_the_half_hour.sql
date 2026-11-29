-- =====================================================================================================
-- #997 / #998 — A BODY DOES NOT FORGET THE HALF-HOUR.
--
-- Three of the four numbers #959 and #960 gave the body are integers that the tick ROUNDS at the end of
-- every metabolic update, and nothing carries the remainder. So the arithmetic depends on how the player
-- happens to cut their play into actions, which is not a fact about the body at all:
--
--   starvation 16, fed, watered, rested — the ideal mend is 0.0974 points an hour
--     one 16-hour update   round(16 - 1.559) = 14      TWO POINTS BETTER
--     four 4-hour updates  round(16 - 0.390) = 16, four times over   NOTHING AT ALL
--
--   nutrition 70 on the best possible diet — the drift is at most 0.09 an hour
--     one 16-hour update   round(70 + 1.44) = 71
--     four 4-hour updates  round(70 + 0.36) = 70, four times over    NOTHING AT ALL
--
-- At starvation 16 an update must span about 5.13 hours to record a single point, and the threshold rises
-- with the damage. A Chronicle playing in ordinary five- and twenty-minute actions — which is how the game
-- is actually played — can therefore be fed, watered, rested and sheltered indefinitely and never mend.
-- Chronicle 56's ledger holds twelve STARVATION_SEVERITY changes and every one of them is a RISE, because
-- the rises are large enough to survive rounding and the mends are not.
--
-- THE FIX IS NOT A BIGGER NUMBER. Raising the rates would make a long action lurch. What the body is
-- missing is the remainder: the fraction of a point it had earned and had no way to keep. Each of the three
-- gets a carry, so the integer column still reads 16 and the body still knows it is 15.61 of the way down.
-- Integration then depends on elapsed time alone, which is the only thing it should ever have depended on.
--
-- energy_level is deliberately NOT given one. It is a 0-100 gauge driven by whole-number act costs and by a
-- ceiling, not by slow drift, and it already moves fast enough to round honestly.
-- =====================================================================================================

ALTER TABLE chronicle_physiology
    ADD COLUMN starvation_carry REAL NOT NULL DEFAULT 0,
    ADD COLUMN reserves_carry   REAL NOT NULL DEFAULT 0,
    ADD COLUMN nutrition_carry  REAL NOT NULL DEFAULT 0;

-- A carry is the part of a point the integer column has dropped, so it is always in [0, 1). Anything else
-- is a bug in the integrator rather than a state the body can be in, and the constraint says so.
ALTER TABLE chronicle_physiology
    ADD CONSTRAINT starvation_carry_is_a_fraction CHECK (starvation_carry >= 0 AND starvation_carry < 1),
    ADD CONSTRAINT reserves_carry_is_a_fraction   CHECK (reserves_carry   >= 0 AND reserves_carry   < 1),
    ADD CONSTRAINT nutrition_carry_is_a_fraction  CHECK (nutrition_carry  >= 0 AND nutrition_carry  < 1);

COMMENT ON COLUMN chronicle_physiology.starvation_carry IS
    '#997: the fraction of a point of starvation damage earned but not yet whole. Kept so that recovery
     depends on elapsed time rather than on how the player cut their play into actions.';
COMMENT ON COLUMN chronicle_physiology.reserves_carry IS
    '#997: the fraction of a reserve point not yet whole. Same reason — a five-minute act must cost what
     five minutes cost, not nothing.';
COMMENT ON COLUMN chronicle_physiology.nutrition_carry IS
    '#998: the fraction of a nutrition point not yet whole. The drift is at most 0.09/hour, so without this
     a body on the best diet in the world could never climb a single point in ordinary play.';

-- Existing Chronicles start at nought carried, which is the truth: nothing was being kept before now.
