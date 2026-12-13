-- #1125: the AI intent reader kept the act and lost the product.
--
-- 1. A reading the game will not run is filed as such. The reader named CRAFT_BASKET for a bark cup and COOK_MEAT for
--    earthworms; those handlers make other things. ChronicleActionService now refuses a maker act whose handler does
--    not make what the words named, and files it REJECTED / MAKES_SOMETHING_ELSE under the act proposed.
ALTER TABLE ai_procedure_receipt DROP CONSTRAINT IF EXISTS ai_procedure_receipt_reason_code_check;
ALTER TABLE ai_procedure_receipt ADD CONSTRAINT ai_procedure_receipt_reason_code_check CHECK (reason_code IN (
    'RAN', 'REFUSED_BY_THE_WORLD', 'NO_SUCH_PROCESS', 'NOT_SURE_ENOUGH', 'CITED_WHAT_IS_NOT_THERE', 'FILLED_A_VOID',
    'NO_READING', 'MAKES_SOMETHING_ELSE'));

-- 2. The recipes keep the words a person names them by, with AI off as well as on.
--    fiber/fibre: "craft a fiber blanket" matched nothing while "craft a fibre blanket" made one.
--    "Knot plant fibre into a coarse blanket for warmth" named the blanket and its material but not the recipe's phrase.
--    "make a poker for the fire" was LIGHT_FIRE: with "poker" the catalogue answers it, and classify stands aside.
UPDATE material_process SET keywords = keywords || ',fiber blanket,make a fiber blanket,knot a fiber blanket,blanket'
 WHERE process_key = 'make_fibre_blanket' AND keywords NOT LIKE '%fiber blanket%';
UPDATE material_process SET keywords = keywords || ',poker,carve a fire poker'
 WHERE process_key = 'make_fire_poker' AND keywords NOT LIKE '%,poker%';

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM material_process WHERE process_key='make_fibre_blanket' AND keywords LIKE '%fiber blanket%')
       OR NOT EXISTS (SELECT 1 FROM material_process WHERE process_key='make_fire_poker' AND keywords LIKE '%,poker%') THEN
        RAISE NOTICE 'V528: a recipe this migration names is missing from this catalogue; its words were not added';
    END IF;
END $$;
