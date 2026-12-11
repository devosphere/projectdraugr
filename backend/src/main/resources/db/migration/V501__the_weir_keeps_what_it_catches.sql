-- =====================================================================================================
-- #1026 — THE WEIR KEEPS WHAT IT CATCHES, AND LOOKING INTO IT IS NOT FISHING.
--
-- V493 gave the placed traps a retained catch and said plainly what it was leaving undone:
--
--     "NOT HERE, and said plainly: the WEIR's own inspect/harvest cycle (item 6). A weir is a
--      construction_project, not a placed_trap, so it needs this same pair of columns on its own table
--      and its own routing."
--
-- This is that table. It is the last functional item on #1026, and it is the item the playthrough
-- actually complained about: a Chronicle who had BUILT a fishing weir still had to perform an ordinary
-- active FISH action to get anything out of it, paying 45 minutes and six energy to a fence that is
-- supposed to do the catching while they sleep. The narration described infrastructure that works
-- unattended; the mechanics had a fishing rod with better odds. A capability declared and not read is
-- what this project treats as a defect in its own right.
--
-- WHY A TABLE AND NOT TWO COLUMNS ON construction_project. Weir state belongs to weirs, and
-- construction_project carries all thirty-odd buildable kinds; fish columns on the shared table would be
-- NULL for every hut and fire pit in the world. fire_state (V19) is the precedent and the shape is
-- copied from it: a per-construction state table keyed on construction_project(object_id).
--
-- WHY A ROW PER FISH, where a placed trap holds one catch in two columns. V493's reasoning was that a
-- snare holds the animal that sprang it and "a number greater than one would be inventing a creel nobody
-- built". A weir is the opposite case: it is a fence across a channel with a basket at the throat, and
-- holding several fish of several species is the whole principle it is built on. #1026 asks for exactly
-- that — "a built weir retains eligible catches UP TO ITS CAPACITY", "report any catch left in place",
-- and accurate feedback when it is full. A row per fish gives all three for free, where a count could not
-- say what the fish were and a single species column could not hold a mixed run.
--
-- WHY last_resolved_at IS ITS OWN TABLE AND NOT A COLUMN HERE. The catches are the weir's contents and
-- the resolution mark is the weir's bookkeeping; a weir that has caught nothing still has to remember
-- when it was last looked at, or an empty weir would re-accrue from its completion date every time.
--
-- IDEMPOTENCY, which the acceptance criteria ask for by name: a catch is a ROW, so harvesting is a
-- DELETE of the rows just read. The same fish cannot be collected twice however many times the request
-- is retried, and a harvest that can only carry some of them leaves the rest as rows in the weir.
-- =====================================================================================================

CREATE TABLE weir_state (
    construction_id  UUID PRIMARY KEY REFERENCES construction_project(object_id),
    last_resolved_at TIMESTAMPTZ NOT NULL
);

COMMENT ON TABLE weir_state IS
    'When a fishing weir was last resolved for passive catches (#1026). Lazy resolution on access is '
    'what #1026 permits, provided it is equivalent to elapsed-time simulation and cannot be exploited by '
    'repeated checking: this mark is what makes the elapsed time a fact about the weir rather than about '
    'the looking.';

CREATE TABLE weir_catch (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    construction_id UUID NOT NULL REFERENCES construction_project(object_id),
    species_key     VARCHAR(80) NOT NULL REFERENCES wildlife_species(species_key),
    held_since      TIMESTAMPTZ NOT NULL
);

COMMENT ON TABLE weir_catch IS
    'What a fishing weir is holding now, one row per fish (#1026). Deleted when the catch is taken, so a '
    'harvest is idempotent and a partial harvest leaves the remainder in the weir.';

-- The read is always "what is this weir holding, oldest first", for both the look and the harvest.
CREATE INDEX idx_weir_catch_construction ON weir_catch (construction_id, held_since);

-- =====================================================================================================
-- THE COST OF LOOKING INTO A WEIR, AND OF EMPTYING ONE.
--
-- V494 gave EMPTY_TRAP its own cost because taking a catch out is not the same work as rolling for one.
-- The weir reuses CHECK_TRAP and EMPTY_TRAP rather than growing two more intents, which keeps one act
-- per thing done rather than one per thing it is done to — and means the costs V309/V310/V494 already
-- settled apply to the weir without being written a second time and drifting.
--
-- So there is no new activity_impact row here, and that is deliberate. What this migration must NOT do
-- is leave `fish` beside a weir cheaper than it was: deliberate active fishing stays available as a
-- distinct choice at its own cost (#1026 item 6), and it is untouched.
-- =====================================================================================================
