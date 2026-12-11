-- #988 — the interpreter may name an ACT the game owns, and the receipt says so.
--
-- WHAT WAS WRONG. `ProcedureInterpreter` is scoped to `material_process` keys. Its prompt and its output format
-- cannot express listening, observing, a body check, or a stocktake of what is worn and carried — so an
-- AI-enabled Chronicle whose plain English missed the keyword table reached the flat witness line for an act the
-- game implements in full. #988's own report names eight paragraphs of ordinary language; measured on the
-- shipped classifier, two of them still resolved UNKNOWN:
--
--     check what clothing and belongings I have   -> UNKNOWN   (`check my belongings` worked)
--     assess the terrain for hazards              -> UNKNOWN   (`is this a good place to camp` worked)
--
-- and the word "terrain" reached nothing anywhere in the game. Adding the next synonym closes one phrasing.
-- There is always a next phrasing, and that is what a reader is for.
--
-- WHY THIS IS ONLY TWO REASON CODES. The reading itself is a Java concern: `IntentReader` names ONE act from a
-- list the dispatcher offered it, and the dispatcher then runs that act through every gate it always ran. What
-- the database has to carry is the part #988 asks for by name — "Record whether interpretation was invoked, the
-- mapping proposed, and the execution verdict so AI-enabled narration cannot be mistaken for AI interpretation."
-- Chronicle 53 had AI narration in `chronicle_action_narration` and ZERO rows in `ai_procedure_receipt`, and the
-- two could not be told apart from outside. A reading now leaves a row whether or not it produced an act.
--
--   * FILLED_A_VOID — the deterministic classifier had no answer, the reader named an act, and that act was run.
--     ACCEPTED: the proposal became the action. The act's own prerequisites still decided whether it SUCCEEDED.
--   * NO_READING   — the reader was asked and gave nothing usable: NONE, a blank, a name the game does not own,
--     more than one act, or a confidence under the bar. REJECTED, candidate_key 'NONE'. The Chronicle gets
--     exactly the answer it would have got with AI off, and the row records that the model was consulted.
--
-- NOT ADDED, DELIBERATELY: a code for overruling a keyword answer. The reader is asked only where the classifier
-- had nothing, so it can never take an act away from a request the game already understood. Overruling a
-- CONFIDENT wrong match is the other half of #988 and needs `classify()` to report WHICH keyword won and where
-- in the sentence it matched — a refactor of its own, with no failing case left to point at: the three
-- misroutings in the original report were fixed deterministically by #1037 and #1011.

ALTER TABLE ai_procedure_receipt DROP CONSTRAINT ai_procedure_receipt_reason_code_check;
ALTER TABLE ai_procedure_receipt ADD CONSTRAINT ai_procedure_receipt_reason_code_check
    CHECK (reason_code IN ('RAN', 'REFUSED_BY_THE_WORLD', 'NO_SUCH_PROCESS', 'NOT_SURE_ENOUGH',
                           'CITED_WHAT_IS_NOT_THERE', 'FILLED_A_VOID', 'NO_READING'));

COMMENT ON COLUMN ai_procedure_receipt.reason_code IS
  '#37/#673/#988: why the world answered as it did. RAN and REFUSED_BY_THE_WORLD are the deterministic side''s '
  'verdict on a composed step that was attempted; NO_SUCH_PROCESS and NOT_SURE_ENOUGH throw a process plan out '
  'before it runs; CITED_WHAT_IS_NOT_THERE throws it out because the model was reasoning from things the '
  'Chronicle does not have; FILLED_A_VOID and NO_READING are the ACT reader (#988) — the first when it named an '
  'act for a request the keyword table could not place, the second when it was consulted and gave nothing, which '
  'is recorded so that AI narration can never be mistaken for AI interpretation.';

COMMENT ON COLUMN ai_procedure_receipt.candidate_key IS
  '#37/#988: what was proposed. A material_process key for a composed plan; an act name (an Intent value) for a '
  'reading; the literal ''NONE'' when the model was consulted and proposed nothing.';
