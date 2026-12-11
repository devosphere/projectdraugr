-- =====================================================================================================
-- #1006 — THE FIBRE IN YOUR HANDS IS A BINDING.
--
-- Chronicle 57 gathered fibre for the express purpose of tying things together:
--
--   "gather plant fibres for tying a shelter together"
--      -> "You gather a milkweed fibre bundle from the milkweed growing here."
--
-- and then, holding it, was told:
--
--   "You have nothing to bind it with. A knife wants a stone that will take an edge, and something to
--    lash the two together — FIBRE, retted bast, twisted cordage or sinew."
--
-- The refusal LISTS FIBRE among what would do, to a Chronicle holding a fibre bundle. The prose knew; the
-- check did not.
--
-- WHY. #899 already fixed the shape of this: five tool recipes each named plant_fiber as a literal, and
-- that became the binding_material catalogue so a new binding could join by being inserted. The catalogue
-- was right and the ROWS were short. It held the generic `plant_fiber` and five processed bindings, and
-- not one of the NAMED raw fibres the world actually drops:
--
--   milkweed_fibre      120 g   stripped from milkweed stalks in grassland   <- the reported one
--   root_fibre_bundle   250 g   dug from wet or forest ground
--   nettle_fiber         30 g   a flora drop
--   long_grass_fibre    120 g   combed and stripped from long meadow grass
--
-- This is the generic-word defect inverted. Usually the specific entries exist and the FAMILY word reaches
-- nothing; here the family word was wired and every specific was invisible. A Chronicle who gathered the
-- generic "plant fiber" could lash; one who gathered milkweed — the better fibre, from a plant the world
-- names — could not.
--
-- WHAT holds_fast SAYS, against the existing scale (sinew 9, tarred cordage 8, fibre cordage 7, withy
-- rope 6, soft bast strip 5, loose plant fibre 3):
--
--   root_fibre_bundle  4   Split root is a real lashing and was used for exactly this; 250 g is plenty.
--                          Below a RETTED bast strip, because this is raw.
--   milkweed_fibre     4   One of the two best primitive bast fibres, and 120 g of it.
--   nettle_fiber       3   As good a fibre as milkweed, but 30 g is a smaller handful — the generic's worth.
--   long_grass_fibre   2   Grass cordage is the weakest binding there is. It will do, and it will do least.
--
-- DELIBERATELY NOT BINDINGS, so a later cycle does not "complete" the list:
--
--   silk_fiber (15 g)        Spider silk is strong and there is nowhere near enough of it to lash a haft.
--   snare_wire_fibre         "A length of tough twisted snare cord" — a made good for a purpose, like the
--                            bast bowstring and the sinew fishing line, which this catalogue also excludes.
--                            Spending one to tie a knife handle destroys a finished thing to save a step.
--   every CLOTHING row       A tunic, a belt, hand wraps. You do not lash a blade with what you are wearing.
-- =====================================================================================================

INSERT INTO binding_material (item_key, holds_fast, notes) VALUES
  ('root_fibre_bundle', 4, 'Split root is a real lashing and was used for exactly this work; 250 g is plenty for a haft. Below a retted bast strip because this is raw.'),
  ('milkweed_fibre',    4, 'One of the two best primitive bast fibres, and 120 g of it stripped straight from the stalk. The fibre #1006 was told did not count.'),
  ('nettle_fiber',      3, 'As fine a cordage fibre as milkweed, but 30 g is a smaller handful, so it is worth what the generic loose fibre is worth and no more.'),
  ('long_grass_fibre',  2, 'Grass cordage is the weakest binding there is. It will serve for a haft at a pinch, and it will serve least well of anything here.')
ON CONFLICT (item_key) DO NOTHING;

-- EVERY BINDING THAT BOUND BEFORE STILL BINDS, or this is a regression wearing a fix's clothes.
DO $$
DECLARE missing TEXT;
BEGIN
    SELECT string_agg(k, ', ') INTO missing FROM unnest(ARRAY[
        'animal_sinew','tarred_cordage','fiber_cordage','withy_rope','soft_bast_strip','plant_fiber'
    ]) AS k WHERE k NOT IN (SELECT item_key FROM binding_material);
    IF missing IS NOT NULL THEN
        RAISE EXCEPTION 'V488: these lashed things before this migration and would stop: %', missing;
    END IF;
END $$;

-- AND THE REPORTED FIBRE IS NOW ONE, which is the whole point of the migration.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM binding_material WHERE item_key = 'milkweed_fibre') THEN
        RAISE EXCEPTION 'V488: milkweed fibre is still not a binding, which is the defect #1006 reported';
    END IF;
END $$;

-- YOU DO NOT LASH A BLADE WITH WHAT YOU ARE WEARING. A binding must be raw material, never a finished
-- garment or a container — the kind of row a well-meaning later pass at "every fibre item" would add.
DO $$
DECLARE wearable TEXT;
BEGIN
    SELECT string_agg(b.item_key || ' (' || d.category || ')', ', ') INTO wearable
      FROM binding_material b JOIN item_definition d USING (item_key)
     WHERE d.category <> 'MATERIAL';
    IF wearable IS NOT NULL THEN
        RAISE EXCEPTION 'V488: a binding must be raw material, and these are not: %', wearable;
    END IF;
END $$;

COMMENT ON TABLE binding_material IS
    '#899/#1006: what a Chronicle can lash with, best first by holds_fast. Raw fibres AND processed cordage
     both belong here — #1006 was a pack holding milkweed fibre being told there was nothing to bind with,
     because the catalogue held the generic plant_fiber and none of the named fibres the world drops. Must
     be category MATERIAL: a made garment, bowstring or fishing line is a finished thing, not a lashing.';
