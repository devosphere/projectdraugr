-- =====================================================================================================
-- #1013 — A THING IN YOUR HAND KNOWS WHOSE HANDS MADE IT.
--
-- V491/V492 gave STRUCTURES a recorded maker. The ticket asks for the same of crafted things, in as many
-- words: "including craftable items as well as structures wherever narration attributes makers", and
-- "something crafted by a predecessor can now be carried by the current Chronicle".
--
-- Nothing recorded it. item_instance.created_from_action_id exists and is NULL on essentially everything,
-- and world_object.current_owner_id is WHO HOLDS IT NOW -- which is the question the ticket is most
-- insistent must not be confused with the other two:
--
--     who made it  /  who holds it now  /  who found it
--
-- Picking a predecessor's knife up off the ground sets current_owner_id to you, and it will never make
-- you the one who knapped it.
--
-- ONE COLUMN, AND ONLY FOR WHAT A CHRONICLE SHAPED. made_by is NULL for everything that was not made at
-- all -- a berry, a stone, a fish, a hide off a carcass -- and that is not a gap to be filled later. There
-- is no maker. Whether a thing was made is a question the records already answer, from the transition type
-- on its first object_transition row, so this does not store a second opinion on it.
--
-- WHY NOT A TRIGGER ON INSERT. The maker is known in Java at every creation site (the Chronicle is the
-- first argument to createCarriedItem) and unknowable in SQL: object_transition is written AFTER
-- item_instance in the same transaction, so a trigger would fire before the origin exists. Recorded where
-- it is known, like built_by.
-- =====================================================================================================

ALTER TABLE item_instance ADD COLUMN made_by UUID REFERENCES chronicle(id);

COMMENT ON COLUMN item_instance.made_by IS
    'The Chronicle whose hands shaped this object (#1013), or NULL. NULL means one of two things and the '
    'origin transition tells them apart: nobody made it (foraged, caught, harvested, trapped), or it was '
    'made and no record says by whom. Never confuse with world_object.current_owner_id, which is who holds '
    'it now -- a predecessor''s knife carried by the current Chronicle is theirs to carry, not theirs to '
    'have made.';

CREATE INDEX IF NOT EXISTS idx_item_instance_made_by ON item_instance (made_by) WHERE made_by IS NOT NULL;

-- =====================================================================================================
-- THE BACKFILL, FROM RECORDS AND NOT FROM GUESSES -- V492's rule, and its restraint.
--
-- A made object's first transition is written inside the handler, in the same transaction, at the same
-- simulated instant as the action that made it. So the action resolving at that instant is the maker --
-- provided there is exactly ONE such action and it SUCCEEDED. Where two actions share the instant, the
-- object keeps its NULL and goes on being narrated as unknown. Nothing is attributed on a timestamp alone.
--
-- No intent whitelist here, unlike V492. There it was needed because a CONSTRUCTED transition could share
-- an instant with a nap; here the transition type IS the evidence that something was made, so the question
-- left is only which single action was resolving when it happened.
-- =====================================================================================================

WITH shaped AS (
    SELECT t.object_id, min(t.occurred_at) AS occurred_at
      FROM object_transition t
      JOIN item_instance i ON i.object_id = t.object_id
     WHERE t.transition_type IN ('CRAFTED', 'PROCESSED', 'ASSEMBLED', 'COOKED_AT_FIRE')
       AND i.made_by IS NULL
     GROUP BY t.object_id
), sole_maker AS (
    SELECT s.object_id, min(a.chronicle_id::text)::uuid AS chronicle_id
      FROM shaped s
      JOIN chronicle_action a ON a.resolved_at = s.occurred_at
     WHERE a.outcome = 'SUCCEEDED'
     GROUP BY s.object_id
    HAVING count(*) = 1                      -- exactly one action at that instant, or no claim
)
UPDATE item_instance i
   SET made_by = m.chronicle_id
  FROM sole_maker m
 WHERE m.object_id = i.object_id
   AND i.made_by IS NULL;

-- =====================================================================================================
-- AND THE TWO THINGS THAT WOULD MAKE THE NARRATION LIE.
--
-- Held here rather than hoped for, because both failures are silent: the prose would simply attribute the
-- wrong hands and nothing would complain.
-- =====================================================================================================
DO $$
DECLARE unmade INT; unbacked INT; attributed INT; total INT;
BEGIN
    -- 1. A maker on something nobody made. A foraged berry with a maker is not a richer record, it is a
    --    false one, and it would narrate as somebody's handiwork.
    SELECT count(*) INTO unmade
      FROM item_instance i
     WHERE i.made_by IS NOT NULL
       AND NOT EXISTS (SELECT 1 FROM object_transition t
                        WHERE t.object_id = i.object_id
                          AND t.transition_type IN ('CRAFTED','PROCESSED','ASSEMBLED','COOKED_AT_FIRE'));
    IF unmade > 0 THEN
        RAISE EXCEPTION 'V506: % item(s) record a maker but were never made by a Chronicle', unmade;
    END IF;

    -- 2. An attribution with no action behind it, which is how a guess gets in.
    SELECT count(*) INTO unbacked
      FROM item_instance i
      JOIN object_transition t ON t.object_id = i.object_id
     WHERE i.made_by IS NOT NULL
       AND t.transition_type IN ('CRAFTED','PROCESSED','ASSEMBLED','COOKED_AT_FIRE')
       AND NOT EXISTS (SELECT 1 FROM chronicle_action a
                        WHERE a.resolved_at = t.occurred_at AND a.chronicle_id = i.made_by);
    IF unbacked > 0 THEN
        RAISE EXCEPTION 'V506: % item(s) were attributed with no action behind the attribution', unbacked;
    END IF;

    SELECT count(*) FILTER (WHERE i.made_by IS NOT NULL), count(*) INTO attributed, total
      FROM item_instance i
      JOIN world_object w ON w.id = i.object_id
     WHERE w.lifecycle_state = 'ACTIVE'
       AND EXISTS (SELECT 1 FROM object_transition t
                    WHERE t.object_id = i.object_id
                      AND t.transition_type IN ('CRAFTED','PROCESSED','ASSEMBLED','COOKED_AT_FIRE'));
    RAISE NOTICE 'V506: % of % made objects now name their maker.', attributed, total;
END $$;
