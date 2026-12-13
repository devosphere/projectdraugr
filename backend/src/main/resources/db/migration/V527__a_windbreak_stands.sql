-- #1174 — the four bare-hand covers the catalogue never named.
--
-- Chronicle 1 built a windbreak and took stock of the camp the next moment: "there is nothing of yours on it". The
-- stocktake joined construction_kind, and WINDBREAK had no row, so the windbreak was dropped before its maker was
-- even asked. RAIN_COVER, SUNSHADE and STONE_RING are built by the same bare-hand path (placeWindbreak /
-- placeCover) and were missing for the same reason. These rows NAME them; nothing else changes:
--
--   * not shelters (is_shelter, encloses FALSE): a screen turns some weather and is not a roof;
--   * decays FALSE: none of the four has ever weathered, and making them wear is its own decision, not a listing fix;
--   * a stone ring does not HOLD a fire (holds_fire FALSE): it rings a fire laid in it; the hearth readers keep
--     asking for the fire pit, as they always have.

INSERT INTO construction_kind (project_kind, display_name, domain_key, is_shelter, decays, proven_in, flammable, encloses)
VALUES ('WINDBREAK',  'Windbreak',  'construction', FALSE, FALSE, 'V527', TRUE,  FALSE),
       ('RAIN_COVER', 'Rain cover', 'construction', FALSE, FALSE, 'V527', TRUE,  FALSE),
       ('SUNSHADE',   'Sunshade',   'construction', FALSE, FALSE, 'V527', TRUE,  FALSE),
       ('STONE_RING', 'Stone ring', 'construction', FALSE, FALSE, 'V527', FALSE, FALSE)
ON CONFLICT (project_kind) DO NOTHING;

DO $$
DECLARE missing TEXT;
BEGIN
    -- Every kind already standing in the world should be named in the catalogue. Said, not enforced: a live save may
    -- hold a kind this migration has never heard of, and a migration that stops the game starting over a name is
    -- the #1123 failure. The stocktake now names such a structure by its own name rather than dropping it.
    SELECT string_agg(DISTINCT cp.project_kind, ', ') INTO missing
      FROM construction_project cp LEFT JOIN construction_kind ck ON ck.project_kind = cp.project_kind
     WHERE ck.project_kind IS NULL;
    IF missing IS NOT NULL THEN RAISE NOTICE 'V527: built structures with no catalogue row: %', missing; END IF;
    IF EXISTS (SELECT 1 FROM construction_kind WHERE project_kind IN ('WINDBREAK','RAIN_COVER','SUNSHADE','STONE_RING')
                AND (is_shelter OR encloses OR holds_fire OR decays))
    THEN RAISE EXCEPTION 'V527: a screen or a stone ring was given a roof, a hearth or a wear it never had'; END IF;
END $$;
