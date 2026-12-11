-- #1063 — HEATING A STONE AT A FIRE IS NOT LIGHTING ONE, AND THE CANONICAL WAY TO DO IT WAS OUT OF REACH.
--
-- Chronicle 59, cold and weak, with a live fire and carried field stones, tried three ways to heat a stone
-- and got none of them:
--
--   heat the stones in the fire                                              -> UNKNOWN / FAILED
--   make a fire-heated stone by placing a field stone among the hot coals    -> LIGHT_FIRE / FAILED
--   Heat stones                                                             -> an AI-AUTHORED process
--
-- The first two blocked the boiling and drinking steps behind them. The third is the worse outcome: the
-- world paid for an AI call to invent heat_stones_in_fire_ca9e42cbf, which then demanded a green branch
-- nobody could obtain (#1062, #1064) — and it invented it because the canonical act could not be reached by
-- the words a person uses for it.
--
-- TWO REASONS IT COULD NOT BE REACHED, and both are in this file.
--
-- 1. THE WORDS. make_boiling_stones (V122) declares five keywords — boiling stones, boiling stone set, make
--    boiling stones, hot stones for boiling, pot boiler stones — every one of which contains the word
--    BOILING. A player at a fire with stones in their hand says "heat the stones", and nothing in the
--    catalogue answered to that. The act has existed since V122 and was unreachable from its own plainest
--    description.
--
-- 2. THE STONES. Its input group takes granite_cobble x3 or basalt_cobble x3, and those are MINERALS of
--    HIGHLAND, MOUNTAIN, RIVER_BANK, COAST and CAVE_MOUTH ground. A Chronicle camped in forest or grassland
--    gathers FIELD STONE — the universal gatherable, two or three to a search — and can carry a dozen of
--    them without ever being able to boil water. The V122 header calls the stone set "the day-one path", and
--    on the ground where most Chronicles spend day one it was no path at all. A sound field stone is exactly
--    what a pot boiler is.
--
-- Four field stones, because mass has to balance: 4 x 750 g = 3000 g against the set's 3000 g, where three
-- would have been 2250 and the process would have been making matter. Quartzite is added with the other two
-- cobbles — it is catalogued as the best hammerstone of the three and was the only one of them left out.
INSERT INTO material_process_input_group (process_key, group_name, item_key, quantity) VALUES
    ('make_boiling_stones','stone','field_stone',4),
    ('make_boiling_stones','stone','quartzite_cobble',3)
ON CONFLICT (process_key, group_name, item_key) DO NOTHING;

-- AND IT WANTS A FIRE, which is the whole of what the player is asking for and what #1062 asks be enforced:
-- "heating stones must require an appropriate heat source". V122 left requires_fire FALSE because it read the
-- act as CHOOSING cobbles and set them by; but the item is a BOILING stone set, it is useful only hot, and
-- the sentences that reach it are about heat. A Chronicle who wants to prepare without a fire gathers stones.
UPDATE material_process
   SET requires_fire = TRUE,
       display_name = 'Heat stones for boiling',
       narration = 'You set sound, close-grained cobbles in at the edge of the fire and let them take the '
                || 'heat without shattering, ready to lift out and drop into water.'
 WHERE process_key = 'make_boiling_stones';

-- THE WORDS A PERSON USES FOR IT. Both sides are needed: a keyword for the matcher and a process_subject row
-- on the same process, or the phrase reaches nothing.
UPDATE material_process
   SET keywords = keywords || ',heat stones,heat the stones,heat a stone,heat stones in the fire,'
                || 'heat the stones in the fire,fire-heated stone,heated stone,stones in the coals,'
                || 'pot boilers,stone boiling'
 WHERE process_key = 'make_boiling_stones'
   AND keywords NOT LIKE '%heat stones%';

INSERT INTO process_subject (process_key, subject_term) VALUES
    ('make_boiling_stones','heat stones'),
    ('make_boiling_stones','heat the stones'),
    ('make_boiling_stones','heat a stone'),
    ('make_boiling_stones','fire-heated stone'),
    ('make_boiling_stones','heated stone'),
    ('make_boiling_stones','stone boiling'),
    ('make_boiling_stones','pot boilers')
ON CONFLICT DO NOTHING;

-- GUARDS. Each one fails before the change above and passes after it, which is the only way a migration
-- guard is worth anything.
DO $$
DECLARE field_stone_route INT; input_grams INT; output_grams INT; words INT; subjects INT; wants_fire BOOL;
BEGIN
    SELECT count(*) INTO field_stone_route FROM material_process_input_group
     WHERE process_key='make_boiling_stones' AND item_key='field_stone';
    IF field_stone_route = 0 THEN
        RAISE EXCEPTION 'V497: boiling stones are still unreachable from the stone a Chronicle actually gathers';
    END IF;

    -- The conservation gate the Auditor runs: output must not exceed the CHEAPEST input route by over 5%.
    SELECT min_input_grams, max_output_grams INTO input_grams, output_grams
      FROM process_mass_balance WHERE process_key='make_boiling_stones';
    IF output_grams > input_grams * 1.05 THEN
        RAISE EXCEPTION 'V497: heating stones would make matter — % g out of % g in', output_grams, input_grams;
    END IF;

    SELECT count(*) INTO words FROM material_process
     WHERE process_key='make_boiling_stones' AND keywords LIKE '%heat stones%';
    SELECT count(*) INTO subjects FROM process_subject
     WHERE process_key='make_boiling_stones' AND subject_term='heat stones';
    IF words = 0 OR subjects = 0 THEN
        RAISE EXCEPTION 'V497: a phrase needs a keyword AND a subject on the same process to match';
    END IF;

    SELECT requires_fire INTO wants_fire FROM material_process WHERE process_key='make_boiling_stones';
    IF NOT wants_fire THEN
        RAISE EXCEPTION 'V497: heating a stone has to want a heat source';
    END IF;
END $$;
