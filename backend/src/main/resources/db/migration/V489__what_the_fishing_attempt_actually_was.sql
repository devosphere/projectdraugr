-- =====================================================================================================
-- #1014 — AN ATTEMPT THAT LEFT NO RECORD OF ITSELF.
--
-- Chronicle 57 said "fish" beside a FISHING_WEIR verified COMPLETED, ACTIVE and at 100% integrity, and
-- the whole of what the world kept was:
--
--   intent FISH, outcome FAILED, narration "Something takes and slips free again, and the water closes
--   over it."
--
-- No aquatic_catch row, because that table only records a FISH THAT WAS LANDED. So nothing anywhere said
-- which method resolved, whether the weir was recognised at all, or what stage the attempt failed at —
-- and a legitimate empty-handed hour is indistinguishable from an equipment-recognition bug. Which is
-- exactly the question #1012 had to be answered by reading source rather than records.
--
-- THE STAGES ALREADY EXIST IN THE CODE as six distinct exits; none of them was written down:
--
--   TARGET_ABSENT  a named quarry this water does not hold          (refused before bait is spent)
--   NO_WATER       no aquatic species here at all
--   DEPLETED       the stretch is fished out and needs time
--   NO_TAKE        the roll failed: nothing took
--   NO_YIELD       something took, and the drop gave nothing
--   LANDED         a fish came up
--
-- So this table does not invent a taxonomy. It records the one the simulation already has, which is the
-- ticket's rule: "only record distinctions actually supported by the simulation; do not invent a cause
-- after resolution."
--
-- ONE ROW PER ACTION. action_id is UNIQUE, which is the ticket's "duplicate/replayed requests do not
-- duplicate attempt records" requirement enforced by the schema rather than by remembering to check.
--
-- WHAT IS DELIBERATELY NOT HERE. Not every tool id: the resolved method IS the tool question answered,
-- and listing the gear beside it would be two readers of one fact — the defect this project keeps paying
-- for. The weir is named by object id because it is a STRUCTURE whose recognition was the thing in doubt.
-- resolved_chance is diagnostic only and must never reach the Body HUD or player prose: it is hidden
-- world knowledge, and the narration is written from the stage, never from the odds.
-- =====================================================================================================

CREATE TABLE fishing_attempt (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    -- NO FOREIGN KEY, and that is deliberate. ChronicleActionService generates the action id up front, runs
    -- the intent handler, and inserts the chronicle_action row AFTERWARDS with the narration the handler
    -- produced. So at the moment fishing is resolved the action does not exist yet, and a references clause
    -- here would make every attempt record unwritable — a feature that silently does nothing, which is worse
    -- than not having it. construction_project.created_from_action_id carries an action id unconstrained for
    -- exactly this reason, and this follows it.
    --
    -- UNIQUE is kept, because that is what makes a replayed request unable to write a second row.
    action_id         UUID        NOT NULL UNIQUE,
    chronicle_id      UUID        NOT NULL REFERENCES chronicle(id),
    chunk_id          UUID        NOT NULL REFERENCES world_chunk(id),
    attempted_at      TIMESTAMPTZ NOT NULL,
    -- What the sentence asked for, or NULL when it named no method and the hands reached for what they had.
    requested_method  VARCHAR(20) CHECK (requested_method IN ('BARE_HAND','SPEAR','TRAP','LINE','NET')),
    -- What was actually used. Same five the aquatic_catch CHECK already allows, so a landed catch and the
    -- attempt that landed it can never disagree about the method.
    --
    -- NULL ONLY FOR 'TARGET_ABSENT', and that is a fact about the order of the act rather than missing data:
    -- a named quarry this water does not hold is refused BEFORE the gear is read, deliberately, so that no
    -- bait is spent on a fish that was never there. Nothing resolved because nothing got that far, and
    -- naming a method here would be inventing one. The constraint below holds that line.
    resolved_method   VARCHAR(20) CHECK (resolved_method IN ('BARE_HAND','SPEAR','TRAP','LINE','NET')),
    -- The structure whose recognition #1014 asks about, by id, or NULL when no weir applied.
    weir_object_id    UUID        REFERENCES world_object(id),
    baited            BOOLEAN     NOT NULL DEFAULT FALSE,
    resolved_chance   SMALLINT    NOT NULL CHECK (resolved_chance BETWEEN 0 AND 100),
    outcome_stage     VARCHAR(20) NOT NULL CHECK (outcome_stage IN
                          ('TARGET_ABSENT','NO_WATER','DEPLETED','NO_TAKE','NO_YIELD','LANDED')),
    species_targeted  VARCHAR(80),
    species_caught    VARCHAR(80),
    catch_count       SMALLINT    NOT NULL DEFAULT 0 CHECK (catch_count >= 0),
    -- A failed attempt landed nothing, and a record that says otherwise is worse than no record.
    CONSTRAINT a_catch_means_a_fish CHECK (
        (outcome_stage = 'LANDED' AND catch_count > 0 AND species_caught IS NOT NULL)
     OR (outcome_stage <> 'LANDED' AND catch_count = 0 AND species_caught IS NULL)),
    -- A method is absent only where the act never reached the gear.
    CONSTRAINT only_an_absent_target_has_no_method CHECK (
        resolved_method IS NOT NULL OR outcome_stage = 'TARGET_ABSENT')
);

CREATE INDEX idx_fishing_attempt_chronicle ON fishing_attempt (chronicle_id, attempted_at DESC);
CREATE INDEX idx_fishing_attempt_chunk ON fishing_attempt (chunk_id, attempted_at DESC);

-- "SUCCESSFUL ATTEMPTS LINK ATTEMPT EVIDENCE TO ACTUAL CATCH OBJECTS" (#1014's acceptance line).
--
-- aquatic_catch records the fish; fishing_attempt records the act. They are joined by the ACTION both
-- belong to rather than by a pointer from one to the other, because the catch rows are written inside the
-- drop loop and the attempt row at the end — a direct reference would point at a row that does not exist
-- yet. The action id exists before either, so it is the honest key for both.
ALTER TABLE aquatic_catch ADD COLUMN action_id UUID;
COMMENT ON COLUMN aquatic_catch.action_id IS
    '#1014: the action this fish was caught by, which joins it to its fishing_attempt row. Nullable because
     every catch recorded before V489 has no action to point at, and backfilling one would be inventing it.';
CREATE INDEX idx_aquatic_catch_action ON aquatic_catch (action_id);

COMMENT ON TABLE fishing_attempt IS
    '#1014: every fishing attempt, landed or not. aquatic_catch records only a fish that was caught, so a
     failed attempt left no evidence of which method resolved or whether an installed weir was recognised,
     and an honest empty hour could not be told from an equipment bug. One row per action (action_id is
     unique), and the stage is one the simulation already distinguishes — never a cause inferred afterwards.';

COMMENT ON COLUMN fishing_attempt.resolved_chance IS
    '#1014: DIAGNOSTIC ONLY. Never shown to the player and never in the Body HUD — it is hidden world
     knowledge. Narration is written from outcome_stage and resolved_method, never from the odds.';

COMMENT ON COLUMN fishing_attempt.requested_method IS
    '#1014: what the sentence asked for, NULL when it named none. Kept apart from resolved_method because
     the gap between them is the diagnosis: "fish with the spear" while carrying no spear resolves to
     BARE_HAND, and until now nothing recorded or said so.';
