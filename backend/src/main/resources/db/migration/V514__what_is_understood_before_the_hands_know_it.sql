-- #954 item 4 — STUDY AND INSTRUCTION AS A ROUTE TO PREPARATION AND UNDERSTANDING.
--
-- The ticket's last open item: "Study and instruction can improve preparation and learning, while
-- practical experience develops both execution and understanding. Mastery requires relevant practice."
--
-- WHAT WAS WRONG. A Chronicle could already study. `study the journal`, `read the tablet`, `consult the
-- record` and `peruse the page` have all routed to Intent.READ since the literature system shipped, and
-- the act works: it finds the writing within reach, opens it and reads the content back. It taught
-- nothing. Not a little -- nothing at all. The only route to any skill in this game was to succeed at it,
-- which is the same wall #965 found for the sword (you could not win without practice and could not
-- practise without winning) in the one place where a person's actual answer is to go and read about it
-- first.
--
-- Likewise instruction. The reedkin and the grovebound are both `working_relationship_eligible`, a
-- Chronicle can agree to work for them, and `native_community.made_goods` has declared since V346 what
-- each community actually makes. Standing at the elbow of people who make fish traps for a living taught
-- a Chronicle nothing about making one.
--
-- WHAT THIS MIGRATION DOES. Three tables, no code decisions:
--
--   chronicle_study_preparation  what a Chronicle understands of a discipline before their hands know it
--   study_subject                the words that name a discipline, so the writing can be about something
--   community_instruction        what each people can teach, argued from what they are declared to make
--
-- The arithmetic is NOT here: it is in StudyPreparation.java as pure statics, so every bound can be held
-- to account without a database. What matters at this layer is that understanding is a column of its
-- own and NOT a proficiency. The ticket requires that mastery need practice and warns against recursive
-- gain loops, and keeping the two numbers in two tables is what makes that structural rather than
-- careful: nothing in the study path can write chronicle_skill_practice.proficiency, because study never
-- touches that table.

-- --------------------------------------------------------------------------------------------------
-- 1. WHAT IS UNDERSTOOD
-- --------------------------------------------------------------------------------------------------

CREATE TABLE chronicle_study_preparation (
    chronicle_id     UUID NOT NULL REFERENCES chronicle(id) ON DELETE CASCADE,
    skill_key        VARCHAR(40) NOT NULL REFERENCES skill_definition(skill_key),
    -- 0..0.60. The ceiling is StudyPreparation.CEILING and is deliberately short of the 1.0 a practised
    -- skill approaches: a person who has read everything and done nothing knows a great deal and can do
    -- little. The CHECK states the bound here too, because a column that can hold a value the code
    -- cannot produce is a column the next reader will trust wrongly.
    understanding    REAL NOT NULL DEFAULT 0 CHECK (understanding >= 0 AND understanding <= 0.60),
    -- How many sittings this chronicle has had with THIS subject. The saturation term reads it, which is
    -- what stops one page read in a loop from being a farm.
    sittings         INTEGER NOT NULL DEFAULT 0 CHECK (sittings >= 0),
    -- STUDY (a reading) or INSTRUCTION (an hour at somebody's elbow). Kept because #954 asks for the
    -- source of a change to be recorded, and because the two are different claims about a Chronicle.
    last_source      VARCHAR(12) NOT NULL CHECK (last_source IN ('STUDY', 'INSTRUCTION')),
    last_studied_at  TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (chronicle_id, skill_key)
);

COMMENT ON TABLE chronicle_study_preparation IS
    '#954 item 4: what a Chronicle understands of a discipline before their hands know it. NOT a '
    'proficiency -- it multiplies what the next real act of practice teaches and is spent by doing so. '
    'Mastery is in chronicle_skill_practice and can only be reached by practising.';

-- --------------------------------------------------------------------------------------------------
-- 2. WHAT A PAGE CAN BE ABOUT
-- --------------------------------------------------------------------------------------------------
--
-- A reading prepares you for a discipline only if it was ABOUT one, so the writing's own words have to
-- name it. In data rather than in Java for the ordinary reason this project keeps finding: a list of
-- phrases in a class is a list the next skill will not join.
--
-- Each phrase is matched against the content of what was read. They are deliberately the words a person
-- writes when keeping notes -- "the anvil", "smelting", "the loom" -- and not the skill keys, which
-- nobody writes in a journal.

CREATE TABLE study_subject (
    phrase     VARCHAR(40) PRIMARY KEY CHECK (length(trim(phrase)) >= 3 AND phrase = lower(phrase)),
    skill_key  VARCHAR(40) NOT NULL REFERENCES skill_definition(skill_key)
);

CREATE INDEX idx_study_subject_skill ON study_subject (skill_key);

COMMENT ON TABLE study_subject IS
    '#954 item 4: the words a Chronicle writes when the writing is about a discipline. Matched against '
    'the content of what was read, longest phrase first, so `the bow drill` beats `the bow`.';

INSERT INTO study_subject (phrase, skill_key) VALUES
    -- Making and working materials
    ('the anvil',            'FORGING'),
    ('smelting',             'FORGING'),
    ('forge-work',           'FORGING'),
    ('quenching',            'FORGING'),
    ('the loom',             'WEAVING'),
    ('warp and weft',        'WEAVING'),
    ('spinning fibre',       'WEAVING'),
    ('knapping flint',       'KNAPPING'),
    ('striking a core',      'KNAPPING'),
    ('the grain of wood',    'CARVING'),
    ('carving green wood',   'CARVING'),
    ('joints and pegs',      'JOINERY'),
    ('mortise',              'JOINERY'),
    ('retting',              'MATERIAL_PROCESSING'),
    ('tanning hide',         'MATERIAL_PROCESSING'),
    -- Fire, food and keeping
    ('the bow drill',        'FIRECRAFT'),
    ('catching a spark',     'FIRECRAFT'),
    ('banking a fire',       'FIRECRAFT'),
    ('the cooking of meat',  'COOKING'),
    ('salting and drying',   'COOKING'),
    ('butchering',           'BUTCHERY'),
    ('jointing a carcass',   'BUTCHERY'),
    -- Land, water and weather
    ('sowing and reaping',   'FARMING'),
    ('the turning of soil',  'FARMING'),
    ('coppicing',            'LOGGING'),
    ('felling',              'LOGGING'),
    ('the ways of fish',     'FISHING'),
    ('setting a trap',       'FISHING'),
    ('edible plants',        'FORAGING'),
    ('the gathering season', 'FORAGING'),
    -- Beasts and the hunt
    ('reading a track',      'TRACKING'),
    ('spoor and sign',       'TRACKING'),
    ('the habits of game',   'HUNTING'),
    ('stalking',             'HUNTING'),
    ('the keeping of stock', 'HUSBANDRY'),
    ('milking and fleece',   'HUSBANDRY'),
    -- Hands, body and mind
    ('binding a wound',      'HEALING'),
    ('fevers and poultices', 'HEALING'),
    ('the raising of walls', 'CONSTRUCTION'),
    ('roof and rafter',      'CONSTRUCTION'),
    ('mending a tear',       'MENDING'),
    ('the drawing of maps',  'CARTOGRAPHY'),
    ('scale and bearing',    'CARTOGRAPHY'),
    ('the keeping of words', 'SCRIBING'),
    ('old tellings',         'LORE'),
    -- The weapons. A page about the bow is preparation for archery, and no page is ever a bowman.
    ('the draw of a bow',    'ARCHERY'),
    ('loosing an arrow',     'ARCHERY'),
    ('the spear in the hand','SPEAR_COMBAT'),
    ('the edge and the point','KNIFE_COMBAT'),
    ('swordplay',            'SWORD_FIGHTING'),
    ('the cast of a javelin','JAVELIN_THROWING'),
    ('the sling',            'SLING_USE');

-- --------------------------------------------------------------------------------------------------
-- 3. WHAT A PEOPLE CAN TEACH
-- --------------------------------------------------------------------------------------------------
--
-- Argued from native_community.made_goods rather than invented. The reedkin's declared goods are reed
-- mats, fibre cordage, woven baskets and fish traps -- four things that are all one craft and one use of
-- it -- so what they can teach is weaving and the fishing it serves. The grovebound work wood.
--
-- A community teaches only what it does. That is the whole rule, and it is why this table is short.

CREATE TABLE community_instruction (
    species_key  VARCHAR(80) NOT NULL REFERENCES cognition_profile(species_key),
    skill_key    VARCHAR(40) NOT NULL REFERENCES skill_definition(skill_key),
    -- What in their own declared way of life makes this theirs to teach. Prose, for the next reader.
    grounds      TEXT NOT NULL,
    PRIMARY KEY (species_key, skill_key)
);

COMMENT ON TABLE community_instruction IS
    '#954 item 4: what each people can teach a Chronicle who works for them. Argued from '
    'native_community.made_goods -- a community teaches only what it actually does.';

INSERT INTO community_instruction (species_key, skill_key, grounds) VALUES
    ('reedkin', 'WEAVING',
     'Their declared made_goods are reed mats, fibre cordage and woven baskets: three forms of one craft, '
     'worked daily and in company. Nobody has to be told what a weaver knows.'),
    ('reedkin', 'FISHING',
     'The fourth of their made_goods is the fish trap, and a people who make traps for a living know the '
     'water they set them in. The trap is the method their instruction is about.'),
    ('reedkin', 'MATERIAL_PROCESSING',
     'Reed and fibre do not arrive as cordage. The retting and stripping that precede every one of their '
     'goods is work they do before the weaving, and so is theirs to show.'),
    ('grovebound', 'CARVING',
     'A people of the wood, settled among standing timber and working it. What they can show is the grain '
     'and how it answers a blade.'),
    ('grovebound', 'LOGGING',
     'Living by timber means taking it: which stem, which season, and how it is brought down without '
     'ruining the stand or the feller.'),
    ('grovebound', 'FORAGING',
     'Settled in a wood and fed by it. The season of each thing that grows there is ordinary knowledge '
     'among them and hard-won alone.');

-- --------------------------------------------------------------------------------------------------
-- 4. THE GUARDS
-- --------------------------------------------------------------------------------------------------
--
-- A check that cannot fail is a check that lies, so each of these has been broken deliberately and shown
-- to raise by name before this migration was committed.

DO $$
DECLARE
    bad TEXT;
    n   INTEGER;
BEGIN
    -- NO GUARD HERE THAT A SUBJECT NAMES A SUPPORTED SKILL, and the absence is deliberate. I wrote one,
    -- then tried to break it and could not: all 39 rows of skill_definition carry aptitude support, and
    -- the suite already refuses a skill without it (SkillCatalogueIntegrationTest
    -- .everySkillIsSupportedAndTheWeightsAreShares). With the foreign key refusing an unknown key and that
    -- test refusing an unsupported one, there was no state left for the check to catch. A check that
    -- cannot fail is a check that lies about what is being held, so it is gone rather than kept for the
    -- look of it. The three below were each broken and each raised.

    -- (c) Only a people a Chronicle can actually work for may teach. Instruction is reached by working
    --     for them, so a row against a species with no working relationship is a row nothing can use --
    --     exactly the dead catalogue token this project refuses to add.
    SELECT string_agg(DISTINCT i.species_key, ', ') INTO bad
      FROM community_instruction i
      JOIN cognition_profile c ON c.species_key = i.species_key
     WHERE NOT c.working_relationship_eligible OR NOT c.settlement_capable;
    IF bad IS NOT NULL THEN
        RAISE EXCEPTION 'V514: a Chronicle cannot work for these peoples, so they can teach nothing: %', bad;
    END IF;

    -- (d) No phrase may be a substring of another phrase that names a DIFFERENT discipline. The matcher
    --     takes the longest phrase, so a shorter one inside a longer one is harmless -- but only when
    --     they agree. When they disagree, the shorter can never win and the catalogue is lying about it.
    --     This is the shadowing defect this project has now found in four separate matchers.
    SELECT string_agg(DISTINCT a.phrase || ' (' || a.skill_key || ') is inside ' || b.phrase
                               || ' (' || b.skill_key || ')', ', ') INTO bad
      FROM study_subject a
      JOIN study_subject b ON b.phrase <> a.phrase AND position(a.phrase IN b.phrase) > 0
     WHERE a.skill_key <> b.skill_key;
    IF bad IS NOT NULL THEN
        RAISE EXCEPTION 'V514: a subject that can never win, because a longer one holding it names '
                        'another discipline: %', bad;
    END IF;

    -- (e) And every discipline a page can be about must be one a Chronicle could go on to practise, or
    --     the preparation is for an act that does not exist. activity_impact and material_process are the
    --     two places a skill is reached from; a skill in neither is unreachable.
    SELECT string_agg(DISTINCT s.skill_key, ', ') INTO bad
      FROM study_subject s
     WHERE NOT EXISTS (SELECT 1 FROM activity_impact ai WHERE ai.skill_key = s.skill_key)
       AND NOT EXISTS (SELECT 1 FROM material_process mp WHERE mp.skill_key = s.skill_key)
       AND NOT EXISTS (SELECT 1 FROM weapon_profile wp WHERE wp.combat_skill_key = s.skill_key);
    IF bad IS NOT NULL THEN
        RAISE EXCEPTION 'V514: nothing in the game reaches these disciplines, so a page about them '
                        'prepares for an act that cannot be performed: %', bad;
    END IF;

    SELECT count(*) INTO n FROM study_subject;
    RAISE NOTICE 'V514: OK -- % subjects a page can be about, % disciplines, % taught by a people',
        n, (SELECT count(DISTINCT skill_key) FROM study_subject),
        (SELECT count(*) FROM community_instruction);
END $$;
