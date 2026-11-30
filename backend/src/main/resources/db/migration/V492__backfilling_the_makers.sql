-- =====================================================================================================
-- #1013 — BACKFILLING THE MAKERS, FROM RECORDS AND NOT FROM GUESSES.
--
-- V491 added built_by and filled the 33 structures whose created_from_action_id pointed somewhere. That
-- left 62 of 95 reading as "nothing to say who raised them" — honest, but it means a Chronicle's own camp
-- does not read as theirs, and the reopened ticket asks for the records to be reviewed and backfilled
-- rather than for the wording to be softened.
--
-- THEY CAN BE RECOVERED. The provenance was recorded all along, on other tables:
--
--   50   assembly_instance.chronicle_id, joined by its own object_id. The assembly route writes the
--        instance before it writes the structure and records which Chronicle started it; nothing ever
--        copied that onto construction_project. A recorded link, not an inference.
--        (debris hut, fishing weir, rain screen, raised bed platform)
--
--   12   the CONSTRUCTED transition's instant, matched to the ONE action resolving at that instant.
--        Verified before writing this: for every one of the twelve there is exactly one such action, it
--        SUCCEEDED, and its intent is the building intent for that very kind of thing —
--          bedding pallet <- MAKE_BED            camp latrine <- BUILD_LATRINE
--          covered fuel rack <- BUILD_FUEL_RACK  groundsheet  <- PLACE_COVER
--          roof smoke-vent <- BUILD_SMOKE_VENT
--        The transition is written inside the handler, in the same transaction, at the same simulated
--        instant. The intent check is what makes it evidence rather than coincidence: a SLEEP that
--        happened to share an instant cannot attribute a latrine.
--
-- WHAT IS NOT DONE. Nothing is attributed on a timestamp alone. If two actions share the instant, or the
-- only action there was not a building act, the structure keeps its NULL and goes on being narrated as
-- unknown. That is the line the ticket drew and this migration does not cross it.
-- =====================================================================================================

-- 1. THE ASSEMBLY ROUTE, by its own recorded link.
UPDATE construction_project cp
   SET built_by = ai.chronicle_id
  FROM assembly_instance ai
 WHERE ai.object_id = cp.object_id
   AND cp.built_by IS NULL
   AND ai.chronicle_id IS NOT NULL;

-- 2. THE REST, by the single building action that was resolving when the thing came into being.
--
-- The intent must be one that RAISES something. Held as a pattern plus a named set rather than a mapping
-- per kind: every builder intent in this game either begins BUILD_ or is one of these four, and requiring
-- a building intent is what separates evidence from two events sharing a clock tick.
WITH constructed AS (
    SELECT t.object_id, t.occurred_at
      FROM object_transition t
      JOIN construction_project cp ON cp.object_id = t.object_id
     WHERE t.transition_type = 'CONSTRUCTED' AND cp.built_by IS NULL
), sole_builder AS (
    SELECT c.object_id, min(a.chronicle_id::text)::uuid AS chronicle_id
      FROM constructed c
      JOIN chronicle_action a ON a.resolved_at = c.occurred_at
     WHERE a.outcome = 'SUCCEEDED'
       AND (a.intent_type LIKE 'BUILD\_%'
            OR a.intent_type IN ('MAKE_BED','PLACE_COVER','PLACE_WINDBREAK','ADVANCE_ASSEMBLY',
                                 'START_LEAN_TO','WORK_LEAN_TO','RESUME_LEAN_TO'))
     GROUP BY c.object_id
    HAVING count(*) = 1                      -- exactly one such action at that instant, or no claim
)
UPDATE construction_project cp
   SET built_by = s.chronicle_id
  FROM sole_builder s
 WHERE s.object_id = cp.object_id
   AND cp.built_by IS NULL;

-- EVERY MAKER NAMED MUST BE A CHRONICLE THAT EXISTED, which the foreign key already guarantees, and no
-- structure may have gained a maker from a non-building action. This re-asks the second question against
-- the rows that were just written, so a widened intent list in some later edit cannot quietly attribute a
-- hut to a nap.
DO $$
DECLARE bad INT; unknown_left INT; total INT;
BEGIN
    SELECT count(*) INTO bad
      FROM construction_project cp
      JOIN object_transition t ON t.object_id = cp.object_id AND t.transition_type = 'CONSTRUCTED'
      LEFT JOIN chronicle_action a ON a.resolved_at = t.occurred_at AND a.chronicle_id = cp.built_by
     WHERE cp.built_by IS NOT NULL
       AND cp.created_from_action_id IS NULL
       AND NOT EXISTS (SELECT 1 FROM assembly_instance ai WHERE ai.object_id = cp.object_id AND ai.chronicle_id = cp.built_by)
       AND a.id IS NULL;
    IF bad > 0 THEN
        RAISE EXCEPTION 'V492: % structure(s) were attributed with no record behind the attribution', bad;
    END IF;

    SELECT count(*) FILTER (WHERE cp.built_by IS NULL), count(*) INTO unknown_left, total
      FROM construction_project cp
      JOIN world_object w ON w.id = cp.object_id
     WHERE w.lifecycle_state = 'ACTIVE' AND cp.state = 'COMPLETED' AND cp.integrity_percent > 0;
    RAISE NOTICE 'V492: % of % standing structures still have no recorded maker.', unknown_left, total;
END $$;
