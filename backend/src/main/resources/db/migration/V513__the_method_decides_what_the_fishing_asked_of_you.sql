-- =====================================================================================================
-- #954 item 2 — FIVE WAYS TO TAKE A FISH, AND ALL OF THEM EXERCISED THE SAME FACULTIES.
--
-- The ticket: "Fishing methods should use the aptitudes and skills relevant to the actual method", and
-- it asks this to be verified: "that distinct fishing methods use the appropriate skills".
--
-- They did not. FISHING is one skill with one catalogued aptitude mix, and `activity_impact` maps the
-- whole FISH intent to it, so spearing a pike in the shallows, setting a trap in a run, hauling a net
-- and feeling for a take on a hand-line all credited PERCEPTION 0.35 / AIM 0.25 / DEXTERITY 0.20 /
-- KNOWLEDGE 0.20. The method was already known and already written down — V489 records
-- `fishing_attempt.resolved_method` at every one of the six exits — and nothing on the learning side
-- ever asked.
--
-- WHAT THIS DOES NOT DO: split FISHING into five skills. The ticket says "define domain-specific terms
-- before creating overlapping skills", and its own aptitude table lists spear fishing under Aim rather
-- than as a discipline of its own. A netter who picks up a spear should not start from nothing; what
-- differs between the methods is which faculty the work asks of the body, not what is being learned.
-- That is exactly what V503 built for item 3, so this feeds the mechanism that exists rather than
-- adding a second one beside it.
--
-- ----------------------------------------------------------------------------------------------------
-- A DOMAIN THE SKILL DOES NOT DECLARE IS A SILENT NO-OP, which is why this migration is two changes.
--
-- Measured in SkillProgressionService.tiltedShares before writing a row: the tilt lifts the exercised
-- faculty's weight and lowers every other by the SAME fraction, then renormalises. So naming a domain
-- that no supporting aptitude of the skill declares lowers all of them equally and renormalises to
-- EXACTLY the catalogued split. Not an error, not a warning — the row would simply do nothing, and this
-- project has a name for data that declares a capability the code ignores.
--
-- Hauling a seine is real work, so NET belongs to LOAD; but FISHING declared no STRENGTH_ENDURANCE at
-- all, and a NET -> LOAD row alone would have been decoration. The support mix therefore makes room for
-- it, and the DO block at the foot refuses any future method whose demand FISHING cannot feel.
-- =====================================================================================================

-- ----------------------------------------------------------------------------------------------------
-- 1. FISHING CAN FEEL A HAUL.
--
-- The four existing weights are reduced in proportion (each x ~0.9), so the character of the skill is
-- unchanged -- perception first, then aim, then the hands and what is known -- and the tenth that opens
-- up is the hauling the net method really is. The sum stays exactly 1.0, which
-- SkillCatalogueIntegrationTest.everySkillIsSupportedAndTheWeightsAreShares enforces.
-- ----------------------------------------------------------------------------------------------------
UPDATE skill_aptitude_support SET weight = 0.32 WHERE skill_key = 'FISHING' AND aptitude_key = 'PERCEPTION';
UPDATE skill_aptitude_support SET weight = 0.22 WHERE skill_key = 'FISHING' AND aptitude_key = 'AIM';
UPDATE skill_aptitude_support SET weight = 0.18 WHERE skill_key = 'FISHING' AND aptitude_key = 'DEXTERITY';
UPDATE skill_aptitude_support SET weight = 0.18 WHERE skill_key = 'FISHING' AND aptitude_key = 'KNOWLEDGE';
INSERT INTO skill_aptitude_support (skill_key, aptitude_key, weight) VALUES ('FISHING', 'STRENGTH_ENDURANCE', 0.10)
ON CONFLICT (skill_key, aptitude_key) DO UPDATE SET weight = EXCLUDED.weight;

-- ----------------------------------------------------------------------------------------------------
-- 2. WHAT EACH METHOD ASKS OF THE BODY.
--
-- One row per method of the five `fishing_attempt.resolved_method` already allows, so a landed catch,
-- the attempt that landed it and the practice it earned can never disagree about the method.
--
-- Each domain is argued from the APTITUDE'S OWN catalogued note in V472, not chosen to look varied:
--
--   SPEAR      AIM         V472's note on AIM ends "...and spear fishing". The catalogue already said so.
--   LINE       ATTENTION   "Noticing what is there" -- the float, the slack, the take. A hand-line is
--                          waiting made skilful; the strike is timing, not force and not aim.
--   TRAP       KNOWLEDGE   "seasons, precedent" -- a set trap does the catching. The whole of the skill
--                          is in knowing where fish run and when, which is why a trap can be checked by
--                          someone who could not have caught the fish by hand.
--   NET        LOAD        "Force and the ability to keep applying it... hauling". A seine is hauled.
--   BARE_HAND  FINE_MOTOR  "Precise, controlled work of the hands" -- guddling under a bank is grip and
--                          control and nothing else; there is no tool between the hand and the fish.
--
-- These are weights on LEARNING, not on success: which faculty this act developed. Whether the fish
-- came up is decided where it always was, and nothing here can reach the odds.
-- ----------------------------------------------------------------------------------------------------
CREATE TABLE fishing_method_demand (
    resolved_method  VARCHAR(20) PRIMARY KEY
                     CHECK (resolved_method IN ('BARE_HAND','SPEAR','TRAP','LINE','NET')),
    evidence_domain  VARCHAR(24) NOT NULL,
    notes            TEXT        NOT NULL
);

COMMENT ON TABLE fishing_method_demand IS
  '#954 item 2: which faculty each way of taking a fish asks of the body, so practice credits the '
  'aptitude the method actually used. Read by SkillProgressionService.exercisedDomainOf through '
  'fishing_attempt.resolved_method -- one reader, and the method is the one V489 already recorded. '
  'evidence_domain must be a domain some aptitude supporting FISHING declares, or the tilt is a silent '
  'no-op; the guard at the foot of V513 holds that line.';

INSERT INTO fishing_method_demand (resolved_method, evidence_domain, notes) VALUES
 ('SPEAR','AIM',
  'Putting the point where the eye says the fish is, through water that moves it. V472 names spear fishing in AIM''s own note.'),
 ('LINE','ATTENTION',
  'Watching and feeling for the take. A hand-line is patience made skilful; the strike is timing rather than force.'),
 ('TRAP','KNOWLEDGE',
  'Knowing where fish run and in what season. The trap does the catching; the skill is all in the placing.'),
 ('NET','LOAD',
  'Casting and hauling a wet net. The one method whose work is mostly the weight of it.'),
 ('BARE_HAND','FINE_MOTOR',
  'Grip and control with nothing between the hand and the fish.');

-- ----------------------------------------------------------------------------------------------------
-- AND THE TWO WAYS THIS COULD BE DECORATION, REFUSED.
--
-- A migration that only inserts rows proves nothing about whether they are read or readable. These are
-- the two failures that would leave the feature looking delivered while doing nothing.
-- ----------------------------------------------------------------------------------------------------
DO $$
DECLARE
    unfelt   TEXT;
    undeclared TEXT;
    adrift   NUMERIC;
BEGIN
    -- (a) A method whose demand FISHING cannot feel. The tilt only redistributes among the aptitudes the
    --     skill declares, so a domain outside that set renormalises back to the catalogued split and the
    --     row does nothing at all. This is the guard that forced STRENGTH_ENDURANCE into the mix above.
    SELECT string_agg(d.resolved_method || ' -> ' || d.evidence_domain, ', ' ORDER BY d.resolved_method)
      INTO unfelt
      FROM fishing_method_demand d
     WHERE NOT EXISTS (
           SELECT 1 FROM skill_aptitude_support s
             JOIN aptitude a ON a.aptitude_key = s.aptitude_key
            WHERE s.skill_key = 'FISHING' AND a.evidence_domain = d.evidence_domain);
    IF unfelt IS NOT NULL THEN
        RAISE EXCEPTION 'V513: no aptitude supporting FISHING declares these domains, so the tilt would be a silent no-op: %', unfelt;
    END IF;

    -- (b) A method the world can resolve that has no demand declared, which would quietly fall back to
    --     the method-blind intent card -- the very defect this migration exists to remove.
    SELECT string_agg(m, ', ' ORDER BY m) INTO undeclared
      FROM unnest(ARRAY['BARE_HAND','SPEAR','TRAP','LINE','NET']) AS m
     WHERE NOT EXISTS (SELECT 1 FROM fishing_method_demand d WHERE d.resolved_method = m);
    IF undeclared IS NOT NULL THEN
        RAISE EXCEPTION 'V513: fishing_attempt can resolve these methods but no demand is declared for them: %', undeclared;
    END IF;

    -- (c) And the standing share rule still holds after the rebalance, checked here rather than only in
    --     the suite, so a bad edit cannot reach a database at all.
    SELECT abs(sum(weight) - 1.0) INTO adrift FROM skill_aptitude_support WHERE skill_key = 'FISHING';
    IF adrift > 0.0001 THEN
        RAISE EXCEPTION 'V513: FISHING support weights must be shares of one, off by %', adrift;
    END IF;
END $$;
