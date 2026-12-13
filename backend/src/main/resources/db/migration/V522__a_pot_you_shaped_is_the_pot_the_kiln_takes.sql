-- #1158: a pot you shaped is the pot the firing takes.
--
-- Runtime authoring (RuntimeAuthoringService.writeScopedProcess) gave every invented OUTPUT a key of its own, scoped
-- to the Chronicle, even when the catalogue already made that thing. Chronicle 60 improvised pottery and carried
-- unfired_clay_pot_cf8f0cf00 / "Unfired clay pot"; the catalogue's firing, fire_vessel, takes unfired_vessel and
-- turns it into the Clay pot, so "fire the unfired clay pot" was refused and the pot could never become one.
--
-- The code now writes such an output as the catalogue's item. This repairs what was already written, by the same
-- rule: an authored item called "Unfired X" is the single unfired_ input of the verified, fire-requiring, one-input
-- catalogue process whose output is called X (with or without "clay"). Then:
--
--   1. every item of it that exists is re-keyed to the catalogue's item, so the pot in the pack can be fired;
--   2. each authored recipe that makes it is pointed at the catalogue's item, but ONLY where its inputs weigh
--      enough to make that item (the Auditor's process_mass_balance rule, 5% allowance). A recipe too light to make
--      the catalogue's vessel keeps its own output: re-pointing it would create matter.
--
-- The authored item_definition rows are kept: item_source and any recipe left pointing at them still name them.
-- A fresh world has no authored rows, so this changes nothing there.

CREATE TEMP TABLE authored_greenware ON COMMIT DROP AS
SELECT DISTINCT ON (d.item_key) d.item_key AS authored_key, i.item_key AS catalogue_key
FROM item_definition d
JOIN LATERAL (
    SELECT regexp_replace(lower(btrim(d.display_name)), '\s+', ' ', 'g') AS spoken
) s ON TRUE
JOIN LATERAL (
    SELECT substr(s.spoken, length('unfired ') + 1) AS fired
) f ON s.spoken LIKE 'unfired %'
JOIN material_process p ON p.review_state = 'VERIFIED' AND p.requires_fire AND p.discovered_by_chronicle_id IS NULL
JOIN material_process_input i ON i.process_key = p.process_key AND i.item_key LIKE 'unfired%' AND i.quantity = 1
JOIN item_definition o ON o.item_key = p.output_item_key
WHERE d.discovered_by_chronicle_id IS NOT NULL
  AND (SELECT count(*) FROM material_process_input x WHERE x.process_key = p.process_key) = 1
  AND lower(o.display_name) IN (f.fired,
                                regexp_replace(f.fired, '^clay ', ''),
                                'clay ' || regexp_replace(f.fired, '^clay ', ''))
ORDER BY d.item_key, p.process_key;

-- 1. The things themselves.
UPDATE item_instance ii
   SET item_key = g.catalogue_key
  FROM authored_greenware g
 WHERE ii.item_key = g.authored_key;

-- 2. The authored recipes that make them, where the mass allows.
UPDATE material_process mp
   SET output_item_key = g.catalogue_key
  FROM authored_greenware g, process_mass_balance b, item_definition cd
 WHERE mp.output_item_key = g.authored_key
   AND b.process_key = mp.process_key
   AND cd.item_key = g.catalogue_key
   AND mp.output_max * cd.unit_mass_grams <= b.min_input_grams * 1.05;

DO $$
DECLARE left_behind int;
BEGIN
    SELECT count(*) INTO left_behind
      FROM item_instance ii JOIN authored_greenware g ON g.authored_key = ii.item_key;
    IF left_behind > 0 THEN
        RAISE EXCEPTION '#1158: % authored greenware item(s) still carry a key no firing takes', left_behind;
    END IF;
END $$;
