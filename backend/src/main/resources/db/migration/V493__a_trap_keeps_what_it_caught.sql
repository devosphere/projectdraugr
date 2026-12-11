-- =====================================================================================================
-- #1026 — A TRAP KEEPS WHAT IT CAUGHT, AND LOOKING AT IT IS NOT TAKING IT.
--
-- The whole point of a trap is that it works while the Chronicle does something else. The implementation
-- had no state for that: checkTrap resolved the catch, created the carried yield, marked the trap sprung
-- and destroyed its object, ALL IN ONE ACT. So there was no such thing as a trap holding something. You
-- could not look without taking, and you could not take without the looking having conjured it.
--
-- #1040 already fixed the worst consequence — the roll keyed on the action id, so each LOOK was a fresh
-- chance and an aged snare could be checked ten times for ten chances — and made a look cost one energy
-- instead of six. What it could not fix is the missing state, which is this migration.
--
-- TWO COLUMNS, AND THEY ARE THE WHOLE MODEL:
--
--   holding_species   what is in the trap now, or NULL for an empty one
--   held_since        when it went in, so a catch can age in the trap and a harvest can say how long
--
-- ONE CATCH AT A TIME, which is the honest capacity for every trap this world has. A snare holds the
-- animal that sprang it; a funnel trap holds what swam in before it blocked. #1026 asks for capacity to be
-- accounted for and this is what the catalogue's traps actually have — a number greater than one would be
-- inventing a creel nobody built.
--
-- WHAT THIS BUYS, in the ticket's own terms:
--   - passive catching with persisted state (item 2): the catch is resolved from elapsed time and WRITTEN
--     DOWN, so it exists whether or not anyone is looking;
--   - inspect without harvesting (item 3): a look reports holding_species and changes nothing else;
--   - harvest as its own act (item 4): the held catch becomes carried goods, and only then;
--   - idempotency (acceptance): the hold is cleared in the same statement that reads it, so the same
--     catch cannot be collected twice however many times the request is retried.
--
-- NOT HERE, and said plainly: the WEIR's own inspect/harvest cycle (item 6). A weir is a
-- construction_project, not a placed_trap, so it needs this same pair of columns on its own table and its
-- own routing. Building half of it here would leave two half-built lifecycles instead of one working one.
-- =====================================================================================================

ALTER TABLE placed_trap
    ADD COLUMN holding_species VARCHAR(80) REFERENCES wildlife_species(species_key),
    ADD COLUMN held_since      TIMESTAMPTZ;

-- EVERY TRAP, NOT ONLY THE LAND ONES AND THE WEIR. trap_kind allowed five: SNARE, DEADFALL, PIT,
-- FISH_TRAP, CAGE. So a net was not a settable trap at all — `set the fishing net across the shallows`
-- fell to the SNARE default and tried to build a snare out of snare materials — and nothing in the world
-- could be set for birds on the wing, because there was no kind for it.
--
-- NET is a net staked out and left: the drag net in water, a net rigged across a run on land.
-- BIRD_NET is a net or limed line set in the air — over a clearing, between trees, across a flyway.
--
-- The retained-catch columns above are deliberately kind-agnostic, so they serve all seven the moment
-- they exist: a hold is a species and a time whatever medium the creature came out of.
-- The constraint is named placed_trap_kind_check, not ..._trap_kind_check. Dropped by its real name:
-- guessing it meant the old five-value CHECK stayed in force and the new kinds were refused.
ALTER TABLE placed_trap DROP CONSTRAINT IF EXISTS placed_trap_kind_check;
ALTER TABLE placed_trap ADD CONSTRAINT placed_trap_kind_check CHECK (
    trap_kind IN ('SNARE','DEADFALL','PIT','FISH_TRAP','CAGE','NET','BIRD_NET'));

-- A hold is a species AND a time, or neither. Half a hold would be a catch with no age or an age with no
-- catch, and both read as data rot the first time anything joins on them.
ALTER TABLE placed_trap ADD CONSTRAINT a_hold_has_a_when CHECK (
    (holding_species IS NULL AND held_since IS NULL)
 OR (holding_species IS NOT NULL AND held_since IS NOT NULL));

-- A sprung trap has given up what it held: the two states cannot both be true, and that is what makes
-- "harvest clears the hold and springs the trap" a single honest transition rather than two.
ALTER TABLE placed_trap ADD CONSTRAINT a_sprung_trap_holds_nothing CHECK (
    NOT (sprung AND holding_species IS NOT NULL));

CREATE INDEX idx_placed_trap_holding ON placed_trap (chunk_id) WHERE holding_species IS NOT NULL;

COMMENT ON COLUMN placed_trap.holding_species IS
    '#1026: what the trap is holding right now, or NULL. The state that made a trap a trap: before this,
     checking a trap resolved the catch AND harvested it AND destroyed the trap in one act, so there was no
     such thing as a trap holding something — you could not look without taking.';

COMMENT ON COLUMN placed_trap.held_since IS
    '#1026: when the catch went in, so it can age in the trap and a harvest can say how long it has been
     there. Paired with holding_species by a CHECK: a hold is a species and a time, or neither.';
