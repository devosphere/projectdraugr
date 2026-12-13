-- #1128 — A STONE-POINTED SPEAR IS A STONE SPEAR, WHATEVER THE CATALOGUE CALLED IT.
--
-- `Hunt a weasel with my stone spear` was played with a Primitive spear in the pack. That spear is made by
-- lashing "the shaped stone hard against the straight branch" (craftPrimitiveSpear consumes a field_stone for
-- its point), so "stone spear" is an accurate name for it. The naming reader could not know that:
-- PhysicalItemService.howWellNamed reads the display name, the key said as words, and the head noun guarded by
-- the #37 qualifier rule. "stone" is not a word of "Primitive spear", so the rule read it as a qualifier
-- belonging to some other spear and refused the match. That rule is right ("bone knife" must never reach a
-- stone one). The catalogue was what was missing: it never said what this thing is made of.
--
-- So the catalogue now says it, as data, and the one reader reads it. howWellNamed already takes "other names
-- this same thing answers to" (#1004 used it for the plant a berry was gathered from) and scores them at the
-- weakest reading, so an item named outright always wins over one reached through another of its names.
-- PhysicalItemService.alsoCalledFor merges these rows with the plant names, and every act that finds a
-- belonging by name asks it: equip, unequip, drop, store, refine, and now the hunt's named weapon.
--
-- One item today, because it is the one a player has been refused over. The table is for any thing whose
-- plain description a person would use and whose catalogue name does not contain: add a row, not a branch.

CREATE TABLE item_spoken_name (
    item_key    TEXT NOT NULL REFERENCES item_definition(item_key),
    spoken_name TEXT NOT NULL CHECK (spoken_name = lower(btrim(spoken_name)) AND spoken_name <> ''),
    why         TEXT NOT NULL CHECK (length(btrim(why)) > 0),
    PRIMARY KEY (item_key, spoken_name)
);

-- COMMENT ON takes one literal, not an expression, so this cannot be split across concatenated lines.
COMMENT ON TABLE item_spoken_name IS 'Other names a thing truly answers to (#1128): what it is made of or how it is commonly described, where the catalogue display name does not say so. Read by PhysicalItemService.alsoCalledFor, scored at the weakest naming reading so a thing named outright always wins.';

INSERT INTO item_spoken_name (item_key, spoken_name, why)
SELECT 'primitive_spear', n, 'Its point is a shaped field stone lashed to a straight branch (craftPrimitiveSpear).'
  FROM unnest(ARRAY['stone spear', 'stone tipped spear', 'stone pointed spear', 'stone headed spear']) AS n
 WHERE EXISTS (SELECT 1 FROM item_definition WHERE item_key = 'primitive_spear')
ON CONFLICT DO NOTHING;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM item_definition WHERE item_key = 'primitive_spear')
       AND NOT EXISTS (SELECT 1 FROM item_spoken_name
                        WHERE item_key = 'primitive_spear' AND spoken_name = 'stone spear') THEN
        RAISE EXCEPTION 'V520: the Primitive spear has a stone point and still cannot be called a stone spear';
    END IF;
END $$;
