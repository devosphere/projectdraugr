-- =====================================================================================================
-- #1009 — TWO REGISTRIES ANSWERED "WHAT INSECTS LIVE HERE" AND DISAGREED.
--
-- Chronicle 57 stood on a HIGHLAND tile whose look-around had just listed grasshopper among the life
-- present, said "collect grasshoppers", and was answered:
--
--   "You take chitin fragment from the ant colony, and the colony makes you pay for it before you withdraw."
--
-- It got an ant colony, its chitin, and its sting. It never asked for any of that.
--
-- WHY. There are two catalogues of where a small creature lives, and they are read by different code:
--
--   wildlife_species.biome_affinity     — read by perception. Said GRASSLAND,HIGHLAND.
--   insect_colony_kind.biome_affinity   — read by harvestColony. Said GRASSLAND.
--
-- So the look-around truthfully reported grasshoppers on the highland, and the collecting hands were
-- looking at a different list that said grasshoppers do not live there. The candidate query filtered them
-- out before the "prefer the colony the player named" step could ever see them, and the first workable
-- kind on highland ground is the ant colony.
--
-- This is the defect this project keeps paying for in its purest form: ONE QUESTION, TWO READERS. Neither
-- list was corrupt; they simply never had to agree.
--
-- THE AUDIT, not a guess at the one row. Comparing the two catalogues over every creature that has both a
-- species row and a harvestable colony gives four disagreements:
--
--   creature     wildlife_species                                    insect_colony_kind
--   grasshopper  GRASSLAND,HIGHLAND                                  GRASSLAND                      <- reported
--   cricket      GRASSLAND,TEMPERATE_FOREST,HIGHLAND,MOUNTAIN        TEMPERATE_FOREST,GRASSLAND,MOUNTAIN
--   earthworm    TEMPERATE_FOREST,GRASSLAND,HIGHLAND,MOUNTAIN,COAST  ...,WETLAND,RIVER_BANK,COAST
--   dragonfly    WETLAND,GRASSLAND,RIVER_BANK                        WETLAND
--
-- GRASSHOPPER and CRICKET are the same defect, and the cricket's was never reported only because nobody
-- asked for crickets on a highland. Both gain HIGHLAND here, so the hands agree with the eyes.
--
-- EARTHWORM is left alone deliberately. Its colony list is a SUPERSET of its species list — worms can be
-- dug on the river bank and in the marsh where perception does not name them — and a superset causes
-- neither a false absence nor a substitution. Worms really do live in wet ground; it is the species list
-- that is thin, and widening that would change what perception reports about wildlife, which is a
-- different question from what a pair of hands can dig up. Recorded rather than quietly changed.
--
-- DRAGONFLY has no harvest_intent at all, so no act reads its colony row. Nothing to reconcile.
-- =====================================================================================================

UPDATE insect_colony_kind SET biome_affinity = 'GRASSLAND,HIGHLAND'
 WHERE colony_kind = 'grasshopper_swarm';

UPDATE insect_colony_kind SET biome_affinity = 'TEMPERATE_FOREST,GRASSLAND,HIGHLAND,MOUNTAIN'
 WHERE colony_kind = 'cricket_colony';

-- THE TWO LISTS MUST NOW AGREE, and the guard says so rather than trusting the two statements above.
-- Every creature with a species row AND a harvestable colony must be collectable everywhere it is
-- reported as living — a colony may cover MORE ground than perception names (the earthworm does), but
-- never less, because less is what sends a player to an insect they did not ask for.
DO $$
DECLARE wrong TEXT;
BEGIN
    SELECT string_agg(creature || ' (seen in ' || species_says || ', collectable only in ' || colony_says || ')', '; ')
      INTO wrong
      FROM (
        SELECT regexp_replace(ck.colony_kind, '_(colony|swarm|patch|den|nest|bed|shallows|hive)$', '') AS creature,
               w.biome_affinity AS species_says, ck.biome_affinity AS colony_says
          FROM insect_colony_kind ck
          JOIN wildlife_species w
            ON w.species_key = regexp_replace(ck.colony_kind, '_(colony|swarm|patch|den|nest|bed|shallows|hive)$', '')
         WHERE ck.harvest_intent IS NOT NULL
           AND EXISTS (
                 SELECT 1 FROM unnest(string_to_array(w.biome_affinity, ',')) AS seen(biome)
                  WHERE btrim(seen.biome) <> ''
                    AND btrim(seen.biome) <> ALL (SELECT btrim(b) FROM unnest(string_to_array(ck.biome_affinity, ',')) AS c(b)))
      ) gaps;

    IF wrong IS NOT NULL THEN
        RAISE EXCEPTION 'V487: perception names these creatures on ground the collecting hands cannot work: %', wrong;
    END IF;
END $$;

COMMENT ON COLUMN insect_colony_kind.biome_affinity IS
    '#1009: where a colony can be WORKED. Must cover every biome wildlife_species.biome_affinity names for the
     same creature, or perception reports an insect that collecting cannot reach — which is how a request for
     grasshoppers became an ant-colony raid with its sting. May cover more: an earthworm is dug in wet ground
     perception does not name it in.';
