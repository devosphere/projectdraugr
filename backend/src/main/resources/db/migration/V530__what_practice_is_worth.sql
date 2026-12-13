-- WHAT PRACTICE IS WORTH (#1132, EPIC #1131): one profile per skill, saying what getting better at it changes.
--
-- Proficiency has been recorded, grown and narrated for every skill since #954, and read by almost nothing:
-- weapon drills, the hunt and fire-lighting. Every other skill grows a number that changes no outcome. This
-- table is the shared answer to "what does this skill improve, and by how much at most":
--
--   success_at_mastery    the share of the REMAINING headroom a master gains on a chance or quality (0..0.40).
--                         Headroom, not points: a 0.9 chance becomes at most 0.9 + 0.4*0.1 = 0.94, never 1.
--   energy_at_mastery     the multiplier on ACTIVE effort at full competence (0.60..1). A novice pays 1.0.
--   time_at_mastery       the multiplier on ACTIVE minutes at full competence (0.60..1), with a floor of one
--                         minute, so skilled work is never free or instant.
--   waste_kept_at_mastery how much of the AVOIDABLE loss a master still loses (0.20..1): miscuts, spoiled
--                         batches, bait taken, shattered cores. Never a recipe's indispensable inputs, so skill
--                         cannot make matter: a recipe that needs two hides needs two hides at any competence.
--
-- A metric a skill does not improve is NULL with its reason written beside it, so "not applicable" is a
-- decision on record and not a gap. Between novice and master the curve is SkillCurve.shape: continuous,
-- bounded and front-loaded (the first practice teaches most), read on the competence the action is resolved
-- with -- before that action's own practice is credited.
--
-- wired_by names the child of #1131 that connects the profile to the live resolvers; status says whether it
-- has. A skill added to skill_definition without a profile fails SkillPerformanceProfileCoverageIntegrationTest.
CREATE TABLE skill_performance_profile (
    skill_key              VARCHAR(40) PRIMARY KEY REFERENCES skill_definition(skill_key),
    success_at_mastery     NUMERIC(4,3) CHECK (success_at_mastery > 0 AND success_at_mastery <= 0.40),
    success_na             TEXT,
    energy_at_mastery      NUMERIC(4,3) CHECK (energy_at_mastery >= 0.60 AND energy_at_mastery < 1),
    energy_na              TEXT,
    time_at_mastery        NUMERIC(4,3) CHECK (time_at_mastery >= 0.60 AND time_at_mastery < 1),
    time_na                TEXT,
    waste_kept_at_mastery  NUMERIC(4,3) CHECK (waste_kept_at_mastery >= 0.20 AND waste_kept_at_mastery < 1),
    waste_na               TEXT,
    wired_by               INT NOT NULL CHECK (wired_by BETWEEN 1133 AND 1139),
    status                 VARCHAR(10) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'WIRED')),
    -- A metric is either a number or a reason, never both and never neither.
    CHECK ((success_at_mastery IS NULL) = (success_na IS NOT NULL)),
    CHECK ((energy_at_mastery IS NULL) = (energy_na IS NOT NULL)),
    CHECK ((time_at_mastery IS NULL) = (time_na IS NOT NULL)),
    CHECK ((waste_kept_at_mastery IS NULL) = (waste_na IS NOT NULL)),
    -- And every skill improves SOMETHING: a profile of four reasons is a skill that does nothing.
    CHECK (success_at_mastery IS NOT NULL OR energy_at_mastery IS NOT NULL
           OR time_at_mastery IS NOT NULL OR waste_kept_at_mastery IS NOT NULL)
);
COMMENT ON TABLE skill_performance_profile IS
    '#1132: what competence in each skill changes -- success/quality headroom, active energy, active time, '
    'avoidable waste -- with a written reason for each metric it does not change. Read through SkillCurve.';

-- The reasons used more than once.
-- NO_MATERIAL: the work spends nothing that could be wasted.
-- MELEE_WEAR:  a melee weapon spends no material per blow; its wear is the tool's own condition, read apart.
-- FIGHT_TIME:  a blow takes the time the fight gives it; practice shows in what lands, not a shorter fight.
-- EASY_WORK:   the work costs the body little to begin with; there is no effort for skill to save.
INSERT INTO skill_performance_profile (skill_key, success_at_mastery, success_na, energy_at_mastery, energy_na,
       time_at_mastery, time_na, waste_kept_at_mastery, waste_na, wired_by) VALUES
-- LAND AND LOGISTICS (#1133)
 ('FORAGING',   0.25, NULL, 0.85, NULL, 0.70, NULL, 0.50, NULL, 1133),
 ('LOGGING',    0.15, NULL, 0.75, NULL, 0.70, NULL, 0.60, NULL, 1133),
 ('QUARRYING',  0.15, NULL, 0.75, NULL, 0.70, NULL, 0.60, NULL, 1133),
 ('FARMING',    0.20, NULL, 0.85, NULL, 0.75, NULL, 0.60, NULL, 1133),
 ('HAULING',    NULL, 'A load moves or it does not, and the body and the load decide which; there is no knack to succeed by.',
                0.80, NULL, 0.85, NULL,
                NULL, 'Carrying consumes nothing; a spill belongs to the container, not the carrier.', 1133),
 ('WAYFARING',  0.20, NULL, 0.85, NULL, 0.80, NULL,
                NULL, 'Travel spends no material.', 1133),
-- ANIMALS (#1134)
 ('FISHING',    0.25, NULL, 0.90, NULL, 0.75, NULL, 0.50, NULL, 1134),
 ('HUNTING',    0.25, NULL, 0.85, NULL, 0.80, NULL, 0.50, NULL, 1134),
 ('TRACKING',   0.30, NULL, 0.90, NULL, 0.70, NULL,
                NULL, 'Reading sign spends no material.', 1134),
 ('HUSBANDRY',  0.20, NULL, 0.85, NULL, 0.75, NULL, 0.60, NULL, 1134),
-- MAKING AND BUILDING (#1135)
 ('CARVING',              0.20, NULL, 0.85, NULL, 0.75, NULL, 0.50, NULL, 1135),
 ('CONSTRUCTION',         0.15, NULL, 0.80, NULL, 0.75, NULL, 0.60, NULL, 1135),
 ('FORGING',              0.20, NULL, 0.80, NULL, 0.75, NULL, 0.50, NULL, 1135),
 ('JOINERY',              0.20, NULL, 0.85, NULL, 0.75, NULL, 0.50, NULL, 1135),
 ('KNAPPING',             0.25, NULL, 0.90, NULL, 0.75, NULL, 0.40, NULL, 1135),
 ('MATERIAL_PROCESSING',  0.15, NULL, 0.85, NULL, 0.75, NULL, 0.60, NULL, 1135),
 ('MENDING',              0.20, NULL, 0.85, NULL, 0.70, NULL, 0.50, NULL, 1135),
 ('TAILORING',            0.20, NULL, 0.90, NULL, 0.75, NULL, 0.50, NULL, 1135),
 ('WEAVING',              0.20, NULL, 0.90, NULL, 0.75, NULL, 0.50, NULL, 1135),
-- FOOD AND FIRE (#1136)
 ('BUTCHERY',   0.15, NULL, 0.85, NULL, 0.70, NULL, 0.40, NULL, 1136),
 ('COOKING',    0.20, NULL, NULL, 'Tending food over a fire costs the body little; the time is the fire''s, and skill does not hurry heat.',
                0.85, NULL, 0.50, NULL, 1136),
 ('PRESERVING', 0.20, NULL, 0.90, NULL, 0.80, NULL, 0.50, NULL, 1136),
 ('FIRECRAFT',  0.30, NULL, 0.85, NULL, 0.70, NULL, 0.50, NULL, 1136),
-- COMBAT (#1137): skill shows in what lands and in economy of movement.
 ('ARCHERY',          0.30, NULL, 0.85, NULL, NULL, 'A blow or a shot takes the time the fight gives it; practice shows in what lands, not a shorter fight.', 0.50, NULL, 1137),
 ('JAVELIN_THROWING', 0.30, NULL, 0.85, NULL, NULL, 'A blow or a shot takes the time the fight gives it; practice shows in what lands, not a shorter fight.', 0.50, NULL, 1137),
 ('SLING_USE',        0.30, NULL, 0.85, NULL, NULL, 'A blow or a shot takes the time the fight gives it; practice shows in what lands, not a shorter fight.', 0.50, NULL, 1137),
 ('STONE_THROWING',   0.30, NULL, 0.85, NULL, NULL, 'A blow or a shot takes the time the fight gives it; practice shows in what lands, not a shorter fight.', 0.50, NULL, 1137),
 ('AXE_COMBAT',       0.30, NULL, 0.80, NULL, NULL, 'A blow or a shot takes the time the fight gives it; practice shows in what lands, not a shorter fight.', NULL, 'A melee weapon spends no material per blow; its wear is the tool''s own condition, read apart.', 1137),
 ('CLUB_COMBAT',      0.30, NULL, 0.80, NULL, NULL, 'A blow or a shot takes the time the fight gives it; practice shows in what lands, not a shorter fight.', NULL, 'A melee weapon spends no material per blow; its wear is the tool''s own condition, read apart.', 1137),
 ('KNIFE_COMBAT',     0.30, NULL, 0.85, NULL, NULL, 'A blow or a shot takes the time the fight gives it; practice shows in what lands, not a shorter fight.', NULL, 'A melee weapon spends no material per blow; its wear is the tool''s own condition, read apart.', 1137),
 ('SPEAR_COMBAT',     0.30, NULL, 0.80, NULL, NULL, 'A blow or a shot takes the time the fight gives it; practice shows in what lands, not a shorter fight.', NULL, 'A melee weapon spends no material per blow; its wear is the tool''s own condition, read apart.', 1137),
 ('SWORD_FIGHTING',   0.30, NULL, 0.80, NULL, NULL, 'A blow or a shot takes the time the fight gives it; practice shows in what lands, not a shorter fight.', NULL, 'A melee weapon spends no material per blow; its wear is the tool''s own condition, read apart.', 1137),
-- BODY AND CARE (#1138)
 ('ATHLETICS',  0.15, NULL, 0.75, NULL, 0.80, NULL,
                NULL, 'Moving the body spends no material.', 1138),
 ('HEALING',    0.25, NULL,
                NULL, 'Dressing a wound costs the body little; what skill changes is whether it heals.',
                0.75, NULL, 0.50, NULL, 1138),
-- KNOWLEDGE AND SOCIAL (#1139)
 ('CARTOGRAPHY', 0.25, NULL, NULL, 'Drawing a map costs the body little; there is no effort for skill to save.',
                0.75, NULL, 0.50, NULL, 1139),
 ('LORE',        0.30, NULL, NULL, 'Recalling what is known costs the body nothing.',
                0.75, NULL, NULL, 'Knowing spends no material.', 1139),
 ('OBSERVATION', 0.30, NULL, NULL, 'A look costs the body nothing.',
                NULL, 'A look takes the time it takes; a trained eye sees more in it, not sooner.',
                NULL, 'Looking spends no material.', 1139),
 ('SCRIBING',    0.20, NULL, NULL, 'Writing costs the body little; there is no effort for skill to save.',
                0.70, NULL, 0.50, NULL, 1139),
 ('NEGOTIATION', 0.30, NULL, NULL, 'Talking terms costs the body nothing.',
                0.80, NULL, NULL, 'An exchange spends only what is exchanged, and that is the terms, not waste.', 1139);

-- WHAT A SKILL DID, ON THE RECORD (#1132): one row per metric a profile changed on a resolved action -- the
-- competence read, the baseline and the effective value -- so a developer can see cause and effect for any
-- action id. Not shown on the BODY HUD; raw percentages are not the player's to read.
CREATE TABLE skill_performance_receipt (
    id            BIGSERIAL PRIMARY KEY,
    action_id     UUID,
    chronicle_id  UUID NOT NULL,
    skill_key     VARCHAR(40) NOT NULL REFERENCES skill_definition(skill_key),
    metric        VARCHAR(10) NOT NULL CHECK (metric IN ('SUCCESS', 'ENERGY', 'TIME', 'WASTE')),
    competence    NUMERIC(6,5) NOT NULL CHECK (competence BETWEEN 0 AND 1),
    baseline      NUMERIC(12,4) NOT NULL,
    effective     NUMERIC(12,4) NOT NULL,
    reason        TEXT NOT NULL,
    recorded_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX skill_performance_receipt_action ON skill_performance_receipt (action_id);
-- An idempotent replay of the same action records the same effect once.
CREATE UNIQUE INDEX skill_performance_receipt_once ON skill_performance_receipt (action_id, skill_key, metric)
    WHERE action_id IS NOT NULL;

DO $$
DECLARE missing TEXT;
BEGIN
    SELECT string_agg(d.skill_key, ', ' ORDER BY d.skill_key) INTO missing
      FROM skill_definition d
     WHERE NOT EXISTS (SELECT 1 FROM skill_performance_profile p WHERE p.skill_key = d.skill_key);
    IF missing IS NOT NULL THEN
        RAISE EXCEPTION 'V530: skills with no performance profile: %', missing;
    END IF;
END $$;
