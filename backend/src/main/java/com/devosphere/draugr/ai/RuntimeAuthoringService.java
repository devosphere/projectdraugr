package com.devosphere.draugr.ai;

import com.devosphere.draugr.item.PhysicalItemService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The runtime procedure-authoring pipeline (DR-0021), invoked at a classifier miss. Two stages:
 *
 * <ol>
 *   <li><b>Compose</b> — the {@link ProcedureInterpreter} expresses the action as an ordered sequence
 *       of EXISTING processes, each run through the gated {@link PhysicalItemService#executeProcess}.</li>
 *   <li><b>Author</b> — only if composition fails AND authoring is enabled: the {@link RuntimeArchitect}
 *       drafts a NEW mechanic scoped to the chronicle, the deterministic {@link RuntimeProcessGate}
 *       enforces physics, the {@link QaCritic} judges plausibility over a bounded ≤N-round loop, and on
 *       pass the scoped rows are written (never canon), the discovery is logged, and it is executed.</li>
 * </ol>
 *
 * <p>Non-load-bearing: with AI off ({@code !isUsable()}) {@code attempt} returns empty immediately and
 * the caller falls back to the ordinary miss — the game is unchanged. The Architect path is behind its
 * own {@code authoring-enabled} sub-switch, so interpretation of existing mechanics can run without ever
 * writing a new one. No LLM is the final authority: gate (physics) → QA (plausibility) → human (canon).
 */
@Service
public class RuntimeAuthoringService {

    private final ProcedureInterpreter interpreter;
    private final RuntimeArchitect architect;
    private final QaCritic qa;
    private final RuntimeProcessGate gate;
    private final PhysicalItemService items;
    private final AiProperties props;
    private final JdbcTemplate jdbc;

    public RuntimeAuthoringService(ProcedureInterpreter interpreter, RuntimeArchitect architect, QaCritic qa,
                                   RuntimeProcessGate gate, PhysicalItemService items, AiProperties props, JdbcTemplate jdbc) {
        this.interpreter = interpreter;
        this.architect = architect;
        this.qa = qa;
        this.gate = gate;
        this.items = items;
        this.props = props;
        this.jdbc = jdbc;
    }

    /** The result of a resolved action ({outcome, narration}), or empty when the pipeline did nothing. */
    @Transactional
    public Optional<String[]> attempt(UUID chronicle, UUID location, String text, Instant at) {
        if (!props.isUsable()) return Optional.empty();
        List<String> inventory = items.reachableInventory(chronicle, location); // quantified (F2): "dry_branch x5", so the AI can weigh whether it is enough

        // Stage 1 — compose from existing processes.
        String[] composed = runPlan(chronicle, location, interpreter.plan(text, inventory), text, at);
        if (composed != null) return Optional.of(composed);

        // Stage 2 — author a new scoped mechanic (opt-in).
        if (!props.isAuthoringActive()) return Optional.empty();
        return author(chronicle, location, text, inventory, at);
    }

    /** Both deterministic floors: physics (mass balance / reachability) AND routability (category agreement). */
    private RuntimeProcessGate.Result gateAll(ProcessDraft draft) {
        RuntimeProcessGate.Result physics = gate.check(draft);
        return physics.passed() ? gate.categoryAgreement(draft) : physics;
    }

    /**
     * Run an ordered plan of existing process keys; null if empty/first-step-fails, else the last result.
     *
     * <p>Every candidate gets a verdict with a reason code, written to {@code ai_procedure_receipt} (#37): the
     * boundary between what was proposed and what the world allowed is a record, not an inference from prose. The
     * deterministic side decides; this only says what it decided, and why.
     */
    private String[] runPlan(UUID chronicle, UUID location, ProcedureInterpreter.Plan plan, String text, Instant at) {
        if (plan == null || plan.isEmpty()) return null;
        // Built on something that is not there (#37). The deterministic gate would catch this at the moment of
        // execution, but it would call it REFUSED_BY_THE_WORLD — the same thing it says when a Chronicle
        // genuinely runs out halfway through a real chain. These are not the same event, and the record could
        // not tell them apart. Nothing is run, and the receipt says what the model thought it had.
        if (plan.restsOnNothing()) {
            receipt(chronicle, text, plan.keys().get(0), 1, "REJECTED", "CITED_WHAT_IS_NOT_THERE",
                plan.confidence(), plan.imagined(), at);
            return null;
        }
        String[] last = null;
        boolean anySucceeded = false;
        int step = 0;
        for (String key : plan.keys()) {
            step++;
            if (!items.processExists(key)) {
                receipt(chronicle, text, key, step, "REJECTED", "NO_SUCH_PROCESS", plan.confidence(), plan.cited(), at);
                return anySucceeded ? last : null;
            }
            last = items.executeProcess(chronicle, location, key, text, at);
            boolean ran = "SUCCEEDED".equals(last[0]);
            receipt(chronicle, text, key, step, ran ? "ACCEPTED" : "REJECTED", ran ? "RAN" : "REFUSED_BY_THE_WORLD",
                plan.confidence(), plan.cited(), at);
            if (ran) anySucceeded = true;
            else return anySucceeded ? last : null;
        }
        return last;
    }

    private void receipt(UUID chronicle, String text, String key, int step, String verdict, String reason,
                         int confidence, java.util.List<String> cited, Instant at) {
        jdbc.update("INSERT INTO ai_procedure_receipt (chronicle_id, action_text, candidate_key, step_index, verdict, reason_code, confidence, cited_context, occurred_at) " +
            "VALUES (?,?,?,?,?,?,?,?,?)", chronicle, text, key, step, verdict, reason, confidence,
            cited == null ? new String[0] : cited.toArray(new String[0]), java.sql.Timestamp.from(at));
    }

    private Optional<String[]> author(UUID chronicle, UUID location, String text, List<String> inventory, Instant at) {
        Optional<ProcessDraft> drafted = architect.draft(text, inventory);
        if (drafted.isEmpty()) { record(chronicle, text, null, "no draft", "n/a", null); return Optional.empty(); }

        ProcessDraft draft = drafted.get();
        RuntimeProcessGate.Result gateResult = gateAll(draft);
        QaCritic.Verdict verdict = gateResult.passed() ? qa.review(draft)
            : new QaCritic.Verdict(false, "blocked before QA by physics: " + gateResult.reason());

        // Bounded author↔critic loop: at most qaMaxRounds revisions.
        int rounds = 0;
        while ((!gateResult.passed() || !verdict.passed()) && rounds < props.getQaMaxRounds()) {
            rounds++;
            String reasons = (gateResult.passed() ? "" : "physics: " + gateResult.reason() + "; ")
                + (verdict.passed() ? "" : "plausibility: " + verdict.reasons());
            Optional<ProcessDraft> revised = architect.revise(draft, reasons);
            if (revised.isEmpty()) break;
            draft = revised.get();
            gateResult = gateAll(draft);
            verdict = gateResult.passed() ? qa.review(draft)
                : new QaCritic.Verdict(false, "blocked before QA by physics: " + gateResult.reason());
        }

        if (!gateResult.passed() || !verdict.passed()) {
            record(chronicle, text, draft.processKey(), gateResult.reason(), verdict.reasons(), architect.modelName());
            return Optional.empty();
        }

        // Passed physics AND plausibility — write the scoped mechanic, log the discovery, and run it.
        String processKey = insertScopedProcess(chronicle, draft);
        record(chronicle, text, processKey, "PASS", "PASS", architect.modelName());
        return Optional.of(items.executeProcess(chronicle, location, processKey, text, at));
    }

    /**
     * Write the drafted mechanic as rows scoped to the chronicle — never canonical. New items and the
     * process get a per-chronicle key suffix so they can never collide with a canonical key, and any
     * input/output that names a new item is rewritten to the suffixed key. Marked VERIFIED so the
     * chronicle can use (and re-match) it immediately; the human canon gate is a separate promotion.
     */
    private String insertScopedProcess(UUID chronicle, ProcessDraft draft) {
        String sfx = "_c" + chronicle.toString().replace("-", "").substring(0, 8);
        String domain = jdbc.query(
            "SELECT domain_key FROM domain_registry ORDER BY (domain_key='items') DESC, domain_key LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null);

        Map<String, String> remap = new HashMap<>();
        if (draft.newItems() != null) for (ProcessDraft.NewItem n : draft.newItems()) {
            String nk = trunc(n.itemKey(), 100 - sfx.length()) + sfx;
            remap.put(n.itemKey(), nk);
            jdbc.update(
                "INSERT INTO item_definition (item_key, display_name, category, unit_mass_grams, unit_volume_ml, stackable, equippable, discovered_by_chronicle_id) " +
                "VALUES (?, ?, ?, ?, ?, FALSE, FALSE, ?) ON CONFLICT (item_key) DO NOTHING",
                nk, n.displayName(), n.category() == null ? "MATERIAL" : n.category(),
                Math.max(0, n.unitMassGrams()), Math.max(0, n.unitVolumeMl()), chronicle);
        }

        String pk = trunc(draft.processKey(), 60 - sfx.length()) + sfx;
        String outKey = remap.getOrDefault(draft.outputItemKey(), draft.outputItemKey());
        String tool = draft.toolClass();
        if (tool != null && !tool.equals("CUTTING") && !tool.equals("STRIKING") && !tool.equals("AXE")) tool = null;

        jdbc.update(
            "INSERT INTO material_process (process_key, display_name, output_item_key, output_min, output_max, tool_class, " +
            "requires_fire, requires_water, duration_minutes, domain_key, keywords, narration, category_key, review_state, discovered_by_chronicle_id) " +
            "VALUES (?, ?, ?, ?, ?, ?, FALSE, FALSE, 30, ?, ?, ?, ?, 'VERIFIED', ?) ON CONFLICT (process_key) DO NOTHING",
            pk, trunc(draft.processKey(), 118), outKey, Math.max(1, draft.outputQty()), Math.max(1, draft.outputQty()),
            tool, domain, trunc(keywordsThatStealNoVerb(draft.keywords()), 200), draft.narration() == null ? "You work it into shape." : draft.narration(),
            draft.category() == null ? "PROCESS" : draft.category(), chronicle);

        // Register each new item's acquisition path so the world stays auditor-consistent — every
        // item_definition needs an item_source row, and a runtime-authored item is obtained by running
        // its process (source_kind TECHNIQUE, detail = the process key).
        for (String scopedItem : remap.values())
            jdbc.update("INSERT INTO item_source (item_key, source_kind, detail) VALUES (?, 'TECHNIQUE', ?) ON CONFLICT DO NOTHING", scopedItem, pk);

        if (draft.inputs() != null) for (ProcessDraft.Ingredient in : draft.inputs())
            jdbc.update("INSERT INTO material_process_input (process_key, item_key, quantity) VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
                pk, remap.getOrDefault(in.itemKey(), in.itemKey()), Math.max(1, in.quantity()));

        if (draft.subjects() != null) for (String subject : draft.subjects().split(","))
            if (!subject.isBlank())
                jdbc.update("INSERT INTO process_subject (process_key, subject_term) VALUES (?, ?) ON CONFLICT DO NOTHING",
                    pk, trunc(subject.trim().toLowerCase(), 40));

        return pk;
    }

    private void record(UUID chronicle, String text, String processKey, String gateResult, String qaVerdict, String model) {
        jdbc.update(
            "INSERT INTO chronicle_tech_discovery (chronicle_id, procedure_text, process_key, gate_result, qa_verdict, model) VALUES (?, ?, ?, ?, ?, ?)",
            chronicle, text, processKey, gateResult, qaVerdict, model);
    }

    private static String trunc(String s, int max) { return s == null ? null : (s.length() <= max ? s : s.substring(0, max)); }

    /**
     * VERBS THE GAME ALREADY OWNS, which an authored keyword may never claim (#988, found via #1012).
     *
     * <p>Everything else this method writes is scoped per Chronicle so it cannot collide with canonical data —
     * the item keys and the process key all take a {@code _c<8 hex>} suffix. The KEYWORDS were not, and they
     * are the one field the matcher reads against the player's own words.
     *
     * <p>Live: a recipe authored for Chronicle 57 declared a keyword that took the bare request {@code Fish.}
     * and answered it by asking for bark strips. The suite could never have caught it — it holds the Java
     * intents against the ASSEMBLY keywords, and audits the 2,157 CATALOGUED ones, and a row written at
     * runtime by definition did not exist when either ran.
     *
     * <p>These are the whole-sentence verbs a person says when they mean the act and nothing else. A mechanic
     * that cannot be named without taking one of them has not been named clearly enough.
     */
    private static final java.util.Set<String> VERBS_THE_GAME_OWNS = java.util.Set.of(
        "fish", "hunt", "eat", "drink", "sleep", "rest", "wait", "listen", "look", "observe", "build",
        "make", "craft", "gather", "collect", "dig", "cut", "chop", "light", "bank", "feed", "cook",
        "boil", "wash", "drop", "equip", "wear", "store", "travel", "walk", "move", "search", "read",
        "write", "smell", "measure", "repair", "mend", "tame", "milk", "shear", "plant", "sow", "harvest");

    /**
     * Drop any drafted keyword that is a bare verb the game already owns, keeping the rest.
     *
     * <p>Dropped rather than refused: the mechanic itself passed physics and plausibility, and the other
     * keywords still reach it. Losing one word is a narrower loss than losing the discovery — and a keyword
     * that would have stolen "eat" was never going to reach this process anyway, only away from another.
     */
    static String keywordsThatStealNoVerb(String keywords) {
        if (keywords == null || keywords.isBlank()) return keywords;
        java.util.List<String> kept = new java.util.ArrayList<>();
        for (String k : keywords.split(",")) {
            String word = k.trim().toLowerCase(java.util.Locale.ROOT);
            if (word.isEmpty() || VERBS_THE_GAME_OWNS.contains(word)) continue;
            kept.add(k.trim());
        }
        return String.join(",", kept);
    }
}
