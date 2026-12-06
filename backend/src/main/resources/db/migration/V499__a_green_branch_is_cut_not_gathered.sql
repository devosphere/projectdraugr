-- #1064 — A GREEN BRANCH IS CUT FROM SOMETHING GROWING, AND THE CATALOGUE HAD NO SUCH THING.
--
-- Chronicle 59 asked for a green branch three ways and got three different wrong answers:
--
--   Gather a green branch from the low growth           -> "You gather dry branches from beneath the trees."
--   cut a green branch from a sapling                   -> "You gather a straight sapling from the sapling."
--   Cut the straight sapling into short green branches  -> "You cannot carry any more of what you find here."
--
-- The first substituted DEAD WOOD for fresh. The second answered an acquisition when the Chronicle had
-- asked to cut a part from a thing. The third was PROCESSING a sapling already in the pack and was read as
-- gathering another one. Underneath all three: there is no green branch in this catalogue at all, which is
-- why the Architect was asked to invent green_branch_ca9e42cbf — an input with no acquisition path, written
-- VERIFIED, that then blocked every stone-heating attempt (#1062).
--
-- AND A STRAIGHT SAPLING WAS A DEAD END. The catalogue has had straight_sapling since the flora system, it
-- drops from the `sapling` flora, and NOTHING in the world consumed it: not a process, not a structure
-- stage. A Chronicle could cut saplings all day and never do anything with one. That is the token this
-- project exists not to have, and it is the same gap from the other side — the sapling had no use and the
-- green branch had no source, and each is the answer to the other.
--
--   sapling flora -> straight sapling -> green branches -> withy rope
--
-- Masses: a sapling is 1500 g and a green branch 350, so four branches are 1400 g out of 1500 g in. The
-- Auditor's gate allows output up to 1.05x the cheapest input route, and this is comfortably under it.
INSERT INTO item_definition (item_key, display_name, category, unit_mass_grams, unit_volume_ml, stackable, equippable, insulation_value)
VALUES ('green_branch', 'Green branch', 'MATERIAL', 350, 1000, FALSE, FALSE, 0)
ON CONFLICT (item_key) DO NOTHING;

COMMENT ON TABLE item_definition IS
    'Every item the world can hold. A row here without an item_source row is a token: see #1062.';

INSERT INTO item_source (item_key, source_kind, detail) VALUES
    ('green_branch', 'TECHNIQUE', 'cut from a standing sapling with a blade — fresh, sappy and still bending')
ON CONFLICT (item_key, source_kind) DO NOTHING;

-- THE ACT ITSELF: a blade and a sapling, which is what the player said they were doing.
INSERT INTO material_process (process_key, display_name, output_item_key, output_min, output_max, tool_class,
       requires_fire, requires_water, duration_minutes, domain_key, category_key, keywords, narration,
       review_state, reviewed_at)
VALUES ('cut_green_branches', 'Cut green branches from a sapling', 'green_branch', 3, 4, 'CUTTING',
        FALSE, FALSE, 15, 'items', 'PROCESS',
        'green branch,green branches,fresh branch,fresh branches,live branch,living branch,'
     || 'cut green branches,cut a green branch,green wood,fresh wood,sappy branch,withies,'
     || 'cut the sapling into branches,trim the sapling',
        'You take the sapling down to lengths with the blade, trimming the side shoots away. The wood is '
     || 'still green and sappy and bends rather than breaks.',
        'VERIFIED', now())
ON CONFLICT (process_key) DO NOTHING;

INSERT INTO material_process_input (process_key, item_key, quantity) VALUES
    ('cut_green_branches', 'straight_sapling', 1)
ON CONFLICT DO NOTHING;

INSERT INTO process_subject (process_key, subject_term) VALUES
    ('cut_green_branches','green branch'), ('cut_green_branches','green branches'),
    ('cut_green_branches','fresh branch'), ('cut_green_branches','fresh branches'),
    ('cut_green_branches','live branch'), ('cut_green_branches','green wood'),
    ('cut_green_branches','fresh wood'), ('cut_green_branches','withies'),
    ('cut_green_branches','sappy branch'), ('cut_green_branches','living branch'),
    -- The sapling is what this recipe works ON, so the two phrases that name only it ("trim the sapling",
    -- "cut the sapling into branches") need it as a subject or the gate refuses them (the phrase-keyword guard).
    ('cut_green_branches','sapling')
ON CONFLICT DO NOTHING;

-- AND THE GREEN BRANCH HAS SOMEWHERE TO GO, or it would be a token in its turn. Withy rope is plaited from
-- fresh, bending wood, and plait_withy_rope has only ever accepted willow — so a Chronicle with an armful of
-- green ash or hazel could not plait a cord from any of it. The willow route is kept exactly as it was and
-- the green branch joins it as an alternative, which is what an input GROUP is for; the lone required-input
-- row becomes that group, so neither is now mandatory and either will do.
--
-- FOUR green branches to the willow's two, because a green branch is 350 g and a willow rod 800, and the
-- recipe can yield two ropes at 600 g each. Two branches would have been 700 g against 1200 g of rope,
-- which is the conservation gate refusing to let a lighter material go as far — and it is right: it takes
-- more of a thinner stick to plait the same cord. The willow route keeps the two rods it always took.
DELETE FROM material_process_input WHERE process_key='plait_withy_rope' AND item_key='willow_branch';
INSERT INTO material_process_input_group (process_key, group_name, item_key, quantity) VALUES
    ('plait_withy_rope','withies','willow_branch',2),
    ('plait_withy_rope','withies','green_branch',4)
ON CONFLICT (process_key, group_name, item_key) DO NOTHING;

-- GUARDS. Each fails before this file and passes after it.
DO $$
DECLARE src INT; fromSapling INT; terminal INT; inGrams INT; outGrams INT; words INT; subjects INT;
BEGIN
    SELECT count(*) INTO src FROM item_source WHERE item_key='green_branch';
    IF src = 0 THEN RAISE EXCEPTION 'V499: a green branch with no way of being got is a token'; END IF;

    SELECT count(*) INTO fromSapling FROM material_process_input
     WHERE process_key='cut_green_branches' AND item_key='straight_sapling';
    IF fromSapling = 0 THEN RAISE EXCEPTION 'V499: green branches have to come off a sapling'; END IF;

    -- The sapling is no longer a dead end, which is half of what this file is for.
    SELECT count(*) INTO terminal FROM material_process_input WHERE item_key='straight_sapling';
    IF terminal = 0 THEN RAISE EXCEPTION 'V499: a straight sapling still has no use in this world'; END IF;

    -- ...and neither is the branch.
    SELECT count(*) INTO terminal FROM material_process_input_group WHERE item_key='green_branch';
    IF terminal = 0 THEN RAISE EXCEPTION 'V499: a green branch still has nowhere to go'; END IF;

    SELECT min_input_grams, max_output_grams INTO inGrams, outGrams
      FROM process_mass_balance WHERE process_key='cut_green_branches';
    IF outGrams > inGrams * 1.05 THEN
        RAISE EXCEPTION 'V499: cutting branches would make matter — % g out of % g in', outGrams, inGrams;
    END IF;

    SELECT min_input_grams, max_output_grams INTO inGrams, outGrams
      FROM process_mass_balance WHERE process_key='plait_withy_rope';
    IF outGrams > inGrams * 1.05 THEN
        RAISE EXCEPTION 'V499: the green-branch route to withy rope would make matter — % g out of % g in',
            outGrams, inGrams;
    END IF;

    SELECT count(*) INTO words FROM material_process
     WHERE process_key='cut_green_branches' AND keywords LIKE '%green branch%';
    SELECT count(*) INTO subjects FROM process_subject
     WHERE process_key='cut_green_branches' AND subject_term='green branch';
    IF words = 0 OR subjects = 0 THEN
        RAISE EXCEPTION 'V499: a phrase needs a keyword AND a subject on the same process to match';
    END IF;
END $$;
