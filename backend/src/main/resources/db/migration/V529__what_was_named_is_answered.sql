-- WHAT WAS NAMED IS WHAT IS ANSWERED (#1125, slice 2).
--
-- Two sentences from the owner's play log named something the catalogue had no row for, so the words
-- reached a neighbour instead:
--
--   "roast the earthworms over the fire"     -> nothing ("nothing within reach takes the shape...")
--   "Soften the unfired clay pot with a little spring water and knead it back into a workable clay
--    lump for daubing the smoke vent."      -> SMOKING meat, fish or fowl, from "smoke" in the purpose clause
--
-- 1. AN EARTHWORM CAN BE ROASTED. It was bait and nothing else. Worms are eaten roasted wherever people
--    forage; the fire's own table (V396) is where a raw thing becomes a cooked one, so it is a row there.
--    The cooked worm is a FOOD with a nourishment row (V482), and FireService.cookOverFire registers it as
--    cooked food, so it spoils like the rest of the cooked dishes.
--    Figures: a live earthworm is about 80-84% water and 60-70 kcal per 100 g. Roasting drives off water,
--    so 8 g raw becomes 6 g at about 55% water and 110 kcal per 100 g -- an INSECT-family food (the
--    small-invertebrate family the caddis grub already uses).
--    The raw worm stays a MATERIAL: it is bait first, and FireService cooks a FOOD before it when nothing is
--    named. V396 asked both sides of a pair to be food when it ran; the cooked side is, and the raw side is
--    as edible raw as it is useful on a hook.
--
--    A RUNTIME-AUTHORED roasted_earthworm may already exist in a played database (V517 named it among the
--    items a rejected recipe had claimed), explained in item_unreachable_known. It is now the catalogue's own
--    item, made by the fire: the definition is set to these figures and the "unreachable" note goes.
INSERT INTO item_definition (item_key, display_name, category, unit_mass_grams, unit_volume_ml, stackable, equippable)
VALUES ('roasted_earthworm', 'Roasted earthworm', 'FOOD', 6, 8, TRUE, FALSE)
ON CONFLICT (item_key) DO NOTHING;

UPDATE item_definition SET category = 'FOOD', unit_mass_grams = 6, unit_volume_ml = 8, stackable = TRUE
 WHERE item_key = 'roasted_earthworm';

DELETE FROM item_unreachable_known WHERE item_key = 'roasted_earthworm';

INSERT INTO item_source (item_key, source_kind, detail) VALUES
    ('roasted_earthworm', 'CODE', 'FireService.cookOverFire via fire_cooking')
ON CONFLICT (item_key, source_kind) DO NOTHING;

INSERT INTO food_nourishment (item_key, food_family, kcal_per_100g, water_percent, digestion_ml_per_hour, settles_the_nerves)
VALUES ('roasted_earthworm', 'INSECT', 110, 55, 90, 0)
ON CONFLICT (item_key) DO NOTHING;

INSERT INTO fire_cooking (raw_item_key, cooked_item_key, keywords, notes) VALUES
    ('earthworm', 'roasted_earthworm', 'earthworm,earthworms,worm,worms',
     'Threaded on a green stick or laid on a hot stone until they stiffen and darken.')
ON CONFLICT DO NOTHING;

-- 2. AN UNFIRED POT CAN GO BACK TO CLAY. Greenware that has not seen the fire is still clay: wetted and
--    kneaded, it is a working lump again. Nothing in the catalogue undid a pot, so the only recipe the
--    sentence could reach was the one whose keyword was a word in its purpose clause.
--    Mass: one unfired vessel (1400 g) gives one clay lump (1200 g); the rest is the water the drying
--    already took and the scraps that stay on the hands. Under the Auditor's 1.05x gate.
--    NOT "reclaim the clay": #1173 gave those words to taking a structure apart (they name a hut's daub), and
--    ReclaimedClayKeepsTheHutIntegrationTest holds them there.
INSERT INTO material_process (process_key, display_name, output_item_key, output_min, output_max, tool_class,
       requires_fire, requires_water, duration_minutes, domain_key, category_key, keywords, narration,
       review_state, reviewed_at)
VALUES ('reclaim_unfired_clay', 'Knead an unfired pot back into clay', 'clay_lump', 1, 1, NULL,
        FALSE, TRUE, 20, 'items', 'PROCESS',
        'knead it back into clay,knead it back into a clay lump,back into a clay lump,back into a workable clay lump,'
     || 'knead the pot back into clay,rework the unfired pot,rework the unfired clay,soften the unfired pot,'
     || 'soften the unfired clay pot,soften the unfired clay,slake the pot back to clay,'
     || 'break the pot back down to clay,knead the unfired vessel',
        'You wet the unfired pot until it slumps, then fold and knead it on a flat stone until the walls are '
     || 'gone and it is a single workable lump again.',
        'VERIFIED', now())
ON CONFLICT (process_key) DO NOTHING;

INSERT INTO material_process_input (process_key, item_key, quantity) VALUES
    ('reclaim_unfired_clay', 'unfired_vessel', 1)
ON CONFLICT DO NOTHING;

INSERT INTO process_subject (process_key, subject_term) VALUES
    ('reclaim_unfired_clay', 'clay'), ('reclaim_unfired_clay', 'pot'), ('reclaim_unfired_clay', 'unfired'),
    ('reclaim_unfired_clay', 'vessel'), ('reclaim_unfired_clay', 'clay lump'), ('reclaim_unfired_clay', 'unfired pot')
ON CONFLICT DO NOTHING;

-- 3. A STICK TO STIR THE FIRE IS A FIRE POKER. `carve a stick to stir the fire` named no recipe, and a bare
--    "carve" that no recipe claims is read as cutting a MARK ("nothing to drive into the ground as a marker").
--    The poker recipe is exactly that stick; its name for it is added, with the words as subjects so the
--    phrase-keyword guard accepts them.
UPDATE material_process
   SET keywords = keywords || ',stick to stir the fire,stirring stick,stick to poke the fire'
 WHERE process_key = 'make_fire_poker' AND keywords NOT LIKE '%stick to stir the fire%';

INSERT INTO process_subject (process_key, subject_term)
SELECT 'make_fire_poker', t FROM (VALUES ('stirring stick'), ('stick')) v(t)
 WHERE EXISTS (SELECT 1 FROM material_process WHERE process_key = 'make_fire_poker')
ON CONFLICT DO NOTHING;
