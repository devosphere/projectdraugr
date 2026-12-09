-- #916 — WHAT EACH PIECE OF WORK WANTS OF A STONE, AND THE ONE PLACE THAT ANSWERS IT.
--
-- V504 gave every field stone its own mass, bulk, shape, edge and surface, keyed on the object and never
-- re-rolled. Examination describes them in words. And then NOTHING ELSE READ THEM.
--
-- Measured on this branch: 18 processes take `field_stone` as an input, and not one of them consults
-- stone_properties. `knap_tool_stone` would make a precision tool stone out of a rounded river cobble with no
-- edge on it; `peck_field_stone_bowl` would hollow a bowl out of a 400 g pebble; `haft_stone_maul` would
-- socket a maul head onto a flat slab. The data declared a capability and every consumer ignored it, which is
-- this project's own worst defect shape.
--
-- WHAT THE GROUND ACTUALLY OFFERS, swept over 4,000 draws per biome through the real derivation:
--
--   MOUNTAIN / HIGHLAND   400-4,796 g   62% carry an edge (sharpness >= 55)   0% are smooth
--   RIVER_BANK / COAST    400-4,797 g    0% carry an edge   100% are smooth   ALL ROUNDED
--   GRASSLAND / FOREST / WETLAND        0% carry an edge    19% are smooth    all five shapes
--
-- So the geography of toolmaking was already in the data, waiting to be read: an EDGE is a mountain or
-- highland find, because that is where stone breaks off a face; a smooth flat stone is a lowland find; and a
-- shore gives you nothing but rounded cobbles, however long you look. A player on a beach cannot knap a knife
-- from the beach. That is correct, and it is the kind of thing a game should tell you rather than hide.

-- ---------------------------------------------------------------------------------------------------------
-- WHAT THE WORK WANTS. Nullable throughout: a null is "this does not care", not "unfinished".
-- ---------------------------------------------------------------------------------------------------------
CREATE TABLE process_stone_requirement (
    process_key    VARCHAR(80) PRIMARY KEY REFERENCES material_process(process_key) ON DELETE CASCADE,
    item_key       VARCHAR(80) NOT NULL REFERENCES item_definition(item_key),
    shapes         TEXT[],
    min_mass_grams INTEGER,
    max_mass_grams INTEGER,
    min_sharpness  SMALLINT,
    min_smoothness SMALLINT,
    asks           TEXT NOT NULL,

    -- A requirement that requires nothing is a row that only pretends to be a rule.
    CONSTRAINT stone_requirement_asks_for_something CHECK (
        shapes IS NOT NULL OR min_mass_grams IS NOT NULL OR max_mass_grams IS NOT NULL
        OR min_sharpness IS NOT NULL OR min_smoothness IS NOT NULL),
    CONSTRAINT stone_requirement_mass_is_a_range CHECK (
        min_mass_grams IS NULL OR max_mass_grams IS NULL OR min_mass_grams <= max_mass_grams),
    -- The shapes are V504's shapes. A typo here would silently match nothing and refuse the work forever.
    CONSTRAINT stone_requirement_shapes_are_real CHECK (
        shapes IS NULL OR shapes <@ ARRAY['ROUNDED','ELONGATED','FLAT','BLOCKY','IRREGULAR']::TEXT[]),
    CONSTRAINT stone_requirement_shapes_are_not_empty CHECK (shapes IS NULL OR cardinality(shapes) > 0),
    CONSTRAINT stone_requirement_grades_are_grades CHECK (
        (min_sharpness  IS NULL OR min_sharpness  BETWEEN 0 AND 100) AND
        (min_smoothness IS NULL OR min_smoothness BETWEEN 0 AND 100)),
    -- V504 bounds a stone at 50..60000 g. A requirement outside that is one no stone can ever meet.
    CONSTRAINT stone_requirement_mass_is_reachable CHECK (
        (min_mass_grams IS NULL OR min_mass_grams BETWEEN 50 AND 60000) AND
        (max_mass_grams IS NULL OR max_mass_grams BETWEEN 50 AND 60000))
);

COMMENT ON TABLE process_stone_requirement IS
    'What a piece of work wants of the stone it is given (#916): shape, heft, edge, surface. One row per '
    'process; every column nullable, and a null means this work does not care rather than nobody has decided. '
    'The `asks` column is what the player is told to look for, in a person''s words and never in figures.';
COMMENT ON COLUMN process_stone_requirement.item_key IS
    'WHICH input this rule judges. Without it, stone_suits() would weigh a wooden haft as though it were a '
    'stone and refuse work for the wrong reason.';
COMMENT ON COLUMN process_stone_requirement.asks IS
    'What to go looking for. Shown when nothing in reach suits, so the player knows what is missing BEFORE '
    'spending a stone rather than after.';

-- ---------------------------------------------------------------------------------------------------------
-- THE ONE PLACE THAT ANSWERS "DOES THIS STONE SUIT THIS WORK".
--
-- A SQL function rather than a Java predicate, because this project keeps paying for the same mistake: a gate
-- that asks one question and a spend that asks another. `worstGradeAmong` capped a result from the poorest
-- reachable item while the consume took an arbitrary one, so a Chronicle lost the good stock AND got the poor
-- result. Here the refusal and the choice of which stone to spend MUST agree, or a player with one suitable
-- stone and one ordinary one passes the gate and watches the ordinary one go into the work.
--
-- So both call this. There is one definition and it lives in the database, where both readers are.
--
-- COMPATIBILITY, which is the ticket's own requirement. A stone from before V504 has no properties row; V504
-- already decided such a stone weighs 750 g and takes up 300 mL, and this repeats that decision rather than
-- inventing a second one. Its shape is read as IRREGULAR with no edge and no polish -- an ordinary cobble,
-- which is what it is. So an old save keeps every recipe that an ordinary stone can do, and loses only the
-- ones that genuinely need a stone somebody went looking for.
-- ---------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION stone_suits(p_object UUID, p_process VARCHAR) RETURNS BOOLEAN
LANGUAGE SQL STABLE AS $$
    SELECT CASE
        -- No rule for this work, or a rule about some other input: nothing to fail.
        WHEN r.process_key IS NULL THEN TRUE
        WHEN ii.item_key IS DISTINCT FROM r.item_key THEN TRUE
        ELSE (r.shapes         IS NULL OR COALESCE(sp.shape, 'IRREGULAR') = ANY (r.shapes))
         AND (r.min_mass_grams IS NULL OR COALESCE(sp.mass_grams, 750) >= r.min_mass_grams)
         AND (r.max_mass_grams IS NULL OR COALESCE(sp.mass_grams, 750) <= r.max_mass_grams)
         AND (r.min_sharpness  IS NULL OR COALESCE(sp.sharpness, 0)    >= r.min_sharpness)
         AND (r.min_smoothness IS NULL OR COALESCE(sp.smoothness, 0)   >= r.min_smoothness)
    END
      FROM (SELECT 1) z
      LEFT JOIN process_stone_requirement r  ON r.process_key = p_process
      LEFT JOIN item_instance            ii ON ii.object_id   = p_object
      LEFT JOIN stone_properties         sp ON sp.object_id   = p_object;
$$;

COMMENT ON FUNCTION stone_suits(UUID, VARCHAR) IS
    'Does this object suit this work (#916)? TRUE when the work has no stone rule or the object is not the '
    'input the rule judges, so it is safe to ask of anything. The refusal message and the choice of which '
    'stone to spend both call this, so they cannot disagree.';

-- ---------------------------------------------------------------------------------------------------------
-- THE RULES. Each threshold is taken from the sweep above, so each is reachable somewhere and most are
-- reachable in several places. Where a thing can be made from a range of stones, the range is allowed.
-- ---------------------------------------------------------------------------------------------------------
INSERT INTO process_stone_requirement
    (process_key, item_key, shapes, min_mass_grams, max_mass_grams, min_sharpness, min_smoothness, asks) VALUES

-- EDGE WORK. Only mountain and highland stone comes away with an edge, so these send the player uphill.
('knap_tool_stone', 'field_stone', NULL, 600, NULL, 50, NULL,
 'a stone with a hard edge already on it — the broken, angular kind that comes off a mountain or highland face, not a rolled river cobble'),
('knap_scraper', 'field_stone', ARRAY['FLAT','IRREGULAR','BLOCKY'], 300, NULL, 45, NULL,
 'a broad angular stone with an edge — flat or blocky, off high ground where stone breaks rather than rolls'),
('knap_burin', 'field_stone', ARRAY['ELONGATED','IRREGULAR'], 250, NULL, 45, NULL,
 'a long angular stone with an edge, so a point can be struck on one end — high ground, not a shore'),

-- HEFT WORK. A head needs weight behind it and a body to socket.
('haft_stone_maul', 'field_stone', ARRAY['BLOCKY','IRREGULAR'], 1100, 4200, NULL, NULL,
 'a heavy blocky stone for the head — something with body to it, not a slab and not a pebble'),

-- SHAPED STONE. What the shape is for decides what shape it must start as.
('shape_stone_pestle', 'field_stone', ARRAY['ELONGATED'], 500, 2400, NULL, NULL,
 'a long stone that sits in the hand — elongated, heavy enough to crush with and short enough to hold'),
('shape_stone_mortar', 'field_stone', ARRAY['BLOCKY','IRREGULAR','ROUNDED'], 2600, NULL, NULL, NULL,
 'a big stone to hollow out — anything under a good armful will not hold enough to grind in'),
('peck_field_stone_bowl', 'field_stone', NULL, 2600, NULL, NULL, NULL,
 'a stone big enough to hollow — a bowl has to come out of the middle of it, so a cobble will not do'),
('shape_sling_stone', 'field_stone', ARRAY['ROUNDED'], NULL, 900, NULL, NULL,
 'a small rounded stone that will fly true — a river bank or a shore is full of them'),
('shape_fishing_weight', 'field_stone', NULL, NULL, 1200, NULL, NULL,
 'a stone small enough to hang on a line without sinking the whole of it'),
('shape_deadfall_weight', 'field_stone', NULL, 1800, NULL, NULL, NULL,
 'a stone heavy enough to kill what it falls on — a light one only annoys the animal'),

-- SURFACE WORK. A whetstone is the one thing that wants a smooth face, and high ground never gives one.
('dress_whetstone', 'field_stone', ARRAY['FLAT','ELONGATED'], 300, 2600, NULL, 45,
 'a flat stone with a smooth face to it — the kind a river or a field leaves, not a freshly broken one'),

-- CONSTRUCTION. Derived from the role: a course needs to sit flat and stay put.
('dress_construction', 'field_stone', ARRAY['FLAT','BLOCKY'], 800, NULL, NULL, NULL,
 'a stone that will sit square in a wall — flat or blocky, and big enough to be worth dressing'),
('dress_foundation', 'field_stone', ARRAY['FLAT','BLOCKY'], 1600, NULL, NULL, NULL,
 'a big stone that will bear weight without shifting — flat or blocky, and heavy');

-- Deliberately left without a rule, because any stone genuinely does: haft_hoe, make_bloomery_furnace,
-- make_lined_bloomery_furnace, make_lime_kiln, pack_earth_floor. A furnace wall and a packed floor take
-- whatever stone is to hand, and inventing a requirement for them would be a rule for its own sake.

-- ---------------------------------------------------------------------------------------------------------
-- GUARDS.
-- ---------------------------------------------------------------------------------------------------------
DO $$
DECLARE bad INT;
BEGIN
    -- Every rule must judge an input the process actually takes. A rule about an input the recipe does not
    -- use could never fire, and would look like a rule the whole time.
    SELECT count(*) INTO bad FROM process_stone_requirement r
     WHERE NOT EXISTS (SELECT 1 FROM material_process_input i
                        WHERE i.process_key = r.process_key AND i.item_key = r.item_key)
       AND NOT EXISTS (SELECT 1 FROM material_process_input_group g
                        WHERE g.process_key = r.process_key AND g.item_key = r.item_key);
    IF bad > 0 THEN
        RAISE EXCEPTION 'V510: % stone rules judge an input their process does not take', bad;
    END IF;

    -- A rule nothing can satisfy is worse than no rule: it removes the recipe from the game and says nothing.
    -- V504 bounds a stone at 50..60000 g, so a min above the ceiling or a max below the floor is unreachable
    -- by construction. (That the DISTRIBUTION reaches each threshold is proven in Java, against the real
    -- derivation, because the derivation is Java -- see AStoneFitForTheWorkTest.)
    SELECT count(*) INTO bad FROM process_stone_requirement
     WHERE COALESCE(min_mass_grams, 50) > 60000 OR COALESCE(max_mass_grams, 60000) < 50;
    IF bad > 0 THEN
        RAISE EXCEPTION 'V510: % stone rules can never be satisfied by any stone this world makes', bad;
    END IF;
END $$;

DO $$
BEGIN
    -- The function must be neutral where it has nothing to say, or it would refuse every other input of every
    -- process that happens to have a stone rule. A NULL object stands for "nothing recorded about this".
    IF NOT stone_suits(NULL, 'haft_hoe') THEN
        RAISE EXCEPTION 'V510: a process with no stone rule must accept anything';
    END IF;
    IF NOT stone_suits(NULL, 'peck_field_stone_bowl') THEN
        RAISE EXCEPTION 'V510: a rule must not judge an object that is not the input it is about';
    END IF;
END $$;
