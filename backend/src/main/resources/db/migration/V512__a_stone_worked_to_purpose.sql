-- #916 (last part) — a stone can be WORKED, and the work changes the stone the recipes read.
--
-- WHERE THIS TICKET HAD GOT TO. V504 gave every field stone its own mass, bulk, shape, edge and surface,
-- derived from the stone's own id so looking twice does not change it. V510 then made eighteen processes
-- actually read them: a knife wants an edge, a bowl blank wants heft, a sling stone wants to be small and
-- round, and a refusal names the ONE property most wrong with the best stone in reach.
--
-- WHAT WAS STILL MISSING, and it is the thing the ticket asks for in its own words: "Let players deliberately
-- modify a selected field stone with supported actions such as knapping, pecking, grinding, smoothing...
-- Shaping should update the actual stone that subsequent recipes inspect and consume."
--
-- Until now the ground's offer was FINAL. A Chronicle holding a good heavy cobble with no edge on it was told
-- "too blunt" and had no answer but to walk uphill and look for another. Every real stone tool ever made was
-- made the other way round: you find a blank and you work it.
--
-- ---------------------------------------------------------------------------------------------------------
-- MEASURED FIRST, AS V510 WAS. What the ground actually gives (PhysicalItemService.stonenessOf, the real
-- derivation, not a guess):
--
--   RIVER_BANK / COAST   sharpness 0-11    smoothness 60-99   ROUNDED only
--   MOUNTAIN / HIGHLAND  sharpness 35-89   smoothness  0-29   all five shapes
--   everywhere else      sharpness 0-44    smoothness 20-69   all five shapes
--
-- So `max_smoothness_in = 59` on the edge work is not a number picked to feel right. It excludes EVERY
-- water-rolled stone and admits every broken one, which is the physical fact: a rolled cobble has no fresh
-- face to strike a flake from. V510 already concluded "a player on a beach cannot knap a knife from the
-- beach"; this keeps that true and now says WHY, instead of only that the stone was too blunt.
--
-- ---------------------------------------------------------------------------------------------------------
-- AND THE KEYWORDS WERE MEASURED TOO, against the live catalogue, before a single one was claimed. The bare
-- verbs are all taken:
--
--   knap  -> knap_tool_stone, knap_arrowheads        grind -> grind_salt, grind_bone_awl, grind_bone_scraper
--   dress -> dress_construction, dress_foundation,   shape -> cut_mortise, cut_tenon, form_vessel,
--            scutch_flax, timber_from_log                     scarf_joint, shape_components, shape_rafter
--   strike -> knap_tool_stone   block, square -> dress_foundation, timber_from_log
--
-- Every keyword below therefore names the PROPERTY and not the verb — "put an edge on", "flatten", "smooth
-- off" — which is what makes "put an edge on the stone" a different request from "knap a tool stone" rather
-- than a theft of it. Naming the property is the distinction; requiring the word "stone" as well is what
-- keeps "sharpen the knife" out of all of it.
--
-- ---------------------------------------------------------------------------------------------------------
-- NOT HOLLOWING, DELIBERATELY, though the ticket lists it. Hollowing takes mass out and leaves the bulk, so a
-- hollowed stone's density falls under V504's `stone_density_is_stone` floor of 1.5 g/mL. A hollow object is
-- not a solid one and recording it as one would put a lie in the table. The game already hollows a stone
-- properly: `peck_field_stone_bowl` consumes a blank of 2,600 g or more and yields a `field_stone_bowl`, which
-- is a vessel with a capacity rather than a stone with a dent in it. #917 is that bowl, and what it wants is a
-- blank — which is exactly what these operations can now produce out of an unpromising cobble.
-- ---------------------------------------------------------------------------------------------------------

CREATE TABLE stone_shaping (
    shaping_key       VARCHAR(40)  PRIMARY KEY,
    display_name      VARCHAR(80)  NOT NULL,
    keywords          TEXT         NOT NULL,
    becomes_shape     VARCHAR(20),
    sharpness_delta   SMALLINT     NOT NULL,
    smoothness_delta  SMALLINT     NOT NULL,
    mass_removed_pct  SMALLINT     NOT NULL,
    min_mass_after    INTEGER      NOT NULL,
    max_smoothness_in SMALLINT,
    tool_items        TEXT[]       NOT NULL,
    tool_asks         TEXT         NOT NULL,
    duration_minutes  SMALLINT     NOT NULL,
    yields_item       VARCHAR(80)  REFERENCES item_definition(item_key),
    narration         TEXT         NOT NULL,

    -- An operation that changes nothing is a row that only pretends to be work.
    CONSTRAINT stone_shaping_changes_something CHECK (
        becomes_shape IS NOT NULL OR sharpness_delta <> 0 OR smoothness_delta <> 0),
    -- The shapes are V504's shapes. A typo would silently leave the stone as it was, forever and quietly.
    CONSTRAINT stone_shaping_shape_is_real CHECK (
        becomes_shape IS NULL OR becomes_shape IN ('ROUNDED','ELONGATED','FLAT','BLOCKY','IRREGULAR')),
    -- Working a stone takes material off it. Taking none is not work; taking half is not shaping.
    CONSTRAINT stone_shaping_removes_material CHECK (mass_removed_pct BETWEEN 1 AND 25),
    -- V504 bounds a stone at 50 g. A floor under that could never refuse anything.
    CONSTRAINT stone_shaping_floor_is_reachable CHECK (min_mass_after BETWEEN 50 AND 60000),
    CONSTRAINT stone_shaping_deltas_are_grades CHECK (
        sharpness_delta BETWEEN -100 AND 100 AND smoothness_delta BETWEEN -100 AND 100),
    CONSTRAINT stone_shaping_gate_is_a_grade CHECK (
        max_smoothness_in IS NULL OR max_smoothness_in BETWEEN 0 AND 100),
    CONSTRAINT stone_shaping_needs_a_tool CHECK (cardinality(tool_items) > 0),
    CONSTRAINT stone_shaping_says_what_to_find CHECK (length(btrim(tool_asks)) >= 20),
    CONSTRAINT stone_shaping_takes_real_time CHECK (duration_minutes BETWEEN 5 AND 240)
);

COMMENT ON TABLE stone_shaping IS
    'The ways a Chronicle can work a field stone to a purpose (#916): what each operation does to the shape, '
    'the edge and the surface, what it costs in material, what it needs in hand, and the floor below which '
    'there is not enough stone left to work. Pure data — a new operation is playable by migration alone.';
COMMENT ON COLUMN stone_shaping.keywords IS
    'Comma-separated phrases, matched whole-word and longest-first. Each names the PROPERTY being worked '
    'rather than the verb, because the bare verbs (knap, grind, dress, shape, strike) are already claimed by '
    'eighteen catalogue processes — measured against the live catalogue before any of these were claimed.';
COMMENT ON COLUMN stone_shaping.max_smoothness_in IS
    'The most polished a stone may be and still take this work. 59 on the edge work excludes every '
    'water-rolled stone (smoothness 60-99 by V504''s own derivation) and admits every broken one (0-29): a '
    'rolled cobble has no fresh face to strike a flake from. NULL where polish does not matter.';
COMMENT ON COLUMN stone_shaping.min_mass_after IS
    'Below this there is not enough stone left to work again — the limit that stops one cobble becoming a '
    'thousand flakes. Judged on what the stone WOULD weigh afterwards, so the refusal comes before the loss.';
COMMENT ON COLUMN stone_shaping.yields_item IS
    'What comes off and can be picked up. Knapping throws real `stone_flake`s, which is where a flake knife '
    'comes from. Pecking and abrading make dust, which is not a thing a Chronicle carries, so those rows '
    'yield nothing — the same honesty V53 allows the leaching chain, where the alkali leaves in the water.';

-- ---------------------------------------------------------------------------------------------------------
-- THE FIVE OPERATIONS.
--
-- A hammerstone is any hard cobble, including a second field stone, which is both true and what keeps this
-- reachable on day one with nothing but what the ground gives. The gate that actually bites is that the tool
-- must be a DIFFERENT stone from the one being worked: you cannot knap a stone with itself, and a Chronicle
-- carrying exactly one stone is told so.
-- ---------------------------------------------------------------------------------------------------------
INSERT INTO stone_shaping (shaping_key, display_name, keywords, becomes_shape, sharpness_delta,
    smoothness_delta, mass_removed_pct, min_mass_after, max_smoothness_in, tool_items, tool_asks,
    duration_minutes, yields_item, narration) VALUES

('work_an_edge', 'Work an edge onto a stone',
 'put an edge on,work an edge,work the stone to an edge,edge the stone,sharpen the stone,sharpen the cobble',
 NULL, 28, -18, 9, 250, 59,
 ARRAY['river_hammerstone','granite_cobble','basalt_cobble','quartzite_cobble','stone_hammer','antler_flaker','field_stone'],
 'another stone to strike with — any hard cobble will serve as a hammerstone, and a second field stone is enough',
 25, 'stone_flake',
 'You seat the stone against your thigh, read the grain of it, and start taking flakes off along one margin — '
 'short, angled blows, each one landing a little behind the last. The flakes come away thin and wickedly sharp, '
 'and behind them a working edge appears where there was none. The face you have opened is raw and bright.'),

('work_a_point', 'Work a stone down to a point',
 'work a point on,work the stone to a point,bring the stone to a point,point the stone,work a point',
 'ELONGATED', 22, -14, 14, 220, 59,
 ARRAY['river_hammerstone','granite_cobble','basalt_cobble','quartzite_cobble','stone_hammer','antler_flaker','field_stone'],
 'another stone to strike with — any hard cobble will serve as a hammerstone, and a second field stone is enough',
 35, 'stone_flake',
 'You work the stone from both faces, alternating, driving the margins in towards each other until the mass of '
 'it runs forward into a tip. It takes more off than you expected and you lose one promising edge to a bad '
 'fracture, but what is left in your hand is long, tapered and comes to a point that would go into something.'),

('peck_it_blocky', 'Peck a stone down to a block',
 'peck the stone,peck the cobble,peck it blocky,peck the stone blocky,peck it down',
 'BLOCKY', -12, 8, 7, 600, NULL,
 ARRAY['river_hammerstone','granite_cobble','basalt_cobble','quartzite_cobble','stone_hammer','field_stone'],
 'another stone to batter it with — a heavy cobble, and a second field stone will do',
 40, NULL,
 'Not flaking this time but battering: thousands of small blows all over the stone, crushing the high places '
 'away rather than splitting them off. It is slow, dull, dusty work and your forearm burns, but the stone comes '
 'down square and solid under it, every edge knocked off, the whole thing sitting heavy and true in the hand.'),

('flatten_a_face', 'Grind a stone to a flat face',
 'flatten the stone,flatten the cobble,flatten it,work the stone flat,rub the stone flat',
 'FLAT', -14, 20, 12, 400, NULL,
 ARRAY['sandstone_piece','quern_stone','stone_griddle','river_hammerstone','field_stone'],
 'a coarse stone to grind against — sandstone is best, but any rough cobble will cut',
 45, NULL,
 'You wet the gritty stone and set to, working the cobble over it in long figures, stopping to feel the face '
 'with the flat of your palm for the high spots. The slurry runs grey off the edges. By the time your shoulders '
 'have had enough, one face sits down against the ground without a wobble anywhere in it.'),

('smooth_it_down', 'Rub a stone smooth',
 'smooth the stone,smooth the cobble,polish the stone,polish the cobble,rub the stone smooth,smooth off the stone,smooth it off',
 NULL, -20, 26, 3, 150, NULL,
 ARRAY['sandstone_piece','quern_stone','stone_griddle','river_hammerstone','field_stone'],
 'a coarse stone and a little grit to rub with — sandstone is best, but any rough cobble will cut',
 30, NULL,
 'Patient work and nearly no stone lost to it: grit, water, and the heel of your hand going round and round '
 'until the ridges go, then finer grit, then nothing but water. What was gritty and catching comes up cool and '
 'close-grained, and the stone slides through your fingers instead of snagging on them.');

-- Every operation must leave a stone V504 would still accept. Checked here, in the migration, against the
-- whole mass range the ground can give (400 g to 4,799 g) rather than hoped for: mass and bulk fall together,
-- so density never moves off 2.5, but a row that removed too much or floored too low would be caught now and
-- not by a Chronicle whose stone vanished.
DO $$
DECLARE r RECORD; m INTEGER; after_g INTEGER; after_ml INTEGER;
BEGIN
  FOR r IN SELECT * FROM stone_shaping LOOP
    FOREACH m IN ARRAY ARRAY[400, 750, 1100, 2600, 4799] LOOP
      after_g  := round(m * (100 - r.mass_removed_pct) / 100.0);
      after_ml := greatest(20, round(after_g / 2.5));
      IF after_g < 50 OR after_g > 60000 THEN
        RAISE EXCEPTION '% leaves % g from % g, outside V504 bounds', r.shaping_key, after_g, m; END IF;
      IF after_ml < 20 OR after_ml > 24000 THEN
        RAISE EXCEPTION '% leaves % mL from % g, outside V504 bounds', r.shaping_key, after_ml, m; END IF;
      IF (after_g::numeric / after_ml) NOT BETWEEN 1.5 AND 4.0 THEN
        RAISE EXCEPTION '% leaves a density of % which is not stone', r.shaping_key, after_g::numeric / after_ml; END IF;
    END LOOP;
  END LOOP;
END $$;

-- REACHABILITY, which needs no new row and the check says why. item_source is keyed (item_key, source_kind),
-- so `stone_flake` already has its one TECHNIQUE row — "struck from a knappable stone" — and that sentence is
-- true of these two operations as well as of knap_tool_stone. Asserted rather than assumed, because a flake
-- that nothing claimed to source would fail the V51 reachability audit and the failure would point here.
DO $$
DECLARE missing TEXT;
BEGIN
  SELECT string_agg(DISTINCT s.yields_item, ', ') INTO missing
    FROM stone_shaping s
   WHERE s.yields_item IS NOT NULL
     AND NOT EXISTS (SELECT 1 FROM item_source src WHERE src.item_key = s.yields_item);
  IF missing IS NOT NULL THEN
    RAISE EXCEPTION 'stone_shaping yields %, which nothing sources (#916/V51)', missing;
  END IF;
END $$;
