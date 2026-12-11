-- #1130 — GATHERING FALLEN BRANCHES TRAINED LOGGING, AND LOGGING BECAME THE BEST SKILL OF A CHRONICLE
-- WHO HAD NEVER FELLED A TREE.
--
-- Chronicle 60 reached 4.63% LOGGING over twelve practice events and three hundred minutes, every one of
-- them `gather four dry branches` and the like, narrated as picking fuel up off the forest floor. A
-- read-only count of FELL_TREE actions for that Chronicle returned zero. Logging was its highest skill.
--
-- V472 assigned LOGGING to the group FELL_TREE, COPPICE, GATHER_BRANCHES, CLEAR_LAND -- grouped by what the
-- act yields rather than by what the hands do. Every other collecting intent in that table is mapped by
-- METHOD: GATHER_BERRIES, GATHER_FIBER, GATHER_PLANT, FORAGE_GROUND, RAID_HIVE, RAID_NEST and
-- COLLECT_INSECTS all train FORAGING. GATHER_BRANCHES was the lone outlier, and wood was the only reason.
--
-- Stooping for deadfall is foraging. Felling and coppicing are logging, and they keep it.
-- ============================================================================================

UPDATE activity_impact SET skill_key = 'FORAGING' WHERE intent_key = 'GATHER_BRANCHES';

-- ============================================================================================
-- THE EXPERIENCE ALREADY AWARDED. 129 events across eleven Chronicles, 3,225 minutes, 0.368508 of
-- proficiency, measured on the reporting save before this was written.
--
-- THE EVIDENCE IS NOT REWRITTEN. V472 put a trigger on chronicle_skill_practice_event that refuses every
-- UPDATE and DELETE -- "skill practice evidence is immutable" -- and it is right to. Those rows are a true
-- record: LOGGING really was what the game credited at that moment, with the proficiency_before it really
-- had. The first cut of this migration tried to re-point them to FORAGING and was stopped by that
-- trigger, which is the invariant doing exactly its job. So the events stand, and the correction is
-- recorded beside them as its own fact.
--
-- TRANSPLANTED, NOT RECOMPUTED, and the difference matters. A practice gain is
-- BASE_GAIN * headroom * novelty * effort * demand * fit * prepared, and four of those six read the
-- Chronicle's state AT THE MOMENT of the act -- so what FORAGING would have earned had the mapping been
-- right from the start is not recoverable from any record that exists. What IS recorded, on every event,
-- is the exact gain it awarded: proficiency_before and proficiency_after. Each event's own gain therefore
-- moves, whole, from the skill that should not have had it to the skill that should. Nothing is invented
-- and nothing is lost. Re-deriving the curve in SQL would have been a second implementation of a formula
-- that lives in Java, drifting from it the first time either changed: arithmetic the records can prove,
-- against a guess in an accountant's coat.
--
-- Measured consequence: Chronicle 60's LOGGING lands on exactly 0.000000, because all twelve of its
-- logging events were branch-gathering. Two Chronicles keep a genuine remainder from real felling
-- (0.001674 and 0.004000), and that remainder is untouched.
-- ============================================================================================

CREATE TABLE IF NOT EXISTS skill_credit_correction (
    chronicle_id   UUID        NOT NULL REFERENCES chronicle(id),
    from_skill     VARCHAR(40) NOT NULL REFERENCES skill_definition(skill_key),
    to_skill       VARCHAR(40) NOT NULL REFERENCES skill_definition(skill_key),
    intent_key     VARCHAR(60) NOT NULL,
    events_moved   INTEGER     NOT NULL CHECK (events_moved > 0),
    minutes_moved  INTEGER     NOT NULL CHECK (minutes_moved >= 0),
    gain_moved     REAL        NOT NULL CHECK (gain_moved >= 0),
    corrected_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    reason         TEXT        NOT NULL,
    PRIMARY KEY (chronicle_id, from_skill, to_skill, intent_key)
);

COMMENT ON TABLE skill_credit_correction IS
    'Credit moved from one discipline to another after a mapping was found wrong (#1130). The practice '
    'events themselves are immutable evidence of what was awarded at the time; this records what was '
    'afterwards decided about it, and is what makes such a correction idempotent.';

-- ONLY THE CORRECTIONS THIS RUN ACTUALLY RECORDED drive the adjustment, captured with RETURNING.
--
-- The first cut of this selected "corrections written in the last minute" instead, and was not idempotent:
-- on a second run the INSERT did nothing, as intended, but the rows it had written sixty seconds earlier
-- still satisfied the time window, so the same gain was credited twice -- Chronicle 60's foraging went from
-- 0.071345 to 0.117684 and its event count from 19 to 31. A clock is not a record of what happened; the
-- INSERT's own output is.
CREATE TEMPORARY TABLE corrections_made_now AS
WITH candidates AS (
    SELECT e.chronicle_id,
           count(*)                                        AS events_moved,
           sum(e.exposure_minutes)                         AS minutes_moved,
           sum(e.proficiency_after - e.proficiency_before)  AS gain_moved
      FROM chronicle_skill_practice_event e
      JOIN chronicle_action a ON a.id = e.action_id
     WHERE e.skill_key = 'LOGGING'
       AND a.intent_type = 'GATHER_BRANCHES'
     GROUP BY e.chronicle_id
), recorded AS (
    INSERT INTO skill_credit_correction (chronicle_id, from_skill, to_skill, intent_key,
                                         events_moved, minutes_moved, gain_moved, reason)
    SELECT c.chronicle_id, 'LOGGING', 'FORAGING', 'GATHER_BRANCHES',
           c.events_moved, c.minutes_moved, c.gain_moved,
           'Picking fallen branches off the ground was mapped to LOGGING by what it yields rather than by '
        || 'what the hands do, so fuel-gathering trained timber work (#1130).'
      FROM candidates c
    ON CONFLICT (chronicle_id, from_skill, to_skill, intent_key) DO NOTHING
    RETURNING chronicle_id, events_moved, minutes_moved, gain_moved
)
SELECT * FROM recorded;

-- What the foraging sheet gains. Upserted, because a Chronicle may have gathered branches and never once
-- picked a berry, and so may have no FORAGING row at all to add to.
INSERT INTO chronicle_skill_practice (chronicle_id, skill_key, proficiency, practice_events,
                                      practised_minutes, last_practised_at)
SELECT c.chronicle_id, 'FORAGING', LEAST(1.0, c.gain_moved), c.events_moved, c.minutes_moved, now()
  FROM corrections_made_now c
ON CONFLICT (chronicle_id, skill_key) DO UPDATE
   SET proficiency       = LEAST(1.0, chronicle_skill_practice.proficiency + EXCLUDED.proficiency),
       practice_events   = chronicle_skill_practice.practice_events + EXCLUDED.practice_events,
       practised_minutes = chronicle_skill_practice.practised_minutes + EXCLUDED.practised_minutes;

-- And what the logging sheet gives up. GREATEST(0, ...) because proficiency is a real: summing a dozen
-- float4 gains and subtracting them can leave a few billionths behind, and a skill sheet should not show a
-- Chronicle as a 0.0000001% logger for the rest of its life.
UPDATE chronicle_skill_practice p
   SET proficiency       = GREATEST(0, p.proficiency - c.gain_moved),
       practice_events   = GREATEST(0, p.practice_events - c.events_moved),
       practised_minutes = GREATEST(0, p.practised_minutes - c.minutes_moved)
  FROM corrections_made_now c
 WHERE p.chronicle_id = c.chronicle_id AND p.skill_key = 'LOGGING';

-- A logging row with nothing left in it is not a skill at zero, it is a skill never practised, and the
-- sheet should not list it.
DELETE FROM chronicle_skill_practice
 WHERE skill_key = 'LOGGING' AND practice_events = 0 AND proficiency < 0.000001;

-- APTITUDES ARE LEFT WHERE THEY ARE, deliberately, and this is the decision the ticket asked for in
-- writing. Each event recorded aptitude_shares computed from LOGGING's catalogued supporters; FORAGING's
-- supporters are a different set with different weights, so there is no honest way to restate a share that
-- was never calculated. What those shares credited was the physical work of carrying armfuls of deadfall,
-- which the Chronicle really did do. Future events take FORAGING's supporters through the corrected
-- mapping above, which is the half of this that is recoverable.
-- ============================================================================================

DO $$
DECLARE mapped TEXT; negative INT; unearned INT; moved NUMERIC;
BEGIN
    SELECT skill_key INTO mapped FROM activity_impact WHERE intent_key = 'GATHER_BRANCHES';
    IF mapped IS DISTINCT FROM 'FORAGING' THEN
        RAISE EXCEPTION 'V518: gathering fallen branches still trains %', mapped;
    END IF;

    SELECT count(*) INTO negative FROM chronicle_skill_practice
     WHERE proficiency < 0 OR practice_events < 0 OR practised_minutes < 0;
    IF negative > 0 THEN
        RAISE EXCEPTION 'V518: % practice row(s) went negative -- the transplant took more than was there', negative;
    END IF;

    -- Nobody is left a logger purely on deadfall: every remaining LOGGING row must have logging practice
    -- behind it, and that practice must not be branch-gathering.
    SELECT count(*) INTO unearned FROM chronicle_skill_practice p
     WHERE p.skill_key = 'LOGGING'
       AND NOT EXISTS (SELECT 1 FROM chronicle_skill_practice_event e
                        JOIN chronicle_action a ON a.id = e.action_id
                       WHERE e.chronicle_id = p.chronicle_id AND e.skill_key = 'LOGGING'
                         AND a.intent_type <> 'GATHER_BRANCHES');
    IF unearned > 0 THEN
        RAISE EXCEPTION 'V518: % Chronicle(s) still hold logging with no timber work behind it', unearned;
    END IF;

    SELECT COALESCE(sum(gain_moved), 0) INTO moved FROM skill_credit_correction
     WHERE intent_key = 'GATHER_BRANCHES';
    RAISE NOTICE 'V518: % of proficiency moved from logging to foraging', moved;
END $$;
