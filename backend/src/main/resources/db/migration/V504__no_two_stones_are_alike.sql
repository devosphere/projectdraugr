-- =====================================================================================================
-- #916 — EVERY FIELD STONE WAS THE SAME STONE.
--
-- One item_definition, 750 g and 300 mL, and every stone a Chronicle ever picked up was a copy of it. A
-- player could not look for a bigger one to hollow into a bowl, could not tell a flat seating stone from a
-- blocky hammer head, and could not find an edge to knap. The ground offered one stone, forever.
--
-- WHY A SIDECAR TABLE AND NOT A COLUMN ON item_instance: these belong to stones and to nothing else, and
-- item_instance is every object in the world. container_properties (V8) is the precedent and this is the
-- same shape — a typed row, keyed on the object, present only for the things it describes.
--
-- WHY NOT object_attribute, which already exists: it stores untyped text and the examination narrates it as
-- "its MAKING shows ...". A stone's heft is not workmanship, and a numeric mass that the carrying
-- calculation has to add up is not a string.
--
-- COMPATIBILITY IS THE ABSENCE OF A ROW. A stone with no row here weighs exactly what it always weighed,
-- which is what the functions below are for. Every field stone that exists today keeps its 750 g, every
-- recipe that takes `field_stone` keeps taking it, and nothing already in a pack changes under anyone.
-- =====================================================================================================

CREATE TABLE stone_properties (
    object_id  UUID PRIMARY KEY REFERENCES item_instance (object_id),
    mass_grams INTEGER  NOT NULL CHECK (mass_grams BETWEEN 50 AND 60000),
    volume_ml  INTEGER  NOT NULL CHECK (volume_ml  BETWEEN 20 AND 24000),
    shape      VARCHAR(20) NOT NULL CHECK (shape IN ('ROUNDED','ELONGATED','FLAT','BLOCKY','IRREGULAR')),
    sharpness  SMALLINT NOT NULL CHECK (sharpness  BETWEEN 0 AND 100),
    smoothness SMALLINT NOT NULL CHECK (smoothness BETWEEN 0 AND 100)
);

COMMENT ON TABLE stone_properties IS
    'What ONE stone is, as against what stones are (#916): its own mass, bulk, shape, edge and surface. '
    'Absent for a stone that is simply ordinary, which is what keeps every existing stone and recipe '
    'working unchanged.';
COMMENT ON COLUMN stone_properties.sharpness IS
    'How much of a working edge it has, 0..100. A knapped flake is high; a river cobble is near zero.';
COMMENT ON COLUMN stone_properties.smoothness IS
    'How worn its surface is, 0..100. High is a water-rolled cobble, good for grinding and for a hand; '
    'low is freshly broken, which is what takes an edge.';

-- =====================================================================================================
-- WHAT ONE OBJECT WEIGHS, ASKED IN ONE PLACE.
--
-- Mass is read in six different queries in PhysicalItemService alone -- the carried load, a container's
-- headroom, a container's contents, a single item's dimensions, and so on -- and every one of them joined
-- item_definition and took unit_mass_grams. Giving a stone its own mass without giving all six the same
-- answer would be this project's oldest defect wearing a new hat: one question, several readers, and a
-- stone that is heavy to the pack and light to the basket it is put in.
--
-- So the question is answered once, here, the way arrival_viability() and local_sky() answer theirs. Every
-- reader calls these and nothing has to remember the COALESCE.
-- =====================================================================================================

CREATE OR REPLACE FUNCTION object_mass_grams(p_object UUID) RETURNS INTEGER
LANGUAGE sql STABLE AS $$
    SELECT COALESCE(sp.mass_grams, d.unit_mass_grams)
      FROM item_instance i
      JOIN item_definition d ON d.item_key = i.item_key
      LEFT JOIN stone_properties sp ON sp.object_id = i.object_id
     WHERE i.object_id = p_object
$$;

CREATE OR REPLACE FUNCTION object_volume_ml(p_object UUID) RETURNS INTEGER
LANGUAGE sql STABLE AS $$
    SELECT COALESCE(sp.volume_ml, d.unit_volume_ml)
      FROM item_instance i
      JOIN item_definition d ON d.item_key = i.item_key
      LEFT JOIN stone_properties sp ON sp.object_id = i.object_id
     WHERE i.object_id = p_object
$$;

COMMENT ON FUNCTION object_mass_grams(UUID) IS
    'What THIS object weighs (#916): its own recorded mass where it has one, else its kind''s. The single '
    'authority — every reader of a carried or contained weight calls this.';
COMMENT ON FUNCTION object_volume_ml(UUID) IS
    'What THIS object takes up (#916). Companion to object_mass_grams and the same rule.';

-- A stone that is denser than granite or lighter than pumice is a data error, not a big stone. Held as a
-- relationship rather than two unchecked numbers, because the pair is what the carrying maths reads.
ALTER TABLE stone_properties
    ADD CONSTRAINT stone_density_is_stone CHECK (mass_grams::numeric / volume_ml BETWEEN 1.5 AND 4.0);
