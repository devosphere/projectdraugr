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

        // Passed physics AND plausibility — but one thing is left, and it is the thing that cannot be judged
        // from the draft alone: whether what the recipe EATS can actually be got in this world (#1062).
        Optional<String> written = writeScopedProcess(chronicle, draft);
        if (written.isEmpty()) {
            record(chronicle, text, draft.processKey(), "PASS", "no obtainable path to an invented input",
                architect.modelName());
            return Optional.empty();
        }
        String processKey = written.get();
        record(chronicle, text, processKey, "PASS", "PASS", architect.modelName());
        return Optional.of(items.executeProcess(chronicle, location, processKey, text, at));
    }

    /**
     * Write the drafted mechanic as rows scoped to the chronicle — never canonical. New items and the
     * process get a per-chronicle key suffix so they can never collide with a canonical key, and any
     * input/output that names a new item is rewritten to the suffixed key. Marked VERIFIED so the
     * chronicle can use (and re-match) it immediately; the human canon gate is a separate promotion.
     */
    private Optional<String> writeScopedProcess(UUID chronicle, ProcessDraft draft) {
        String sfx = "_c" + chronicle.toString().replace("-", "").substring(0, 8);
        String domain = jdbc.query(
            "SELECT domain_key FROM domain_registry ORDER BY (domain_key='items') DESC, domain_key LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null);

        // WHAT THIS RECIPE MAKES, AND WHAT IT ONLY EATS (#1062).
        //
        // Every invented item used to be created and then given an item_source row of kind TECHNIQUE
        // pointing at THIS process — including items the process only consumes. So
        // green_branch_ca9e42cbf was recorded as "obtained by running heat_stones_in_fire_ca9e42cbf",
        // the very process that eats it. The Auditor's rule is that each item_definition must declare a
        // source, and that row satisfied it while describing a circle: to get the branch, run the recipe
        // that needs the branch. The Chronicle had fire, field stone and a knife, asked for stones to be
        // heated, and was told it wanted a green branch that gathering answered with dry branches and
        // cutting a sapling answered with a sapling. There was no path, and nothing in the world said so.
        //
        // A process may source only what it PRODUCES. An invented input must therefore resolve to
        // something that already exists and can already be got — which is also the ticket's "reuse
        // canonical existing ingredients where equivalent", and is how earthworms_ca9e42cbf should have
        // become the catalogue's own earthworm. Where it cannot, the whole draft is refused: a refusal
        // costs the player one action, and an unobtainable dependency written VERIFIED into the catalogue
        // costs them every attempt afterwards.
        java.util.Set<String> invented = new java.util.LinkedHashSet<>();
        if (draft.newItems() != null) for (ProcessDraft.NewItem n : draft.newItems())
            if (n.itemKey() != null) invented.add(n.itemKey());

        String declaredOutput = draft.outputItemKey();
        Map<String, String> remap = new HashMap<>();
        if (draft.inputs() != null) for (ProcessDraft.Ingredient in : draft.inputs()) {
            String key = in.itemKey();
            if (key == null || !invented.contains(key) || key.equals(declaredOutput)) continue;
            String canonical = somethingThatAlreadyExistsAndCanBeGot(key);
            if (canonical == null) return Optional.empty();
            remap.put(key, canonical);
        }
        // A recipe that eats its own output is the other shape of the same circle.
        if (declaredOutput != null && draft.inputs() != null)
            for (ProcessDraft.Ingredient in : draft.inputs())
                if (declaredOutput.equals(in.itemKey())) return Optional.empty();

        // AN OUTPUT THE CATALOGUE ALREADY KNOWS IS THE CATALOGUE'S ITEM (#1158). Inputs were remapped above; the
        // output never was, so Chronicle 60's improvised pottery became unfired_clay_pot_cf8f0cf00, a key no firing
        // recipe takes. "Fire the unfired clay pot" then refused it, and fire_vessel, which turns the catalogue's
        // unfired_vessel into the very clay pot it was meant to become, never saw it. A thing the world already
        // makes has one key, whoever makes it, so the next stage it has is the next stage this one gets.
        //
        // Only when the recipe's own inputs can account for the catalogue item's mass: the Auditor's rule
        // (process_mass_balance) holds an authored process to it as much as any other, and a draft that made
        // a light pot out of little clay may not turn into one that makes a heavy pot out of the same.
        if (draft.newItems() != null && declaredOutput != null) for (ProcessDraft.NewItem n : draft.newItems()) {
            if (!declaredOutput.equals(n.itemKey())) continue;
            String known = theCatalogueAlreadyMakes(n.itemKey(), n.displayName());
            if (known != null && accountsForTheMass(draft, remap, known)) remap.put(declaredOutput, known);
        }

        // Only an output the catalogue does not know is created, and only it is sourced from the process below.
        String scopedOutput = null;
        if (draft.newItems() != null) for (ProcessDraft.NewItem n : draft.newItems()) {
            if (n.itemKey() == null || !n.itemKey().equals(declaredOutput) || remap.containsKey(declaredOutput)) continue;
            scopedOutput = trunc(n.itemKey(), 100 - sfx.length()) + sfx;
            remap.put(n.itemKey(), scopedOutput);
            jdbc.update(
                "INSERT INTO item_definition (item_key, display_name, category, unit_mass_grams, unit_volume_ml, stackable, equippable, discovered_by_chronicle_id) " +
                "VALUES (?, ?, ?, ?, ?, FALSE, FALSE, ?) ON CONFLICT (item_key) DO NOTHING",
                scopedOutput, n.displayName(), n.category() == null ? "MATERIAL" : n.category(),
                Math.max(0, n.unitMassGrams()), Math.max(0, n.unitVolumeMl()), chronicle);
        }

        String pk = trunc(draft.processKey(), 60 - sfx.length()) + sfx;
        String outKey = remap.getOrDefault(draft.outputItemKey(), draft.outputItemKey());
        String tool = draft.toolClass();
        if (tool != null && !tool.equals("CUTTING") && !tool.equals("STRIKING") && !tool.equals("AXE")) tool = null;

        // AND WHAT THE WORK NEEDS AROUND IT, read off the draft's own account of itself (#1062). These two
        // were written FALSE for every authored process, so a recipe whose narration lifts glowing stones
        // from the coals could be run with no fire at all: PhysicalItemService enforces fire only when
        // requires_fire is true, so the saved false disabled the environmental gate outright.
        boolean wantsFire = theWorkNeedsFire(draft);
        boolean wantsWater = theWorkNeedsWater(draft);

        jdbc.update(
            "INSERT INTO material_process (process_key, display_name, output_item_key, output_min, output_max, tool_class, " +
            "requires_fire, requires_water, duration_minutes, domain_key, keywords, narration, category_key, review_state, discovered_by_chronicle_id) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, 30, ?, ?, ?, ?, 'VERIFIED', ?) ON CONFLICT (process_key) DO NOTHING",
            pk, trunc(draft.processKey(), 118), outKey, Math.max(1, draft.outputQty()), Math.max(1, draft.outputQty()),
            tool, wantsFire, wantsWater, domain, trunc(keywordsThatStealNoVerb(draft.keywords()), 200),
            draft.narration() == null ? "You work it into shape." : draft.narration(),
            draft.category() == null ? "PROCESS" : draft.category(), chronicle);

        // The output's acquisition path, and only the output's: it is obtained by running this process,
        // which is true of it and was never true of the things the process consumes.
        if (scopedOutput != null)
            jdbc.update("INSERT INTO item_source (item_key, source_kind, detail) VALUES (?, 'TECHNIQUE', ?) ON CONFLICT DO NOTHING", scopedOutput, pk);

        if (draft.inputs() != null) for (ProcessDraft.Ingredient in : draft.inputs())
            jdbc.update("INSERT INTO material_process_input (process_key, item_key, quantity) VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
                pk, remap.getOrDefault(in.itemKey(), in.itemKey()), Math.max(1, in.quantity()));

        if (draft.subjects() != null) for (String subject : draft.subjects().split(","))
            if (!subject.isBlank())
                jdbc.update("INSERT INTO process_subject (process_key, subject_term) VALUES (?, ?) ON CONFLICT DO NOTHING",
                    pk, trunc(subject.trim().toLowerCase(), 40));

        return Optional.of(pk);
    }

    /**
     * THE CATALOGUE'S OWN NAME FOR WHAT THE DRAFT INVENTED, where it already has one (#1062).
     *
     * <p>The Architect wrote {@code earthworms} alongside a catalogue that already holds {@code earthworm},
     * and {@code green_branch} alongside a catalogue that holds no such thing. The first is a name for
     * something the world has and should be reused; the second is a dependency with no way to satisfy it
     * and must stop the draft.
     *
     * <p>Matched on the key, on its singular and plural, and on the display name with its spaces as
     * underscores — the three ways the same thing gets written down. {@code pluralOf} is the project's one
     * reader of that question, so it is the one asked here too. And the candidate has to be OBTAINABLE: an
     * item nobody can get is no better an input for being canonical, so it must carry an acquisition path
     * of its own, or be the output of some other verified process.
     *
     * @return the canonical key, or null when the world has no obtainable equivalent
     */
    private String somethingThatAlreadyExistsAndCanBeGot(String invented) {
        String key = invented.toLowerCase(java.util.Locale.ROOT).trim();
        if (key.isEmpty()) return null;
        String spoken = key.replace('_', ' ');
        String singular = key.endsWith("s") && key.length() > 3 ? key.substring(0, key.length() - 1) : key;
        String plural = com.devosphere.draugr.item.PhysicalItemService.pluralOf(spoken).replace(' ', '_');
        return jdbc.query(
            "SELECT d.item_key FROM item_definition d " +
            " WHERE (d.item_key = ? OR d.item_key = ? OR d.item_key = ? " +
            "        OR lower(replace(d.display_name,' ','_')) = ? OR lower(d.display_name) = ?) " +
            "   AND d.discovered_by_chronicle_id IS NULL " +
            "   AND (EXISTS (SELECT 1 FROM item_source s WHERE s.item_key = d.item_key) " +
            "        OR EXISTS (SELECT 1 FROM material_process p WHERE p.output_item_key = d.item_key " +
            "                    AND p.review_state = 'VERIFIED')) " +
            " ORDER BY (d.item_key = ?) DESC, length(d.item_key) LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null,
            key, singular, plural, key, spoken, key);
    }

    /**
     * THE CATALOGUE'S OWN ITEM FOR AN OUTPUT A DRAFT INVENTED, or null (#1158).
     *
     * <p>Two ways the same thing gets named. By its name, as inputs are matched ({@link
     * #somethingThatAlreadyExistsAndCanBeGot}). Or as the UNFIRED form of something a canonical firing makes:
     * "Unfired clay pot" is whatever goes into the verified fire-requiring process whose output is the
     * "Clay pot", and that is unfired_vessel. Kept to one-input firings of an unfired_ item, so it can only ever
     * name a piece of greenware.
     */
    private String theCatalogueAlreadyMakes(String key, String displayName) {
        String byKey = key == null ? null : somethingThatAlreadyExistsAndCanBeGot(key);
        if (byKey != null) return byKey;
        String spoken = (displayName != null ? displayName : key == null ? "" : key.replace('_', ' '))
            .toLowerCase(java.util.Locale.ROOT).trim().replaceAll("\\s+", " ");
        String byName = spoken.isEmpty() ? null : somethingThatAlreadyExistsAndCanBeGot(spoken.replace(' ', '_'));
        if (byName != null) return byName;
        if (!spoken.startsWith("unfired ")) return null;
        String fired = spoken.substring("unfired ".length());
        String withoutClay = fired.startsWith("clay ") ? fired.substring(5) : fired;
        return jdbc.query(
            "SELECT i.item_key FROM material_process p JOIN material_process_input i ON i.process_key=p.process_key " +
            "  JOIN item_definition o ON o.item_key=p.output_item_key " +
            " WHERE p.review_state='VERIFIED' AND p.requires_fire AND p.discovered_by_chronicle_id IS NULL " +
            "   AND i.item_key LIKE 'unfired%' AND i.quantity=1 " +
            "   AND (SELECT count(*) FROM material_process_input x WHERE x.process_key=p.process_key)=1 " +
            "   AND lower(o.display_name) IN (?, ?, ?) " +
            " ORDER BY p.process_key LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, fired, withoutClay, "clay " + withoutClay);
    }

    /**
     * Whether the draft's inputs weigh enough to make {@code outputQty} of {@code known}: the same arithmetic
     * as process_mass_balance and the Auditor's 5% allowance, asked before the row is written (#1158).
     */
    private boolean accountsForTheMass(ProcessDraft draft, Map<String, String> remap, String known) {
        long in = 0;
        if (draft.inputs() != null) for (ProcessDraft.Ingredient ing : draft.inputs()) {
            Integer g = jdbc.query("SELECT unit_mass_grams FROM item_definition WHERE item_key=?",
                rs -> rs.next() ? rs.getInt(1) : null, remap.getOrDefault(ing.itemKey(), ing.itemKey()));
            if (g == null) return false;
            in += (long) Math.max(1, ing.quantity()) * g;
        }
        Integer out = jdbc.query("SELECT unit_mass_grams FROM item_definition WHERE item_key=?",
            rs -> rs.next() ? rs.getInt(1) : null, known);
        if (out == null) return false;
        return (long) Math.max(1, draft.outputQty()) * out <= in * 1.05;
    }

    /**
     * WHETHER THE WORK NEEDS A FIRE, read off the draft's own account of itself (#1062).
     *
     * <p>Authored processes were all written {@code requires_fire=FALSE}, and
     * {@code PhysicalItemService} enforces fire only when that is true — so a recipe whose narration
     * explicitly lifts glowing stones out of the coals could be run on bare ground with no fire anywhere.
     * {@code heat_stones_in_fire_ca9e42cbf} and {@code roast_earthworms_over_fire_ca9e42cbf} were both
     * written that way.
     *
     * <p>The draft says what it is: the process key, its keywords and its narration are all the Architect's
     * own words for the work. If any of them is about heat, the work wants a heat source. Erring toward
     * requiring one is the safe direction — a recipe that asks for a fire it does not strictly need refuses
     * an action; a roast that needs no fire is an exploit.
     */
    static boolean theWorkNeedsFire(ProcessDraft draft) {
        return HEAT_WORDS.matcher(whatTheDraftCallsItself(draft)).find();
    }

    /** And whether it needs water, by the same reading. */
    static boolean theWorkNeedsWater(ProcessDraft draft) {
        return WATER_WORDS.matcher(whatTheDraftCallsItself(draft)).find();
    }

    private static String whatTheDraftCallsItself(ProcessDraft draft) {
        StringBuilder said = new StringBuilder();
        for (String part : new String[]{draft.processKey(), draft.keywords(), draft.narration(), draft.subjects()})
            if (part != null) said.append(' ').append(part.toLowerCase(java.util.Locale.ROOT).replace('_', ' '));
        return said.toString();
    }

    private static final java.util.regex.Pattern HEAT_WORDS = java.util.regex.Pattern.compile(
        "\\b(?:fire|fires|flame|flames|ember|embers|coal|coals|hearth|kiln|forge|heat|heated|heating|hot|"
      + "roast|roasted|roasting|bake|baked|baking|boil|boiled|boiling|simmer|simmered|simmering|"
      + "smoke|smoked|smoking|scorch|scorched|char|charred|sear|seared|smelt|smelted|smelting|"
      + "fired|firing|toast|toasted|render|rendered|rendering|parch|parched|singe|singed)\\b");

    private static final java.util.regex.Pattern WATER_WORDS = java.util.regex.Pattern.compile(
        "\\b(?:water|watered|boil|boiled|boiling|simmer|simmered|simmering|soak|soaked|soaking|"
      + "steep|steeped|steeping|rinse|rinsed|rinsing|wash|washed|washing|brew|brewed|brewing|"
      + "ret|retted|retting|slake|slaked|dilute|diluted|brine|brined|infuse|infused)\\b");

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
