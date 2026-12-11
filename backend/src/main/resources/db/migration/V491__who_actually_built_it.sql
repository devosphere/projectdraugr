-- =====================================================================================================
-- #1013 (reopened) — WORDING CANNOT DISTINGUISH MAKERS FROM MISSING DATA.
--
-- My first pass read the builder through construction_project.created_from_action_id and said "none of it
-- is your doing" of anything that trail did not reach. Measured on the live world afterwards:
--
--   builder recorded      4 + 2 + 2 + 2 + 1x29  =  33 structures   (all fire pits and lean-tos)
--   NO RECORD AT ALL                                62 structures
--     bedding pallet, camp latrine and refuse pit, covered fuel rack, debris hut, fishing weir,
--     groundsheet, rain screen, raised bed platform, roof smoke-vent
--
-- Sixty-two of ninety-five. Everything raised through the ASSEMBLY route records no maker, because
-- AssemblyService.advance has no action id to point at — and only two of ConstructionService's fifteen
-- insert sites set one either. So the sentence was labelling unknown provenance as somebody else's work,
-- which is the specific thing the reopened ticket forbids: "an unknown maker should be described as
-- unknown or simply as something standing here, never asserted to be someone else's work."
--
-- THE FACT WE WANT IS THE MAKER, SO THAT IS WHAT IS RECORDED. created_from_action_id is an indirection
-- that happens to carry it, and it has no foreign key and no writer on thirteen of fifteen paths.
-- built_by is the question itself, and every path that raises a structure has the Chronicle in hand.
--
-- NULL MEANS UNKNOWN AND IS NEVER BACKFILLED BY GUESSWORK. The 62 existing rows have no builder anywhere
-- in the world's records; inventing one would be worse than admitting it. They read as "standing here"
-- with no claim about who made them, which is what the ticket asks for.
-- =====================================================================================================

ALTER TABLE construction_project ADD COLUMN built_by UUID REFERENCES chronicle(id);

COMMENT ON COLUMN construction_project.built_by IS
    '#1013: the Chronicle that raised this, or NULL for genuinely unknown provenance. NULL is never guessed
     at: a structure whose maker the world never recorded is narrated as standing here, never as someone
     else''s work. Replaces reading the maker through created_from_action_id, which thirteen of fifteen
     construction paths and the whole assembly route never set.';

-- Backfill the 33 that DO have a trail, from the action that created them. This is not guesswork: the
-- action records which Chronicle took it.
UPDATE construction_project cp
   SET built_by = a.chronicle_id
  FROM chronicle_action a
 WHERE a.id = cp.created_from_action_id
   AND cp.built_by IS NULL;

-- A builder that is not a Chronicle of this world would be worse than none, and the foreign key above
-- already refuses it. This checks the backfill did what it claimed: every row with a trail now has a
-- maker, and no row without one acquired a maker from somewhere.
DO $$
DECLARE missed INT; invented INT;
BEGIN
    SELECT count(*) INTO missed
      FROM construction_project cp JOIN chronicle_action a ON a.id = cp.created_from_action_id
     WHERE cp.built_by IS NULL;
    IF missed > 0 THEN
        RAISE EXCEPTION 'V491: % structure(s) have an action trail but no maker after the backfill', missed;
    END IF;

    SELECT count(*) INTO invented
      FROM construction_project cp
     WHERE cp.built_by IS NOT NULL AND cp.created_from_action_id IS NULL;
    IF invented > 0 THEN
        RAISE EXCEPTION 'V491: % structure(s) gained a maker with no record behind it', invented;
    END IF;
END $$;
