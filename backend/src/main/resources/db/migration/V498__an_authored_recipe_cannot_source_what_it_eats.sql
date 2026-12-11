-- #1062 — REPAIRING WHAT RUNTIME AUTHORING HAS ALREADY WRITTEN.
--
-- The Java fix stops new drafts doing this. These rows are already in every save where a Chronicle has
-- authored a process, including the playthrough the ticket came from, and they do not heal by themselves: a
-- VERIFIED process goes on matching and an item_source row goes on satisfying the Auditor.
--
-- Chronicle 59 authored three:
--
--   roast_earthworms_on_stone_ca9e42cbf    requires_fire=false, inputs earthworm x2 + hot_stone_ca9e42cbf
--   roast_earthworms_over_fire_ca9e42cbf   requires_fire=false, inputs earthworm x1 + earthworms_ca9e42cbf
--   heat_stones_in_fire_ca9e42cbf          requires_fire=false, inputs field_stone x2 + green_branch_ca9e42cbf
--
-- Two faults, both of them repaired here.

-- ============================================================================================
-- 1. A PROCESS MAY SOURCE ONLY WHAT IT PRODUCES.
--
-- Every invented item got an item_source row of kind TECHNIQUE pointing at the process that invented it,
-- including items that process only CONSUMES. So green_branch_ca9e42cbf was recorded as "obtained by
-- running heat_stones_in_fire_ca9e42cbf" — the very process that eats it. The Auditor's rule is that each
-- item_definition declares a source, and that row satisfied it while describing a circle: to get the
-- branch, run the recipe that needs the branch. The player had fire, field stone and a knife, asked for
-- stones to be heated, and was told it wanted a green branch that gathering answered with dry branches and
-- cutting a sapling answered with a sapling.
--
-- The circular rows go. The processes that depended on them are REJECTED rather than deleted: the
-- discovery is history and worth keeping, and REJECTED is the state that stops a process matching, so the
-- player simply stops being offered a recipe they can never complete.
UPDATE material_process mp
   SET review_state = 'REJECTED'
 WHERE mp.discovered_by_chronicle_id IS NOT NULL
   AND mp.review_state = 'VERIFIED'
   AND EXISTS (
       SELECT 1 FROM material_process_input mpi
         JOIN item_definition d ON d.item_key = mpi.item_key
        WHERE mpi.process_key = mp.process_key
          AND d.discovered_by_chronicle_id IS NOT NULL
          AND d.item_key <> mp.output_item_key
          -- ...and nothing anywhere actually PRODUCES it.
          AND NOT EXISTS (SELECT 1 FROM material_process p2
                           WHERE p2.output_item_key = d.item_key AND p2.review_state = 'VERIFIED'
                             AND p2.process_key <> mp.process_key));

DELETE FROM item_source s
 WHERE s.source_kind = 'TECHNIQUE'
   AND EXISTS (SELECT 1 FROM material_process_input mpi
                WHERE mpi.process_key = s.detail AND mpi.item_key = s.item_key)
   AND NOT EXISTS (SELECT 1 FROM material_process mp
                    WHERE mp.process_key = s.detail AND mp.output_item_key = s.item_key);

-- An invented item that nothing produces and nothing can source is not an item — it is a hole in the
-- catalogue with a name. Retired where no Chronicle is holding one, so the Auditor's "every definition
-- declares a source" rule is satisfied by there being no definition rather than by a false one. Its input
-- rows go with it; the processes that used it are already REJECTED above.
DELETE FROM material_process_input mpi
 WHERE EXISTS (SELECT 1 FROM item_definition d
                WHERE d.item_key = mpi.item_key
                  AND d.discovered_by_chronicle_id IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM item_source s WHERE s.item_key = d.item_key)
                  AND NOT EXISTS (SELECT 1 FROM item_instance i WHERE i.item_key = d.item_key));

DELETE FROM item_definition d
 WHERE d.discovered_by_chronicle_id IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM item_source s WHERE s.item_key = d.item_key)
   AND NOT EXISTS (SELECT 1 FROM item_instance i WHERE i.item_key = d.item_key)
   AND NOT EXISTS (SELECT 1 FROM material_process p WHERE p.output_item_key = d.item_key);

-- AND TWO CANONICAL ITEMS THAT NEVER DECLARED A SOURCE AT ALL, found by the guard below rather than by
-- reading: hand_drawn_map and field_journal. Both are real and both are reachable — a map comes of
-- SKETCH_MAP and a journal of WRITE — but they are made by Java acts rather than by a material_process, so
-- neither route the guard knows about covered them. The catalogue has a kind for exactly this, CODE, and
-- these two are the only items in it that were missing it. Said outright rather than left for the guard to
-- be narrowed around.
INSERT INTO item_source (item_key, source_kind, detail) VALUES
    ('hand_drawn_map', 'CODE', 'drawn by hand with charcoal — the SKETCH_MAP act'),
    ('field_journal',  'CODE', 'written up with charcoal — the WRITE act')
ON CONFLICT (item_key, source_kind) DO NOTHING;

-- ============================================================================================
-- 2. WORK THAT IS ABOUT HEAT NEEDS A HEAT SOURCE.
--
-- requires_fire and requires_water were written FALSE for every authored process, and
-- PhysicalItemService enforces fire only when requires_fire is true — so the saved false disabled the
-- environmental gate outright. A recipe whose own narration lifts glowing stones out of the coals could be
-- run on bare ground with no fire anywhere.
--
-- Derived from the process's own account of itself, which is the same reading the Java now does at the
-- point of authoring: if the key, the keywords or the narration are about heat, the work wants a fire.
UPDATE material_process
   SET requires_fire = TRUE
 WHERE discovered_by_chronicle_id IS NOT NULL
   AND NOT requires_fire
   AND (process_key || ' ' || COALESCE(keywords,'') || ' ' || COALESCE(narration,'')) ~*
       '\m(fire|flame|ember|coal|hearth|kiln|forge|heat|hot|roast|bake|boil|simmer|smoke|scorch|char|sear|smelt|toast|render|parch|singe)';

UPDATE material_process
   SET requires_water = TRUE
 WHERE discovered_by_chronicle_id IS NOT NULL
   AND NOT requires_water
   AND (process_key || ' ' || COALESCE(keywords,'') || ' ' || COALESCE(narration,'')) ~*
       '\m(water|boil|simmer|soak|steep|rinse|wash|brew|ret|slake|dilute|brine|infuse)';

-- ============================================================================================
-- GUARDS. Each states a property of the world that must hold from here on, whether or not any authored
-- row happens to be present in this database.
DO $$
DECLARE circular INT; unsourced INT; coldFire INT;
BEGIN
    SELECT count(*) INTO circular FROM item_source s
     WHERE s.source_kind = 'TECHNIQUE'
       AND EXISTS (SELECT 1 FROM material_process_input mpi
                    WHERE mpi.process_key = s.detail AND mpi.item_key = s.item_key)
       AND NOT EXISTS (SELECT 1 FROM material_process mp
                        WHERE mp.process_key = s.detail AND mp.output_item_key = s.item_key);
    IF circular > 0 THEN
        RAISE EXCEPTION 'V498: % item(s) are still sourced from a process that only consumes them', circular;
    END IF;

    SELECT count(*) INTO unsourced FROM item_definition d
     WHERE NOT EXISTS (SELECT 1 FROM item_source s WHERE s.item_key = d.item_key)
       AND NOT EXISTS (SELECT 1 FROM material_process p WHERE p.output_item_key = d.item_key);
    IF unsourced > 0 THEN
        RAISE EXCEPTION 'V498: % item(s) have no way of being got at all', unsourced;
    END IF;

    -- AUTHORED ROWS ONLY, and that is a deliberate scope rather than a convenience.
    --
    -- Over the whole catalogue this reads four canonical processes as defects, and every one of them is
    -- the guard being wrong: dress_stone_griddle dresses a flat stone "to sit level in the coals",
    -- make_bloomery_furnace and make_lime_kiln raise the shaft that will later smelt, and
    -- make_bark_water_filter packs its layers with crushed charcoal. All four MAKE A THING THAT APPLIES
    -- HEAT, and none of them applies any — a word about heat in the account of what the product is FOR is
    -- not a statement about the work. Exempting them one by one would make this a list of names that is
    -- only ever as good as its last audit, which is the fault this project keeps paying for.
    --
    -- The defect #1062 is about is in the AUTHORING path, where requires_fire was written FALSE for every
    -- draft without anything reading the draft at all. Canonical rows are human-reviewed and are a
    -- different question; whoever wants to hold them to this needs a reading that can tell making a kiln
    -- from firing one.
    SELECT count(*) INTO coldFire FROM material_process
     WHERE discovered_by_chronicle_id IS NOT NULL
       AND review_state = 'VERIFIED' AND NOT requires_fire
       AND (process_key || ' ' || COALESCE(keywords,'') || ' ' || COALESCE(narration,'')) ~*
           '\m(roast|smelt|boiling|scorch|sear)';
    IF coldFire > 0 THEN
        RAISE EXCEPTION 'V498: % authored process(es) roast or smelt without wanting a fire', coldFire;
    END IF;
END $$;
