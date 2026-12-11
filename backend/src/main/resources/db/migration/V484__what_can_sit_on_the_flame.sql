-- =====================================================================================================
-- #986 — WHAT CAN SIT ON THE FLAME IS A PROPERTY OF THE VESSEL.
--
-- PhysicalItemService.hasFireproofVessel asked a hand-written array of six item keys:
--
--   {"clay_pot","clay_jar","fired_bowl","fired_cup","clay_water_filter","soapstone_bowl"}
--
-- V482 put a pecked FIELD STONE BOWL in the catalogue — 120 minutes of work, three field stones, and the
-- Materials & Recipes guide lists it among the vessels — and that array could not grow with the world. So
-- a player who made one was told they had "nothing that can take a boil", holding a stone bowl.
--
-- This is the defect this project keeps paying for: data declares a capability and the code names the
-- things it knows by hand. A literal list cannot be wrong about the six it holds; it can only be wrong
-- about everything added afterwards, which is the failure that actually happens.
--
-- So the catalogue says it now. A vessel is fireproof because it is fired clay or stone, and the row says
-- which and why; adding a vessel is adding a row, and a vessel that is NOT fireproof simply has none —
-- a wooden bucket or a hide bag still wants hot stones dropped into it.
-- =====================================================================================================

CREATE TABLE fireproof_vessel (
    item_key VARCHAR(100) PRIMARY KEY REFERENCES item_definition(item_key),
    made_of  VARCHAR(30)  NOT NULL CHECK (made_of IN ('FIRED_CLAY', 'STONE')),
    notes    TEXT         NOT NULL CHECK (length(btrim(notes)) >= 20)
);
COMMENT ON TABLE fireproof_vessel IS
    '#986: vessels that can sit in the flame without charring or melting. Read by hasFireproofVessel, which
     held these as a literal array until a stone bowl the world had gained could not be added to it.';

INSERT INTO fireproof_vessel (item_key, made_of, notes) VALUES
  ('clay_pot',           'FIRED_CLAY', 'Fired clay takes direct flame; the commonest boiling vessel there is.'),
  ('clay_jar',           'FIRED_CLAY', 'Fired clay, and deep enough to boil a real measure of water in.'),
  ('fired_bowl',         'FIRED_CLAY', 'Fired to hardness, so the flame does not take it as green clay would.'),
  ('fired_cup',          'FIRED_CLAY', 'Small, but fired, and a cup of boiled water is still boiled water.'),
  ('clay_water_filter',  'FIRED_CLAY', 'Hard-fired to hold charcoal and sand, and it will take a flame too.'),
  ('soapstone_bowl',     'STONE',      'Soapstone is carved rather than fired and holds heat better than clay.'),
  -- The one that was missing, and the reason this table exists (V482 / #917).
  ('field_stone_bowl',   'STONE',      'Pecked from three field stones over two hours. Stone does not burn, and
                                        this is the first vessel a Chronicle can make with no fire at all —
                                        which is precisely when boiling water matters most.');

-- EVERY VESSEL THE CODE USED TO NAME IS STILL NAMED, or the fix would be a regression wearing a fix's
-- clothes. The array had six entries; this must hold all six and the stone bowl besides.
DO $$
DECLARE missing TEXT;
BEGIN
    SELECT string_agg(k, ', ') INTO missing FROM unnest(ARRAY[
        'clay_pot','clay_jar','fired_bowl','fired_cup','clay_water_filter','soapstone_bowl'
    ]) AS k WHERE k NOT IN (SELECT item_key FROM fireproof_vessel);
    IF missing IS NOT NULL THEN
        RAISE EXCEPTION 'V484: these vessels boiled water before this migration and would stop: %', missing;
    END IF;
END $$;
