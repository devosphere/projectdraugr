-- =====================================================================================================
-- #954 item 3 — PHYSICAL-DEMAND WEIGHTING: heavy hammering must credit more strength than fine finishing.
--
-- V472 layered 38 skills over the seven aptitudes and split each practice gain among an aptitude's
-- CATALOGUED weights, which are per-SKILL and therefore the same every time that skill is practised. So
-- FORGING credited strength and dexterity in one fixed ratio whether the act was sledging a billet flat or
-- chasing a line into finished bronze. #954 asks for the difference.
--
-- WHAT IT IS NOT READ FROM: labor_energy. difficultyOf already consumes that number as DIFFICULTY, and its
-- own comment makes the argument against reusing a figure — "counting a long easy haul as hard work would
-- pay twice for the same hour". A second helping of labor_energy would be the same mistake.
--
-- WHAT IT IS READ FROM: what the act actually asked of the body, which the catalogue has already said
-- twice over and nothing had put together.
--
--   material_process.tool_class    STRIKING, AXE or CUTTING — a hammer, an axe, or a blade
--   activity_impact.capability_domain   LOAD, FINE_MOTOR, AIM, ATTENTION, LOCOMOTION, INSIGHT, KNOWLEDGE
--
-- The process beats the intent where there is one, which is the same precedence difficultyOf uses and for
-- the same reason: PROCESS_MATERIAL alone stands behind a hundred and ninety-three processes, so the
-- intent's own card cannot tell any of them apart.
--
-- THIS TABLE IS THE MISSING JOIN: which faculty a class of tool exercises. Three rows, because three is
-- how many tool classes the CHECK on material_process allows — and a FK to aptitude.evidence_domain, so a
-- row here can only name a faculty that exists.
-- =====================================================================================================

CREATE TABLE tool_class_exertion (
    tool_class      VARCHAR(20) PRIMARY KEY,
    evidence_domain VARCHAR(20) NOT NULL REFERENCES aptitude (evidence_domain),
    notes           TEXT        NOT NULL,
    CONSTRAINT tool_class_exertion_needs_a_reason CHECK (length(btrim(notes)) >= 40)
);

COMMENT ON TABLE tool_class_exertion IS
    'Which faculty a class of tool asks of the body (#954). Read when a catalogued process runs, so the '
    'same skill credits strength for heavy work and dexterity for fine work.';

INSERT INTO tool_class_exertion (tool_class, evidence_domain, notes) VALUES
 ('STRIKING', 'LOAD',
  'A hammer, a maul, a pounding stone. The work is force delivered again and again, and what it builds is '
  || 'the back and the shoulder rather than the fingers.'),
 ('AXE', 'LOAD',
  'Felling, splitting and hewing. Swung with the whole body and the weight of the head doing the work; the '
  || 'aim matters, but what tires and what strengthens is the trunk.'),
 ('CUTTING', 'FINE_MOTOR',
  'A knife, a blade, a graver. Controlled pressure along a line, where the hand decides the result and the '
  || 'arm only holds it steady.');

-- The three the CHECK allows are all named, so no process with a tool falls through to its intent's card
-- by accident. Held as a guard rather than a comment: a fourth tool class added later must name a faculty.
DO $$
DECLARE missing TEXT;
BEGIN
    SELECT string_agg(DISTINCT mp.tool_class, ', ')
      INTO missing
      FROM material_process mp
     WHERE mp.tool_class IS NOT NULL
       AND NOT EXISTS (SELECT 1 FROM tool_class_exertion t WHERE t.tool_class = mp.tool_class);
    IF missing IS NOT NULL THEN
        RAISE EXCEPTION 'V503: these tool classes are used by processes and name no faculty: %', missing;
    END IF;
END $$;
