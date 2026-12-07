-- #1059 — HOW A FOOD IS TAKEN IS NOT HOW WET IT IS.
--
-- Two places asked "is this a drink?" and both answered it from water_percent, at two different thresholds:
--
--   ChronicleActionService.eatProse        water_percent >= 85
--   PhysicalItemService.aNamedDrinkInReach water_percent >= 80 AND kcal_per_100g > 0
--
-- Moisture is not form. A dandelion leaf is 86% water and a sow thistle leaf 88%, so eating either was
-- narrated "You drink it down steadily; it is thin going but it sits easy" — reported live for raw gathered
-- leaves, twice. Fermented vegetables are 90% water and a bilberry 85%, so the second reader would take
-- `drink the bilberry` as a request for a beverage. Seventeen GREENS and seventeen BERRY rows sit in that
-- band; the only reason most of them were not already affected is that eatProse happens to test berries and
-- mushrooms by key first.
--
-- Form is a property of the food, so the food declares it. Three values, because there are three ways a
-- person gets something down:
--
--   LIQUID   drunk from a vessel: the waters, goat milk, maple sap, a herbal infusion
--   SPOONED  supped rather than chewed or drunk: porridge, stew, compote
--   SOLID    chewed, which is everything else and the safe default for whatever is catalogued next
--
-- water_percent keeps its own job, which is hydration: eating a watery leaf still waters a body, and that
-- arithmetic (ChroniclePhysiologyService.swallow, ExaminationService.foodLine) is untouched.
ALTER TABLE food_nourishment
    ADD COLUMN physical_form VARCHAR(8) NOT NULL DEFAULT 'SOLID'
        CHECK (physical_form IN ('SOLID', 'SPOONED', 'LIQUID'));

COMMENT ON COLUMN food_nourishment.physical_form IS
    'How this food is got down: LIQUID is drunk, SPOONED is supped, SOLID is chewed (#1059). The one '
    'authority on form — narration and the drink action both read it. Declared, never inferred from '
    'water_percent, which is about hydration: a dandelion leaf is 86% water and is still a leaf. New foods '
    'default to SOLID, so a liquid must say so.';

UPDATE food_nourishment SET physical_form = 'LIQUID'  WHERE food_family IN ('WATER', 'BEVERAGE');
UPDATE food_nourishment SET physical_form = 'SPOONED' WHERE food_family IN ('BROTH');

-- A guard on the thing that actually went wrong, so the catalogue cannot drift back: nothing in the two
-- families that are drunk may be left SOLID, and nothing solid may be marked as drunk.
DO $$
DECLARE wrong INT;
BEGIN
    SELECT count(*) INTO wrong FROM food_nourishment
     WHERE (food_family IN ('WATER', 'BEVERAGE') AND physical_form <> 'LIQUID')
        OR (food_family IN ('GREENS', 'BERRY', 'ROOT', 'NUT', 'MEAT', 'FISH', 'MUSHROOM', 'FERMENT',
                            'CURED_MEAT', 'CURED_FISH', 'BREAD', 'FLOUR', 'EGG', 'INSECT', 'SHELLFISH',
                            'FRUIT', 'SWEET', 'FAT', 'DRIED_PLANT', 'BAIT')
            AND physical_form <> 'SOLID');
    IF wrong > 0 THEN
        RAISE EXCEPTION 'V496: % food row(s) declare a form that contradicts their family', wrong;
    END IF;
END $$;
