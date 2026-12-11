-- #1123 — A REJECTED RECIPE LEFT AN ITEM NOBODY COULD EVER GET, AND THE GAME WOULD NOT START.
--
-- The launcher refused with "Persistent State Auditor found inconsistencies: 1 item definition(s) have no
-- way to be obtained." The row was hot_stone_ca9e42cbf, "Fire-heated stone", authored at runtime by
-- Chronicle 59. Nobody held one, nothing consumed it, and its only producer —
-- heat_stones_in_fire_ca9e42cbf — was REJECTED.
--
-- HOW IT GOT THERE. V498 did three correct things and one incomplete one:
--   1. It REJECTED authored processes whose inputs nothing could produce. heat_stones_in_fire was one.
--   2. It deleted circular TECHNIQUE sources — an item "obtained by" a process that only EATS it. The old
--      authoring code gave every invented item such a row, so hot_stone, invented as an INPUT to
--      roast_earthworms_on_stone_ca9e42cbf, was sourced from that consumer. Deleting it was right, and it
--      is why hot_stone alone of the eleven authored items has no source while the other ten still do.
--   3. It deleted the input rows that referenced the now-sourceless item. Also right — which is why
--      "roast earthworms on stone" now lists only earthworms.
--   4. It then retired definitions nothing could source, but spared any item that SOME process output:
--          AND NOT EXISTS (SELECT 1 FROM material_process p WHERE p.output_item_key = d.item_key)
--      A REJECTED process never matches and therefore produces nothing. So the rejected producer both
--      protected the orphan from cleanup AND satisfied V498's closing guard, which asked that same
--      near-miss question.
--
-- TWO READERS OF ONE QUESTION. The Auditor asks "is there an item_source or a recorded reason?"; V498
-- asked "does any process output it?". They agree everywhere except on a rejected producer, which is
-- exactly where this database landed. A guard that cannot fail the way the Auditor fails is not guarding
-- the Auditor's rule, and V498's passed while leaving a world that would not boot.
--
-- WHY THIS LABELS RATHER THAN DELETES. Retiring the item would mean deleting its rejected producer too,
-- because material_process.output_item_key points at item_definition. Fifty tables carry a foreign key to
-- those two, every one NO ACTION, and the first draft of this migration died on process_subject — a table
-- neither I nor V498 had thought of. That is the argument against brave deletion, not for a longer list.
-- V498 also settled the precedence already: rejected processes are KEPT, "the discovery is history and
-- worth keeping". So the history stays and the item says what it is.
--
-- item_unreachable_known is the catalogue's existing word for "this cannot be got, and here is why". The
-- Auditor accepts it, and accepts it HONESTLY: no false item_source row claiming a way in that does not
-- exist. That distinction is the whole point of the table.
-- ============================================================================================

CREATE OR REPLACE FUNCTION explain_unreachable_authored_items() RETURNS INT AS $$
DECLARE explained INT; unlinked INT;
BEGIN
    -- FIRST, THE SOURCES THAT NAME A RECIPE NOBODY CAN RUN. Rejecting a process does not revisit the
    -- item_source rows that point at it, so four more authored items in the reported database claimed to
    -- be "obtained by" a REJECTED recipe: bast_fiber, fire_hardened_stake, roasted_earthworm and
    -- roasted_worms. The Auditor is satisfied by those rows and so never complained -- which is worse
    -- than the reported bug, not better, because the catalogue offers the player a path that silently
    -- cannot be walked. The row goes; what is left is then explained honestly below.
    --
    -- Scoped to TECHNIQUE sources whose named process is rejected and has no live namesake. A held
    -- instance is untouched: an item already in the world stays in the world, it merely cannot be made
    -- again.
    DELETE FROM item_source s
     WHERE s.source_kind = 'TECHNIQUE'
       AND EXISTS (SELECT 1 FROM material_process p
                    WHERE p.process_key = s.detail AND p.review_state = 'REJECTED')
       AND NOT EXISTS (SELECT 1 FROM material_process p
                        WHERE p.process_key = s.detail AND p.review_state <> 'REJECTED');
    GET DIAGNOSTICS unlinked = ROW_COUNT;

    WITH orphaned AS (
        SELECT d.item_key,
               (SELECT string_agg(p.process_key, ', ' ORDER BY p.process_key)
                  FROM material_process p
                 WHERE p.output_item_key = d.item_key AND p.review_state = 'REJECTED') AS producers
          FROM item_definition d
         WHERE d.discovered_by_chronicle_id IS NOT NULL
           AND NOT EXISTS (SELECT 1 FROM item_source s WHERE s.item_key = d.item_key)
           AND NOT EXISTS (SELECT 1 FROM item_unreachable_known k WHERE k.item_key = d.item_key)
           -- A REJECTED process produces nothing, so it does not make the item obtainable. This is the
           -- clause V498 was missing.
           AND NOT EXISTS (SELECT 1 FROM material_process p
                            WHERE p.output_item_key = d.item_key AND p.review_state <> 'REJECTED')
           AND NOT EXISTS (SELECT 1 FROM material_process_output o
                            JOIN material_process p ON p.process_key = o.process_key
                           WHERE o.item_key = d.item_key AND p.review_state <> 'REJECTED')
    )
    INSERT INTO item_unreachable_known (item_key, reason)
    SELECT item_key,
           CASE WHEN producers IS NULL THEN
                'Authored at runtime, and no recipe ever produced it: the item_source row naming a rejected '
             || 'recipe has been withdrawn because it promised a path nobody could walk (#1123).'
           ELSE
                'Authored at runtime. Its only recipe (' || producers || ') was rejected as unworkable, so '
             || 'nothing in the world can produce it. Kept rather than deleted because the rejected recipe is '
             || 'history worth keeping and points at this row (#1123).'
           END
      FROM orphaned
    ON CONFLICT (item_key) DO NOTHING;
    GET DIAGNOSTICS explained = ROW_COUNT;
    RETURN explained + unlinked;
END;
$$ LANGUAGE plpgsql;

COMMENT ON FUNCTION explain_unreachable_authored_items() IS
    'Finishes what a rejected runtime recipe leaves behind (#1123): an authored item whose only producer '
    'was rejected is recorded as known-unreachable, with the rejected recipe named, and any item_source '
    'row naming a rejected recipe is withdrawn because it promises a path nobody can walk. Idempotent — a second '
    'call finds nothing. Call it from any migration that rejects authored processes, rather than writing '
    'the reachability question out again and getting it subtly different.';

SELECT explain_unreachable_authored_items();

-- ============================================================================================
-- GUARDS.
DO $$
DECLARE unobtainable INT; secondRun INT; falseSource INT;
BEGIN
    -- THE AUDITOR'S QUESTION, WORD FOR WORD, and not a near-miss of it. This is the whole lesson of
    -- #1123: V498's closing guard asked whether a process output the item, which a rejected process does,
    -- so it passed on a database the Auditor would refuse to start. Copied verbatim from
    -- PersistentStateAuditor so the two cannot drift.
    SELECT count(*) INTO unobtainable FROM item_definition d
     WHERE NOT EXISTS (SELECT 1 FROM item_source s WHERE s.item_key = d.item_key)
       AND NOT EXISTS (SELECT 1 FROM item_unreachable_known k WHERE k.item_key = d.item_key);
    IF unobtainable > 0 THEN
        RAISE EXCEPTION 'V517: % item definition(s) have no way to be obtained — the Auditor will refuse to start', unobtainable;
    END IF;

    -- AND NOT BY LYING ABOUT IT. The cheap way to silence the Auditor is an item_source row pointing at a
    -- rejected recipe; that would claim a way in that nobody can walk.
    SELECT count(*) INTO falseSource FROM item_source s
     WHERE s.source_kind = 'TECHNIQUE'
       AND EXISTS (SELECT 1 FROM material_process p
                    WHERE p.process_key = s.detail AND p.review_state = 'REJECTED')
       AND NOT EXISTS (SELECT 1 FROM material_process p
                        WHERE p.process_key = s.detail AND p.review_state <> 'REJECTED');
    IF falseSource > 0 THEN
        RAISE EXCEPTION 'V517: % item(s) are sourced from a recipe that was rejected', falseSource;
    END IF;

    -- IDEMPOTENT, which matters because this runs on every database including ones that never saw the
    -- defect: a second call must be a no-op.
    SELECT explain_unreachable_authored_items() INTO secondRun;
    IF secondRun <> 0 THEN
        RAISE EXCEPTION 'V517: not idempotent — a second call explained % more', secondRun;
    END IF;
END $$;
