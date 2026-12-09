-- =====================================================================================================
-- #950 — WHAT KEEPS A BODY FROM FALLING ILL.
--
-- #909 gave illness somewhere to go. Before it, sickness only ever rose: every source of it was
-- answerable -- wash, get dry, get warm, vent the hearth, dig a latrine -- and answering every one of
-- them left the Chronicle exactly as sick as before. #909 made a well-kept body mend.
--
-- But howWellKept() reads the body AS IT IS THIS INSTANT. So a Chronicle who has been warm, dry, clean,
-- fed and rested for three months mends at precisely the rate of one who got warm ten minutes ago, and
-- falls ill precisely as readily. Months of looking after yourself bought nothing that outlasted the
-- hour. That is the same gap #951 found in temperature, in the one place it matters most.
--
-- ONE NUMBER, because unlike #951's pair this really is one thing. Cold acclimation and heat
-- acclimation are two adaptations a body can have separately; resistance to sickness is not two.
--
-- IT STARTS AT THE MIDDLE, AND THAT IS THE DIFFERENCE FROM ITS SIBLINGS. Every other metric on this
-- table starts at 0, correctly: a Chronicle arrives having hauled nothing, travelled nowhere and
-- wintered nowhere, so there is nothing yet to have. But a body does not arrive with NO defence against
-- illness and then earn one. It arrives ordinarily well, and what happens afterwards is that care
-- raises it and neglect takes it down. 0.5 is that ordinary body, and the two directions are what the
-- ticket asks be simulated.
--
-- AND IT DOES NOT SLIP WITH IDLENESS -- slips_per_idle_week is 0, where #951's pair are 0.008. This is
-- deliberate and it is the whole shape of the thing. The idle slip exists for capabilities that fade
-- when UNUSED: strength, footwork, aim. Resistance to sickness is not practised, so there is no such
-- thing as neglecting to practise it. What takes it down is named, and every name is in the ticket:
-- being cold, filthy, soaked, starved, sleepless, strained or sick. A Chronicle sitting warm and fed by
-- a fire for a fortnight is not neglecting their health -- they are keeping it -- and a blanket idle
-- decay would have charged them for the fortnight. RECOVERY_READINESS (V474) sets the same precedent at
-- 0 for the same reason.
--
-- =====================================================================================================
-- AND THE FOOD SIDE: "let appropriate meals and drinks support this process through their IMPLEMENTED
-- properties."
--
-- food_nourishment.food_family has been catalogued for every food since V482 and READ BY NOTHING. Not
-- one query in the Java reads it. It is a declared capability the code ignores, which is this project's
-- most reliable source of real defects, and it is also exactly the property this ticket needs: what
-- makes a diet support a body is not only its calories but its BREADTH. A Chronicle living on nothing
-- but roots has eaten; a Chronicle eating roots, fish, greens, nuts and eggs is nourished. Nutrition
-- (#962) already follows energy density over weeks. Nothing followed variety at all.
--
-- chronicle_recent_fare is how variety becomes answerable without a growing log: one row per family per
-- Chronicle, the timestamp of the last time it was eaten, upserted on every meal. At most twenty-three
-- rows a Chronicle, forever. Variety is then the count of distinct families eaten inside a window.
--
-- WHICH IS ALSO WHY REPEATED EATING CANNOT CURE A SICKNESS, as the ticket requires. There is no
-- per-meal immune gain anywhere in this design. Food reaches resistance through two measures that are
-- both deliberately slow and both indifferent to how MANY times you eat: sustained nutrition, which
-- follows weeks, and distinct families, where the tenth helping of the same root counts exactly what
-- the first did -- nothing further. And resistance itself moves the MENDING RATE, never illness.
-- =====================================================================================================

ALTER TABLE chronicle_capability_adaptation
    ADD COLUMN immune_health REAL NOT NULL DEFAULT 0.5 CHECK (immune_health BETWEEN 0 AND 1);

COMMENT ON COLUMN chronicle_capability_adaptation.immune_health IS
    'How well this body resists and throws off sickness, 0..1 (#950). 0.5 on arrival: an ordinary body, '
    'not an undefended one. Raised by sustained care -- warm, dry, clean, fed on a varied diet, watered, '
    'rested, unstrained -- and by coming THROUGH an illness. Lowered by prolonged neglect, by strain, and '
    'by the cost of fighting a sickness while it lasts. Bounded both ways: it eases the pressures toward '
    'illness and quickens mending, and at 1.0 it is still neither immunity nor a cure.';

CREATE TABLE chronicle_recent_fare (
    chronicle_id  UUID        NOT NULL REFERENCES chronicle(id) ON DELETE CASCADE,
    food_family   VARCHAR(40) NOT NULL,
    last_eaten_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (chronicle_id, food_family)
);

COMMENT ON TABLE chronicle_recent_fare IS
    '#950: which families of food this body has had lately, and when. One row per family, upserted on '
    'every meal, so it is bounded by the catalogue rather than by how long the Chronicle lives -- at most '
    'one row per food_family, forever. Exists because food_nourishment.food_family was catalogued for '
    'every food and read by nothing, and because a varied diet is the one thing about eating that a '
    'calorie count cannot express.';
COMMENT ON COLUMN chronicle_recent_fare.last_eaten_at IS
    'Only the LAST time matters. Eating the same family again moves this forward and adds no row, which is '
    'what makes repeated consumption of one food worth no more than eating it once.';

INSERT INTO metric_subject (metric_key, display_name, source_table, source_column, felt_step, slips_per_idle_week, notes) VALUES
 ('IMMUNE_HEALTH', 'how readily you shake off a sickness', 'chronicle_capability_adaptation', 'immune_health', 0.06, 0,
  'Built by being properly kept over days and by recovering from illness rather than by any single meal. '
  || 'Lowered by cold, filth, hunger, thirst, sleeplessness, strain and by sickness itself. Does not slip '
  || 'with idleness, because resistance to illness is not a practised skill: a body kept warm and fed is '
  || 'keeping its health, not neglecting it.');

-- ===================================== THE GUARDS ====================================================

-- The column must be readable as a metric, or it would grow and shrink unseen: never felt, never on the
-- causal ledger. The same guard V505 carries, for the same reason.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM metric_subject
                    WHERE source_table = 'chronicle_capability_adaptation' AND source_column = 'immune_health') THEN
        RAISE EXCEPTION 'V507: immune_health is not a tracked metric and would move unseen';
    END IF;
END $$;

-- VARIETY CANNOT BE COUNTED FROM BLANKS. Every catalogued food must declare a family, or a diet of
-- nothing but family-less foods would read as perfectly varied (zero distinct families counted, and the
-- arithmetic would have to guess what that meant). The column is NOT NULL already; what this refuses is
-- the empty string and whitespace, which NOT NULL does not.
DO $$
DECLARE blank INT;
BEGIN
    SELECT count(*) INTO blank FROM food_nourishment WHERE length(btrim(food_family)) = 0;
    IF blank > 0 THEN
        RAISE EXCEPTION 'V507: % catalogued foods declare no food_family, so dietary variety could not be counted', blank;
    END IF;
END $$;

-- AND A BODY MUST ARRIVE ORDINARILY WELL, which is the one thing about this column a later migration could
-- quietly undo. Every other metric on this table defaults to 0 and is right to; this one must not, because
-- 0 is a body with no defence against sickness at all and every new Chronicle would start there and have
-- to earn its way up to ordinary. That would be invisible: nothing fails, the game is simply harsher than
-- it was designed to be, in a way no test asserts and no player could name.
--
-- Asserted against the live default rather than against the DDL text above, so ALTER COLUMN SET DEFAULT in
-- some future migration is caught here too and not only a careless edit to this file.
DO $$
DECLARE arrives REAL;
BEGIN
    SELECT column_default::REAL INTO arrives FROM information_schema.columns
     WHERE table_name = 'chronicle_capability_adaptation' AND column_name = 'immune_health';
    IF arrives IS NULL OR arrives <= 0 OR arrives >= 1 THEN
        RAISE EXCEPTION 'V507: immune_health defaults to %, so a Chronicle would arrive with no defence to lose '
                        'or nothing left to build', COALESCE(arrives::TEXT, 'nothing');
    END IF;
END $$;
