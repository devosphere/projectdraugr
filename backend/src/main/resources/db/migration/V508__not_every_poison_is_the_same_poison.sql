-- #952 — SUBSTANCE-SPECIFIC POISON SUSCEPTIBILITY AND EXPOSURE HISTORY.
--
-- Today the whole world's toxicology is two booleans: flora_definition.is_poisonous and
-- wildlife_species.toxic. Five things carry them — death cap, fly agaric, common toad, fire salamander,
-- great crested newt — and the catalogue says the same word about all five.
--
-- It is not the same word. A death cap is amatoxin: delayed, irreversible, and a body NEVER learns to take
-- it; what repetition buys is a dead liver. Fly agaric is muscimol and ibotenic acid: violent, frightening,
-- and survivable, and a body that has had it does meet it better. A boolean cannot hold that difference, so
-- the game cannot either — eat either one and the same twelve points of illness arrive.
--
-- The ticket's own constraint is exactly this: "define dose, recovery, and bounds so repeatedly consuming
-- poison does not universally grant resistance." Tolerance must be a property OF THE SUBSTANCE, declared by
-- the substance, and refused where the substance does not allow it.
--
-- WHAT THIS MIGRATION ADDS
--   toxin_kind               the substance, and its rules: dose, how it clears, whether a body can learn it
--   flora/fauna -> toxin_key every poisonous thing must now NAME what is in it
--   chronicle_toxin_exposure what this Chronicle has met, how often, what it learned, what it still carries
--
-- Nothing here is in the Body HUD: both new metrics are hidden, which is what #952 asks for. A Chronicle
-- finds out it is becoming hardened to something the way a person does — by meeting it again.

-- ---------------------------------------------------------------------------------------------------------
-- 1. The substance.
-- ---------------------------------------------------------------------------------------------------------
CREATE TABLE toxin_kind (
    toxin_key          VARCHAR(50) PRIMARY KEY,
    display_name       VARCHAR(80) NOT NULL,
    -- What one ordinary dose does to illness_severity before any tolerance is applied.
    severity_per_dose  SMALLINT    NOT NULL,
    -- Can a body learn to take this at all? The whole point of the column: for most real poisons it is FALSE.
    builds_tolerance   BOOLEAN     NOT NULL,
    -- How far that learning can go, as a fraction of the dose it can blunt. Must be zero when it cannot learn.
    tolerance_ceiling  REAL        NOT NULL DEFAULT 0,
    -- What one dose adds to lasting harm that never goes away. Zero for anything a body simply recovers from.
    lasting_harm_per_dose REAL     NOT NULL DEFAULT 0,
    -- How long a single dose takes to pass through, in hours.
    clears_after_hours SMALLINT    NOT NULL,
    notes              TEXT        NOT NULL,

    CONSTRAINT toxin_dose_is_real          CHECK (severity_per_dose > 0 AND severity_per_dose <= 100),
    CONSTRAINT toxin_clears_eventually     CHECK (clears_after_hours > 0 AND clears_after_hours <= 720),
    CONSTRAINT toxin_ceiling_in_range      CHECK (tolerance_ceiling >= 0 AND tolerance_ceiling <= 0.75),
    CONSTRAINT toxin_harm_in_range         CHECK (lasting_harm_per_dose >= 0 AND lasting_harm_per_dose <= 1),
    -- THE RULE THE TICKET ASKS FOR, ENFORCED BY THE DATABASE: a substance that does not build tolerance
    -- cannot declare a ceiling for one, and a substance that does must declare a ceiling above zero. There
    -- is no way to write a row that claims both or neither.
    CONSTRAINT toxin_tolerance_is_one_answer CHECK (
        (builds_tolerance AND tolerance_ceiling > 0) OR (NOT builds_tolerance AND tolerance_ceiling = 0)),
    CONSTRAINT toxin_needs_a_reason        CHECK (length(btrim(notes)) >= 40)
);

COMMENT ON TABLE toxin_kind IS
    'What is actually in a poisonous thing (#952). Replaces the single is_poisonous/toxic boolean as the '
    'answer to "what will this do to me": dose, how long it takes to pass, whether a body can learn to take '
    'it, and what it leaves behind for good. Tolerance is a property of the substance, never of the eater.';

INSERT INTO toxin_kind (toxin_key, display_name, severity_per_dose, builds_tolerance, tolerance_ceiling,
                        lasting_harm_per_dose, clears_after_hours, notes) VALUES
 ('AMATOXIN', 'amatoxin', 55, FALSE, 0, 0.34, 240,
  'The death cap. Quiet for half a day, then the liver, and there is no learning it: a body that has met it '
  'once is worse at meeting it, not better. The lasting harm is the point of the substance.'),
 ('MUSCIMOL', 'muscimol and ibotenic acid', 22, TRUE, 0.45, 0, 18,
  'Fly agaric. Violent, frightening and survivable, and genuinely the case where repetition helps: a body '
  'that has had it does meet it better. The one substance here that earns a tolerance.'),
 ('BUFOTOXIN', 'bufotoxin', 26, TRUE, 0.20, 0.02, 30,
  'Toad skin. A cardiac glycoside, so the heart takes it rather than the gut. A little hardening is real but '
  'it is slight, and each dose leaves a trace that does not clear.'),
 ('SAMANDARIN', 'samandarin', 30, FALSE, 0, 0.05, 36,
  'Fire salamander. A neurotoxic alkaloid from the skin glands. Nothing about meeting it twice makes it '
  'easier, and the nerves keep a little of each meeting.'),
 ('TETRODOTOXIN', 'tetrodotoxin', 48, FALSE, 0, 0.08, 48,
  'The crested newt. Blocks the nerve outright. There is no dose a body gets used to — the margin between '
  'feeling it and not breathing is the whole danger, and it does not widen with practice.');

-- ---------------------------------------------------------------------------------------------------------
-- 2. Every poisonous thing must now name what is in it.
-- ---------------------------------------------------------------------------------------------------------
ALTER TABLE flora_definition  ADD COLUMN toxin_key VARCHAR(50) REFERENCES toxin_kind(toxin_key);
ALTER TABLE wildlife_species  ADD COLUMN toxin_key VARCHAR(50) REFERENCES toxin_kind(toxin_key);

UPDATE flora_definition SET toxin_key = 'AMATOXIN'     WHERE flora_key = 'death_cap';
UPDATE flora_definition SET toxin_key = 'MUSCIMOL'     WHERE flora_key = 'fly_agaric';
UPDATE wildlife_species SET toxin_key = 'BUFOTOXIN'    WHERE species_key = 'common_toad';
UPDATE wildlife_species SET toxin_key = 'SAMANDARIN'   WHERE species_key = 'fire_salamander';
UPDATE wildlife_species SET toxin_key = 'TETRODOTOXIN' WHERE species_key = 'great_crested_newt';

-- The boolean and the substance are now two readers of one question, so they are held together: a thing is
-- poisonous if and only if it names a toxin. Without this a later migration could set is_poisonous on
-- something and leave the substance null, and the code would have to invent an answer — which is the exact
-- defect this change exists to remove.
ALTER TABLE flora_definition ADD CONSTRAINT flora_poison_names_its_substance
    CHECK (is_poisonous = (toxin_key IS NOT NULL));
ALTER TABLE wildlife_species ADD CONSTRAINT fauna_poison_names_its_substance
    CHECK (toxic = (toxin_key IS NOT NULL));

-- ---------------------------------------------------------------------------------------------------------
-- 3. What this Chronicle has met.
-- ---------------------------------------------------------------------------------------------------------
CREATE TABLE chronicle_toxin_exposure (
    chronicle_id  UUID        NOT NULL REFERENCES chronicle(id) ON DELETE CASCADE,
    toxin_key     VARCHAR(50) NOT NULL REFERENCES toxin_kind(toxin_key),
    times_met     SMALLINT    NOT NULL DEFAULT 0,
    last_met_at   TIMESTAMPTZ,
    -- What this body has learned, bounded by what the SUBSTANCE allows. Never rises for a toxin that
    -- declares builds_tolerance FALSE; the Java keeps it to the kind's ceiling and this keeps it sane.
    tolerance     REAL        NOT NULL DEFAULT 0,
    -- What it keeps. This does not come back down.
    lasting_harm  REAL        NOT NULL DEFAULT 0,
    PRIMARY KEY (chronicle_id, toxin_key),
    CONSTRAINT exposure_tolerance_in_range CHECK (tolerance >= 0 AND tolerance <= 0.75),
    CONSTRAINT exposure_harm_in_range      CHECK (lasting_harm >= 0 AND lasting_harm <= 1),
    CONSTRAINT exposure_counted_when_met   CHECK ((times_met = 0) = (last_met_at IS NULL))
);

COMMENT ON TABLE chronicle_toxin_exposure IS
    'One row per substance this Chronicle has actually met (#952). Absent means never met, which is why a '
    'row is written on first exposure rather than seeded for all five. Hidden from the Body HUD on purpose.';

-- ---------------------------------------------------------------------------------------------------------
-- 4. The two hidden metrics, so the causal ledger can say why either moved.
--
-- THESE TWO ARE ACCOUNTED FOR WITH CausalMetricService.recordApplied, NEVER WITH move().
--
-- Every other tracked metric lives in chronicle_capability_adaptation, which holds exactly one row per
-- Chronicle, and move() is built on that: it reads `SELECT <column> FROM <table> WHERE chronicle_id = ?`,
-- takes the first row, and writes back with `UPDATE <table> SET <column> = ? WHERE chronicle_id = ?`.
--
-- chronicle_toxin_exposure is keyed on (chronicle_id, toxin_key). Handing it to move() would read ONE
-- substance's number, add the delta meant for a different substance, and write the result to EVERY
-- substance that Chronicle has ever met — silently, because each statement is individually valid. So the
-- column write belongs to the service that knows which substance it is talking about, and recordApplied
-- (which writes the ledger row and touches no column, exactly for this case) does the accounting.
-- ---------------------------------------------------------------------------------------------------------
INSERT INTO metric_subject (metric_key, display_name, source_table, source_column, hidden, felt_step,
                            slips_per_idle_week, notes) VALUES
 ('TOXIN_TOLERANCE', 'how well you take a thing that once laid you out', 'chronicle_toxin_exposure',
  'tolerance', TRUE, 0.08, 0,
  'Only moves for a substance that allows it, and only as far as that substance allows. Does not slip with '
  'idleness: what a body has learned about a poison it keeps, because the learning is physiological.'),
 ('TOXIN_HARM', 'what a poison left behind', 'chronicle_toxin_exposure', 'lasting_harm', TRUE, 0.06, 0,
  'Accrues and never clears. This is the counterweight to tolerance and the reason eating a death cap twice '
  'is worse than once rather than easier: the harm is cumulative where the learning is not permitted.');

-- ---------------------------------------------------------------------------------------------------------
-- GUARDS. Each of these has been deliberately broken and shown to fail.
-- ---------------------------------------------------------------------------------------------------------
DO $$
DECLARE orphans INT;
BEGIN
    -- (1) Nothing poisonous may be left without a substance, in either kingdom.
    SELECT (SELECT count(*) FROM flora_definition WHERE is_poisonous AND toxin_key IS NULL)
         + (SELECT count(*) FROM wildlife_species WHERE toxic AND toxin_key IS NULL) INTO orphans;
    IF orphans > 0 THEN
        RAISE EXCEPTION 'V508: % poisonous catalogue entries do not say what is in them', orphans;
    END IF;
END $$;

DO $$
DECLARE bad INT;
BEGIN
    -- (2) THE TICKET'S OWN RULE. Repeatedly consuming poison must not universally grant resistance, so most
    -- of what is catalogued must refuse it outright. If every substance here built tolerance, the column
    -- would be decoration and this migration would have changed nothing.
    SELECT count(*) INTO bad FROM toxin_kind WHERE builds_tolerance;
    IF bad * 2 > (SELECT count(*) FROM toxin_kind) THEN
        RAISE EXCEPTION 'V508: % of % toxins build tolerance; resistance has become the default',
            bad, (SELECT count(*) FROM toxin_kind);
    END IF;

    -- (3) And the hardest case must be the hard case: the death cap in particular may never be learned, and
    -- must leave something behind. Pinned by name because it is the substance the rule exists for.
    SELECT count(*) INTO bad FROM toxin_kind
     WHERE toxin_key = 'AMATOXIN' AND (builds_tolerance OR lasting_harm_per_dose <= 0);
    IF bad > 0 THEN
        RAISE EXCEPTION 'V508: amatoxin is catalogued as survivable with practice';
    END IF;
END $$;

DO $$
DECLARE missing INT;
BEGIN
    -- (4) Both new columns must be tracked by metric_subject, or the causal ledger cannot name what moved
    -- them and they become exactly the kind of untracked number #952 is replacing.
    SELECT count(*) INTO missing FROM (VALUES ('tolerance'), ('lasting_harm')) AS c(col)
     WHERE NOT EXISTS (SELECT 1 FROM metric_subject m
                        WHERE m.source_table = 'chronicle_toxin_exposure' AND m.source_column = c.col);
    IF missing > 0 THEN
        RAISE EXCEPTION 'V508: % of the new exposure columns are not tracked metrics', missing;
    END IF;
END $$;
