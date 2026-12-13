package com.devosphere.draugr.action;

import com.devosphere.draugr.skill.StudyPreparation;
import com.devosphere.draugr.assembly.AssemblyService;
import com.devosphere.draugr.chronicle.ChroniclePhysiologyService;
import com.devosphere.draugr.narration.NarrationPolicy;
import com.devosphere.draugr.narration.NarrationRouter;
import com.devosphere.draugr.narration.ActionInputClassifier;
import com.devosphere.draugr.ai.SimulationNarrator;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.capability.CapabilityAdaptationService;
import com.devosphere.draugr.construction.ConstructionService;
import com.devosphere.draugr.chronicle.ChronicleDiscoveryService;
import com.devosphere.draugr.ecology.WildlifeEncounterService;
import com.devosphere.draugr.construction.FireService;
import com.devosphere.draugr.literature.LiteratureService;
import com.devosphere.draugr.survival.FoodPreservationService;
import com.devosphere.draugr.simulation.SimulationTickService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class ChronicleActionService {
    /** Sentence-ending punctuation and the space before it — not part of what the player asked for (#1012). */
    private static final Pattern TRAILING_PUNCTUATION = Pattern.compile("[\\s.!?;,]+$");
    /**
     * "fish" or "fishing" AS THE VERB — opening a clause, rather than naming a fish in the middle of a sentence
     * (#1012). This is the whole distinction, and position draws it where no list of phrases could.
     *
     * <p>Every preposition that means the water also means a fish in hand: {@code fish at the weir} against
     * {@code look at the fish}, {@code fish from the bank} against {@code take the fish from the basket},
     * {@code fish in the shallows} against {@code put the fish in the pot}. Worse, the two forms the rule
     * already carried as plain substrings have the same flaw — {@code salt the fish for winter} contains
     * "fish for" — which stayed hidden only because the fishing rule then deferred to the material matcher.
     * The standing suite caught it the moment that deferral stopped applying.
     */
    private static final Pattern FISH_AS_THE_ACT = Pattern.compile(
        "(?:^|[;,]\\s*|\\b(?:go|goes|then|now|and|try|try to|let's|lets)\\s+)fish(?:ing)?\\b");
    // A DURATION WRITTEN IN WORDS IS STILL A DURATION (#1008). The amount was digits only, so `sleep for two hours`
    // matched nothing, fell to the SLEEP card's eight-hour default, and the Chronicle slept the night away past the
    // fuel they had laid in, while `sleep for 2 hours` took the two hours asked for. Number words are read as their
    // digits; bare "a" deliberately is NOT, so `wait a minute` keeps its card exactly as it always did.
    //
    // "HALF AN HOUR" AND "AN HOUR" are the two the map cannot hold, because neither is a number word: the first
    // is a fraction and the second is an article doing a number's job. Both are ordinary English for a span a
    // player states — `rest for half an hour` fell to the REST card and `sleep for an hour` to the SLEEP card's
    // eight — so they are read here, in requestedMinutes, rather than left to a default that contradicts them.
    private static final java.util.Map<String, Integer> NUMBER_WORD_VALUES = java.util.Map.ofEntries(
        java.util.Map.entry("one", 1), java.util.Map.entry("two", 2), java.util.Map.entry("three", 3), java.util.Map.entry("four", 4),
        java.util.Map.entry("five", 5), java.util.Map.entry("six", 6), java.util.Map.entry("seven", 7), java.util.Map.entry("eight", 8),
        java.util.Map.entry("nine", 9), java.util.Map.entry("ten", 10), java.util.Map.entry("eleven", 11), java.util.Map.entry("twelve", 12),
        java.util.Map.entry("thirteen", 13), java.util.Map.entry("fourteen", 14), java.util.Map.entry("fifteen", 15), java.util.Map.entry("sixteen", 16),
        java.util.Map.entry("seventeen", 17), java.util.Map.entry("eighteen", 18), java.util.Map.entry("nineteen", 19), java.util.Map.entry("twenty", 20),
        java.util.Map.entry("twenty-one", 21), java.util.Map.entry("twenty-two", 22), java.util.Map.entry("twenty-three", 23), java.util.Map.entry("twenty-four", 24),
        java.util.Map.entry("thirty", 30), java.util.Map.entry("forty", 40), java.util.Map.entry("forty-five", 45), java.util.Map.entry("fifty", 50),
        java.util.Map.entry("sixty", 60), java.util.Map.entry("ninety", 90));
    // Longest words first, so `twenty-four` is never read as `twenty` followed by noise, and `half an` is never
    // read as the bare `an` that follows it in the alternation.
    private static final Pattern DURATION = Pattern.compile("\\b(?:for\\s+)?(\\d{1,3}|half an|"
        + NUMBER_WORD_VALUES.keySet().stream().sorted(java.util.Comparator.comparingInt(String::length).reversed()).collect(java.util.stream.Collectors.joining("|"))
        + "|an)\\s*(minute|min|minutes|mins|hour|hours|hr|hrs)\\b", Pattern.CASE_INSENSITIVE);
    /**
     * Setting a thing down with its name between the verb and the particle (#37): "put the basket down", "set
     * the pot down", "lay the bundle down". The drop rule held the verb and particle adjacent, so the commonest
     * English word order for it reached nothing at all.
     */
    private static final java.util.regex.Pattern SETS_A_THING_DOWN = java.util.regex.Pattern.compile(
        "\\b(?:put|set|lay)\\b(?:(?!\\b(?:on|in|into|under|over|through)\\b).){1,30}?\\bdown\\b",
        java.util.regex.Pattern.CASE_INSENSITIVE);

    private static final Pattern DOCUMENT_EDIT = Pattern.compile("(?is)^\\s*(append|replace|write)\\s+(?:to\\s+)?(?:document|journal|map)\\s+([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\\s*:\\s*(.+)$");
    // Captures the name a chronicle gives a place: "...as the Sleeping Area",
    // "name this Wolf Kingdom", "call this place the Drinking Area".
    private static final Pattern DESIGNATE_NAME = Pattern.compile("(?is)\\b(?:as|called|named|be)\\s+(?:the\\s+|a\\s+|my\\s+)?(.+)$");
    // Alternation is ordered, so the multi-word demonstratives must precede bare "this": otherwise
    // "name this place Camp Site" matches only "this" and captures "place Camp Site" as the name.
    private static final Pattern DESIGNATE_FALLBACK = Pattern.compile("(?is)\\b(?:designate|name|call|establish|found|christen|mark)\\s+(?:this\\s+place|this\\s+area|this\\s+spot|this|here|it)?\\s*(?:the\\s+|a\\s+|my\\s+)?(.+)$");
    private static final Pattern WRITE_CONTENT = Pattern.compile("(?is):\\s*(.+)$");
    // Signal groups for the fire-lighting specificity score. Each group is a set
    // of synonyms; naming the tool, the tinder, the ember, and the motion reads
    // as a competent, deliberate attempt. A bare "light the fire" matches none.
    private static final List<String[]> FIRE_SIGNALS = List.of(
        new String[]{"spindle","drill","bow","hearth","board","friction","plough","plow"},
        new String[]{"tinder","nest","kindling","dry grass","fibre","fiber","bark shavings"},
        new String[]{"ember","coal","spark","smoke","glow"},
        new String[]{"downward","steady","press","spin","rotate","back and forth","until","then","slowly","patient"});
    // Signal groups for a hunting attempt: naming a weapon or strike, a target on
    // the animal, an approach, and a follow-through reads as a deliberate kill.
    // "kill the boar" matches none and rests on raw body state and what is in hand.
    private static final List<String[]> HUNT_SIGNALS = List.of(
        new String[]{"spear","thrust","stab","throw","strike","blow","jab","drive the","swing"},
        new String[]{"throat","neck","heart","eye","head","skull","chest","flank","side","leg","hamstring","belly"},
        new String[]{"ambush","flank","circle","corner","distract","downwind","sneak","creep","approach slowly","wait for","from behind"},
        new String[]{"pin","finish","again","repeated","hold it down","press the attack","keep"});
    // Signal groups for effort put into a gather (#68): care, a thorough working of the ground, and a will to
    // take as much as it holds. Their presence — plus the LOAD mastery — wins a little more where the source has it.
    private static final List<String[]> GATHER_SIGNALS = List.of(
        new String[]{"careful","carefully","patient","patiently","methodical","methodically","thorough","thoroughly","diligent"},
        new String[]{"comb","scour","search","pick through","work loose","dig deep","turn over","strip the","go over"},
        new String[]{"all","every","as much","fill","load up","armful","as many","the lot","clear the"});
    // Cues that the action text is spending effort on perceiving the surroundings,
    // rather than on a single heads-down task. Their presence lifts the frame's
    // ATTENTION, so the world it reveals matches what the chronicle actually looked at.
    private static final List<String> ATTENTION_CUES = List.of(
        "look around","look about","glance around","take in","survey","scan","scout","observe","examine",
        "inspect","study the","study my","search the","search for","scour","peer","gaze","watch the",
        "keep watch","keep an eye","listen","carefully","cautiously","warily","alert","note the","eye the");
    /**
     * Witness-stance prose for an action the world could not resolve at all — a real procedure it has
     * no mechanic for, or something that does not connect to the physical world here. Varied by the
     * action text so distinct attempts do not read identically (#1: failed attempts felt ambiguous and
     * repetitive). Names no reason and gives no hint — the world simply does not answer to it; the
     * player must bring the knowledge of what would.
     */
    private static final String[] UNRESOLVED_ATTEMPT = {
        "You work at it for a while, but nothing here answers to the attempt, and the moment passes into the rest.",
        "Whatever you meant by that, your hands find no purchase on it. The world around you goes on unchanged.",
        "You try, and the effort goes into the air. The ground and everything on it is exactly as it was.",
        "You begin, and get as far as beginning. Nothing within reach takes the shape of what you were after.",
        "You spend the effort and come back with only the effort. Nothing here has moved for it.",
        "It does not come to anything. You stand a moment with the intention still on you and nothing to put it into."};
    // A recognised piece of material/world work the world cannot yet resolve (#68): a grounded "no way comes to
    // you" that names the material effort, rather than the flat gibberish line above. The routing miss is still
    // recorded (inside runProcess) so the gap is on the backlog for review.
    private static final String[] MATERIAL_UNRESOLVED = {
        "You work the material over, turning it for a way in, but no method for what you meant comes to your hands here.",
        "You set to it in earnest, but the working of it into that is beyond what your hands and knowledge can find on this ground.",
        "You handle and test it, feeling for the trick of it, but the way to make what you intend does not come to you yet.",
        "You turn it over and try it two or three ways. Each one stops at the same place, and you set it down again.",
        "The stuff of it is willing enough; it is the working that will not come. You leave it as you found it.",
        "You get your hands properly into it and still cannot find the step that would take it further."};
    private final JdbcTemplate jdbc; private final SimulationTickService ticks; private final ChroniclePhysiologyService physiology; private final NarrationPolicy narration; private final PhysicalItemService items; private final CapabilityAdaptationService capability; private final com.devosphere.draugr.skill.SkillProgressionService skills; private final ConstructionService construction; private final ChronicleDiscoveryService discoveries; private final WildlifeEncounterService wildlife; private final FireService fire; private final LiteratureService literature; private final FoodPreservationService food; private final ActionInputClassifier inputClassifier; private final AssemblyService assembly; private final NarrationRouter narrationRouter; private final SimulationNarrator simulationNarrator; private final com.devosphere.draugr.narration.NarrationEngine narrationEngine; private final com.devosphere.draugr.ai.RuntimeAuthoringService authoring; private final ExaminationService examination; private final com.devosphere.draugr.chronicle.ToxinService toxins; private final com.devosphere.draugr.ai.IntentReader reader;
    private final com.devosphere.draugr.people.ContactService contact;
    private final com.devosphere.draugr.people.TradeService trade;
    private final com.devosphere.draugr.people.ConductService conduct;
    private final com.devosphere.draugr.people.AgreementService agreement;
    private final com.devosphere.draugr.people.CompanionService companions;
    private final com.devosphere.draugr.people.AudienceService audience;
    private final com.devosphere.draugr.people.MembershipService membership;
    private final com.devosphere.draugr.people.ClaimService claims;
    public ChronicleActionService(JdbcTemplate jdbc, SimulationTickService ticks, ChroniclePhysiologyService physiology, NarrationPolicy narration, PhysicalItemService items, CapabilityAdaptationService capability, com.devosphere.draugr.skill.SkillProgressionService skills, ConstructionService construction, ChronicleDiscoveryService discoveries, WildlifeEncounterService wildlife, FireService fire, LiteratureService literature, FoodPreservationService food, ActionInputClassifier inputClassifier, AssemblyService assembly, NarrationRouter narrationRouter, SimulationNarrator simulationNarrator, com.devosphere.draugr.narration.NarrationEngine narrationEngine, com.devosphere.draugr.ai.RuntimeAuthoringService authoring, ExaminationService examination, com.devosphere.draugr.chronicle.ToxinService toxins, com.devosphere.draugr.people.ContactService contact, com.devosphere.draugr.people.TradeService trade, com.devosphere.draugr.people.ConductService conduct, com.devosphere.draugr.people.AgreementService agreement, com.devosphere.draugr.people.CompanionService companions, com.devosphere.draugr.people.AudienceService audience, com.devosphere.draugr.people.MembershipService membership, com.devosphere.draugr.people.ClaimService claims, com.devosphere.draugr.ai.IntentReader reader) { this.reader = reader; this.claims = claims; this.membership = membership; this.audience = audience; this.companions = companions; this.agreement = agreement; this.conduct = conduct; this.trade = trade; this.contact = contact; this.jdbc = jdbc; this.ticks = ticks; this.physiology = physiology; this.narration = narration; this.items=items; this.capability=capability; this.skills=skills; this.construction=construction; this.discoveries=discoveries; this.wildlife=wildlife; this.fire=fire; this.literature=literature; this.food=food; this.inputClassifier=inputClassifier; this.assembly=assembly; this.narrationRouter=narrationRouter; this.simulationNarrator=simulationNarrator; this.narrationEngine=narrationEngine; this.authoring=authoring; this.examination=examination; this.toxins=toxins; }

    @Transactional
    public ActionResult resolve(String text) { return resolve(text, null); }

    /**
     * Work through a written procedure step by step (#38).
     *
     * <p>The action composer takes 2,500 characters and the resolver matched exactly one process to the whole of
     * it. A Chronicle who wrote "build a hearth board, then carve a spindle, then form a tinder nest, then spin
     * the bow drill until it catches" had one of those four steps happen and the other three silently discarded.
     * The player typed a lot for nothing, which is the failure #38 names.
     *
     * <p>Each declared step is now resolved in order, in this one transaction, and the world is told about every
     * one of them. The rules that keep this safe:
     * <ul>
     *   <li><b>Order is the player's.</b> Steps run as written; nothing is reordered and nothing is invented.</li>
     *   <li><b>A step that fails stops the plan.</b> The work already done stands — it really happened — and the
     *       report says plainly where it stopped and what was not attempted. Later steps are never quietly
     *       skipped, and never completed on the strength of a step that failed.</li>
     *   <li><b>Each step is a real action</b> with its own time, labour and history row, because that is what it
     *       costs. A plan is a way of writing four actions at once, not a way of getting them cheaply.</li>
     *   <li><b>A single-step text is untouched</b> — it goes straight down the old path.</li>
     * </ul>
     *
     * <p>Replay is safe: each step derives its own idempotency key from the plan's, so resubmitting a whole
     * procedure replays step for step instead of doing the work twice.
     *
     * <p><b>What stops is set aside, not lost.</b> When a plan stops at a failed step or at the step limit, the
     * steps not yet done are kept in {@code chronicle_plan_remainder}, in the player's order and words, and a
     * bare "carry on" takes them up once the player has put right what stopped them. Without that, the undone
     * steps existed only in the narration and had to be retyped from memory — the same wasted typing #38 was
     * opened for, moved one turn later.
     */
    @Transactional
    public ActionResult resolvePlan(String text, UUID idempotencyKey) {
        if (text != null && ActionPlan.isResumeRequest(text)) {
            ActionResult resumed = takeUpWhatWasSetAside(idempotencyKey);
            // With nothing set aside, "carry on" reaches the world exactly as it always did.
            if (resumed != null) return resumed;
        }
        List<String> steps = ActionPlan.steps(text);
        if (steps.size() <= 1) return resolve(text, idempotencyKey);

        // A resubmitted procedure replays step for step; it must not also rewrite what was set aside.
        boolean replay = alreadyRecorded(stepKey(idempotencyKey, "step", 0));
        // Writing a new procedure is moving on from whatever was set aside before it.
        if (!replay) endOpenRemainder("REPLACED");
        return workThrough(steps, idempotencyKey, "step", replay, "", text);
    }

    /** A set-aside remainder: its row, its undone steps, and the submission they were cut out of (#892). */
    private record Remainder(UUID id, List<String> steps, String submission) { }

    /** The steps of a set-aside plan, worked again from where they stopped; null when nothing was set aside. */
    private ActionResult takeUpWhatWasSetAside(UUID idempotencyKey) {
        UUID chronicle = jdbc.query("SELECT id FROM chronicle WHERE life_state='LIVING'", rs -> rs.next() ? rs.getObject(1, UUID.class) : null);
        if (chronicle == null) return null;
        org.springframework.jdbc.core.RowMapper<Remainder> row = (rs, n) ->
            new Remainder(rs.getObject(1, UUID.class), List.of((String[]) rs.getArray(2).getArray()), rs.getString(3));
        // The same resume submitted twice is one resume: find the plan it already took up, and replay it.
        Remainder plan = idempotencyKey == null ? null : jdbc.query(
            "SELECT id, steps, submission_text FROM chronicle_plan_remainder WHERE resume_key = ?", row, idempotencyKey).stream().findFirst().orElse(null);
        boolean replay = plan != null;
        if (plan == null) plan = jdbc.query(
            "SELECT id, steps, submission_text FROM chronicle_plan_remainder WHERE chronicle_id = ? AND state = 'OPEN'", row, chronicle).stream().findFirst().orElse(null);
        if (plan == null) return null;
        if (!replay) jdbc.update("UPDATE chronicle_plan_remainder SET state='RESUMED', resume_key=?, resumed_at=? WHERE id=?",
                idempotencyKey, java.sql.Timestamp.from(ticks.current().simulatedAt()), plan.id());
        return workThrough(plan.steps(), idempotencyKey, "resume", replay, "You take up what you set aside.", plan.submission());
    }

    /** Work the steps in order, stopping where one fails; keep what was not done unless this is a replay. */
    private ActionResult workThrough(List<String> steps, UUID idempotencyKey, String tag, boolean replay, String opening,
                                     String submission) {
        List<String> attempted = steps.size() > ActionPlan.MAX_STEPS ? steps.subList(0, ActionPlan.MAX_STEPS) : steps;
        StringBuilder told = new StringBuilder(opening);
        ActionResult last = null;
        int done = 0;
        int failed = 0;              // #988: counted, no longer a reason to abandon what follows
        String lastFailure = null;   // the first step that would not go, for the report
        String outcome = "SUCCEEDED";
        List<String> undone = List.of();
        String stoppedBecause = null;
        for (int i = 0; i < attempted.size(); i++) {
            ActionResult step = resolve(attempted.get(i), stepKey(idempotencyKey, tag, i), submission);
            last = step;
            if (told.length() > 0) told.append(" ");
            told.append(step.perception());
            if ("SUCCEEDED".equals(step.outcome()) || "NO_EFFECT".equals(step.outcome())) {
                done++;
                // A step can end the life that was going to carry out the rest. There is no going on from here,
                // and the next resolve would find no living Chronicle at all.
                if (step.died()) { if (done < attempted.size()) outcome = "PARTIAL"; break; }
                continue;
            }
            // A LOOK THAT FAILED CANNOT BLOCK WHAT FOLLOWS (#988).
            //
            // Chronicle 53 submitted an eight-paragraph plan: listen, observe, inspect the body, examine
            // materials, identify food, assess terrain, avoid hazards, judge gathering. Step three asked to
            // inspect its own body, was misrouted to EXAMINE, and EXAMINE is sight work — so it was refused
            // for darkness, the loop broke, and SIX INDEPENDENT STEPS WERE SET ASIDE WITH IT. Listening wants
            // no light. Neither does feeling over your own kit.
            //
            // The stop-and-set-aside is NOT wrong in general and is not being removed: a plan whose third step
            // was "light the fire" should stop, because the cooking after it turns on that fire, and #892's
            // resume exists so the player can fix the blocker and carry on. What was wrong is applying it to a
            // failure that cannot be a blocker.
            //
            // A SENSING ACT PRODUCES NOTHING, so nothing can depend on it. Failing to look at the ground, hear
            // the water or feel over your own body leaves the world exactly as it was and leaves every later
            // step exactly as able to run. Those are noted and passed over; everything else still stops.
            if (cannotBlockWhatFollows(step.intent())) {
                failed++;
                continue;
            }
            // Stopped. Say so, and say what was left — never let the report imply the rest happened.
            outcome = done > 0 ? "PARTIAL" : "FAILED";
            int remaining = steps.size() - (i + 1);
            told.append(" You get no further than that. ").append(stoppedReport(done, remaining));
            // The failed step is kept with the rest: it is the part that has to come right first.
            undone = steps.subList(i, steps.size());
            stoppedBecause = "FAILED_STEP";
            break;
        }
        // THE LOOKS THAT CAME TO NOTHING, counted and said (#988) — but only where the plan went ON past them,
        // so a stopped plan still reports as a stopped plan. Nothing is set aside for these: each was
        // attempted, each refused, and each has already said why in its own sentence.
        if (failed > 0 && stoppedBecause == null) {
            outcome = done > 0 ? "PARTIAL" : "FAILED";
            told.append(failed == 1
                ? " One part of that came to nothing, and the rest you saw through."
                : " " + failed + " parts of that came to nothing, and the rest you saw through.");
        }
        if ("SUCCEEDED".equals(outcome) && steps.size() > ActionPlan.MAX_STEPS) {
            outcome = "PARTIAL";
            told.append(" You have worked as far through that as one stretch of effort will carry, and set the rest aside for now.");
            undone = steps.subList(ActionPlan.MAX_STEPS, steps.size());
            stoppedBecause = "STEP_LIMIT";
        }
        if (!replay) {
            if (last.died()) endOpenRemainder("ENDED");
            else if (!undone.isEmpty()) setAside(undone, stoppedBecause, last, idempotencyKey, tag, submission);
        }
        // The plan reports as the last step that actually ran: its identity, its clock, and the body as it stands.
        return new ActionResult(last.actionId(), last.intent(), outcome, last.durationMinutes(), last.resolvedAt(),
                told.toString(), last.body(), last.frame(), last.died());
    }

    /**
     * What a stopped plan says about the steps around the one that failed (#872).
     *
     * <p>Pure, and separate from the loop, so the rule is written in exactly one place and can be read without
     * a database — the arithmetic is what went wrong, and arithmetic is the easiest thing to test and the
     * easiest thing to get wrong inline.
     *
     * <p><b>A failed LAST step has nothing after it.</b> The report used to count the remainder and say so in
     * the plainest possible self-contradiction: "the 0 steps after it went undone, and until this part comes
     * right there is no going on to them" — naming a quantity it had just counted as none, then promising to
     * withhold something that does not exist. Reported twice from live play: on
     * {@code check the fire; bank the fire for the night} over a cold pit, and on a bow-drill ignition at the
     * end of a longer procedure.
     *
     * <p>The failed step is set aside whatever its position, so telling the player it can be taken up again is
     * true as well as kinder: a bare "carry on" retries exactly that part.
     *
     * @param done      steps that ran before the failure
     * @param remaining steps written after the one that failed
     */
    /**
     * ACTS THAT PRODUCE NOTHING, so a failed one can block nothing that follows (#988).
     *
     * <p>Sensing and judging: looking, listening, smelling, feeling over your own body, reading, reckoning,
     * taking stock. Each leaves the world exactly as it was — which is precisely why a later step is exactly
     * as able to run after one fails as before it. A plan does not stop for these.
     *
     * <p>EVERYTHING ELSE STILL STOPS THE PLAN, and that is deliberate. A failed "light the fire" has to stop
     * the cooking after it, and #892's set-aside-and-resume exists so the player can put the blocker right and
     * carry on from there. The defect was never the stopping; it was stopping for a look.
     *
     * <p>Held as a set rather than a guess at dependency: whether one step needs another's product is not
     * knowable from the text, but whether an act HAS a product is knowable from the act.
     */
    private static boolean cannotBlockWhatFollows(String intent) {
        if (intent == null) return false;
        if (intent.startsWith("JUDGE_") || intent.startsWith("CHECK_") || intent.startsWith("TAKE_STOCK_")) return true;
        return switch (intent) {
            case "OBSERVE", "LOOK", "LISTEN", "SMELL", "FEEL", "SENSE_BODY", "EXAMINE", "INSPECT",
                 "ANALYZE", "INVESTIGATE", "SEARCH", "READ", "MEASURE", "SCOUT", "TRACK",
                 "WHICH_WAY", "READ_THE_SKY", "BREEDING_PROSPECTS" -> true;
            default -> false;
        };
    }

    static String stoppedReport(int done, int remaining) {
        if (done == 0)
            return "The rest of what you set out to do is still ahead of you, and until this part comes right "
                 + "there is no going on to them.";
        if (remaining == 0)
            return "What you did before this stands. This last part is the one that did not come right, and it "
                 + "waits for you to take it up again.";
        return "What you did before this stands, but the " + remaining + " step" + (remaining == 1 ? "" : "s")
             + " after it went undone, and until this part comes right there is no going on to them.";
    }

    private static UUID stepKey(UUID idempotencyKey, String tag, int i) {
        return idempotencyKey == null ? null
            : UUID.nameUUIDFromBytes((idempotencyKey + ":" + tag + ":" + i).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private boolean alreadyRecorded(UUID key) {
        return key != null && Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM chronicle_action WHERE idempotency_key = ?)", Boolean.class, key));
    }

    private void endOpenRemainder(String state) {
        jdbc.update("UPDATE chronicle_plan_remainder SET state = ? WHERE state = 'OPEN' " +
                    "AND chronicle_id IN (SELECT id FROM chronicle WHERE life_state = 'LIVING')", state);
    }

    private void setAside(List<String> undone, String stoppedBecause, ActionResult last, UUID idempotencyKey, String tag,
                          String submission) {
        UUID chronicle = jdbc.query("SELECT id FROM chronicle WHERE life_state='LIVING'", rs -> rs.next() ? rs.getObject(1, UUID.class) : null);
        if (chronicle == null) return;
        UUID id = idempotencyKey == null ? UUID.randomUUID()
            : UUID.nameUUIDFromBytes((idempotencyKey + ":" + tag + ":remainder").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        jdbc.update(con -> {
            java.sql.PreparedStatement ps = con.prepareStatement(
                "INSERT INTO chronicle_plan_remainder (id, chronicle_id, steps, stopped_because, set_aside_at, source_action_id, submission_text) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING");
            ps.setObject(1, id);
            ps.setObject(2, chronicle);
            ps.setArray(3, con.createArrayOf("text", undone.toArray()));
            ps.setString(4, stoppedBecause);
            ps.setTimestamp(5, java.sql.Timestamp.from(last.resolvedAt()));
            ps.setObject(6, last.actionId());
            // The undone steps were cut from this sentence; a "carry on" must record the same words (#892).
            ps.setString(7, submission == null ? null : submission.trim());
            return ps;
        });
    }

    @Transactional
    public ActionResult resolve(String text, UUID idempotencyKey) {
        // An action submitted on its own IS its own submission; a step of a procedure is not (#892).
        return resolve(text, idempotencyKey, text);
    }

    /**
     * @param submission the whole text the player wrote, which for a step of a procedure is the sentence it was
     *                   cut out of. The ledger records one row per STEP, so without this a procedure came back
     *                   after a relaunch as its pieces and the timeline disagreed with itself about the
     *                   player's own words. #873 recorded that as its known gap; this closes it.
     */
    public ActionResult resolve(String text, UUID idempotencyKey, String submission) {
        if (text == null || text.trim().isEmpty() || text.length() > 2500) throw new IllegalArgumentException("An action must contain 1 to 2500 characters.");
        if (idempotencyKey != null) {
            // A duplicate submission returns the original outcome without resolving
            // again, so the world never advances twice for one intended action.
            ActionResult prior = jdbc.query("SELECT ca.id, ca.intent_type, ca.outcome, ca.duration_minutes, ca.resolved_at, COALESCE(can.narration, ca.narration) FROM chronicle_action ca LEFT JOIN chronicle_action_narration can ON can.action_id = ca.id WHERE ca.idempotency_key = ?", rs -> rs.next() ? new ActionResult(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getTimestamp(5).toInstant(), rs.getString(6), null, null, false) : null, idempotencyKey);
            // A replayed action does not advance the world, so no fresh frame is built;
            // the durable perception prose and current body state are returned as-is.
            if (prior != null) return new ActionResult(prior.actionId(), prior.intent(), prior.outcome(), prior.durationMinutes(), prior.resolvedAt(), prior.perception(), physiology.activeBody(), null, physiology.activeBody() == null);
        }
        ActiveChronicle chronicle = jdbc.query("SELECT c.id, w.current_location_id FROM chronicle c JOIN world_object w ON w.id=c.id WHERE c.life_state='LIVING' FOR UPDATE", rs -> rs.next() ? new ActiveChronicle(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)) : null);
        if (chronicle == null) throw new IllegalStateException("No living Chronicle exists.");
        // The pre-pass filter runs before intent classification (DR-0019). Gibberish
        // and the physically impossible are intercepted here: no tick, no
        // chronicle_action row, no AI call — zero cost. Personal physical acts and
        // aggression are mapped to intents that DO advance the world, so they pass
        // through the normal path and carry real physiological or ecological
        // consequence. The world applies physics, not judgment.
        ActionInputClassifier.InputClass inputClass = inputClassifier.classify(text);
        if (inputClass == ActionInputClassifier.InputClass.NONSENSICAL || inputClass == ActionInputClassifier.InputClass.PHYSICALLY_IMPOSSIBLE) {
            Instant nowSim = ticks.current().simulatedAt();
            return new ActionResult(UUID.randomUUID(), inputClass.name(), "NO_EFFECT", 0, nowSim, inputClassifier.narrate(inputClass, text), physiology.activeBody(), null, false);
        }
        Intent intent = switch (inputClass) {
            case PERSONAL_PHYSICAL_ACT -> Intent.PERSONAL_ACT;
            case AGGRESSION_TOWARD_WILDLIFE -> Intent.AGGRESSION_WILDLIFE;
            case AGGRESSION_TOWARD_INANIMATE -> Intent.AGGRESSION_INANIMATE;
            default -> classify(text);
        };
        // Meeting a people (#112). An act of contact is recognised only when a people's isle is within sight of
        // this ground, so no phrasing is taken from anything else anywhere in the world — and prose cannot make a
        // wolf into someone to parley with, because the community must be a PEOPLE (V344) to be in reach at all.
        // Moving, travelling and fighting keep their meaning even beside an isle.
        com.devosphere.draugr.people.ContactService.Act contactAct = null; UUID contactWith = null;
        // Whether the words were MEANT for people who are not there (#37). Every gate below recognises the act
        // first and then looks for a community in reach; when there is none it quietly drops the act and lets the
        // phrase fall through to UNKNOWN, where a Chronicle who said "greet the strangers" was answered with
        // "It does not come to anything. You stand a moment with the intention still on you and nothing to put it
        // into" — a crafting miss, in reply to speech. The game heard them perfectly well; it just had nobody
        // to carry it to, and would not say so.
        boolean meantForPeople = false;
        com.devosphere.draugr.people.TradeService.Act tradeAct = null;
        com.devosphere.draugr.people.AgreementService.Act agreementAct = null;
        com.devosphere.draugr.people.AudienceService.Act audienceAct = null;
        com.devosphere.draugr.people.MembershipService.Act membershipAct = null;
        com.devosphere.draugr.people.ClaimService.Act claimAct = null;
        // What a people remembers (#114). Theft, threats, harm and seizure are recognised before anything else and
        // even over the aggression pre-pass: striking a person on their isle is not a fight with an animal, and is
        // not left to the wildlife encounter to resolve. Only within sight of an isle, as with contact.
        com.devosphere.draugr.people.ConductService.Act conductAct = null;
        // HOW THEY REGARD YOU (#114/#37), recognised BEFORE the conduct pre-pass below, so that a question about
        // the relationship can never be carried out as an act upon it. Swept on a real isle, six of six of these
        // reached nothing — over community_relation, which carries the standing, the last thing that moved it,
        // an obligation in plain words, how much of each other's speech you have worked out and the date of
        // first contact, and over native_event, which keeps everything either of you has done.
        if (conduct != null) {
            String askedAboutStanding = text.toLowerCase(Locale.ROOT);
            if (askedAboutStanding.contains("how do they regard")||askedAboutStanding.contains("do they trust")
                ||askedAboutStanding.contains("am i welcome")||askedAboutStanding.contains("what do they think of me")
                ||askedAboutStanding.contains("have i wronged")||askedAboutStanding.contains("what do they remember")
                ||askedAboutStanding.contains("how do i stand")||askedAboutStanding.contains("where do i stand")
                ||askedAboutStanding.contains("do they like me")||askedAboutStanding.contains("do they hate me")
                ||askedAboutStanding.contains("what do i owe them")||askedAboutStanding.contains("do i owe them")
                ||askedAboutStanding.contains("are we on good terms")||askedAboutStanding.contains("how are things with them")
                // Their disposition, which is the same question in the words a player reaches for first (#37).
                // Swept on open country: `are they friendly` and `what do they want` reached nothing, while
                // `do they trust me` reached this — and community_relation carries exactly what both ask after.
                ||askedAboutStanding.contains("are they friendly")||askedAboutStanding.contains("are they hostile")
                ||askedAboutStanding.contains("what do they want")||askedAboutStanding.contains("do they mean me harm")
                ||askedAboutStanding.contains("can i trust them")||askedAboutStanding.contains("are they dangerous"))
                intent = Intent.CHECK_STANDING;

            // ARE THERE PEOPLE HERE AT ALL (#37). The acts were wired and the presence QUESTION was not: `greet
            // them` and `trade with them` both reached the people system and were honestly refused, while `are
            // there people nearby`, `who lives here` and `is anyone about` reached the generic miss.
            //
            // Answered honestly BOTH ways, which is why this is not simply added to ContactService.recognise:
            // making a question into a contact act would be asking-is-not-doing again, and would have a player
            // announcing themselves to an isle for wondering whether one was there. With an isle in reach the
            // survey carries the glimpse — "what can be seen of it from here, and nothing they could not" — and
            // with none, the people refusal is already the exact answer: "there are none within reach of this
            // ground — no isle on it or on any beside it, and nobody within hail."
            if (intent != Intent.CHECK_STANDING
                && (askedAboutStanding.contains("are there people")||askedAboutStanding.contains("any people")
                    ||askedAboutStanding.contains("is anyone about")||askedAboutStanding.contains("is anybody about")
                    ||askedAboutStanding.contains("is there anyone")||askedAboutStanding.contains("anyone nearby")
                    ||askedAboutStanding.contains("who lives here")||askedAboutStanding.contains("who lives nearby")
                    ||askedAboutStanding.contains("are we alone")||askedAboutStanding.contains("am i alone"))) {
                if (contact != null && contact.communityInReach(chronicle.location()) != null) intent = Intent.OBSERVE;
                else meantForPeople = true;
            }
        }
        if (conduct != null && intent != Intent.MOVE && intent != Intent.TRAVEL && intent != Intent.CHECK_STANDING) {
            // recogniseHere, not the static recognise (#106): an offence whose phrase names no object — "tie up
            // the", "seize the", "drag the" — must be told who it is about, from the people vocabulary or from the
            // names the world gave this community. Without that, tying up a BUNDLE was an assault on a person.
            conductAct = conduct.recogniseHere(text);
            if (conductAct != null) { contactWith = contact.communityInReach(chronicle.location()); if (contactWith != null) intent = Intent.CONDUCT_TOWARD_PEOPLE; else { conductAct = null; meantForPeople = true; } }
        }
        // Travelling together (#113). Asking is done on the isle, face to face; parting can be done anywhere the two
        // of you stand. Recognised even over MOVE/TRAVEL, because "travel with me" is a question, not a journey.
        com.devosphere.draugr.people.CompanionService.Act companionAct = null;
        if (companions != null && conductAct == null) {
            companionAct = com.devosphere.draugr.people.CompanionService.recognise(text);
            if (companionAct == com.devosphere.draugr.people.CompanionService.Act.END_COMPANIONSHIP && companions.companionOf(chronicle.id()) != null) intent = Intent.COMPANION_PEOPLE;
            else if (companionAct == com.devosphere.draugr.people.CompanionService.Act.ASK_TO_TRAVEL_TOGETHER
                     && (contactWith = contact.communityInReach(chronicle.location())) != null) intent = Intent.COMPANION_PEOPLE;
            else companionAct = null;
        }
        if (contact != null && conductAct == null && companionAct == null && intent != Intent.MOVE && intent != Intent.TRAVEL && intent != Intent.AGGRESSION_WILDLIFE && intent != Intent.CONFRONT_WILDLIFE) {
            // What they ask in return (#211): the claim standing between you and them.
            claimAct = claims == null ? null : com.devosphere.draugr.people.ClaimService.recognise(text);
            // A place among them (#113): asking for one, drawing a share, giving it up.
            membershipAct = membership == null || claimAct != null ? null : com.devosphere.draugr.people.MembershipService.recognise(text);
            // Who speaks for them and who does what (#121): asked of the people, not of their goods.
            audienceAct = audience == null || membershipAct != null || claimAct != null ? null : com.devosphere.draugr.people.AudienceService.recognise(text);
            // Work first (#113): "offer to work for them for two fish" is an agreement, not an exchange of goods.
            agreementAct = agreement == null || audienceAct != null || membershipAct != null || claimAct != null ? null : com.devosphere.draugr.people.AgreementService.recognise(text);
            // Trade next (#113): "offer them my knife for two mats" is an exchange, not a gift, and names more.
            tradeAct = agreementAct != null || audienceAct != null || membershipAct != null || claimAct != null ? null : com.devosphere.draugr.people.TradeService.recognise(text);
            contactAct = tradeAct == null && agreementAct == null && audienceAct == null && membershipAct == null && claimAct == null ? com.devosphere.draugr.people.ContactService.recognise(text) : null;
            if (claimAct != null || membershipAct != null || audienceAct != null || agreementAct != null || tradeAct != null || contactAct != null) contactWith = contact.communityInReach(chronicle.location());
            if (contactWith == null) {
                meantForPeople = meantForPeople || claimAct != null || membershipAct != null || audienceAct != null
                    || agreementAct != null || tradeAct != null || contactAct != null;
                claimAct = null; membershipAct = null; audienceAct = null; agreementAct = null; tradeAct = null; contactAct = null;
            }
            else intent = claimAct != null ? Intent.SETTLE_CLAIM
                : membershipAct != null ? Intent.JOIN_PEOPLE
                : audienceAct != null ? Intent.ADDRESS_PEOPLE
                : agreementAct == com.devosphere.draugr.people.AgreementService.Act.DO_WORK ? Intent.WORK_FOR_PEOPLE
                : agreementAct != null ? Intent.AGREE_WITH_PEOPLE : tradeAct != null ? Intent.TRADE_WITH_PEOPLE : Intent.CONTACT_PEOPLE;
        }
        // ORDINARY LANGUAGE REACHES AN ACT THE GAME OWNS (#988). Everything above is keyword matching, and a
        // keyword table only ever knows the phrasings somebody thought of. Where it came up with NOTHING, and
        // AI interpretation is enabled, the reader is asked to name one of the acts below from the words
        // themselves. Measured on the shipped classifier: `check what clothing and belongings I have` and
        // `assess the terrain for hazards` — two of the eight paragraphs in #988's own report — both landed
        // here, while `check my belongings` and `is this a good place to camp` worked. The first of those is
        // also fixed deterministically below, because the game must answer it with AI off; the point of the
        // reader is the NEXT phrasing, which no alias list reaches.
        //
        // IT NAMES; IT DOES NOT DO. What comes back is an act name, and the dispatch chain below then runs it
        // through every gate it always ran — darkness, reach, tools, the body, the lot. So a reading can be
        // wrong about what was meant and still never be wrong about what the world allows. And it is asked
        // ONLY at UNKNOWN, so it can never take an act away from a request the game already understood.
        //
        // Placed here on purpose: after the people gates (words meant for people who are not there keep their
        // own refusal, which is a better answer than any act) and BEFORE the duration is read off the act,
        // so a read act costs what that act costs rather than what a miss costs.
        // Only when the reader is ACTIVE: with AI off it is never consulted, so there is no reading to record.
        //
        // THE CATALOGUE WAS UNDERSTANDING THESE TOO, ONE STEP LATER (#1125). UNKNOWN here does not mean nothing
        // understood the sentence: the assembly and recipe matchers are asked in the dispatch chain's last branch,
        // after this. So with AI on, `craft a fibre blanket`, `fold a bark cup`, `craft a fire poker`, `twist plant
        // fibre into cordage` and `craft a bark shoulder cape` -- every one a VERIFIED recipe that ran with AI off --
        // were handed to the reader first, and it named CRAFT_GARMENT, CRAFT_BASKET, CRAFT_FIRE_TOOL and CRAFT_NET,
        // whose handlers asked for hides, weaving lengths and net cordage. A recipe or an assembly that answers the
        // words is asked first now, which is what "only at UNKNOWN" always meant.
        String asked = text.toLowerCase(Locale.ROOT);
        if (intent == Intent.UNKNOWN && !meantForPeople && reader != null && reader.isActive()
            && !namesAnAssembly(asked) && !items.actionMatchesProcess(text)) {
            com.devosphere.draugr.ai.IntentReader.Reading reading = reader.read(text, ACTS_A_READER_MAY_NAME);
            // AND A READING MUST MAKE WHAT WAS NAMED (#1125). A broad act name and a confidence score are not
            // enough: the reader named COOK_MEAT for earthworms and CRAFT_BASKET for a cup. A maker act stands only
            // where the words name something its handler makes; otherwise the reading is refused, recorded as
            // refused, and the sentence goes on down the chain to the catalogue (and, with authoring on, to the
            // Architect) like any other miss -- never to a handler that will ask for another product's materials.
            boolean fits = reading.isEmpty() || aReadingMakesWhatWasNamed(reading.act(), asked, whatTheFireCooksByName());
            // The note about the reading may never cost the Chronicle the reading. recordReading runs behind a
            // savepoint so a bad row cannot mark this transaction rollback-only, and is caught here because the
            // failure still propagates — the two together are what make the record non-load-bearing.
            try { reader.recordReading(chronicle.id(), text, reading, ticks.current().simulatedAt(), fits); }
            catch (RuntimeException unrecorded) { /* the decision stands; only the note was lost */ }
            if (!reading.isEmpty() && fits) intent = Intent.valueOf(reading.act());
        }
        // HOW FAST THIS BODY WALKS (#1042, requirement 3). Read before the minutes are computed, because
        // the going of the country is only half of how long a journey takes -- the other half is the pack on
        // the back and what is left in the legs. applyLabor has scaled the ENERGY of every action by the load
        // since #77 and the CLOCK never asked, so a Chronicle hauling forty kilos across a fen arrived at the
        // same minute as one walking empty-handed and paid double for it. TravelPace.ladenness is now the one
        // definition of laden, called from applyLabor as well as from here.
        // WHICH_WAY is here because "how far is the marsh" is one of its triggers and it never answered the
        // "how far" half -- see whichWay. The crossing time it quotes must be this body's, not an abstract
        // walker's, or the estimate would be wrong for exactly the Chronicle who most needs it.
        boolean onTheMove = intent == Intent.TRAVEL || intent == Intent.MOVE || intent == Intent.WHICH_WAY;
        double ladenness = 0;
        int strengthLeft = 100;
        if (onTheMove) {
            var carrying = items.currentLoad(chronicle.id());
            ladenness = com.devosphere.draugr.world.TravelPace.ladenness(
                carrying.massGrams(), carrying.sustainedMassCapacityGrams());
            Integer left = jdbc.queryForObject(
                "SELECT energy_level FROM chronicle_physiology WHERE chronicle_id=?", Integer.class, chronicle.id());
            if (left != null) strengthLeft = left;
        }
        // Travel time is resolved before the tick advances, because it scales with
        // the distance to a place the chronicle can actually find its way to.
        TravelPlan travel = intent == Intent.TRAVEL ? planTravel(chronicle, text) : null;
        // "go to the Tool Shed" names a zone in the CURRENT settlement — a short walk within the chunk, not an
        // inter-chunk journey (V70/F8). Reachability is unaffected (it's chunk-wide either way).
        String localZone = intent == Intent.TRAVEL ? matchLocalZone(chronicle, text) : null;
        // Riding (#108/#106/#100) is not a state with a mount and a dismount — it is HOW YOU TRAVEL. A Chronicle
        // setting out with a tamed rideable beast, a harness to guide it by, and a way up if they are laden goes
        // at better than twice walking pace. One who does not qualify walks, and is told nothing about it,
        // because walking is not a failure. Asked at the ORIGIN, which is where a rider mounts.
        UUID mount = (intent == Intent.TRAVEL && localZone == null && travel != null)
            ? items.beastToRide(chronicle.id(), chronicle.location()) : null;
        // What the journey costs is the country it crosses (#77/#155, V335): the going of the ground on the line
        // between here and there, rather than a flat eighteen minutes a chunk over meadow, fen and mountainside
        // alike. A ridden beast keeps the same share of the walking time it always did, so hard country is hard
        // for a rider too — it is faster, not level.
        int minutes = localZone != null ? 5
            : (intent == Intent.TRAVEL
                ? (travel == null ? 20
                    : mount != null ? Math.max(10, (int) Math.round(travel.distance() * travel.minutesPerChunk()
                                                                    * (RIDDEN_MINUTES_PER_DISTANCE / (double) FLAT_MINUTES_PER_DISTANCE)))
                                    : Math.max(15, com.devosphere.draugr.world.TravelPace.minutesFor(
                                          travel.distance() * travel.minutesPerChunk(), ladenness, strengthLeft)))
                // ONE TILE IS ONE TILE, WHOEVER ASKS FOR IT (#1042). MOVE took a flat thirty minutes from its
                // activity card while TRAVEL crossed the same ground by terrain_going, so the two paths
                // disagreed about the identical journey — and in both directions:
                //
                //   grassland   `move west` 30 min   vs  `travel to ...` 15 min   (twice as dear)
                //   wetland     `move west` 30 min   vs  `travel to ...` 36 min   (cheaper than wading is)
                //
                // A player making short out-and-back supply trips by compass paid double over open meadow and
                // was undercharged for a fen. Both now read the one table, so equivalent journeys cost the
                // same however they were asked for, which is #1042's second requirement.
                : intent == Intent.MOVE ? com.devosphere.draugr.world.TravelPace.minutesFor(
                      goingOfTheStep(chronicle.location(), text), ladenness, strengthLeft)
                : durationFor(text, intent));
        // A completed tool shed at the settlement keeps tools and made stock to hand and out of the weather, so a
        // Chronicle no longer opens each fabrication or repair by hunting for what they need — the setting-up is
        // shorter (#207 heritage TOOL_SHED, "reduces preparation time"). A fair no-op when no shed stands here.
        if (localZone == null && intent != Intent.TRAVEL && speededByToolShed(intent) && hasToolShed(chronicle.location())) {
            minutes = Math.max(5, (int) Math.round(minutes * 0.85));
        }
        // A steady desk standing on this ground — the wooden_desk a Chronicle can build, "a broad, steady work
        // surface" — is the documentation workstation the world's heritage names (KNOWLEDGE_STATION): putting marks
        // to a page goes quicker with a proper surface to work at than balancing the page on your knee. It also
        // gives the built desk something to do — it read against nothing before. Fair no-op when none stands here.
        if (localZone == null && easedByDesk(intent) && hasWritingSurface(chronicle.location())) {
            minutes = Math.max(5, (int) Math.round(minutes * 0.85));
        }
        // A utility belt worn at the waist keeps the tools a Chronicle reaches for most in a row of loops at hand,
        // so each craft or repair opens without hunting the pack for them — the worn, portable cousin of the tool
        // shed's setting-up cut (#57/#207). Closes the utility_belt dead-read: its making has always claimed
        // "consistent placement cuts preparation time", but nothing read it. Stacks modestly with a shed; a fair
        // no-op when none is worn.
        if (localZone == null && intent != Intent.TRAVEL && speededByToolShed(intent) && wearsUtilityBelt(chronicle.id())) {
            minutes = Math.max(5, (int) Math.round(minutes * 0.92));
        }
        // THE WEAPON THE HUNTER NAMED, READ BEFORE THE CLOCK RUNS (#1128). `Hunt a weasel with my stone spear`
        // was fought with the knife already in the hand, because the encounter counts EQUIPPED hand weapons and
        // the spear stayed in the pack. Reading the sentence here, ahead of the span, is what lets a refusal
        // cost a moment of feeling through the pack rather than the whole hunt's time and half its exertion.
        // This only reads; the weapon is taken into the hand in the branch itself.
        WeaponAsked weaponAsked = intent == Intent.CONFRONT_WILDLIFE ? theWeaponTheHunterNamed(chronicle, text)
                                                                     : WeaponAsked.NOTHING_NAMED;
        if (weaponAsked.refused()) minutes = 1;
        // THREE SNARES ARE THREE SNARES (#1166). `set 3 small-game snares` built one, spent one bill and said
        // nothing of the other two. The count is read here, ahead of the clock, because the span is: each set is
        // a set's work, so the act takes as many sets' time as will actually be built from what is in reach -- not
        // the three asked for when there is fibre for two, and not one when there is fibre for three.
        int setsAsked = intent == Intent.SET_TRAP ? Math.max(1, statedCountOf(text, MOST_SETS_AT_ONCE, TRAP_WORDS)) : 1;
        if (setsAsked > 1 && localZone == null)
            minutes = minutes * Math.max(1, wildlife.setsThatCanBeBuilt(chronicle.id(), text, setsAsked));
        // F2 — capture the body and the sky as they stood before the tick runs, so
        // the frame can report what the passage of time changed, not just the state
        // it left behind. A chronicle who lies down hungry and wakes starving must
        // have that passage surfaced rather than silently swallowed.
        ChroniclePhysiologyService.BodyHudSnapshot beforeBody = physiology.activeBody();
        // THE SKY AS FELT HERE, not the global front (#28/#37). This used to read world_weather raw, and the
        // world then told the player two different things about one sky in the same minute: `read the sky` said
        // "Snow is coming down" (it goes through BiomeClimate) while `look around` said "A rain falls" (it did
        // not). BiomeClimate exists for exactly this — the same front "falls as snow where the lowland gets
        // rain" — so every statement a player hears about the sky, and everything gated on it, now comes from
        // the one reading the body is already charged against. Null-safe: localClimate COALESCEs to CLEAR.
        String beforeWeather = localClimate(chronicle.location()).kind();
        // THE HEARTH AS IT STOOD BEFORE THE NIGHT (#1020), captured HERE for the same reason beforeWeather is:
        // the line below runs the whole span, and ticks.advanceBy calls fires.advanceTo, which burns the fire
        // down by every minute of it. Read after that line — which is where #1029 read it — "the fuel at
        // bedtime" is really the fuel LEFT, and the sleep narration then subtracted the night from it a second
        // time. Live: a hearth banked to something over three hours was reported as having had an hour and
        // thirty-five and burned out twenty-five minutes short, and `check the fire` on the very next action
        // found it banked with an hour and a half still in it. The arithmetic was sound and the input was not.
        int hearthFuelBeforeTheNight = intent == Intent.SLEEP ? fire.fuelMinutesHere(chronicle.location()) : 0;
        // AND THE SLEEP DECLARES ITSELF BEFORE THE SPAN RUNS (#1050), captured here for exactly the reason
        // the hearth above is: the next line advances the clock by the whole night, and the physiology tick
        // at its end has no way to know those hours were slept. It charged them as wakefulness and the SLEEP
        // branch below then paid a night's recovery against that charge — half of every night spent undoing
        // it, and Chronicle 57 still Sleep deprived at 50.52 hours after three full sheltered nights.
        // advanceTo reads this window and accrues debt for the AWAKE part of its span only.
        if (intent == Intent.SLEEP) physiology.sleepingThrough(chronicle.id(), ticks.current().simulatedAt(), minutes);
        // AND WHERE THE SPAN IS SPENT (#1172), for the same reason: the tick at its end decides whether the hut's smoke
        // was breathed, and only this knows whether the act was done under the roof or out beside the fire.
        if (minutes > 0) physiology.spendingTheSpan(chronicle.id(), underTheRoof(intent.name(), text == null ? "" : text.toLowerCase(java.util.Locale.ROOT)));
        Instant resolvedAt = ticks.advanceBy(Duration.ofMinutes(minutes)).simulatedAt();
        // A BODY THAT DID NOT LIVE THROUGH THE SPAN DOES NOT DO THE ACT (#884). The clock has just run the whole
        // span, and the physiology tick at its end is where every death lands — and where a dead Chronicle's
        // possessions are laid down on the ground (relocatePossessions). Every branch below used to run anyway,
        // against a body that was gone and a pack that was no longer theirs: a fully kitted bow-drill retry was
        // answered "your hands raise no heat from bare wood alone", because the kit had been put down by the
        // death and LIGHT_FIRE looked for it afterwards. A refusal read off a dead body's inventory is a lie
        // about why they failed, and a branch that DID find what it wanted would have changed the world on
        // behalf of nobody. So nothing acts; the act is told as not finished, and the coda names the cause.
        boolean diedInTheSpan = beforeBody != null && physiology.activeBody() == null;
        java.sql.Timestamp resolvedTs = java.sql.Timestamp.from(resolvedAt);
        UUID actionId = UUID.randomUUID(); String outcome = "SUCCEEDED"; String perception;
        // WHAT THIS ACTION TAUGHT, if anything (#37/#99). A completed process or a finished build carries
        // its own key back, and the record is written once, below, where the ledger rows are — rather than
        // in each of the hundred and forty branches, which is how it came to be written in only two.
        String learned = null;
        // chronicle_action_effect has a foreign key to chronicle_action, and the
        // action row is written only after intent resolution. Gather effects are
        // therefore captured here and inserted after the parent row exists.
        String gatherEffectType = null; String gatherPayloadKey = null; int gatherCount = 0;
        // Light (#75): fine sight-work — reading, writing, sketching, close examination, measuring — cannot be
        // done in the dark by feel alone. A fire in reach lights it for free; otherwise a portable light (a
        // rushlight, a tallow candle, or an oil lamp burning fish oil) is lit and spent to see the work.
        if (diedInTheSpan) {
            // A sleep keeps its own telling (#900): it closes over them. Anything else was begun and not finished.
            // Neither names a cause — the coda below does, and death in the middle of a task is not always cold.
            outcome = "FAILED";
            perception = intent == Intent.SLEEP ? sleepNarration(false, false, false, exactSpan(minutes)) : diedBeforeItWasDone(exactSpan(minutes));
        }
        else if (isSightWork(intent, text) && tooDarkForFineWork(chronicle.location(), resolvedAt) && !fireInReach(chronicle.location()) && !items.consumePortableLight(chronicle.id(), resolvedAt)) {
            outcome = "FAILED";
            // Say which of the two it was. A Chronicle standing in a gale with a pouch full of candles is not
            // short of light — the weather is taking it — and being told so is what points at the lantern cover.
            //
            // And say so when it is the ROCK and not the hour. Being told "it is too dark" at midday would read
            // as a fault in the world rather than a fact about where the Chronicle is standing.
            perception = items.weatherWouldGutterALight(chronicle.id())
                ? "It is too dark to see the fine of it, and the weather takes any flame you try to strike before it "
                + "has caught. Without a fire in reach or a light you can hood against this, the work must wait."
                : !isDark(resolvedAt)
                ? "The daylight gets a few paces into the rock and no further, and you are past it. Close work here "
                + "wants a fire or a light in your hand, whatever the hour outside."
                : "It is too dark to see the fine of it. With no fire and no light to work by, this is not something your hands can do by feel alone.";
        }
        else if (intent == Intent.CONDUCT_TOWARD_PEOPLE) { String[] r = conduct.act(chronicle.id(), chronicle.location(), contactWith, conductAct, text, resolvedAt, contact.armed(chronicle.id()), actionId); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.SETTLE_CLAIM) { String[] r = claims.act(chronicle.id(), contactWith, claimAct, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.JOIN_PEOPLE) { String[] r = membership.act(chronicle.id(), chronicle.location(), contactWith, membershipAct, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.ADDRESS_PEOPLE) { String[] r = audience.act(chronicle.id(), contactWith, audienceAct, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.COMPANION_PEOPLE) { String[] r = companions.act(chronicle.id(), chronicle.location(), contactWith, companionAct, text, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.AGREE_WITH_PEOPLE || intent == Intent.WORK_FOR_PEOPLE) { String[] r = agreement.act(chronicle.id(), chronicle.location(), contactWith, agreementAct, text, resolvedAt); outcome = r[0]; perception = r[1];
            // AND WORKING BESIDE PEOPLE WHO DO THE WORK IS INSTRUCTION (#954 item 4, V514). The reedkin
            // and the grovebound are both working_relationship_eligible, a Chronicle can agree to work for
            // them, and native_community.made_goods has declared since V346 what each of them actually
            // makes. Standing at the elbow of people who make fish traps for a living taught a Chronicle
            // nothing about making one: the declared-but-ignored seam, in the one subsystem built for
            // learning from somebody else.
            //
            // V514 says what each people can teach, argued from those same made_goods -- a community
            // teaches only what it does -- and whatTheyCanTeach picks the discipline the Chronicle
            // understands least, so the hour is spent where they have most to give.
            //
            // Only on a SUCCEEDED act: an offer of work that was refused is not a lesson.
            if ("SUCCEEDED".equals(outcome) && intent == Intent.WORK_FOR_PEOPLE) {
                String taught = skills.whatTheyCanTeach(chronicle.id(), contactWith);
                if (taught != null) {
                    com.devosphere.draugr.skill.SkillProgressionService.Studied shown = skills.studied(chronicle.id(), taught, "INSTRUCTION", resolvedAt);
                    if (shown != null) {
                        String understood = StudyPreparation.whatWasUnderstood(
                            skills.displayNameOf(taught), shown.before(), shown.after());
                        if (understood != null) perception = perception + understood;
                    }
                }
            }
        }
        else if (intent == Intent.TRADE_WITH_PEOPLE) { String[] r = trade.act(chronicle.id(), contactWith, tradeAct, text, resolvedAt, contact.armed(chronicle.id())); outcome = r[0]; perception = r[1]; }
        // Said to people who are not there (#37). Not a failure to understand — the act was recognised and
        // there was simply no one to receive it — so the refusal says that, and says what would answer it.
        else if (intent == Intent.UNKNOWN && meantForPeople) {
            outcome = "FAILED";
            perception = "You put that to people, and there are none within reach of this ground — no isle on it "
                + "or on any beside it, and nobody within hail. The words go out over empty country.";
        }
        else if (intent == Intent.CONTACT_PEOPLE) { String[] r = contact.act(chronicle.id(), chronicle.location(), contactWith, contactAct, text, resolvedAt, actionId); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.OBSERVE) {
            // Said plainly, this names a thing to climb (#37). It reached the ordinary ground-level survey and
            // reported SUCCEEDED on open grass running flat to every horizon — the Chronicle was told what they
            // saw from up a tree that is not there. Where one does stand, the act is real and the survey is what
            // they see from it.
            String climbing = climbsSomething(text) ? (standingTreesHere(chronicle.location())
                ? "You get a boot into the crook of a trunk and haul yourself up until the branches thin. "
                : null) : "";
            if (climbing == null) {
                outcome = "FAILED";
                perception = "You look for something to climb and there is nothing here that will take your weight — "
                    + "no trunk, no standing timber, nothing above the height of your own head.";
            } else {
                perception = climbing + survey(chronicle, resolvedAt);
                // AND THE NAMING QUESTION, ANSWERED WHEN THE ANSWER IS "NOTHING" (#37). The survey opens with
                // the name where there is one — "This is Reedwatch, a place you named and made your own" — and
                // on unnamed ground it opened with the reeds and the weather, which is a scene and not an
                // answer. Measured live: `what is this place called`, standing on a marsh nobody had named,
                // came back with the whole country and never said that it had no name.
                if (asksWhatThisPlaceIsCalled(text.toLowerCase(Locale.ROOT))
                    && !jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM chronicle_named_location " +
                                            "WHERE chronicle_id=? AND chunk_id=?)",
                                            Boolean.class, chronicle.id(), chronicle.location()))
                    perception = "You have put no name to this place. " + perception;
            }

        }
        else if (intent == Intent.MOVE && drivingStock(text.toLowerCase(Locale.ROOT))
                 && Direction.from(text) == null
                 && stockGroundUnderfoot(chronicle.location(), stockWantsWater(text.toLowerCase(Locale.ROOT)))) {
            // ALREADY STANDING WHERE THE DRIVE WOULD TAKE THEM (#37, matrix row 10). `put the oxen out to graze`
            // on pasture walked the herd off it, because the bearing looks only at the neighbours. For grass what
            // is left of the sentence is the state change — out, on this ground — so it is TURN_OUT_STOCK; for
            // water there is nothing to change. No step is taken, so no draught beast is worked and no arrival met.
            if (stockWantsWater(text.toLowerCase(Locale.ROOT))) perception = waterUnderfoot(chronicle.id());
            else { intent = Intent.TURN_OUT_STOCK; String[] r = items.turnOutStock(chronicle.id(), chronicle.location(), resolvedAt); outcome = r[0]; perception = r[1]; }
        }
        else if (intent == Intent.MOVE) {
            // A haul tired the team in silence, which made draft gear that does not fit the animal
            // indistinguishable from gear that does (#106). This is the commoner of the two hauling boundaries:
            // "travel north" is a MOVE, so a keeper who never says the word "journey" arrives here every time.
            perception = move(chronicle, text, actionId, resolvedAt);
            String hauledOn = items.workDraftBeasts(chronicle.id());
            if (!hauledOn.isEmpty()) perception = perception + hauledOn;
            // Onto a people's isle (#114): uninvited is trespass, and a people who hate you do not wait to be spoken to.
            if (conduct != null) {
                UUID arrived = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle.id());
                String met = arrived == null || arrived.equals(chronicle.location()) ? null : conduct.onArrival(chronicle.id(), arrived, resolvedAt, actionId);
                if (met != null) perception = perception + " " + met;
            }
            // A LADEN STEP IS NOW A LONGER STEP, so it must say so (#1042, requirement 6). The clock moved
            // further than the ground accounts for and nothing explained the difference, which is worse than
            // a long walk: it reads as the world being arbitrary. Said only when it bit -- an unladen step by
            // a rested body adds nothing, because walking is not a failure.
            String cost = com.devosphere.draugr.world.TravelPace.whatSlowedYou(ladenness, strengthLeft);
            if (cost != null) perception = perception + " " + cost;
            perception = withCompanion(chronicle.id(), perception, resolvedAt);
        }
        else if (intent == Intent.TRAVEL) {
            if (localZone != null) { jdbc.update("UPDATE chronicle SET current_zone=? WHERE id=?", localZone, chronicle.id()); perception = "You cross the settlement to " + localZone + ", a short walk over ground you know by heart."; }
            // A JOURNEY TO A KIND OF GROUND (#37). `walk into the forest`, `go to the river`, `head into the
            // marsh` — all of them reach TRAVEL, and TRAVEL wants a place it can call to mind: a map sketch, a
            // marker, a routine, somewhere visited. A kind of ground is none of those, so every one of them was
            // answered "you cannot call the way to mind clearly enough to set out" — while world_chunk has
            // always known exactly which way the forest lies, and WHICH_WAY says so when asked outright.
            //
            // The world knowing and not saying is this ticket's fifth face. So a journey that names ground
            // rather than a place is handed to the step, which resolves the bearing from GROUND_ASKED_FOR — the
            // same vocabulary WHICH_WAY answers from, so what the game SAYS lies north is what walking there
            // reaches. The remembered-place journey is untouched: this is only what happens when there is no
            // such place and the sentence named ground instead.
            else if (travel == null && namesGroundAsked(text.toLowerCase(Locale.ROOT))) {
                perception = move(chronicle, text, actionId, resolvedAt);
                perception = withCompanion(chronicle.id(), perception, resolvedAt);
            }
            else {
                String[] r = travelTo(chronicle, travel, resolvedAt, minutes, ladenness, strengthLeft); outcome = r[0]; perception = r[1];
                // A haul used to tire the team in silence, which made draft gear that does not fit the animal
                // indistinguishable from gear that does (#106). Only on a journey that happened.
                String hauled = items.workDraftBeasts(chronicle.id());
                if ("SUCCEEDED".equals(outcome) && !hauled.isEmpty()) perception = perception + hauled;
                // The journey's cost is moved, not removed: a ridden beast takes it. Draft fatigue already gates
                // haulage, so a keeper who rides everywhere finds their draft team useless when they need it.
                if (mount != null && "SUCCEEDED".equals(outcome)) {
                    items.tireRiddenBeast(mount, travel.distance());
                    perception = perception.replace("You set out,", "You set out at a ride,");
                }
                perception = withCompanion(chronicle.id(), perception, resolvedAt);
            }
        }
        // Tending a sick beast (#106/#108). V299 gave stock sickness with two ways out — clean ground and time —
        // and both are things a keeper does to the GROUND. This is the one they do to the animal.
        else if (intent == Intent.GROOM_ANIMAL) { String[] r = items.groomAnimal(chronicle.id(), resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.PARE_HOOVES) { String[] r = items.pareHooves(chronicle.id(), resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.TEND_ANIMAL) { String[] r = items.tendSickAnimal(chronicle.id(), resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.MARK) { String[] r = markLandmark(chronicle, text, actionId, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.URINATE || intent == Intent.DEFECATE) {
            boolean bowel = intent == Intent.DEFECATE;
            physiology.applyRelief(chronicle.id(), bowel);
            UUID waste = UUID.randomUUID();
            jdbc.update("INSERT INTO world_object (id, object_type, display_name, current_location_id) VALUES (?, 'WASTE', ?, ?)", waste, bowel ? "Human waste" : "Urine-soaked ground", chronicle.location());
            // The WASTE object above has existed since the beginning and nothing has ever read one, while
            // butchering, kept livestock and a monster's lair all foul the ground they are on (#77/#218). A pit
            // dug for the purpose takes it; on bare ground it stays where it is left.
            boolean pit = wildlife.somethingTakesReliefAt(chronicle.location());
            wildlife.recordRefuse(chronicle.location(), wildlife.reliefRefuse(chronicle.location(), bowel), resolvedAt);
            perception = "You take a brief moment away from the immediate ground around you."
                + (pit ? " The pit takes it, and covered over it goes no further than that."
                       : campIsGettingFoul(chronicle.location())
                         ? " The ground hereabouts is beginning to smell of use, and there is no pit dug to take any of it."
                         : "");
        } else if (intent == Intent.REST) {
            physiology.rest(chronicle.id(), minutes); items.restDraftBeasts(chronicle.id());
            // #30 — this line said "while the forest continues around you" wherever the Chronicle happened to be:
            // on open grassland, on a beach, on a mountainside, inside a cave. Narration must witness the world,
            // and a wood that is not there is the plainest way of failing that. The span IS known — the player may
            // have asked for two hours — and saying it is the difference between a pause and an afternoon.
            perception = "You remain still for " + exactSpan(minutes) + ", and the place goes on around you without you.";
            perception += bittenWhileStill(chronicle, resolvedAt, minutes);
        }
        // A SLEEP THE CHRONICLE DID NOT WAKE FROM (#900) is answered by the diedInTheSpan branch at the head of
        // this chain (#884), which generalised it: this branch used to say "you wake to a changed sky, the deep
        // tiredness lifted" to a body the cold had already killed, and the coda then blamed the cold.
        else if (intent == Intent.SLEEP) {
            // WHAT THE HEARTH HAD AGAINST WHAT WAS ASKED OF IT (#1000). #1023 raised the banking caps to 420
            // minutes bare-handed and 540 with a poker, so an eight-hour night is now reachable — but only with
            // a poker, and nothing told a Chronicle without one that their seven hours would not cover it. They
            // learned by waking cold, which is the same bookkeeping tedium from the other end.
            //
            // Read BEFORE the sleep, because the fire burns down during it: by the time the narration is written
            // the fuel is gone and the shortfall is unrecoverable. And reported as what HAPPENED rather than as
            // a prediction — the fire genuinely goes out partway, so this is the world being described, not a
            // warning bolted onto it.
            ChroniclePhysiologyService.Slept slept = physiology.sleep(chronicle.id(), minutes); items.restDraftBeasts(chronicle.id());
            perception = sleepNarration(true, slept.sheltered(), slept.bedded(), exactSpan(minutes),
                slept.whyShort(), slept.someRestTook(), slept.warmth());
            // Both numbers, and both read at the right moment (#1020): what the hearth had before the night,
            // captured ahead of the clock, and what is in it now — which is what `check the fire` will say on
            // the next action, so the two can no longer contradict each other.
            perception += theHearthThroughTheNight(hearthFuelBeforeTheNight, minutes,
                fire.fuelMinutesHere(chronicle.location()));
            perception += bittenWhileStill(chronicle, resolvedAt, minutes);
            // Stock left loose overnight are what predators come for (#108). A sleep spans the dark hours, so this
            // is where an unpenned herd is thinned — and waking to a gap in the flock is how a keeper learns of it.
            String lost = wildlife.raidUnprotectedStock(chronicle.id(), resolvedAt, isDark(resolvedAt) || isDark(resolvedAt.plus(java.time.Duration.ofMinutes(minutes))));
            if (lost != null) perception += " The stock are uneasy in the grey light, and short: something came in the night and took one of them. There is blood on the ground where nothing stood between them and it.";
            // And nothing sound around them is nothing holding them in (#108, V433): a night unwatched, one wanders.
            String strayed = wildlife.strayFromUnheldGround(chronicle.id(), resolvedAt, isDark(resolvedAt) || isDark(resolvedAt.plus(java.time.Duration.ofMinutes(minutes))));
            if (strayed != null) perception += " One " + strayed.replace('_', ' ') + " is gone from the herd by morning, with no blood anywhere: only tracks"
                + " going out across the ground, where nothing sound stood to hold them in.";
        }
        else if (intent == Intent.GATHER_FIBER) { int askedFibre=statedCountOf(text,12,FIBRE_WORDS); int bundles=items.gatherPlantFiber(chronicle.id(),chronicle.location(),resolvedAt,gatherBonus(text,chronicle.id()),askedFibre); outcome=bundles>0?"SUCCEEDED":"FAILED"; perception=bundles>0?"You patiently separate usable plant fiber from the living growth around you."+tally(bundles,"bundle","bundles")+shortOfWhatWasAsked(chronicle.id(),"plant_fiber",askedFibre,bundles):emptyHanded(chronicle.id(),"plant_fiber","plant fiber","You search through the growth, but leave it as it is."); gatherEffectType="PLANT_FIBER_GATHERED"; gatherPayloadKey="bundles"; gatherCount=bundles; }
        else if (intent == Intent.GATHER_STONE) {
            // A pick breaks stone out of the ground far faster than bare hands prising at it — a proper metal pick
            // (bronze/iron) quarries a real load, a knapped hammer or wooden pick rather less (#183). The metal a
            // Chronicle smelts thus earns them stone at scale too, beside finer ore. Fair no-op with no tool.
            boolean metalPick = items.hasAtLeast(chronicle.id(),"bronze_pickaxe",1) || items.hasAtLeast(chronicle.id(),"iron_pickaxe",1);
            boolean stonePick = !metalPick && (items.hasAtLeast(chronicle.id(),"primitive_pickaxe",1) || items.hasAtLeast(chronicle.id(),"stone_hammer",1));
            int quarry = metalPick ? 3 : stonePick ? 1 : 0;
            int askedStones=statedCountOf(text,12,STONE_WORDS); int stones=items.gatherFieldStones(chronicle.id(),chronicle.location(),resolvedAt,gatherBonus(text,chronicle.id())+quarry,askedStones); outcome=stones>0?"SUCCEEDED":"FAILED"; perception=stones>0?(metalPick?"You drive the pick into the ground and lever out a good load of stone, far more than bare hands could win.":"You work loose a few stones from the ground and carry them with you.")+tally(stones,"stone","stones")+shortOfWhatWasAsked(chronicle.id(),"field_stone",askedStones,stones):emptyHanded(chronicle.id(),"field_stone","stones","You turn over the ground for a while, then leave it undisturbed."); gatherEffectType="FIELD_STONE_GATHERED"; gatherPayloadKey="stones"; gatherCount=stones; }
        else if (intent == Intent.GATHER_BERRIES) { int berries=items.gatherWildBerries(chronicle.id(),chronicle.location(),resolvedAt,gatherBonus(text,chronicle.id())); outcome=berries>0?"SUCCEEDED":"FAILED"; perception=berries>0?"You gather ripe berries from the living growth."+tally(berries,"berry","berries"):emptyHanded(chronicle.id(),"wild_berries","berries","You search the low growth carefully, then let it settle back into place."); gatherEffectType="WILD_BERRIES_GATHERED"; gatherPayloadKey="berries"; gatherCount=berries; }
        else if (intent == Intent.GATHER_BRANCHES) { int askedWood=statedCountOf(text,12,WOOD_WORDS); int branches=items.gatherDryBranches(chronicle.id(),chronicle.location(),resolvedAt,gatherBonus(text,chronicle.id()),askedWood); outcome=branches>0?"SUCCEEDED":"FAILED"; perception=branches>0?(standingTreesHere(chronicle.location())?"You gather dry branches from beneath the trees.":"You work along the low scrub and the wind-broken ground, and gather what dry wood it has to give.")+tally(branches,"branch","branches")+shortOfWhatWasAsked(chronicle.id(),"dry_branch",askedWood,branches):emptyHanded(chronicle.id(),"dry_branch","dry wood",noDryWoodLeft(chronicle.id(),chronicle.location(),text)); gatherEffectType="DRY_BRANCH_GATHERED"; gatherPayloadKey="branches"; gatherCount=branches; }
        else if (intent == Intent.GATHER_CLAY) { String digger=items.diggingTool(chronicle.id()); boolean shovel="wooden_shovel".equals(digger); boolean stick=digger!=null&&!shovel; int dig=shovel?2:(stick?1:0); int lumps=items.gatherClay(chronicle.id(),chronicle.location(),resolvedAt,gatherBonus(text,chronicle.id())+dig); outcome=lumps>0?"SUCCEEDED":"FAILED"; perception=lumps>0?(shovel?"You bite the shovel deep into the bank and turn out heavy lumps of wet clay by the load.":stick?"You lever the earth open with the digging stick and prise free dense lumps of wet clay.":"You work the earth with your hands and pull free dense lumps of wet clay.")+tally(lumps,"lump","lumps"):"You search the ground for workable clay, but the earth here holds nothing useful."; gatherEffectType="CLAY_GATHERED"; gatherPayloadKey="lumps"; gatherCount=lumps;
            // THE GROUND IS NOT EMPTY WHEN THE SURVEY JUST NAMED A MATERIAL ON IT (#887). This dug for a clay
            // DEPOSIT — CLAY_DEPOSIT, RIVER_BANK, WETLAND and nothing else — and answered "the earth here
            // holds nothing useful" everywhere else. But SURFACE CLAY is a catalogued mineral of grassland,
            // highland and temperate forest, scraped by hand (V116), and `look around` on that same forest
            // tile had just named it. The survey and the act disagreed about one piece of ground, and the
            // player was blocked from a smoke vent by a refusal that was false where they stood.
            //
            // So the dug deposit is tried first, as it always was, and the ground's own scrapings answer for
            // it when there is no bank to cut. Said as what it is: grittier stuff that wants cleaning before
            // it will throw, which is exactly what clean_surface_clay is for.
            // Presence is asked SEPARATELY from the attempt, because scraping is a search and a lost search
            // is not an empty ground. Reading one as the other is how this refusal came to contradict the
            // survey in the first place.
            if (lumps == 0 && items.mineralLiesHere(chronicle.location(), "clay_lump_surface")) {
                String[] scraped = items.gatherMineral(chronicle.id(), chronicle.location(), "surface clay", resolvedAt);
                gatherEffectType = null; gatherPayloadKey = null; gatherCount = 0;
                if ("SUCCEEDED".equals(scraped[0])) {
                    outcome = "SUCCEEDED";
                    perception = "There is no bank here to cut, but the soft ground gives up surface clay to the "
                               + "hands — grittier than a dug deposit, and wanting cleaning before it will throw.";
                } else {
                    perception = "There is no bank here to cut. There IS clay in this ground — surface clay, "
                               + "thin and gritty under the leaf litter — but you work over it without turning "
                               + "up a patch worth scraping. It wants looking for again, or softer ground.";
                }
            } }
        else if (intent == Intent.GATHER_STONE_SLAB) { int slabs=items.gatherStoneSlab(chronicle.id(),chronicle.location(),resolvedAt); outcome=slabs>0?"SUCCEEDED":"FAILED"; perception=slabs>0?"You work broad, flat slabs of stone free from the rock and take up their considerable weight."+tally(slabs,"slab","slabs"):"You search the rock for a slab flat enough to work, but nothing here breaks away clean."; gatherEffectType="STONE_SLAB_GATHERED"; gatherPayloadKey="slabs"; gatherCount=slabs; }
        else if (intent == Intent.GATHER_PLANT) { String[] r=items.gatherPlant(chronicle.id(),chronicle.location(),text,resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.PLANT_TREE) { String[] r=items.plantTree(chronicle.id(),chronicle.location(),resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.FORAGE_GROUND) { String[] r=items.forageGround(chronicle.id(),chronicle.location(),text,resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.FELL_TREE) { String[] r=items.fellTree(chronicle.id(),chronicle.location(),text,resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.COPPICE) { String[] r=items.coppice(chronicle.id(),chronicle.location(),text,resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.TILL_GROUND) { String[] r=items.tillGround(chronicle.id(),chronicle.location(),resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.SOW) { String[] r=items.sowCrop(chronicle.id(),chronicle.location(),resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.HARVEST_CROP) { String[] r=items.harvestCrop(chronicle.id(),chronicle.location(),resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.TAKE_STOCK_OF_CAMP) perception = campStocktake(chronicle.location(), chronicle.id());
        else if (intent == Intent.READ_THE_SKY) perception = skyReading(chronicle.location(), resolvedAt);
        else if (intent == Intent.WHICH_WAY) perception = whichWay(chronicle.location(), text, resolvedAt, ladenness, strengthLeft);
        else if (intent == Intent.CHECK_FIRE) perception = fire.fireReading(chronicle.id(), chronicle.location(), resolvedAt, darkHoursLeft(resolvedAt));
        else if (intent == Intent.CHECK_CROP) { String[] r = items.cropStanding(chronicle.id(), chronicle.location(), resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.CHECK_STANDING) {
            // Null when no people are in reach, so the honest answer is that there is nobody to stand with.
            String how = conduct == null ? null : conduct.standingReading(chronicle.id(), chronicle.location(), resolvedAt);
            perception = how != null ? how
                : "There are no people within reach of this ground to have a view of you — no isle on it or on "
                + "any beside it. How you stand with anybody is a thing to be found out where they live.";
        }
        // ASKING WHERE A THING IS, rather than what you have (#37). A dispatch split, not a new intent — the two
        // share every noun and differ only in the question word, which is the same shape as the trap lift and
        // the trap line. `where is my knife` reached nothing at all, while the world has been telling players
        // "what there is of it sits at your Wood Store" inside process refusals for some time: the knowledge
        // existed and was reachable from exactly one place. Falls through to the stocktake when the sentence
        // names no item, so "where is my gear" is still answered by listing it.
        else if (intent == Intent.TAKE_STOCK_OF_GEAR && askingWhereAThingIs(text.toLowerCase(Locale.ROOT))
                 && items.whereDidIPutIt(chronicle.id(), chronicle.location(), text) != null)
            perception = items.whereDidIPutIt(chronicle.id(), chronicle.location(), text);
        else if (intent == Intent.TAKE_STOCK_OF_GEAR) perception = items.gearStocktake(chronicle.id(), text);
        else if (intent == Intent.TAKE_STOCK_OF_FOOD) perception = items.foodStocktake(chronicle.id(), chronicle.location(), resolvedAt);
        else if (intent == Intent.JUDGE_HAULAGE) perception = items.judgeHaulage(chronicle.id());
        else if (intent == Intent.JUDGE_WATER) { String[] r = judgeWater(chronicle.location()); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.JUDGE_FOOD) perception = items.judgeFood(chronicle.id(), chronicle.location(), text.toLowerCase(java.util.Locale.ROOT));
        else if (intent == Intent.LINE_GARMENT) { String[] r = items.lineGarment(chronicle.id(), text, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.WATER_CROP) { String[] r = items.waterCrop(chronicle.id(), chronicle.location(), resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.SCARE_BIRDS) { String[] r = items.scareBirdsFromCrop(chronicle.id(), chronicle.location(), resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.JUDGE_CROSSING) { String[] r = judgeCrossing(chronicle, text); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.JUDGE_LIGHT) { String[] r = judgeLight(chronicle, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.JUDGE_MAKING) {
            // THE BILLS THAT LIVE IN CODE ARE ASKED FIRST (#1152). A trap and a camp structure are named plainly in a
            // question and are not in material_process, so the catalogue reading below cannot find them.
            String[] r = wildlife.whatATrapTakes(chronicle.id(), chronicle.location(), text);
            if (r == null) r = construction.whatItTakes(chronicle.id(), chronicle.location(), text);
            if (r == null) r = items.judgeMaking(chronicle.id(), chronicle.location(), text); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.JUDGE_CLOTHING) { String[] r = judgeClothing(chronicle, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.JUDGE_PLACE) { String[] r = judgePlace(chronicle); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.JUDGE_CAMP_GROUND) { String[] r = judgeCampGround(chronicle, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.JUDGE_FISHING_WATER) { String[] r = wildlife.judgeFishingWater(chronicle.id(), chronicle.location(), resolvedAt, waterNamed(chronicle.location())); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.JUDGE_TOOLS) { String[] r = judgeTools(chronicle); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.JUDGE_UNSEEN) { String[] r = judgeUnseen(chronicle, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.TURN_OUT_STOCK) { String[] r = items.turnOutStock(chronicle.id(), chronicle.location(), resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.BRING_IN_STOCK) { String[] r = items.bringInStock(chronicle.id(), chronicle.location(), resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.SLAUGHTER_STOCK) { WildlifeEncounterService.EncounterResult r = wildlife.slaughterStock(chronicle.id(), chronicle.location(), text, actionId, resolvedAt); outcome = r.outcome(); perception = r.narration(); }
        else if (intent == Intent.JUDGE_WHERE_TO_GO) { String[] r = judgeWhereToGo(chronicle); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.JUDGE_WORK_IN_HAND) { String[] r = judgeWorkInHand(chronicle, text, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.JUDGE_LEARNING) { String[] r = judgeLearning(chronicle); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.JUDGE_FLORA) { String[] r = judgeFlora(chronicle.location()); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.JUDGE_RAISING) { String[] r = judgeRaising(chronicle); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.HIDE_TRAIL) { String[] r = wildlife.hideTrail(chronicle.id(), chronicle.location(), resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.WEED_CROP) { String[] r=items.tendCrop(chronicle.id(),chronicle.location(),resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.CLEAR_LAND) { String[] r=items.clearLand(chronicle.id(),chronicle.location(),resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.PROCESS_MATERIAL) { String[] r=items.runProcess(chronicle.id(),chronicle.location(),text,resolvedAt); outcome=r[0]; perception=r[1]; if (r.length > 2) learned = r[2]; }
        else if (intent == Intent.CRAFT_FIRE_TOOL) { String[] r=items.craftFireTool(chronicle.id(),text,resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.GATHER_MINERAL) { String[] r=items.gatherMineral(chronicle.id(),chronicle.location(),text,resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.CRAFT_GARMENT) { String[] r=items.craftGarment(chronicle.id(),text,resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.LURE) { WildlifeEncounterService.EncounterResult r=wildlife.lure(chronicle.id(),chronicle.location(),resolvedAt,text); outcome=r.outcome(); perception=r.narration(); }
        else if (intent == Intent.SET_TRAP) { WildlifeEncounterService.EncounterResult r=wildlife.setTrap(chronicle.id(),chronicle.location(),resolvedAt,text,setsAsked); outcome=r.outcome(); perception=r.narration(); }
        // TAKING A TRAP UP IS NOT CHECKING IT (#37, V418). `take up the snare` answered "The trap stands as you
        // left it" — the player asked to REMOVE it and was told it was still standing. Split here rather than by
        // a new intent, because the two share every word of their subject and differ only in the verb: checking
        // leaves the set standing, lifting takes it out of the run and recovers what it was built from.
        else if (intent == Intent.CHECK_TRAP && liftingTheSet(text.toLowerCase(Locale.ROOT)))
            { WildlifeEncounterService.EncounterResult r=wildlife.liftTrap(chronicle.id(),chronicle.location(),resolvedAt); outcome=r.outcome(); perception=r.narration(); }
        // Asking after the LINE, rather than working the ground you stand on — the same dispatch split as the
        // lift, and for the same reason: no new word distinguishes them, only the verb. A count, a tally of what
        // has been taken, or "how is the trap line" is a question about ground you are NOT on, which is why the
        // per-chunk check could never answer it: it reported "nothing of yours standing here" to a trapper with
        // sets across the valley. Read-only, so asking can never spring or cost anything.
        else if (intent == Intent.CHECK_TRAP && askingAfterTheLine(text.toLowerCase(Locale.ROOT)))
            { WildlifeEncounterService.EncounterResult r=wildlife.trapLineStocktake(chronicle.id(),chronicle.location(),resolvedAt,askingWhatWasTaken(text.toLowerCase(Locale.ROOT))); outcome=r.outcome(); perception=r.narration(); }
        // EMPTYING IS ITS OWN ACT (#1026). Checking a trap used to harvest it — create the yield, spring the
        // trap, destroy its object — so looking and taking were one thing and neither could happen alone.
        // Taking the catch out is work: lifting an animal from a pit, shaking a fish out of a funnel. It has
        // its own card (V494), dearer than a look and cheaper than building the set.
        // THE WEIR IS EMPTIED AND LOOKED INTO BY THE SAME TWO ACTS (#1026, V501), rather than by two more
        // intents of its own. One act per thing DONE, not one per thing it is done to — and it means the costs
        // V309, V310 and V494 already settled apply to the weir without being written a second time and
        // drifting from them. A placed set on the ground is answered first, because a Chronicle who has set a
        // snare beside their weir and says "check the trap" means the snare.
        else if (intent == Intent.EMPTY_TRAP) {
            WildlifeEncounterService.EncounterResult r = nothingOfYoursIsSetHere(chronicle.location())
                ? wildlife.emptyTheWeir(chronicle.id(),chronicle.location(),resolvedAt) : null;
            if (r == null) r = wildlife.emptyTrap(chronicle.id(),chronicle.location(),resolvedAt);
            outcome=r.outcome(); perception=r.narration();
        }
        // RESETTING AND REBAITING, the last act on #1026 (V502). Its own card because it is its own work and
        // a far smaller piece of it than setting: the siting is chosen and the materials are already spent.
        else if (intent == Intent.RESET_TRAP) {
            WildlifeEncounterService.EncounterResult r = wildlife.resetTrap(chronicle.id(),chronicle.location(),resolvedAt);
            // With no set of theirs on this ground there is nothing to reset, and `bait the trap` is then a
            // request to put bait out — which is what #37 decided it meant before rebaiting existed. That
            // decision holds for exactly the case it was made about, so it is kept rather than overruled.
            if (r == null) { r = wildlife.lure(chronicle.id(),chronicle.location(),resolvedAt,text); intent = Intent.LURE; }
            outcome=r.outcome(); perception=r.narration();
        }
        else if (intent == Intent.CHECK_TRAP) {
            WildlifeEncounterService.EncounterResult r = nothingOfYoursIsSetHere(chronicle.location())
                ? wildlife.lookIntoTheWeir(chronicle.location(),resolvedAt) : null;
            if (r == null) r = wildlife.checkTrap(chronicle.id(),chronicle.location(),actionId,resolvedAt,text);
            outcome=r.outcome(); perception=r.narration();
        }
        else if (intent == Intent.TAME) { WildlifeEncounterService.EncounterResult r=wildlife.tame(chronicle.id(),chronicle.location(),actionId,resolvedAt,text); outcome=r.outcome(); perception=r.narration(); }
        else if (intent == Intent.TRACK) { WildlifeEncounterService.EncounterResult r=wildlife.track(chronicle.id(),chronicle.location(),actionId,resolvedAt,attentionLevel(text,intent),capability.familiarity(chronicle.id(),"ATTENTION")); outcome=r.outcome(); perception=r.narration(); }
        else if (intent == Intent.SCOUT) { WildlifeEncounterService.EncounterResult r=wildlife.scoutBoundary(chronicle.id(),chronicle.location(),attentionLevel(text,intent),capability.familiarity(chronicle.id(),"ATTENTION")); outcome=r.outcome(); perception=r.narration(); }
        else if (intent == Intent.BUILD_FENCE) { String[] r=construction.buildFence(chronicle.id(),chronicle.location(),text,resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.BUILD_PEN) { String[] r=construction.buildPen(chronicle.id(),chronicle.location(),text,resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.TAKE_ANIMAL_YIELD) { WildlifeEncounterService.EncounterResult r=wildlife.takeTamedYield(chronicle.id(),resolvedAt,text); outcome=r.outcome(); perception=r.narration(); }
        else if (intent == Intent.FEED_ANIMAL) { String[] r=items.feedDraftBeasts(chronicle.id(),resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.BUILD_LOOKOUT) { String[] r=construction.buildLookout(chronicle.id(),chronicle.location(),resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.BUILD_FUEL_RACK) { String[] r=construction.buildFuelRack(chronicle.id(),chronicle.location(),resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.BUILD_LATRINE) { String[] r=construction.buildLatrine(chronicle.id(),chronicle.location(),resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.BUILD_TOOL_SHED) { String[] r=construction.buildToolShed(chronicle.id(),chronicle.location(),resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.BUILD_SMOKE_VENT) { String[] r=construction.buildSmokeVent(chronicle.id(),chronicle.location(),resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.BUILD_STORAGE_AREA) { String[] r=construction.buildStorageArea(chronicle.id(),chronicle.location(),resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.RESTORE_HABITAT) { String[] r=wildlife.restoreHabitat(chronicle.location(),30,resolvedAt); outcome=r[0]; perception=r[1]; }
        else if (intent == Intent.FISH) { WildlifeEncounterService.EncounterResult r=wildlife.fish(chronicle.id(),chronicle.location(),actionId,resolvedAt,text); outcome=r.outcome(); perception=r.narration(); }
        else if (intent == Intent.RELEASE_CATCH) { WildlifeEncounterService.EncounterResult r=wildlife.releaseTheCatch(chronicle.id(),chronicle.location(),resolvedAt,text); outcome=r.outcome(); perception=r.narration(); }
        else if (intent == Intent.SNARE) { WildlifeEncounterService.EncounterResult r=wildlife.snare(chronicle.id(),chronicle.location(),actionId,resolvedAt); outcome=r.outcome(); perception=r.narration(); }
        else if (intent == Intent.RAID_NEST) { WildlifeEncounterService.EncounterResult r = wildlife.robNest(chronicle.id(), chronicle.location(), resolvedAt, actionId); outcome = r.outcome(); perception = r.narration(); }
        else if (intent == Intent.RAID_HIVE) { PhysicalItemService.InsectHarvest r=items.raidHive(chronicle.id(),chronicle.location(),text,resolvedAt); outcome=r.outcome(); perception=r.narration(); applyInsectHazard(chronicle.id(),r,actionId,resolvedAt); }
        else if (intent == Intent.COLLECT_INSECTS) { PhysicalItemService.InsectHarvest r=items.collectInsects(chronicle.id(),chronicle.location(),text,resolvedAt); outcome=r.outcome(); perception=r.narration(); applyInsectHazard(chronicle.id(),r,actionId,resolvedAt); }
        else if (intent == Intent.EAT) { String[] r = eat(chronicle.id(), text, actionId, resolvedAt); outcome = r[0]; perception = r[1]; if("SUCCEEDED".equals(outcome)) wildlife.recordRefuse(chronicle.location(),2,resolvedAt); }
        else if (intent == Intent.COOK_MEAT) {
            // The fire cooks four things now (V396), so the prose must say which. It called a cooked fish
            // "the meat" otherwise, which is the catalogue token in prose form: a new food that nothing names.
            FireService.CookedAtFire done=fire.cookOverFire(chronicle.id(),chronicle.location(),resolvedAt,text);
            int cooked=done.pieces();
            String it=done.what()==null?"meat":done.what();
            if(cooked>1) perception="You lay several pieces of "+it+" out over the steady heat and turn them until each darkens through — a batch done at once.";
            else if(cooked==1) perception="You hold the "+it+" over the steady heat until its surface changes and darkens.";
            else {outcome="FAILED";perception=done.hadFire()
                ? "You have nothing raw within reach that a fire could cook — nothing to lay over the heat."
                : "There is no fire burning here to cook anything over.";}
            if(cooked>=1) wildlife.recordRefuse(chronicle.location(),4,resolvedAt); }
        else if (intent == Intent.DRINK) {
            // A DRINK THAT IS NOT WATER IS STILL A DRINK (#962). This branch looked for water and nothing
            // else, so `drink the herbal infusion` with one in the pack was answered "there is no water here
            // fit to drink". Only when the sentence NAMES it -- a bare `drink` still means water, and still
            // takes the safest measure carried, which is what a thirsty person means.
            String drinkable = items.aNamedDrinkInReach(chronicle.id(), text.toLowerCase(Locale.ROOT));
            if (drinkable != null) {
                String[] r = eatItem(chronicle.id(), drinkable, actionId, resolvedAt);
                outcome = r[0]; perception = r[1];
            } else {
            // The safest water you carry first (boiled > filtered > raw), else raw from a source in reach. Raw and
            // standing water carry a gut-illness risk that accumulates; boiled water and a clean moving source do not (#71).
            // A water ladle (#78) draws the clearer water off the top instead of dipping the whole vessel into the
            // silt, so it takes the edge off drinking untreated water — never as safe as boiling or filtering, but
            // a real, cheap improvement on a careless gulp. Closes the water_ladle dead-craft (#257).
            boolean ladle = items.hasAtLeast(chronicle.id(), "water_ladle", 1);
            // A silver cup (#188) keeps untreated water sweet — the bright metal holds off the rot, so raw or
            // standing water drunk from it sits far easier in the gut than from a skin: the safest way to drink
            // untreated water short of boiling. Best of the untreated-water eases; ripple-safe when none is carried.
            boolean silver = items.hasAtLeast(chronicle.id(), "silver_cup", 1);
            // A NAMED SOURCE IS THE DRINK (#931). The pack used to win whatever was said, so `drink from the
            // spring` drank a skin filled somewhere else and told the player so — the spring, its walled head,
            // the draw below a sand bed, none of it touched while anything was carried. Naming the water is a
            // different sentence from `drink water`, which still takes the safest measure you carry.
            boolean namedSource = namesAWaterSource(text.toLowerCase(Locale.ROOT));
            String carried = namedSource ? null : items.bestWaterCarried(chronicle.id());
            if (carried != null) {
                items.consumeOne(chronicle.id(), carried, resolvedAt); physiology.drink(chronicle.id(), carried);
                if ("clean_water".equals(carried)) perception = "You drink your fill of the boiled water — clean, flat, and safe.";
                else if ("filtered_water".equals(carried)) {
                    // A fired clay filter (charcoal and sand packed in a hard-fired vessel, #59/#78) clarifies better
                    // than the improvised bark-and-charcoal cone (#141), so water run through it is cleaner to drink —
                    // the terminal edge that makes the costly fired filter worth firing over the free stand-in.
                    boolean firedFilter = items.hasAtLeast(chronicle.id(), "clay_water_filter", 1);
                    physiology.applyWaterborneRisk(chronicle.id(), firedFilter ? 1 : 2);
                    perception = firedFilter ? "You drink the filtered water; run through the fired clay filter it comes clearer still — cleaner than a bark cone could leave it, though short of a boil." : "You drink the filtered water; it runs clearer than it was, though not beyond all doubt.";
                }
                else { physiology.applyWaterborneRisk(chronicle.id(), silver ? 2 : ladle ? 3 : 5); perception = silver ? "You drink the raw water from the silver cup; something in the bright metal keeps it sweeter than it has any right to be, and it sits easy." : ladle ? "You draw the raw water with the ladle, skimming the clearer water off the top; it eases the dryness and sits a little easier for the care." : "You drink the raw water you carry. It eases the dryness, but sits uneasy in the gut."; }
            } else if (waterInReach(chronicle.location())) {
                physiology.drink(chronicle.id());
                // Named for the water actually drunk from (#37): it said "the standing water" at a fast stream.
                String drunkFrom = waterNamed(chronicle.location());
                if (safeWaterSource(chronicle.location())) perception = "You drink from " + drunkFrom + " and let the cold settle in your throat.";
                else { DrawTreatment through = drawTreatment(chronicle.location()); physiology.applyWaterborneRisk(chronicle.id(), Math.max(1, (silver ? 3 : ladle ? 4 : 6) - (through == null ? 0 : through.clarifies()))); perception = through != null ? (naturalWaterHere(chronicle.location())
                        // The usual case: a stream or a spring is the water, and the structure is what it is drawn
                        // through on the way to the mouth.
                        ? "You draw the water off through the " + through.name() + " beside " + drunkFrom + " and drink; it comes clearer than the source itself, though it has not been boiled."
                        // A well or a catchment on dry ground IS the water, so it cannot be beside it (#77). This
                        // read "through the well beside the water here", which invents a second source.
                        : "You draw water from the " + through.name() + " and drink; it comes up clearer than any standing pool would, though it has not been boiled.") : silver ? "You dip the silver cup into " + drunkFrom + " and drink; the bright metal keeps it from turning the gut as it otherwise would." : ladle ? "You dip the ladle into " + drunkFrom + " and draw from above the silt; it is still not clean, but the gut will fare better than from a careless gulp." : "You drink from " + drunkFrom + ". It eases the dryness, but it is not clean, and the gut will know it."; }
            } else { outcome = "FAILED"; perception = noWaterToDrink(chronicle.location(), beforeWeather)
                // Named water that is not here is refused, never quietly swapped for the pack (#931) — but the
                // player is told the pack is still an answer, since that is the next thing they will want.
                + (namedSource && items.bestWaterCarried(chronicle.id()) != null ? " The water you carry is still with you, if you mean to drink that." : ""); }
            }
        }
        else if (intent == Intent.COLLECT_WATER) {
            // THE SKY IS A SOURCE (#37). Standing in a downpour with a vessel on your arm and being told "there
            // is no water here to fill from" was the plainest falsehood in the water chain, and the world knew
            // better in the same breath: DRINK already answered "rain wets your face and runs off your hands".
            // The ground's own water comes first — a stream fills a skin faster than a held-out bowl ever will,
            // and this branch only speaks where the old refusal spoke.
            boolean groundWater = waterInReach(chronicle.location());
            String sky = beforeWeather == null ? "CLEAR" : beforeWeather;
            if (!groundWater && ("RAIN".equals(sky) || "STORM".equals(sky))) {
                if (!items.hasWaterVessel(chronicle.id())) { outcome = "FAILED"; perception = "Rain is falling and you have nothing to catch it in; it runs off your hands as fast as it lands in them."; }
                else {
                    // Less than a stream gives, because this is what falls into the mouth of a vessel while you
                    // hold it, not a vessel pushed under water. A storm drives more of it in.
                    int n = items.fillWaterVessels(chronicle.id(), "raw_water", "Raw water", "STORM".equals(sky) ? 2 : 1, resolvedAt).measures();
                    outcome = n > 0 ? "SUCCEEDED" : "FAILED";
                    perception = n == 0 ? "Your vessels are already brimful; the rain has nowhere to go but past you."
                        : "STORM".equals(sky)
                            ? "You set your vessel out in the storm and the rain drives into it; it fills faster than you could carry it from any stream — raw still, and better boiled."
                            : "You hold your vessel out to the rain and let it fill. It comes in slowly, and it is raw, but it is the cleanest water this ground will give you.";
                }
            }
            // Snow is water that will not pour. Said plainly, with what it would take, rather than refused as
            // though the sky were empty — and melting it is BOIL_WATER's work, which this names instead of
            // quietly duplicating.
            else if (!groundWater && "SNOW".equals(sky)) { outcome = "FAILED"; perception = "Snow is coming down, and snow will not fill a vessel — it has to be melted first, over a fire and in something that can take the flame."; }
            else if (!groundWater) { outcome = "FAILED"; perception = "There is no water here to fill from — no stream, spring, or standing water within reach, and nothing falling out of the sky."; }
            else if (!items.hasWaterVessel(chronicle.id())) { outcome = "FAILED"; perception = "The water is here, but nothing you carry will hold it; what you scoop up runs out between your fingers."; }
            else {
                // A sand filter bed (#77) is drawn off beneath the sand, so what fills the vessel is already filtered.
                DrawTreatment bed = drawTreatment(chronicle.location());
                boolean filtered = bed != null && bed.filtered();
                // THE WATER GOES IN THE VESSEL (#918). It used to be created in the Chronicle's hands while
                // the prose said "you fill your vessel", so Storage showed 0.0 L in every container and Load
                // listed the water carried loose beside them — three panels disagreeing about one act.
                PhysicalItemService.Filled filled = filtered
                    ? items.fillWaterVessels(chronicle.id(), "filtered_water", "Filtered water", 3, resolvedAt)
                    : items.fillWaterVessels(chronicle.id(), "raw_water", "Raw water", 3, resolvedAt);
                int n = filled.measures();
                outcome = n > 0 ? "SUCCEEDED" : "FAILED";
                String into = filled.vessel() == null ? "your vessel" : "your " + filled.vessel();
                perception = n == 0 ? "Your vessels are already brimful; there is no room for more water."
                    : filtered ? "You fill " + into + " at the draw below the " + bed.name() + "; the water comes through the sand clear — filtered, though not yet boiled."
                    : "You fill " + into + " with water from the source here — raw, and carrying whatever the source carries.";
            }
        }
        else if (intent == Intent.BOIL_WATER) {
            boolean fireproof = items.hasFireproofVessel(chronicle.id());
            boolean stoneBoil = items.hasAtLeast(chronicle.id(), "boiling_stone_set", 1) && items.hasWaterVessel(chronicle.id());
            if (!fireInReach(chronicle.location())) { outcome = "FAILED"; perception = "There is no fire burning here to boil water over."; }
            else if (!fireproof && !stoneBoil) { outcome = "FAILED"; perception = "You have nothing that can take a boil — a fireproof clay or soapstone vessel to set on the flame, or a set of hot stones to drop into a vessel of water."; }
            else {
                int n = items.convertWater(chronicle.id(), "raw_water", "clean_water", "Boiled water", 3, resolvedAt);
                if (n == 0 && waterInReach(chronicle.location()) && items.hasWaterVessel(chronicle.id()))
                    n = items.fillWaterVessels(chronicle.id(), "clean_water", "Boiled water", 3, resolvedAt).measures();
                outcome = n > 0 ? "SUCCEEDED" : "FAILED";
                // NAME THE VESSEL THAT IS ACTUALLY ON THE FLAME (#907). The AI's added sentence described the
                // sides of a METAL container going too hot to touch, to a Chronicle whose only water vessel
                // was a fired clay cup — the narrator was never told what the water was in, so it furnished
                // one. The deterministic line names it, and the narrator elaborates on what it is given.
                String pot = items.plainNameOfBestVessel(chronicle.id());
                perception = n == 0 ? "You have no water to boil and no source and vessel to draw and boil it from."
                    : fireproof ? "You set the " + pot + " on the fire and bring the water to a hard, rolling boil, until it is clean and safe to drink."
                    : "You heat the stones in the fire and drop them hissing into the " + pot + ", one after another, until the water rolls to a clean boil.";
            }
        }
        else if (intent == Intent.MELT_SNOW) {
            // SNOW IS WATER THAT WILL NOT POUR, AND SOMEBODY HAD ALREADY SAID SO (#1127). COLLECT_WATER's own
            // snow branch tells the player "it has to be melted first, over a fire and in something that can
            // take the flame", and its comment names BOIL_WATER as the act that would do it "instead of quietly
            // duplicating" it. BOIL_WATER had never heard of snow. It converts raw water already carried, or
            // draws from a source in reach, and otherwise answers "You have no water to boil and no source and
            // vessel to draw and boil it from" -- to a Chronicle standing in winter with a fire going. A
            // promise made in one branch's prose and kept in none is this codebase's declared-but-ignored
            // shape, and the player who filed this got the DRINK refusal instead: "no stream, no spring".
            com.devosphere.draugr.simulation.BiomeClimate.Local air = localClimate(chronicle.location());
            // No depth of lying snow is modelled anywhere, so this asks the two questions the world CAN
            // answer: is it coming down now, and is this ground cold enough to have kept what fell. Above
            // freezing, snow is going to water without anyone's help -- which is why the Chronicle who filed
            // this, under a clear sky at 6.2C, is told there is none, and told it about SNOW rather than
            // about streams and springs. An honest refusal naming the real gap was all that run needed.
            boolean snowLies = "SNOW".equals(air.kind()) || air.temperatureC() <= 0.0;
            boolean fireproof = items.hasFireproofVessel(chronicle.id());
            boolean anyVessel = items.hasWaterVessel(chronicle.id());
            long degrees = Math.round(air.temperatureC());
            if (!snowLies) {
                outcome = "FAILED";
                perception = "There is no snow lying here to melt. Nothing is coming down, and at " + degrees
                    + "\u00B0C this ground would not keep what fell.";
            }
            else if (!fireInReach(chronicle.location())) {
                outcome = "FAILED";
                perception = "There is snow enough here to melt, and no fire to melt it over. Snow taken into "
                    + "the mouth as it is costs the body more warmth than the water is worth.";
            }
            else if (!fireproof && !anyVessel) {
                outcome = "FAILED";
                perception = "There is snow and there is fire, and nothing to melt it in. Snow banked against "
                    + "the coals hisses off as steam and leaves you nothing to carry.";
            }
            // ON THE FLAME, it melts and goes straight on to a rolling boil, so what comes off it is already
            // safe: the same water BOIL_WATER produces, by the same reasoning, and named the same way.
            else if (fireproof) {
                PhysicalItemService.Filled filled =
                    items.fillWaterVessels(chronicle.id(), "clean_water", "Boiled water", 2, resolvedAt);
                int n = filled.measures();
                outcome = n > 0 ? "SUCCEEDED" : "FAILED";
                String into = filled.vessel() == null ? "your vessel" : "your " + filled.vessel();
                perception = n == 0
                    ? "Your vessels are already brimful; there is nowhere to put meltwater."
                    : "You pack snow into " + into + " and set it on the fire. It sinks to a fraction of its "
                      + "bulk as it goes, and you feed in more as it does, until what stands in the bottom "
                      + "rolls to a boil -- clean, and dearly bought in fuel.";
            }
            // BESIDE the fire, in something that cannot take the flame, is what the player actually described.
            // It melts, and that is all it does: melted snow is raw water, and this says so rather than
            // quietly promoting it. Less of it, too, because radiant heat is slower than a pot on the coals.
            else {
                PhysicalItemService.Filled filled =
                    items.fillWaterVessels(chronicle.id(), "raw_water", "Raw water", 1, resolvedAt);
                int n = filled.measures();
                outcome = n > 0 ? "SUCCEEDED" : "FAILED";
                String into = filled.vessel() == null ? "your vessel" : "your " + filled.vessel();
                perception = n == 0
                    ? "Your vessels are already brimful; there is nowhere to put meltwater."
                    : "You set " + into + " close in beside the fire and feed snow into it a handful at a "
                      + "time. It comes slowly, and what you end with is meltwater and nothing more -- raw "
                      + "still, and better boiled before you trust it.";
            }
        }
        else if (intent == Intent.FILTER_WATER) {
            // A fired clay filter clears best; a bare-hand bark-and-charcoal cone (#141) is the first-hours
            // stand-in — either will do to pour raw water through and clarify it.
            boolean clay = items.hasAtLeast(chronicle.id(), "clay_water_filter", 1);
            boolean bark = !clay && items.hasAtLeast(chronicle.id(), "bark_water_filter", 1);
            if (!clay && !bark) { outcome = "FAILED"; perception = "You have no water filter to pour through — a bark-and-charcoal filter, or a fired clay one, must be made first."; }
            else { int n = items.convertWater(chronicle.id(), "raw_water", "filtered_water", "Filtered water", 3, resolvedAt); outcome = n > 0 ? "SUCCEEDED" : "FAILED"; perception = n > 0 ? (clay ? "You pour the raw water slowly through the clay filter; it comes out the other side notably clearer." : "You pour the raw water slowly through the bark-and-charcoal cone; it drips out the bottom clearer and less foul than it went in.") : "You have no raw water to pour through the filter."; }
        }
        else if (intent == Intent.WASH) { if(waterInReach(chronicle.location())){boolean soap=items.hasAtLeast(chronicle.id(),"soap",1)&&items.consumeOne(chronicle.id(),"soap",resolvedAt);physiology.wash(chronicle.id(),soap);perception=soap?"You work the soap into a lather and scrub down; the water carries off far more than it would alone, and you come up clean.":"Cold water runs over your hands and skin, carrying away some of the dirt.";}
            // #911: the sea is no water to drink, but a body can wash in it. Soap will not lather in salt water, so it
            // is kept rather than spent. The wetting is the same as any wash, so the cold of a night sea still tells.
            else if(seaInReach(chronicle.location())){boolean soapHeld=items.hasAtLeast(chronicle.id(),"soap",1);physiology.wash(chronicle.id(),false);perception="You wade into the edge of the sea and scrub down in it. The salt water is bitterly cold and stings in every scratch, but the dirt comes away, and you come out wet through and stiff with salt."+(soapHeld?" Your soap will not raise a lather in sea water, so you keep it for fresh.":"");}
            else{outcome="FAILED";perception="You look for water to wash in, but there is none here — the ground is dry, and nothing runs or stands within reach.";} }
        else if (intent == Intent.WARM_BODY) { if(fireInReach(chronicle.location())){physiology.warmByFire(chronicle.id());perception="You crouch close to the fire and hold out your hands, letting its heat soak in until the chill loosens its grip.";}else{outcome="FAILED";perception="You cast about for warmth, but there is no fire burning within reach — only the cold air and colder ground.";} }
        else if (intent == Intent.DRY_BODY) { if(fireInReach(chronicle.location())||shelterInReach(chronicle.location())){physiology.dryOff(chronicle.id());perception="Out of the wet, you work the damp from your skin and clothes until you are drier than you were.";}else{outcome="FAILED";perception="You try to dry off, but with no fire and no cover here the damp only clings the harder.";} }
        else if (intent == Intent.COOL_BODY) { if(shelterInReach(chronicle.location())||waterInReach(chronicle.location())){physiology.coolOff(chronicle.id());perception="You get out of the sun and let the heat bleed off you until your head clears a little.";}else{outcome="FAILED";perception="You look for shade or water to cool in, but there is none here — the heat has nowhere to go.";} }
        else if (intent == Intent.SHELTER_BODY) { if(shelterInReach(chronicle.location())){physiology.shelterFromWeather(chronicle.id());perception="You duck under the shelter and out of the weather, and the worst of it stops reaching you.";}else{outcome="FAILED";perception="You look for cover, but there is none built here — nothing stands between you and the weather.";} }
        else if (intent == Intent.STRETCH) { physiology.stretch(chronicle.id()); perception="You stretch and work the stiffness out of your limbs, and stand a little easier for it."; }
        else if (intent == Intent.MAKE_BED) { String[] r = construction.makeBed(chronicle.id(), chronicle.location(), resolvedAt, text); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.MAINTAIN_CAMP) { String[] r = construction.maintainCamp(chronicle.id(), chronicle.location(), resolvedAt, text); outcome = r[0]; perception = r[1]; if ("SUCCEEDED".equals(outcome)) physiology.settleCamp(chronicle.id()); }
        else if (intent == Intent.PLACE_WINDBREAK) { String[] r = construction.placeWindbreak(chronicle.id(), chronicle.location(), resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.PLACE_COVER) { String[] r = construction.placeCover(chronicle.id(), chronicle.location(), resolvedAt, coverKindOf(text.toLowerCase(Locale.ROOT))); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.TREAT_ILLNESS) {
            // Nursing your own sickness (#1171): the remedy in hand if there is one, and an honest account of what
            // keeps the sickness fed. Never a binding, and never SUCCEEDED for something that was not done.
            ChroniclePhysiologyService.Ailments sick = physiology.ailments(chronicle.id());
            var body = jdbc.queryForMap("SELECT hygiene_level, wetness_level, core_temperature_c FROM chronicle_physiology WHERE chronicle_id=?", chronicle.id());
            int hygiene = ((Number) body.get("hygiene_level")).intValue(), wetness = ((Number) body.get("wetness_level")).intValue();
            double core = ((Number) body.get("core_temperature_c")).doubleValue();
            boolean dosed = false;
            if (sick.illness() > 10 && items.hasAtLeast(chronicle.id(), "herbal_infusion", 1)) {
                String[] drunk = eatItem(chronicle.id(), "herbal_infusion", actionId, resolvedAt);
                dosed = "SUCCEEDED".equals(drunk[0]);
            }
            perception = whatNursingASicknessFinds(sick.illness(), sick.illnessTrend(), hygiene, wetness, core, sick.injury(), dosed);
            // Nothing to dose with is a refusal: the work asked for was not done, whatever the advice is worth.
            if (sick.illness() > 10 && !dosed) outcome = "FAILED";
        }
        else if (intent == Intent.TREAT_WOUND) { if (physiology.bindWound(chronicle.id(), items, actionId, resolvedAt)) perception="You press and bind the wounded place until the immediate bleeding eases."; else { outcome="FAILED";
            // Say which of the two it was (#37). bindWound returns false for a body with nothing open AND for a
            // body with nothing to bind it with, and the one sentence covered both — so a Chronicle bleeding for
            // want of a strip of fibre was told the same thing as one who was not hurt at all.
            perception = physiology.hasOpenWound(chronicle.id())
                ? "You have nothing to bind it with — no poultice, no roll of bandage, not so much as a length of plant fibre. The blood keeps its own time."
                : "You go over yourself and find nothing open and nothing bleeding."; } }
        else if (intent == Intent.EDIT_DOCUMENT) { try { reviseDocument(chronicle.id(), actionId, resolvedAt, text); perception="Your marks remain on the physical page."; } catch (IllegalArgumentException | IllegalStateException ignored) { outcome="FAILED"; perception="You handle the page for a while, then set it aside unchanged."; } }
        else if (intent == Intent.PRACTISE_WEAPON) {
            // DRILLING, WHICH IS NOT FIGHTING (#965). V472 credits a discipline only on a SUCCEEDED act, and
            // the only act that exercised a sword was the hunt -- so a Chronicle with a practice sword could
            // not practise, measurably: ten hunts of a twenty-four-head deer herd came back PARTIAL every
            // time and SWORD_FIGHTING never appeared. You could not win without practice and could not
            // practise without winning. This is the way out, and it is the ordinary one: repetition.
            String drilled = skills.weaponInHand(chronicle.id());
            double already = skills.competence(chronicle.id(), drilled == null ? "ATHLETICS" : drilled);
            physiology.applyMinorExertion(chronicle.id(), 6);
            perception = drilled == null
                ? "You work through it with empty hands — step, turn, the same guard again and again until your legs know it without asking. It is not fighting and it is not nothing."
                : drillNarration(items.plainNamesOf(java.util.List.of(heldWeaponKey(chronicle.id()))).get(0), already);
        }
        else if (intent == Intent.CONFRONT_WILDLIFE && weaponAsked.refused()) {
            // A NAMED WEAPON THEY HAVE NOT GOT (#1128). Nothing is fought, nothing is substituted, and the clock
            // above ran one minute rather than the hunt's span. The ticket's own words: a named-weapon action must
            // not be accepted as fulfilled by a different weapon.
            outcome = "FAILED"; perception = weaponAsked.said();
        }
        else if (intent == Intent.CONFRONT_WILDLIFE) {
            // TAKEN UP FIRST, before anything below reads the hands (#1128): the competence line reads
            // weaponInHand, the encounter counts what is equipped, the wear falls on the held weapon with the best
            // guard, and the practice is credited to weaponInHand again. With the named weapon in the hand, and
            // nothing else in a hand that would compete with it, all four describe the same fight.
            String tookUp = takeUpTheWeaponNamed(chronicle, weaponAsked, resolvedAt);
            double spec=SuccessModel.specificity(text,HUNT_SIGNALS); double fam=capability.familiarity(chronicle.id(),"AIM");
            // WHICH DISCIPLINE THIS FIGHT ACTUALLY ASKS FOR (#954). fam is AIM, shared by seven intents and
            // blind to what is in your hands: it treated a drawn bow, a thrust spear and bare fists as one
            // skill. The weapon decides the discipline -- archery, the spear, the knife, the axe, the club,
            // the javelin, the sling or a thrown stone -- and HUNTING and TRACKING assist whatever it is,
            // since #954 asks that a hunt account for the tracking and the weapon both. Bare-handed, the hunt
            // IS the discipline. Added on top of fam, so an unpractised chronicle fights exactly as before.
            String armed = skills.weaponInHand(chronicle.id());
            double trained = 0.60 * skills.competence(chronicle.id(), armed == null ? "HUNTING" : armed)
                           + 0.25 * skills.competence(chronicle.id(), "HUNTING")
                           + 0.15 * skills.competence(chronicle.id(), "TRACKING");
            int tactic=(int)Math.round(spec*30 + Math.min(0.20,fam*3.0)*100 + Math.min(15.0, trained*20.0))
            // ...AND WHAT KEEPS YOU UNSEEN (#37/#93). The camouflage cloak and the hide screen — whose own
            // keywords include "stalking screen" — were read by the ambush odds and by nothing else, so the
            // gear made expressly for closing with an animal did nothing for closing with an animal. It is
            // the same number the ambush reads, named once in WildlifeEncounterService.unseenBonus.
            + wildlife.unseenBonus(chronicle.id()); // The TEXT, so the hunt closes with what the hunter named (#37): "hunt the deer" in a wood that
            // also held a boar closed with the boar, because the quarry was picked carnivores-first and the
            // words were never read. The most consequential act in the game, answered about the wrong animal.
            WildlifeEncounterService.EncounterResult result=wildlife.confront(chronicle.id(),chronicle.location(),actionId,resolvedAt,tactic,text); outcome=result.outcome(); perception=(tookUp == null ? "" : tookUp + " ") + result.narration(); wildlife.recordEmissionDrift(chronicle.location(),"PREDATION",40,resolvedAt); }
        else if (intent == Intent.HARVEST_CARCASS) { WildlifeEncounterService.HarvestResult result=wildlife.harvest(chronicle.id(),chronicle.location(),actionId,resolvedAt); outcome=result.outcome(); perception=result.narration(); if("SUCCEEDED".equals(outcome)) wildlife.recordRefuse(chronicle.location(),wildlife.butcheryRefuse(chronicle.location()),resolvedAt); }
        else if (intent == Intent.DISENGAGE) { physiology.applyMinorExertion(chronicle.id(), 3); String v=text.toLowerCase(Locale.ROOT); perception = (v.contains("hide")||v.contains("conceal")||v.contains("go to ground")) ? "You drop low and still, putting cover between yourself and whatever you fear, and wait there unseen." : (v.contains("flee")||v.contains("run")||v.contains("escape")) ? "You break away and put ground between yourself and the danger, heart hammering, until it falls behind you." : "You give way and withdraw step by careful step, keeping your face to the danger until distance makes it safe."; }
        else if (intent == Intent.LIGHT_FIRE) {
            // Layer 2 (how well the attempt was described) and Layer 3 (how practiced
            // the chronicle is) modulate whether the ember catches. Friction fire is
            // hard: a bare command from an unpracticed hand often fails and burns the tinder.
            double spec = SuccessModel.specificity(text, FIRE_SIGNALS);
            double fam = capability.familiarity(chronicle.id(), "FINE_MOTOR");
            // Which technique was reached for decides the baseline (V49): a hand drill
            // is punishing, a bow drill workable, flint on pyrite kinder still, and a
            // carried ember easiest of all. Description and practice then move it from
            // there, so naming a method well is rewarded rather than assumed.
            String method = fire.detectMethod(chronicle.id(), text);
            FireService.MethodProfile mp = fire.profile(chronicle.id(), method);
            double base = Math.max(0.05, 1.0 - mp.difficulty() / 100.0);
            // AND WHAT THIS PARTICULAR HAND HAS LEARNED ABOUT FIRE (#954). fam above is FINE_MOTOR, which
            // sixty-seven intents share: carrying a basket and tying a knot build the same number that lights
            // this fire. FIRECRAFT is the discipline itself. It is ADDED rather than substituted, because
            // #954 asks that existing capability behaviour be preserved — at zero proficiency this line is
            // worth nothing and the odds are exactly what they were before.
            double honed = skills.competence(chronicle.id(), "FIRECRAFT");
            double prob = base + 0.35 * spec + Math.min(0.30, fam * 3.0) + Math.min(0.20, honed * 0.8);
            // Daylight methods are worthless in the dark, and most ignition fails in rain.
            int hourOfDay = resolvedAt.atZone(java.time.ZoneOffset.UTC).getHour();
            if (mp.requiresDaylight() && (hourOfDay < 7 || hourOfDay > 18)) prob = 0;
            prob *= wetFireOdds(chronicle.location(), mp.requiresDry(), beforeWeather);
            boolean caught = SuccessModel.roll(Math.min(0.95, prob), actionId);
            FireService.LightResult r = fire.light(chronicle.id(), chronicle.location(), resolvedAt, caught, method);
            if(r==FireService.LightResult.LIT){perception="An ember catches in the tinder. You feed it into the fuel and a flame steadies within the ring of stone.";} else {outcome="FAILED"; perception=switch(r){ case NO_PIT -> "You crouch over the bare ground, but there is no ring of stone here to hold a fire."; case NO_KIT -> missingKitRead(mp); case NO_TINDER -> "You spin the spindle until a wisp of smoke curls up, but the ember finds nothing fine enough to catch, and dies against the board."; case NO_FUEL -> "A small ember glows in the tinder and then fades, with nothing dry set ready to build it into a fire."; case NO_CATCH -> "You work the spindle and coax a thread of smoke, but the ember never quite takes, and the tinder blackens to nothing in your hands."; default -> "The attempt leaves the air unchanged."; };} }
        else if (intent == Intent.FEED_FIRE) {
            int wanted = howManyAsked(text, 8);
            int fed = fire.feed(chronicle.id(), chronicle.location(), resolvedAt, wanted);
            if (fed == 0) { outcome="FAILED"; perception="You handle the branch near the cold stones, then take it back."; }
            else if (fed == 1 && wanted == 1) perception="You settle another dry branch into the coals and watch the fire deepen.";
            else if (fed == wanted) perception="You settle " + fed + " dry branches into the coals one after another, and the fire deepens and takes them.";
            // SAY WHEN FEWER WENT ON THAN WERE ASKED FOR (#992). Silence here is how a player comes to think
            // the fire has fuel it has not got, and finds out in the dark.
            else perception="You settle " + fed + (fed == 1 ? " dry branch" : " dry branches") + " into the coals — "
                + "all the dry wood you have to hand, short of the " + wanted + " you meant to put on.";
        }
        else if (intent == Intent.EXTINGUISH_FIRE) { if(fire.extinguish(chronicle.location(),resolvedAt)) perception="You smother the fire with earth and beat down the last of it until only cooling, dead ash remains."; else {outcome="FAILED"; perception="You move to put out a fire, but none is burning here.";} }
        else if (intent == Intent.BANK_FIRE) { if(fire.bank(chronicle.id(),chronicle.location(),resolvedAt)) perception=items.hasAtLeast(chronicle.id(),"fire_poker",1)?"You work the poker through the fire, rake the coals into a tight heap and cover them with ash. Banked like this the embers will hold low and long, and can be woken again later.":"You rake the coals into a tight heap and cover them with ash, so the embers will hold low and long and can be woken again later."; else {outcome="FAILED"; perception="There is no fire here to bank down.";} }
        else if (intent == Intent.UNBANK_FIRE) {
            // The opposite of banking (#991), which this sentence used to perform.
            FireService.Unbanked u = fire.unbank(chronicle.location(), resolvedAt);
            if (u.result() != FireService.UnbankResult.OPENED) outcome = "FAILED";
            perception = switch (u.result()) {
                case OPENED -> "You rake the ash back off the coals and let the air at them. They redden and a low flame takes. "
                    + "Open like this they burn as a fire does, not as covered embers: there is " + exactSpan(u.fuelMinutes())
                    + " of burning in them before they want more wood.";
                case NOT_BANKED -> "The fire is not banked. The coals are already open and burning, with no ash over them to rake away.";
                case DEAD -> "You rake the ash aside and find the coals beneath it grey and cold. They have gone out, so there is nothing left to uncover, and the fire will have to be lit again.";
                case NO_FIRE -> "There is no banked fire here to uncover.";
            };
        }
        else if (intent == Intent.START_LEAN_TO) { if (construction.startLeanTo(chronicle.id(), chronicle.location(), actionId, resolvedAt)) perception="You mark out a low shelter frame against the weather."; else { outcome="FAILED"; perception="The ground holds the same unfinished frame you found there."; } }
        else if (intent == Intent.WORK_LEAN_TO) {
            // "build a lean-to" is the most natural way to ask for one, and classifyLeanTo routes any "build" to
            // WORK — so the first shelter a Chronicle ever asks for was answered with "The unfinished frame
            // remains as it was", about a frame that did not exist. workLeanTo returns false for three unrelated
            // reasons (no frame, no branches, no fibre) and all three read as that one sentence.
            //
            // So: if nothing stands here, they are starting one, whatever verb they used. If something does, the
            // refusal names what the work actually wants.
            if (!construction.unfinishedLeanToHere(chronicle.location())) {
                if (construction.startLeanTo(chronicle.id(), chronicle.location(), actionId, resolvedAt))
                    perception = "There is nothing here to work on yet, so you begin one: you mark out a low shelter frame against the weather.";
                else { outcome = "FAILED"; perception = "The ground here already holds a frame you have not finished."; }
            }
            else if (construction.workLeanTo(chronicle.id(), chronicle.location(), resolvedAt))
                // THE COURSE THAT FINISHES IT SAYS SO (#870). The work knows — it is the step that sets the
                // project COMPLETED and renames the thing from frame to shelter — and said "a little further
                // into place" anyway, so a player who could already get under their lean-to was told four
                // times that they had a half-built frame.
                perception = construction.finishedLeanToHere(chronicle.location())
                    ? "You bind the last course home. The frame stops being a frame: the lean-to stands finished, "
                      + "low and close, with room beneath it to get out of the weather."
                    : "You bind the shelter frame a little further into place.";
            else { outcome = "FAILED"; perception = "The frame stands waiting, but binding another course into it takes branches and fibre, and you have not both to hand."; }
        }
        else if (intent == Intent.ABANDON_LEAN_TO) { if (construction.abandonLeanTo(chronicle.location(),resolvedAt)) perception="You leave the unfinished frame where it stands."; else { outcome="FAILED"; perception="There is no unfinished frame here to leave behind."; } }
        else if (intent == Intent.RESUME_LEAN_TO) { if (construction.resumeLeanTo(chronicle.location(),resolvedAt)) perception="You return to the old frame and set your hands to it again."; else { outcome="FAILED"; perception="You find no abandoned frame here to take up again."; } }
        else if (intent == Intent.REPAIR_LEAN_TO) { if(construction.repairLeanTo(chronicle.id(),chronicle.location(),resolvedAt)) perception="You tighten the frame and replace the worst of its weathered bindings."; else {outcome="FAILED";perception="You work over the shelter for a while, then leave it unchanged.";} }
        // Material sufficiency is checked before invoking the crafting methods.
        // Those methods are @Transactional and throw when material is missing;
        // letting that throw reach the shared transaction would mark it
        // rollback-only even though we catch it, turning an ordinary failed
        // attempt into a hard rollback. Prechecking keeps failed attempts graceful.
        else if (intent == Intent.CRAFT_BASKET) { if (items.basketWeaveUnitsInReach(chronicle.id()) >= 8) { perception="Flexible lengths — withies, rush, fibre, vine, or cordage — tighten row on row beneath your hands until a rough basket holds its shape." + whereItEndedUp(items.craftBasket()); } else { outcome="FAILED"; perception="You have too little flexible stock within reach to weave a basket — it wants eight lengths of split withy, reed, rush, fibre, vine, or cordage, and the loose few you hold fall away from one another."; } }
        // SOMETHING TO LASH IT WITH (#899). These five recipes each asked "have I got a binding" by naming
        // plant_fiber as a literal, so a Chronicle who had retted a loose bark strip into soft bast -- a
        // BETTER lashing, and the one the documented hafting method uses -- could haft nothing at all, and
        // was told "the stone and loose fiber never settle into a usable edge" about fiber they did not have.
        // The question is the binding_material catalogue's to answer now, in one place, and the sentence says
        // which binding the hands actually used instead of always claiming fibre.
        else if (intent == Intent.CRAFT_SPEAR) { String lash = items.aBindingInReach(chronicle.id()); if (items.hasAtLeast(chronicle.id(),"dry_branch",1) && items.hasAtLeast(chronicle.id(),"field_stone",1) && lash != null) { items.craftPrimitiveSpear(lash, resolvedAt); perception="You lash the shaped stone hard against the straight branch with " + items.bindingNamed(lash) + ", turn by turn, until it will not shift. The spear has reach and a point that will hold."; } else { outcome="FAILED"; perception=noLashing(lash, "a spear wants a straight branch, a stone for the point"); } }
        else if (intent == Intent.CRAFT_KNIFE) { String lash = items.aBindingInReach(chronicle.id()); if (items.hasAtLeast(chronicle.id(),"field_stone",1) && lash != null) { items.craftPrimitiveTool("stone_knife","Stone knife",false,lash,resolvedAt); perception="You strike a working edge into the stone, patient blow after blow, then bind it firm into a haft that fills the palm with " + items.bindingNamed(lash) + ". It is small and plain, but it will cut."; } else { outcome="FAILED"; perception=noLashing(lash, "a knife wants a stone that will take an edge"); } }
        else if (intent == Intent.CRAFT_HAMMER) { String lash = items.aBindingInReach(chronicle.id()); if (items.hasAtLeast(chronicle.id(),"field_stone",1) && items.hasAtLeast(chronicle.id(),"dry_branch",1) && lash != null) { items.craftPrimitiveTool("stone_hammer","Stone hammer",true,lash,resolvedAt); perception="You seat the heavy stone into a split haft and bind it round with " + items.bindingNamed(lash) + " until it sits dead still. It is crude and it will drive anything you need driven."; } else { outcome="FAILED"; perception=noLashing(lash, "a hammer wants a heavy stone and a haft to swing it on"); } }
        else if (intent == Intent.CRAFT_PICKAXE) { String lash = items.aBindingInReach(chronicle.id()); if (items.hasAtLeast(chronicle.id(),"field_stone",1) && items.hasAtLeast(chronicle.id(),"dry_branch",1) && lash != null) { items.craftPrimitiveTool("primitive_pickaxe","Primitive pickaxe",true,lash,resolvedAt); perception="You lash a worked stone point crosswise to a stout handle with " + items.bindingNamed(lash) + " and test the swing. It will bite into ground that turned your hands."; } else { outcome="FAILED"; perception=noLashing(lash, "a pick wants a stone worked to a point and a stout handle"); } }
        else if (intent == Intent.CRAFT_HATCHET) { String lash = items.aBindingInReach(chronicle.id()); if (items.hasAtLeast(chronicle.id(),"field_stone",1) && items.hasAtLeast(chronicle.id(),"dry_branch",1) && lash != null) { items.craftPrimitiveTool("stone_hatchet","Stone hatchet",true,lash,resolvedAt); perception="You knap a stone down to a cutting bit, seat it in the split end of a haft and bind it hard with " + items.bindingNamed(lash) + ". It is an axe, after a fashion, and it will take wood."; } else { outcome="FAILED"; perception=noLashing(lash, "an axe wants a stone that will hold a bit and a haft to carry it"); } }
        else if (intent == Intent.CRAFT_FIRE_KIT) { if (items.craftFireKit(resolvedAt)) perception="You carve a flat notched board and a straight spindle from dry wood — the makings of a friction fire."; else { outcome="FAILED"; perception="Without a blade and sound dry wood, your hands shape nothing that would raise an ember."; } }
        else if (intent == Intent.CRAFT_TINDER) {
            // NAME WHAT WAS ACTUALLY TEASED APART (#898). craftTinder takes eight different stocks — cattail
            // fluff, birch polypore, fatwood, shavings, plant fibre, leaf litter, dry twigs, shed fur — and
            // returned a boolean, so every one of them was reported as plant fibre. A player learns this world
            // from its sentences, and that one taught a material the act had not touched.
            // A FULL PACK IS NOT WET TINDER (#1156). Two refusals, two answers: a load that cannot take the nest
            // says so and names the stock that is waiting, so the player sets something down instead of going
            // looking for drier fibre they already have.
            PhysicalItemService.Tinder made = items.makeTinder(resolvedAt);
            if (made.from() != null) {
                String what = items.plainNamesOf(java.util.List.of(made.from())).get(0);
                perception = "You tease " + what + " apart into a loose, dry nest, fine enough to hold a spark.";
            } else if (made.noRoomWith() != null) {
                outcome="FAILED";
                String what = items.plainNamesOf(java.util.List.of(made.noRoomWith())).get(0);
                perception = "You have " + what + " fine and dry enough to take a spark, but you are carrying all you can, "
                    + "and a nest of it is more than you can find room for. Set something down and you can make it.";
            } else { outcome="FAILED"; perception="You pull at what you have, but nothing here is dry and fine enough to catch an ember."; }
        }
        else if (intent == Intent.CRAFT_DESK) { if (items.craftFurniture(chronicle.id(),chronicle.location(),"wooden_desk","Wooden desk",5,0,false,0,0,resolvedAt)) perception="You lash cut branches into a broad, steady work surface and set it in place. The desk stands where you built it."; else { outcome="FAILED"; perception="Without a blade, sound branches, and fiber to bind them, no surface holds together."; } }
        else if (intent == Intent.CRAFT_CHAIR) { if (items.craftFurniture(chronicle.id(),chronicle.location(),"wooden_chair","Wooden chair",3,0,false,0,0,resolvedAt)) perception="You bind branches into a low seat and set it down. The chair holds your weight."; else { outcome="FAILED"; perception="The pieces will not hold as a seat without a blade, branches, and binding fiber."; } }
        else if (intent == Intent.CRAFT_SHELF) { if (items.craftFurniture(chronicle.id(),chronicle.location(),"stone_shelf","Stone slab shelf",0,3,true,30000,40000,resolvedAt)) perception="You stack and level flat slabs into a standing shelf of stone — a place to keep what you make and what you know."; else { outcome="FAILED"; perception="Without enough flat stone slabs, nothing here will stand as a shelf."; } }
        // A workstation (V69): a steady surface or a loom that eases and speeds the crafts it serves. It never
        // gates a craft and never decides its grade — the hands do that — so it is built for efficiency.
        else if (intent == Intent.CRAFT_WORKSTATION) {
            String v = text.toLowerCase(Locale.ROOT); boolean ok; String made;
            if (v.contains("loom")) { ok = items.craftFurniture(chronicle.id(), chronicle.location(), "loom", "Upright loom", 4, 0, false, 0, 0, resolvedAt); made = "loom"; }
            else if (v.contains("stone")) { ok = items.craftFurniture(chronicle.id(), chronicle.location(), "stoneworking_bench", "Stoneworking bench", 3, 2, false, 0, 0, resolvedAt); made = "stoneworking bench"; }
            // A sewing table (V272). It was defined, given an item_source, and then left out of this list, so there
            // has never been a way to have one -- while fifty-three sewing and leatherwork recipes asked for no
            // station at all. Lighter than the other benches: it holds cloth and hide flat, not timber and stone.
            else if (v.contains("sewing") || v.contains("leatherwork")) { ok = items.craftFurniture(chronicle.id(), chronicle.location(), "sewing_table", "Sewing work table", 3, 0, false, 0, 0, resolvedAt); made = "sewing table"; }
            else { ok = items.craftFurniture(chronicle.id(), chronicle.location(), "woodworking_bench", "Woodworking bench", 5, 0, false, 0, 0, resolvedAt); made = "woodworking bench"; }
            outcome = ok ? "SUCCEEDED" : "FAILED";
            perception = ok ? "You frame and lash together a sturdy " + made + " and set it in place — a steady, waist-high surface to hold the work while your hands are busy." : "Without a blade, sound branches, and fiber to bind them, no workstation holds together.";
        }
        else if (intent == Intent.CRAFT_NET) {
            // Making a net is not fishing (#36): a mesh knotted from processed fibre cordage. A landing net
            // adds a bent-branch hoop. Reachable cordage + a blade; the object persists and can later be used.
            boolean landing = text.toLowerCase(Locale.ROOT).contains("landing") || text.toLowerCase(Locale.ROOT).contains("hoop") || text.toLowerCase(Locale.ROOT).contains("dip net");
            int need = landing ? 3 : 6;
            if (!items.hasCuttingTool(chronicle.id())) { outcome = "FAILED"; perception = "You gather the cordage to knot a net, but with no blade to cut and start it, the mesh will not begin."; }
            else if (!items.hasAtLeast(chronicle.id(), "fiber_cordage", need)) { outcome = "FAILED"; perception = "A net wants far more cordage than you have twisted. What you hold would not reach across a corner of the mesh, let alone the whole of it."; }
            else if (landing && !items.hasAtLeast(chronicle.id(), "dry_branch", 2)) { outcome = "FAILED"; perception = "You have the cordage for the mesh, but nothing in reach will bend into a hoop for it: what you turn over in your hands is either too brittle to curve or too slight to hold a shape."; }
            else { String wentTo = whereItEndedUp(items.craftFishingNet(landing, resolvedAt)); perception = landing ? "You bend a branch into a hoop and knot the cordage across it, row by row, until a landing net hangs ready in your hand." : "You knot the cordage row on row, working the mesh even and true, until a fishing net lies finished across your knees." + wentTo; }
        }
        else if (intent == Intent.CRAFT_BELT) {
            // The primitive utility belt (#35): a fibre strap with tool loops. Cordage for the strap, plant
            // fibre for the loops, a blade to cut and fit them; it equips to the waist once made.
            if (!items.hasCuttingTool(chronicle.id())) { outcome = "FAILED"; perception = "You lay out the fibre to make a belt, but with no blade to cut and fit the strap, it will not come together."; }
            else if (!items.hasAtLeast(chronicle.id(), "fiber_cordage", 2) || !items.hasAtLeast(chronicle.id(), "plant_fiber", 2)) { outcome = "FAILED"; perception = "A belt wants a length of twisted cordage for the strap and plant fibre for the loops, and you have not both to hand. Twist cordage and gather fibre first."; }
            else { String wentTo = whereItEndedUp(items.craftUtilityBelt(resolvedAt)); perception = "You cut and fit a length of cordage into a waist strap and work plant fibre into a row of loops along it. A rough but real utility belt, ready to carry what your hands use most." + wentTo; }
        }
        else if (intent == Intent.BUILD_FIRE_PIT) {
            if (construction.buildFirePit(chronicle.id(), chronicle.location(), actionId, resolvedAt))
                perception = "You settle stone into a low, deliberate ring. The fire pit remains where you made it.";
            else {
                // Say the count (#37). "You set a few stones apart, then leave them where they lie" told a
                // Chronicle holding two stones that nothing had happened, and left them to guess whether the
                // problem was the stones, the ground, or the asking. A ring takes four.
                outcome = "FAILED";
                int have = items.reachCountAt(chronicle.id(), chronicle.location(), "field_stone");
                perception = "You set out what stone you have — " + have + " — and a ring wants "
                    + com.devosphere.draugr.construction.ConstructionService.FIRE_PIT_STONES
                    + ". You leave them where they lie.";
            }
        }
        else if (intent == Intent.TAKE_UP_AGAIN) {
            // Reached only when there is nothing to take up: resolvePlan resumes a real remainder before the
            // sentence ever gets here (#876). It marks nothing and costs a moment's attention.
            //
            // SUCCEEDED, and deliberately. Looking and finding nothing is a completed act of looking, and the
            // prose carries the whole truth of it. FAILED would stop the procedure this step belongs to and
            // then SET THE "carry on" ITSELF ASIDE — so the next resume would take up a resume, for ever.
            perception = "You look for the work you set aside, and there is none waiting to be taken up. "
                       + "What you are doing now is what you wrote.";
        }
        else if (intent == Intent.BUILD_ALARM) { String[] r = construction.buildCampAlarm(chronicle.id(), chronicle.location(), resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.STRIP_BARK) { int n = items.stripBark(chronicle.id(), chronicle.location(), resolvedAt); outcome = n > 0 ? "SUCCEEDED" : "FAILED"; perception = n > 0 ? "You work a broad strip of bark free from a tree and keep it." : "You look for a tree with workable bark, but find none within reach."; }
        else if (intent == Intent.MAKE_CHARCOAL) { boolean made = items.makeCharcoal(chronicle.id(), chronicle.location(), resolvedAt); outcome = made ? "SUCCEEDED" : "FAILED"; perception = made ? "You lift a piece of cooled charcoal from the spent fire." : "You search for usable charcoal, but the ground offers none."; }
        else if (intent == Intent.WRITE) { String[] r = writeOrDraw(chronicle, text, actionId, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.SKETCH_MAP) { String[] r = sketchMap(chronicle, text, actionId, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.EQUIP) { String[] r = equipByName(chronicle, text, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.UNEQUIP) { String[] r = unequipByName(chronicle, text, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.DROP) { String[] r = dropByName(chronicle, text, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.PICK_UP) { String[] r = items.pickUp(chronicle.id(), chronicle.location(), text, howManyAsked(text, Integer.MAX_VALUE), resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.STORE) { String[] r = items.storeInContainer(chronicle.id(), chronicle.location(), text, howManyAsked(text, Integer.MAX_VALUE), resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.EMPTY_CONTAINER) { String[] r = items.emptyContainer(chronicle.id(), chronicle.location(), text, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.OPEN_CONTAINER) { String[] r = items.setContainerAccess(chronicle.id(), chronicle.location(), text, "OPEN", resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.CLOSE_CONTAINER) { String v = text.toLowerCase(Locale.ROOT); String st = (v.contains("seal") || v.contains("stopper") || v.contains("tightly") || v.contains("tie shut") || v.contains("tie it shut")) ? "SEALED" : "CLOSED"; String[] r = items.setContainerAccess(chronicle.id(), chronicle.location(), text, st, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.DESIGNATE) { String[] r = designate(chronicle, text, actionId, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.REFINE) { String[] r = refineByName(chronicle, text, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.REPAIR_ITEM) { String[] r = items.repairNamedItem(chronicle.id(), chronicle.location(), text, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.REPAIR_STRUCTURE) { String[] r = construction.repairStructure(chronicle.id(), chronicle.location(), text, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.DISMANTLE) { String[] r = construction.dismantle(chronicle.id(), chronicle.location(), text, resolvedAt); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.INSPECT) { String[] r = assembly.inspect(chronicle.id(), chronicle.location(), text); outcome = r[0]; perception = r[1]; }
        // The examination verbs (#25): a focused read of one subject — a reachable item the text names,
        // else the place itself — at a depth set by the relevant mastery. Perception (EXAMINE) sees the
        // surface, insight (ANALYZE) reads what a thing is and does, knowledge (INVESTIGATE) infers its
        // origin. Distinct from OBSERVE, which surveys the whole surroundings rather than one subject.
        else if (intent == Intent.EXAMINE)     { String[] r = examination.examine(chronicle.id(), chronicle.location(), text, ExaminationService.Mode.INSPECT);     outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.ANALYZE)     { String[] r = examination.examine(chronicle.id(), chronicle.location(), text, ExaminationService.Mode.ANALYZE);     outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.INVESTIGATE) { String[] r = examination.examine(chronicle.id(), chronicle.location(), text, ExaminationService.Mode.INVESTIGATE); outcome = r[0]; perception = r[1]; }
        // The non-visual senses (#65): grounded in the actual weather, water, fire, life, and ground here.
        else if (intent == Intent.SEARCH) { String[] r = examination.sense(chronicle.id(), chronicle.location(), text, ExaminationService.Sense.SEARCH); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.SENSE_BODY) { perception = theBodySaid(chronicle, text, beforeBody, resolvedAt); }
        else if (intent == Intent.BREEDING_PROSPECTS) { String[] r = items.breedingProspects(chronicle.id(), chronicle.location(), text); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.CHECK_STOCK) { String[] r = items.stockWelfare(chronicle.id(), chronicle.location(), text); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.LISTEN) { String[] r = examination.sense(chronicle.id(), chronicle.location(), text, ExaminationService.Sense.LISTEN); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.SMELL)  { String[] r = examination.sense(chronicle.id(), chronicle.location(), text, ExaminationService.Sense.SMELL);  outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.FEEL)   { String[] r = examination.sense(chronicle.id(), chronicle.location(), text, ExaminationService.Sense.FEEL);   outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.READ)    { String[] r = readDocument(chronicle, text); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.MEASURE) { String[] r = examination.measure(chronicle.id(), chronicle.location(), text); outcome = r[0]; perception = r[1]; }
        else if (intent == Intent.REWORK) { String[] r = assembly.rework(chronicle.id(), chronicle.location(), text, resolvedAt); outcome = r[0]; perception = r[1]; }
        // A personal physical act: time passes and the body pays for it. The narrator
        // witnesses without comment; the physiology tick will, in time, do the rest.
        else if (intent == Intent.PERSONAL_ACT) { physiology.applyPersonalActExertion(chronicle.id()); perception = inputClassifier.narrate(ActionInputClassifier.InputClass.PERSONAL_PHYSICAL_ACT, text); }
        // A sexual or violent contact attempt with a live animal, routed into the
        // encounter system with no preparation at all — the animal answers in kind.
        else if (intent == Intent.AGGRESSION_WILDLIFE) { WildlifeEncounterService.EncounterResult result = wildlife.confront(chronicle.id(), chronicle.location(), actionId, resolvedAt, -20); outcome = result.outcome(); perception = result.narration(); }
        // Venting at scenery: a minute and a little energy, and nothing else moves.
        else if (intent == Intent.AGGRESSION_INANIMATE) { physiology.applyMinorExertion(chronicle.id(), 2); perception = inputClassifier.narrate(ActionInputClassifier.InputClass.AGGRESSION_TOWARD_INANIMATE, text); }
        else {
            // A staged assembly (V58) is tried before a single-shot process: "build a
            // bow" or "raise a drying rack" advances the next stage of a multi-stage
            // thing, where a material process could only ever do it in one act. Like
            // processes, assemblies live in data, so a new one is playable by migration
            // alone. A null here means the text names no assembly.
            String[] a = assembly.advance(chronicle.id(), chronicle.location(), text, resolvedAt);
            if (a != null) { intent = Intent.ADVANCE_ASSEMBLY; outcome = a[0]; perception = a[1]; if (a.length > 2) learned = a[2]; }
            else {
                // Before calling an action unresolvable, see whether it names a material
                // process (V52). Those live in a table rather than in this chain, so a new
                // material chain becomes playable by migration alone — the classifier never
                // has to learn about planks or tanning or pitch. Only a genuine non-match
                // falls through to the flat witness line.
                String[] r = items.runProcess(chronicle.id(), chronicle.location(), text, resolvedAt);
                if ("SUCCEEDED".equals(r[0]) || !r[1].startsWith("You turn the material over")) {
                    intent = Intent.PROCESS_MATERIAL; outcome = r[0]; perception = r[1];
                    if (r.length > 2) learned = r[2];
                } else {
                    // Deterministic miss. The runtime authoring pipeline (DR-0021) may compose it from
                    // EXISTING processes, or — if authoring is enabled — author a new scoped mechanic under
                    // the physics gate + QA. Inert with AI off (empty) — the game behaves exactly as before.
                    String[] composed = authoring.attempt(chronicle.id(), chronicle.location(), text, resolvedAt).orElse(null);
                    if (composed != null) { intent = Intent.PROCESS_MATERIAL; outcome = composed[0]; perception = composed[1]; }
                    else { outcome = "FAILED"; String[] pool = items.isMaterialWork(text) ? MATERIAL_UNRESOLVED : UNRESOLVED_ATTEMPT; perception = pool[Math.floorMod(text.hashCode(), pool.length)]; }
                }
            }
        }
        // What this act does to the ground it was done on (#215/#216). Every intent has a card in
        // activity_impact — including the ones that mark nothing, which have to say why — and this is the only
        // place a footprint is decided. It replaced a switch here and three recordings written inline into the
        // felling, coppicing and clearing dispatch lines: four places, none of which could say what the other
        // hundred and twenty-one intents did, because the answer was "nothing" by omission rather than by
        // decision. Only successful work leaves a mark.
        if ("SUCCEEDED".equals(outcome)) markTheGround(intent, text, chronicle.location(), resolvedAt);
        // The world's turn (V44). While the chronicle was occupied, anything hunting
        // this ground had the chance to reach them. It is checked only for acts that
        // take real time and leave the body exposed — not for a moment's equipping,
        // and never after an encounter the chronicle already fought through.
        String attention = attentionLevel(text, intent);
        // Nothing hunts, and no labour is charged to, a body that died in the span (#884).
        if (!diedInTheSpan && exposesToWildlife(intent) && minutes >= 10) {
            // A disengage this turn is an active break from contact; hiding/going to ground is a concealed one.
            boolean breakingContact = intent == Intent.DISENGAGE;
            String lower = text.toLowerCase(Locale.ROOT);
            boolean concealed = breakingContact && (lower.contains("hide") || lower.contains("conceal") || lower.contains("go to ground"));
            String ambush = wildlife.passiveEncounter(chronicle.id(), chronicle.location(), actionId, resolvedAt, attention, breakingContact, concealed);
            if (ambush != null) perception = perception + " " + ambush;
        }
        // Bucket D (#27) — the physical cost of the work itself, on top of the passive metabolic tick:
        // hard labour tires and dirties the body, so felling and hauling are not free the way standing
        // still is. A failed attempt is still effort, at half. Recovery and self-costing acts (rest,
        // sleep, eat, drink, wash, personal/aggression) carry no labour cost — they run their own
        // physiology. Applied before the body snapshot is read, so the drain shows in the frame delta.
        Labor labor = laborOf(intent);
        boolean failed = "FAILED".equals(outcome);
        // #217 — overexertion. Driving heavy labour when the body is already spent strains it: swing an axe or
        // break ground on an empty tank and something pulls or wrenches — a real injury with a recovery need, not
        // just more tiredness, and never a silent reset. Judged on the energy the Chronicle ENTERED the act with
        // (read before the labour drain below); heavy labour is uniquely Labor(12,·); combat is its own injury
        // vector, and a failed half-effort attempt does not overexert. The read runs only for heavy labour.
        boolean heavyLabour = !failed && labor.energy() >= 12 && intent != Intent.CONFRONT_WILDLIFE;
        Integer energyEntering = heavyLabour ? jdbc.queryForObject("SELECT energy_level FROM chronicle_physiology WHERE chronicle_id=?", Integer.class, chronicle.id()) : null;
        // WHAT THE WORK COST, AT ITS OWN RATE (#987). This charged `labor_energy` flat, once per action —
        // and because an action's duration rises with its tier, the tier very nearly cancelled out: measured
        // over all 158 costed cards, an hour of judging the light cost 15 points and an hour of felling trees
        // cost 18. Heavy labour was 1.48x sedentary per hour. Worse, the mean was 17.9 points per waking hour
        // against a best possible 16.65 per sleeping hour, so no body could break even however it was played.
        // The tiers were always in the data; see com.devosphere.draugr.chronicle.Exertion for what they buy now.
        // CHARGED BY THE CLOCK, NOT BY THE CARD (#1042 requirement 4).
        //
        // #987 made the tier decide an hourly rate, and then took the hours from the activity card's own
        // duration_minutes. A card's duration is a guess about a typical instance; `minutes` above is what this
        // act actually took, after the terrain, the tool shed and the player's own stated duration have all had
        // their say. Measured, the gap was not subtle:
        //
        //   MOVE's card says 30 minutes, so EVERY step was charged for half an hour --
        //     a 15-minute grassland stride cost 3.50 where it should cost 1.75,
        //     a 40-minute mountain haul cost 3.50 where it should cost 4.67.
        //
        //   TRAVEL's card says FIVE minutes, whatever the distance. So five chunks of wetland --
        //     three solid hours of wading -- cost 0.58 points, while walking the identical
        //     ground as five separate `move` steps cost 17.50. A THIRTYFOLD gap between two
        //     ways of asking for the same journey, which is the segmentation exploit #1042 names.
        //
        // #1046 already made the two paths agree about TIME. They now agree about EXERTION as well, because
        // both read the same clock: five wetland steps and one five-chunk wetland journey both cost 21.00, and
        // three hours of wading is repaid by about an hour and twenty minutes of good sleep.
        //
        // The tier/clock split is also what keeps travel labour separate from baseline metabolism, which is the
        // other half of requirement 4: the hours are charged at the tier's rate, and RESTING's rate is zero, so
        // time spent not working costs only what being alive costs.
        double spent = com.devosphere.draugr.chronicle.Exertion.costOf(labor.energy(), minutes);
        boolean heavyWork = com.devosphere.draugr.chronicle.Exertion.isHeavy(labor.energy()) && !failed;
        if (!diedInTheSpan) physiology.applyLabor(chronicle.id(), items, failed ? spent / 2 : spent,
            failed ? labor.hygiene() / 2 : labor.hygiene(), heavyWork);
        if (energyEntering != null && energyEntering < 20) {
            physiology.applyStrain(chronicle.id(), 6, actionId, resolvedAt);
            // AND THE PLAYER IS TOLD (#920). Ten of these landed in one Chronicle — three stone-gatherings, a
            // debris hut, a fire pit, a feeding, two clay digs, a firing and a cordage — each one a real
            // injury of 3, carrying them to 30/100, and NOT ONE of them was mentioned in the narration of the
            // action that caused it. The player found out by reading the backend's own history afterwards.
            //
            // Appended to the step's OWN prose, so in a procedure it is plain which step cost what. No body
            // part, because no body part is recorded for a strain and inventing one is the defect #921 is
            // about. The task still succeeded; this is what it cost.
            perception = perception + " The work pulls something as you finish it — not a cut, a strain, deep "
                       + "in the muscle, and it will want rest before it eases.";
        }
        // Bucket B — the narration contract: wrap the deterministic core in a clause of setting, so the
        // world is present in the prose and not just the act. Success and failure alike are grounded;
        // the punctuation rule (weather when felt/changing, the land on deliberate looking) lives in the
        // NarrationEngine so it lands when it means something rather than tagging every line. OBSERVE is
        // excluded — its own survey prose already IS the setting, in far more detail.
        // An attempt the world could not resolve is exactly the moment a person stops and looks up. That line
        // was landing at LOW attention, which adds nothing at all — so the one narration a player sees when the
        // world cannot help them was the barest in the game, the flat "nothing here answers to the attempt"
        // #30 calls out by name. Ground it in the actual place, light and weather. Setting only: it still names
        // no prerequisite and suggests no action, because the rule against hinting does not bend for a failure.
        // The mechanical attention (what wildlife makes of the Chronicle) is deliberately left alone.
        String narrationAttention = (intent == Intent.UNKNOWN && "FAILED".equals(outcome)) ? "HIGH" : attention;
        // THE SMOKE IS SAID (#1172). It was charged silently, so a player keeping warm, clean and fed could not tell
        // why the fever held. Reported from what the tick measured for this span, never worked out again here.
        if (minutes > 0 && physiology.breathedSmoke(chronicle.id()))
            perception = perception + " The shelter is thick with smoke from the unvented fire, and you breathe it the whole while.";
        if (intent != Intent.OBSERVE) perception = groundPerception(perception, chronicle.location(), narrationAttention, beforeWeather, resolvedAt);
        // chronicle_action is append-only IMMUTABLE history (the prevent_chronicle_action_mutation
        // trigger blocks any UPDATE/DELETE). Persist the deterministic prose ONCE, here, and never
        // touch the row again — the source of truth stays untouched. The death coda and the Simulation
        // Agent's sentence are added afterward and captured in a SEPARATE overlay row (below), never a
        // write-back. This also makes the (paid) AI call the last fallible thing resolve() does: every
        // operation that can throw a hard persistence error runs and commits-in-transaction BEFORE a
        // token is spent, so a DB failure — or a retry of one — costs nothing.
        narration.validate(perception);
        String deterministicNarration = perception; // the durable source of truth, before coda/AI
        jdbc.update("INSERT INTO chronicle_action (id, chronicle_id, resolved_at, action_text, intent_type, outcome, duration_minutes, narration, idempotency_key, submission_text) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", actionId, chronicle.id(), resolvedTs, text.trim(), intent.name(), outcome, minutes, perception, idempotencyKey, submission == null ? null : submission.trim());
        jdbc.update("INSERT INTO chronicle_action_effect (action_id, effect_domain, effect_type, payload) VALUES (?, 'TIME', 'TIME_ADVANCED', jsonb_build_object('minutes', ?))", actionId, minutes);
        if (gatherEffectType != null) jdbc.update("INSERT INTO chronicle_action_effect (action_id, effect_domain, effect_type, payload) VALUES (?, 'ITEM', ?, jsonb_build_object(?, ?))", actionId, gatherEffectType, gatherPayloadKey, gatherCount);
        jdbc.update("INSERT INTO chronicle_event (chronicle_id, occurred_at, event_type, payload) VALUES (?, ?, 'CHRONICLE_ACTION_RESOLVED', jsonb_build_object('actionId', ?::text, 'intent', ?, 'outcome', ?))", chronicle.id(), resolvedTs, actionId.toString(), intent.name(), outcome);
        if ("SUCCEEDED".equals(outcome) && intent == Intent.CRAFT_BASKET) discoveries.record(chronicle.id(), "WOVEN_BASKET", actionId, resolvedAt);
        if ("SUCCEEDED".equals(outcome) && intent == Intent.BUILD_FIRE_PIT) discoveries.record(chronicle.id(), "STONE_FIRE_PIT", actionId, resolvedAt);
        // ...AND EVERY OTHER THING A KEEPER CARRIES THROUGH. Those two lines above were the whole of what the
        // world recorded as learning, out of five hundred processes and a hundred builds.
        if ("SUCCEEDED".equals(outcome) && learned != null) discoveries.record(chronicle.id(), learned, actionId, resolvedAt);
        // Personal acts and venting build no capability — there is no skill in them.
        boolean buildsCapability = intent != Intent.PERSONAL_ACT && intent != Intent.AGGRESSION_INANIMATE && intent != Intent.AGGRESSION_WILDLIFE;
        if ("SUCCEEDED".equals(outcome) && buildsCapability) {
            // Every successful action feeds the capability family it actually exercises (GitHub #26):
            // hauling and breaking ground build LOAD, hunting and trapping build AIM, looking and
            // tracking build ATTENTION, travel builds LOCOMOTION, rest builds RECOVERY, and the skilled
            // hand-work of crafting/processing/writing builds FINE_MOTOR — no longer all lumped together.
            String domain = capabilityDomainOf(intent);
            capability.record(chronicle.id(), actionId, domain, minutes, "LOAD".equals(domain) ? .18 : .05, "RECOVERY".equals(domain) ? .75 : .45, resolvedAt);
            // ...AND THE SPECIFIC DISCIPLINE IT REHEARSED (#954). The line above grows one of eight broad
            // numbers; sixty-seven intents share FINE_MOTOR and forty-seven share ATTENTION, so on its own it
            // cannot tell a weaver from a cook. This asks the data what was actually practised — the weapon in
            // hand if this was a fight, else the process that ran, else the intent own card — and credits that
            // skill strongly and its supporting aptitudes slowly, from this one event.
            //
            // Here, beside the capability write, deliberately: this block runs only on a SUCCEEDED action that
            // actually resolved, and a replayed idempotency key returns long before it. Practice therefore
            // cannot be awarded twice for one intended act, and chronicle_skill_practice_event unique index
            // makes that a guarantee rather than a consequence of where the call sits.
            String ranProcess = learned != null && learned.startsWith("PROCESS:") ? learned.substring("PROCESS:".length()) : null;
            // A DRILL IS ABOUT THE WEAPON TOO (#965), which is the whole point of it.
            String weapon = intent == Intent.CONFRONT_WILDLIFE || intent == Intent.PRACTISE_WEAPON
                ? skills.weaponInHand(chronicle.id()) : null;
            String discipline = skills.disciplineOf(intent.name(), ranProcess, weapon);
            // ...AND WHICH FACULTY THE WORK ACTUALLY ASKED FOR (#954 items 2 and 3, V503/V513), which
            // tilts the
            // supporting aptitudes' shares of this one gain. The same skill credits strength for heavy work
            // and dexterity for fine: hammering a billet flat and chasing a line into finished bronze are
            // both FORGING and are not the same demand on a body. The action id is handed over for the
            // same reason one step further down: five ways of taking a fish are all FISHING and none of
            // them is the same demand either, and the method this one resolved is already on record
            // against this very action (V489).
            com.devosphere.draugr.skill.SkillProgressionService.Practice practised = skills.practise(
                chronicle.id(), actionId, discipline, minutes, skills.difficultyOf(intent.name(), ranProcess),
                skills.exercisedDomainOf(intent.name(), ranProcess, actionId), resolvedAt);
            // What the player is told about it is never a number: only, on the few acts that cross a
            // threshold, a sentence about their own hands.
            String better = skills.improvementSentence(practised);
            if (better != null) perception = perception + better;
            // ...AND WHAT THE BODY ITSELF HAS NOTICED (#953): a hidden number that has moved far enough, up
            // or down, to be felt. Never a figure, never on a tiny change, never twice for the same change.
            // Not on an act that already spoke about the hands: one such sentence per act is plenty, and a
            // ripe change that waits is told on the next act instead — the ledger keeps it until then.
            else {
                String felt = capability.whatIsFelt(chronicle.id());
                if (felt != null) perception = perception + felt;
            }
        }
        // The base row is now durable. Everything below shapes the DISPLAYED narration (death coda,
        // AI sentence). It is written only to the separate overlay table — never back to the base row —
        // so nothing here can raise the immutability trigger.
        ChroniclePhysiologyService.BodyHudSnapshot afterBody = physiology.activeBody();
        // If the body is gone, the chronicle died this action: activeBody() only reports a
        // LIVING chronicle. Keep the last-living snapshot so the HUD has a final state
        // rather than a null the client would choke on, close the narration with a witnessed
        // ending, and flag the death so the client can send the player back to the shore.
        boolean died = afterBody == null;
        if (died) {
            afterBody = beforeBody;
            String cause = jdbc.query("SELECT death_cause FROM chronicle WHERE id=?", rs -> rs.next() ? rs.getString(1) : null, chronicle.id());
            perception = perception + deathCoda(cause);
        }
        PerceptionFrame frame = buildFrame(chronicle, intent, outcome, perception, resolvedAt, beforeBody, afterBody, beforeWeather, attention);
        // The Simulation Agent's voice (Task #21) — the last fallible thing resolve() does, and the only
        // network call. On moments the router judges worth one, it appends a single atmospheric sentence
        // on top of the deterministic prose. The router is a pure, free function that gates ~90% of
        // actions away from the network; refine() is total and, when the feature is off or the model
        // fails, returns the deterministic prose unchanged — so the world's own narration always stands.
        boolean aiContributed = false;
        int stateChanges = frame.sinceLastFrame() == null ? 0 : frame.sinceLastFrame().size();
        if (narrationRouter.shouldUseAI(intent.name(), outcome, attention, text, stateChanges, 0, null, died, false)) {
            String refined = simulationNarrator.refine(frame, perception);
            if (!refined.equals(perception)) {
                perception = refined;
                aiContributed = true;
                frame = new PerceptionFrame(frame.intent(), frame.outcome(), frame.location(), frame.timeOfDay(), frame.weather(), frame.attention(), frame.nearbyObjects(), frame.physiology(), frame.sinceLastFrame(), perception, frame.hearth());
            }
        }
        // Persist the DISPLAYED narration as an overlay so history, the journey archive, and the PDF
        // export show exactly what the player saw — the AI sentence and/or the death coda — instead of
        // reverting to the bare deterministic prose on reload. Only when it actually differs. This is a
        // fresh INSERT into a separate, trigger-free table whose only FK (action_id) was just satisfied,
        // so it cannot raise the immutability error; record the model for a later narration-quality
        // review (null when only the death coda, not AI, changed the text).
        if (!perception.equals(deterministicNarration)) {
            jdbc.update("INSERT INTO chronicle_action_narration (action_id, narration, model) VALUES (?, ?, ?)",
                actionId, perception, aiContributed ? simulationNarrator.modelName() : null);
        }
        return new ActionResult(actionId, intent.name(), outcome, minutes, resolvedAt, perception, afterBody, frame, died);
    }
    @Transactional(readOnly = true)
    public NarrationPage narrationHistory(Instant before, UUID beforeId, int requestedLimit) {
        int limit = Math.max(1, Math.min(requestedLimit, 50));
        UUID chronicle = jdbc.query("SELECT id FROM chronicle WHERE life_state='LIVING'", rs -> rs.next() ? rs.getObject(1, UUID.class) : null);
        if (chronicle == null) return new NarrationPage(List.of(), false);
        if ((before == null) != (beforeId == null)) throw new IllegalArgumentException("Narration cursor requires both time and action identity.");
        // COALESCE the overlay over the base narration so scroll-back shows the enriched prose the
        // player saw live (AI sentence / death coda) when one was stored, and the deterministic prose
        // otherwise. The base row is the join anchor and the fallback.
        // AND THE WORDS THAT CAUSED IT (#873). Live play already knows what the player typed — it typed it —
        // but scroll-back and a reload do not, so without `action_text` the timeline loses every command the
        // moment the page is refreshed. `submitted_at` rides along because it is the only thing that marks the
        // steps of one multi-step submission as belonging together.
        // `submission_text` is the sentence the player wrote; `action_text` is the step it was cut into (#892).
        // A reader shows the submission once per group and the steps beneath it, so the timeline reads the same
        // before and after a relaunch. Null for rows written before V464, and there the step text stands.
        // AND THE STEPS THE CHRONICLE NEVER GOT TO (#873). When a plan stops partway the undone steps go to
        // chronicle_plan_remainder, which nothing but this service ever read — so the timeline showed four
        // steps of a six-step procedure and said nothing about the other two. The player could not tell a
        // plan that finished from one that was cut short. The remainder names the action it stopped on, so
        // the skipped steps hang off that row and read directly beneath the step that failed, which is where
        // somebody reconstructing a death actually looks.
        //
        // LATERAL with LIMIT 1 rather than a plain join: this read is paginated, and a row that multiplied
        // would silently shorten the page. One remainder per stopping action is what the writer produces, and
        // this makes the read safe whether or not that stays true.
        String columns = "SELECT ca.id, ca.resolved_at, COALESCE(can.narration, ca.narration), ca.action_text, ca.submitted_at, ca.submission_text, "
                + "       r.steps, r.stopped_because, r.state "
                + "FROM chronicle_action ca LEFT JOIN chronicle_action_narration can ON can.action_id = ca.id "
                + "LEFT JOIN LATERAL (SELECT steps, stopped_because, state FROM chronicle_plan_remainder "
                + "                    WHERE source_action_id = ca.id ORDER BY set_aside_at LIMIT 1) r ON true ";
        org.springframework.jdbc.core.RowMapper<NarrationEntry> asEntry = (rs, row) -> new NarrationEntry(
                rs.getObject(1, UUID.class), rs.getTimestamp(2).toInstant(), rs.getString(3), rs.getString(4),
                rs.getTimestamp(5) == null ? null : rs.getTimestamp(5).toInstant(), rs.getString(6),
                stepsSetAside(rs.getArray(7)), rs.getString(8), "RESUMED".equals(rs.getString(9)));
        List<NarrationEntry> entries = before == null
                ? jdbc.query(columns + "WHERE ca.chronicle_id = ? AND ca.narration IS NOT NULL ORDER BY ca.resolved_at DESC, ca.id DESC LIMIT ?", asEntry, chronicle, limit + 1)
                : jdbc.query(columns + "WHERE ca.chronicle_id = ? AND ca.narration IS NOT NULL AND (ca.resolved_at, ca.id) < (?, ?) ORDER BY ca.resolved_at DESC, ca.id DESC LIMIT ?", asEntry, chronicle, java.sql.Timestamp.from(before), beforeId, limit + 1);
        boolean hasMore = entries.size() > limit;
        if (hasMore) entries = entries.subList(0, limit);
        return new NarrationPage(List.copyOf(entries), hasMore);
    }
    /**
     * A full read of the surroundings: the place's given name, its terrain, the
     * hour and weather, what stands here, what the neighbouring ground hints at,
     * and how well the chronicle knows this spot. This is the player's primary way
     * to orient and decide where to explore — the narrator describes, never advises.
     */
    private String survey(ActiveChronicle chronicle, Instant at) {
        UUID loc = chronicle.location();
        java.util.Map<String,Object> here = jdbc.queryForMap("SELECT world_id, grid_x, grid_y, biome, elevation FROM world_chunk WHERE id=?", loc);
        UUID world = (UUID) here.get("world_id"); int gx=(int)here.get("grid_x"); int gy=(int)here.get("grid_y"); String biome=(String)here.get("biome");
        StringBuilder s = new StringBuilder();
        // The settlement's named zones (V70/F8): the one you stand in, and the others you have raised here — the
        // shape of a place you built, not a bare chunk. current_zone can be stale from another chunk, so it only
        // counts as "here" when it is actually one of this chunk's named zones.
        String currentZone = jdbc.query("SELECT current_zone FROM chronicle WHERE id=?", rs -> rs.next() ? rs.getString(1) : null, chronicle.id());
        java.util.List<String> zones = jdbc.query("SELECT name FROM chronicle_named_location WHERE chronicle_id=? AND chunk_id=? ORDER BY name", (rs, i) -> rs.getString(1), chronicle.id(), loc);
        boolean hereIsCurrent = currentZone != null && zones.contains(currentZone);
        if (hereIsCurrent) s.append("This is ").append(currentZone).append(", a place you named and made your own. ");
        java.util.List<String> others = zones.stream().filter(z -> !(hereIsCurrent && z.equals(currentZone))).toList();
        if (!others.isEmpty()) s.append(others.size() == 1 ? "Nearby stands " : "Nearby stand ").append(joinAnd(others)).append(" — the marks of a settlement you have raised here. ");
        s.append(biomeDescription(biome)).append(" ");
        s.append(timeOfDay(at)).append(" ");
        // The KIND is the sky as felt on this ground (#28); the INTENSITY stays the front's, because how hard a
        // system is driving is a property of the system and not of where you stand under it. Reading the kind
        // raw here was the one place the world contradicted itself about the weather — this is the sentence a
        // player gets from `look around`, which is how most of them ask what the sky is doing.
        Integer intensity = jdbc.query("SELECT (local_sky(?)).intensity", rs -> rs.next() ? rs.getInt(1) : null, loc);
        String weather = intensity == null ? null : weatherPhrase(localClimate(loc).kind(), intensity);
        if (weather != null && !weather.isEmpty()) s.append(weather).append(" ");
        // A people's isle within sight (#112): what can be seen of it from here, and nothing that could not.
        String isle = contact == null ? null : contact.glimpse(loc, at);
        if (isle != null) s.append(isle).append(" ");
        // What stands on this ground.
        Integer sites = jdbc.queryForObject("SELECT COUNT(*) FROM ecology_site WHERE chunk_id=? AND site_category='WILDLIFE'", Integer.class, loc);
        // NOT counted here any more: see standingHere below. Kept for the marker/site sentences that follow.
        Integer builds = jdbc.queryForObject("SELECT COUNT(*) FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.state='COMPLETED' AND w.lifecycle_state='ACTIVE'", Integer.class, loc);
        // WHO CUT THE MARKER (#1013). Counted by chunk alone, so a post left by a dead predecessor was reported
        // as "a marker you left" — the same unasked question as the structures below. Split, because the two
        // facts are different: a marker standing here is worth seeing whoever cut it, but only one of them
        // confirms you have been here before. Every OTHER reader of location_marker is asking the findability
        // question — can I get back to this place — and is right to ignore who cut it: a predecessor's post in
        // the ground guides you home exactly as well as your own. Those are deliberately left alone.
        Integer markers = jdbc.queryForObject(
            "SELECT COUNT(*) FROM location_marker WHERE chunk_id=? AND created_by_chronicle_id=?", Integer.class, loc, chronicle.id());
        Integer otherMarkers = jdbc.queryForObject(
            "SELECT COUNT(*) FROM location_marker WHERE chunk_id=? AND created_by_chronicle_id <> ?", Integer.class, loc, chronicle.id());
        Integer carcasses = jdbc.queryForObject("SELECT COUNT(*) FROM world_object WHERE current_location_id=? AND object_type='CARCASS' AND lifecycle_state='ACTIVE'", Integer.class, loc);
        // What stands here, BY NAME (#37). This said "Structures you raised stand here." — one sentence for a
        // windbreak and for a byre, a well, a latrine and a drying rack together, while construction_kind has
        // carried every one of their names all along. It also counted a ruin as standing, because it asked for
        // state='COMPLETED' and never for integrity: a collapsed hut read exactly like a sound one.
        String standing = standingHere(loc, chronicle.id());
        if (!standing.isEmpty()) s.append(standing).append(" ");
        if (markers != null && markers > 0) s.append("A marker you left catches your eye, quietly confirming this is a place you have been. ");
        else if (otherMarkers != null && otherMarkers > 0) s.append("A marker stands here that you did not cut, left by someone who knew this ground. ");
        if (sites != null && sites > 0) s.append("The ground shows signs of living things that pass through or feed here. ");
        // Name what this ground plainly shows (#37). A spring, a clay bed, a flint field, a standing ruin are all
        // visible to anyone standing on them, but perception only ever said "signs of living things" — the Chronicle
        // could not tell what water or ground they were actually on. Only RESOURCE and RUIN sites are named: wildlife
        // sites stay unnamed here because presentLife already names the creatures actually present, and monster lairs
        // are never named outright — that would be a hint handed to the player rather than a thing witnessed, and
        // presentLife already gives their sign for a keen enough eye.
        java.util.List<String> plainSites = jdbc.query(
            "SELECT DISTINCT site_kind FROM ecology_site WHERE chunk_id=? AND site_category IN ('RESOURCE','RUIN') ORDER BY site_kind LIMIT 4",
            (rs, row) -> rs.getString(1).toLowerCase(Locale.ROOT), loc);
        if (!plainSites.isEmpty()) s.append("This ground holds ").append(joinAnd(plainSites)).append(". ");
        if (carcasses != null && carcasses > 0) s.append("A fallen animal lies nearby, not yet returned to the earth. ");
        // Loose objects left on this ground — anything dropped or set down here, so a dropped thing stays
        // visible and can be taken up again rather than seeming to vanish (#29/#41).
        java.util.List<String> ground = jdbc.query(
            "SELECT w.display_name FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
            "WHERE w.current_location_id=? AND w.current_owner_id IS NULL AND w.lifecycle_state='ACTIVE' " +
            "ORDER BY w.display_name LIMIT 6", (rs, i) -> rs.getString(1).toLowerCase(Locale.ROOT), loc);
        if (!ground.isEmpty()) s.append(ground.size() == 1 ? "On the ground here lies " : "On the ground here lie ")
            .append(joinAnd(ground)).append(ground.size() == 1 ? ", left where it was set down. " : ", left where they were set down. ");
        // What lies around — read from the neighbouring chunks, so the chronicle can choose a direction.
        String around = neighbourHints(world, gx, gy);
        if (!around.isEmpty()) s.append(around);
        // How well this ground is known.
        Integer visits = jdbc.queryForObject("SELECT COALESCE((SELECT visit_count FROM chronicle_chunk_visit WHERE chronicle_id=? AND chunk_id=?),0)", Integer.class, chronicle.id(), loc);
        if (visits != null && visits >= 5) s.append("You know this ground well; your feet have worn a familiarity into it. ");
        // What actually LIVES here (#37/#33): flora, wildlife, fish, insects the chunk really holds, named and
        // scaled by the eye that looks — a deliberate survey is high-attention, sharpened by perception mastery.
        String life = examination.presentLife(loc, Math.min(1.0, 0.7 + capability.familiarity(chronicle.id(), "ATTENTION")));
        if (!life.isEmpty()) s.append(life).append(" ");
        // What the ground itself holds (#181): the minerals this chunk can yield, and how worked any seam already is,
        // so a Chronicle can read likely ground before committing labour to it.
        String geology = groundGeology(loc);
        if (!geology.isEmpty()) s.append(geology);
        // How wooded this ground is (#200/#201): standing timber the Chronicle can fell, and whether a stand has
        // been thinned or cut out — so a wood can be read before an axe is set to it, like a seam before a pick.
        String woodland = groundWoodland(loc);
        if (!woodland.isEmpty()) s.append(woodland);
        // How well the water here still fishes (#181/#36): thick, workable, fished thin, or fished out — so a stretch
        // can be read before a line is cast, like a seam before a pick or a wood before an axe.
        String water = groundWater(loc, at);
        if (!water.isEmpty()) s.append(water);
        // Smoke in the air (#219): a fire burning on this ground, or a plume drifted in from the next ground over —
        // the grounded sensory evidence of a hazard nearby, read before it is anything but a smell on the wind.
        String air = groundAir(loc, at);
        if (!air.isEmpty()) s.append(air);
        // Fire burning dangerously close to what will catch (#219): the warning read BEFORE it takes hold, so a
        // Chronicle can bank or move the fire rather than meet the consequence unwarned.
        String fireRisk = groundFireHazard(loc, at);
        if (!fireRisk.isEmpty()) s.append(fireRisk);
        // A sown crop growing here (#162): its stage read so a Chronicle knows a green stand from one ripe to reap.
        String crop = groundCrop(loc, at);
        if (!crop.isEmpty()) s.append(crop);
        return s.toString().trim();
    }
    /** How a sown crop stands here (#162 agriculture): green, ripening, or ripe and ready to reap — read from its
     *  elapsed growing-time against its maturity, so a Chronicle can tell when to bring in the harvest. Read-only. */
    private String groundCrop(UUID loc, Instant at) {
        java.util.Map<String,Object> crop = jdbc.query(
            "SELECT sown_at, maturity_days, (weeded_at IS NOT NULL) AS weeded FROM crop_stand WHERE chunk_id=? AND harvested=false ORDER BY sown_at LIMIT 1",
            rs -> rs.next() ? java.util.Map.of("sown", rs.getTimestamp(1).toInstant(), "days", rs.getInt(2), "weeded", rs.getBoolean(3)) : null, loc);
        if (crop == null) return "";
        long grown = java.time.Duration.between((Instant) crop.get("sown"), at).toDays();
        int maturity = (int) crop.get("days");
        long daysPastRipe = grown - maturity;
        // Beyond the clean window (14 days ripe) the heads begin to shatter — the warning to reap it before it is
        // lost, read the same way a fire's danger is read before it takes hold.
        if (daysPastRipe > 14) return "A stand of sown grain stands ripe and beginning to go over — the first heads are shattering, and unless it is reaped soon the birds and weather will have it. ";
        if (daysPastRipe >= 0) return "A stand of sown grain stands ripe on this ground, the heads heavy and ready to reap. ";
        // While it grows, weeds crowd in unless the stand is worked (#165): the prompt to tend it for a fuller harvest.
        String weeds = ((boolean) crop.get("weeded")) ? "" : "Weeds are creeping in among the young stems; worked clean, the stand would fill out a fuller harvest. ";
        double frac = maturity > 0 ? (double) grown / maturity : 1.0;
        return (frac >= 0.6 ? "A stand of sown grain grows on this ground, ripening toward harvest. "
             : "A stand of sown grain grows on this ground, still green. ") + weeds;
    }
    /** A fire burning dangerously (#219 fire containment): a roaring, unbanked hearth in dry weather with thatch or a
     *  loose fuel stock close by — the grounded warning that, left untended, it could catch, read before it ever does.
     *  Mirrors the gate the fire tick scorches on (FireService.scorchNearbyFlammables). Read-only; names no action. */
    /**
     * What a named ignition method is still short of (#871).
     *
     * <p>A Chronicle who had built the pit, cut the hearth board, carved the spindle, strung the bow and
     * prepared the tinder, and was missing only the BEARING BLOCK, was told their hands could "raise no heat
     * from bare wood alone" — a sentence describing someone with no kit whatever. They had four of the five
     * parts. The refusal could not tell an incomplete kit from an empty pack because it never looked:
     * {@code MethodProfile.missing} already held the answer, listed from fire_method_requirement, and the
     * switch threw it away and printed a literal.
     *
     * <p>An empty-handed attempt still reads as it always did; there is no kit to be short of.
     */
    private String missingKitRead(FireService.MethodProfile method) {
        // A FLAME IS NOT A KIT (#1007). The player offered fire they believed they were holding. The honest
        // answer is that nothing they carry is still alight, and how fire is carried. "Set out what you have"
        // describes laying out tools, which is not what was offered.
        if ("brand_transfer".equals(method.key()) && !method.missing().isEmpty())
            return "You reach to set a flame into the wood, but nothing you carry is still alight. Fire is carried "
                + "as a firebrand, lit at a fire that is burning and set into the new one, and you have no firebrand. "
                + "Light one at a burning fire, or raise this fire another way.";
        java.util.List<String> short0 = items.plainNamesOf(method.missing());
        if (short0.isEmpty())
            return "You press your palms together and search for something to work, but your hands raise no heat from bare wood alone.";
        StringBuilder named = new StringBuilder();
        for (int i = 0; i < short0.size(); i++)
            named.append(i == 0 ? "" : i == short0.size() - 1 ? " and " : ", ").append("a ").append(short0.get(i));
        return "You set out what you have for the " + method.displayName().toLowerCase(java.util.Locale.ROOT)
            + " and come up short: it wants " + named + ", and you have " + (short0.size() == 1 ? "none" : "none of them") + ". Without that the method cannot be worked at all.";
    }

    private String groundFireHazard(UUID loc, Instant at) {
        boolean roaring = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM fire_state fs JOIN construction_project cp ON cp.object_id=fs.construction_id JOIN world_object w ON w.id=cp.object_id " +
            // `banked` is what makes "unbanked" above true rather than merely intended (#890). This javadoc said
            // unbanked before the column existed, so the third reader of the hazard gate warned about the one
            // hearth that is safe: coals raked tight under ash hold a long burn and throw nothing.
            "WHERE w.current_location_id=? AND w.lifecycle_state='ACTIVE' AND fs.active=true AND fs.banked=false AND fs.fuel_minutes>=120)", Boolean.class, loc));
        if (!roaring) return "";
        String weather = jdbc.query("SELECT local_weather_kind(?)",
            rs -> rs.next() ? rs.getString(1) : null, loc);
        if (!("CLEAR".equals(weather) || "OVERCAST".equals(weather))) return "";
        String structure = jdbc.query(
            "SELECT cp.project_kind FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "WHERE w.current_location_id=? AND w.lifecycle_state='ACTIVE' AND cp.state='COMPLETED' AND cp.integrity_percent>0 " +
            "AND cp.project_kind IN ('LEAN_TO','FUEL_RACK','BRUSH_FENCE') LIMIT 1", rs -> rs.next() ? rs.getString(1) : null, loc);
        boolean fuel = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM world_object w JOIN item_instance i ON i.object_id=w.id WHERE w.current_location_id=? " +
            "AND w.current_owner_id IS NULL AND w.lifecycle_state='ACTIVE' AND i.item_key IN ('dry_branch','tinder_nest','wood_shaving'))", Boolean.class, loc));
        if (structure == null && !fuel) return "";
        String risk = structure != null
            ? switch (structure) {
                case "LEAN_TO" -> "the thatch of the lean-to";
                case "FUEL_RACK" -> "the drying wood on the fuel rack";
                case "BRUSH_FENCE" -> "the piled brush of the fence";
                default -> "the flammable structure"; }
            : "the loose fuel piled beside it";
        return "The fire here burns high and unbanked, and " + risk + " stands close enough to catch — left roaring and untended, it could take hold. ";
    }
    /** Woodsmoke in the air here (#219): a recent burn on this ground (SMOKE) or a plume drifted from a neighbouring
     *  working (SMOKE_DRIFT), read from the disturbance provenance while it is still fresh enough to hang in the air.
     *  Read-only; it names no action, only what the Chronicle smells and sees on the wind. */
    private String groundAir(UUID loc, Instant at) {
        String kind = jdbc.query(
            "SELECT source_kind FROM chunk_disturbance_event WHERE chunk_id=? AND source_kind IN ('SMOKE','SMOKE_DRIFT') " +
            "AND occurred_at >= ? ORDER BY occurred_at DESC LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, loc, java.sql.Timestamp.from(at.minus(java.time.Duration.ofHours(4))));
        if (kind == null) return "";
        return "SMOKE_DRIFT".equals(kind)
            ? "A haze of woodsmoke drifts across the ground here, carried in from a fire burning somewhere close by. "
            : "Woodsmoke hangs over this ground — a fire has been burning here. ";
    }
    /** How well the water here still fishes (#181/#36): only for a chunk whose biome actually holds fish, read from
     *  the recorded stock (restocked over time) or the full stretch a water not yet worked carries. Read-only. */
    private String groundWater(UUID loc, Instant at) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, loc);
        Integer aquatic = jdbc.queryForObject(
            "SELECT COUNT(*) FROM wildlife_species WHERE movement_class='AQUATIC' AND biome_affinity ILIKE ?",
            Integer.class, "%" + biome + "%");
        if (aquatic == null || aquatic == 0) return "";
        // Read the stock as a share of what this particular stretch holds when full, so a naturally thin water does
        // not read as depleted, nor a teeming one as merely workable (#181/#36 richness).
        int full = com.devosphere.draugr.ecology.WildlifeEncounterService.fishStockSeedFor(loc);
        int fish = wildlife.fishRemaining(loc, at);
        double frac = full > 0 ? (double) fish / full : 0.0;
        // The water is named for what it is (#37) — a slow reach, a still pond — where it used to be "the water here".
        String named = com.devosphere.draugr.ecology.FreshWater.capitalised(waterNamed(loc));
        return (fish <= 0 ? named + " is fished out, empty of anything worth taking."
              : frac < 0.25 ? named + " is fished thin — the take would be poor."
              : frac < 0.70 ? named + " holds fish enough to work."
              : named + " is thick with fish.") + " ";
    }
    /** How wooded this ground is (#200/#201): the tree stand that grows here — from a recorded stand where one
     *  exists, or the full natural stand a wooded biome carries until it is first cut — and whether it stands thick,
     *  is thinned, or has been cut out. Read-only; it names no action to take. */
    private String groundWoodland(UUID loc) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, loc);
        java.util.Map<String,Object> stand = jdbc.query(
            "SELECT cf.flora_key, cf.quantity, cf.capacity FROM chunk_flora cf JOIN flora_definition fd ON fd.flora_key=cf.flora_key " +
            "WHERE cf.chunk_id=? AND fd.organism_type='TREE' ORDER BY cf.quantity DESC LIMIT 1",
            rs -> rs.next() ? java.util.Map.of("key", rs.getString(1), "qty", rs.getInt(2), "cap", rs.getInt(3)) : null, loc);
        String species; int qty; int full;
        if (stand != null) { species = (String) stand.get("key"); qty = (int) stand.get("qty"); full = Math.max(1, (int) stand.get("cap")); }
        else {
            // No recorded stand yet — a wooded biome carries a full natural stand until it is first cut, and the stand
            // has its own density (PhysicalItemService.natStandFor). The species is the one a fell here would take.
            species = switch (biome != null ? biome : "") {
                case "FOREST", "TEMPERATE_FOREST" -> "oak";
                case "MOUNTAIN" -> "spruce";
                case "HIGHLAND" -> "pine";
                case "WETLAND", "RIVER_BANK" -> "willow";
                default -> null;
            };
            if (species == null) return "";
            full = com.devosphere.draugr.item.PhysicalItemService.natStandFor(loc);
            qty = full; // an uncut wood stands at its full natural density
        }
        String tree = species.replace('_', ' ');
        // Read the stand as a share of what this ground carries when full, so a naturally sparse wood is not read as
        // thinned nor a deep one as merely workable (#200/#201 stand density).
        double frac = full > 0 ? (double) qty / full : 0.0;
        return (qty <= 0 ? "The " + tree + " stand here is cut out, only stumps and low brush remaining."
              : frac < 0.25 ? "The " + tree + " here is thinned — only a few trees still stand."
              : frac < 0.70 ? "A stand of " + tree + " grows here, enough to work if it is not stripped bare."
              : "The " + tree + " grows thick here, a full stand of timber.") + " ";
    }
    /** What the ground here can yield (#181): the minerals whose affinity matches this chunk, and — for any seam
     *  already opened — whether it still holds, runs thin, or is worked out. Read-only; it names no action to take. */
    private String groundGeology(UUID loc) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, loc);
        java.util.List<String> affinity = new java.util.ArrayList<>();
        if (biome != null) affinity.add("%" + biome + "%");
        for (String deposit : jdbc.queryForList(
                "SELECT DISTINCT CASE WHEN lower(site_kind) LIKE '%salt%' THEN 'SALT_DEPOSIT' " +
                "WHEN lower(site_kind) LIKE '%clay%' THEN 'CLAY_DEPOSIT' END FROM ecology_site " +
                "WHERE chunk_id=? AND site_category='RESOURCE' AND (lower(site_kind) LIKE '%salt%' OR lower(site_kind) LIKE '%clay%')",
                String.class, loc)) {
            if (deposit != null) affinity.add("%" + deposit + "%");
        }
        if (affinity.isEmpty()) return "";
        String affinityOr = affinity.stream().map(a -> "d.biome_affinity ILIKE ?").collect(java.util.stream.Collectors.joining(" OR "));
        // #160: what the eye reads off this ground and what a hand can get out of it have to be the same list.
        // A mineral bound to a province is in the ground only where that province is, so naming obsidian on an
        // ordinary mountain would promise a Chronicle something gatherMineral then refuses them — the survey
        // lying to the player about the world it is surveying. The same condition, in both places.
        //
        // And where a province IS here, its mineral is named first. It is the rarest thing about this ground and
        // the whole reason the site is worth walking to; buried under field stone and cobbles by a plain rarity
        // sort, it would be the one fact the survey failed to mention.
        String provinceHere =
            "EXISTS (SELECT 1 FROM mineral_province p JOIN ecology_site s ON s.site_kind = p.site_kind " +
            "         WHERE p.mineral_key = d.mineral_key AND s.chunk_id = ?)";
        java.util.List<Object> args = new java.util.ArrayList<>();
        // Positional, in the order the ?s appear in the text below: provinceHere in the select list, the deposit
        // join, the affinity clauses, then provinceHere again in the where. The first two are both the chunk.
        args.add(loc);
        args.add(loc);
        args.addAll(affinity);
        args.add(loc);
        java.util.List<java.util.Map<String,Object>> minerals = jdbc.queryForList(
            "SELECT d.display_name, d.mineral_key, d.rarity, md.remaining_units, " + provinceHere + " AS at_its_province " +
            "FROM mineral_definition d " +
            "LEFT JOIN mineral_deposit md ON md.mineral_key=d.mineral_key AND md.chunk_id=? " +
            "WHERE (" + affinityOr + ") AND (" +
            "  NOT EXISTS (SELECT 1 FROM mineral_province p WHERE p.mineral_key = d.mineral_key) OR " + provinceHere + ") " +
            "ORDER BY at_its_province DESC, d.rarity DESC LIMIT 4", args.toArray());
        if (minerals.isEmpty()) return "";
        java.util.List<String> likely = new java.util.ArrayList<>();
        java.util.List<String> worked = new java.util.ArrayList<>();
        for (java.util.Map<String,Object> m : minerals) {
            String nm = ((String) m.get("display_name")).toLowerCase(Locale.ROOT);
            Object rem = m.get("remaining_units");
            if (rem == null) {
                // Untouched ground: read how rich this particular seam looks, from the deterministic seam size a fell
                // here would open (#181). Rich ground reads richer; poor ground, poorer.
                int seed = com.devosphere.draugr.item.PhysicalItemService.mineralSeedFor(
                    loc, (String) m.get("mineral_key"), ((Number) m.get("rarity")).doubleValue());
                likely.add(seed >= 55 ? "a rich vein of " + nm : seed >= 30 ? nm : "a thin showing of " + nm);
            } else {
                int r = ((Number) rem).intValue();
                worked.add(r <= 0 ? "the " + nm + " here is worked out"
                        : r <= 15 ? "the " + nm + " seam is running thin"
                        : "the " + nm + " seam still holds");
            }
        }
        StringBuilder g = new StringBuilder();
        if (!likely.isEmpty()) g.append("The ground here carries the look of ").append(joinAnd(likely)).append(". ");
        if (!worked.isEmpty()) g.append("You can tell ").append(joinAnd(worked)).append(". ");
        return g.toString();
    }
    private String biomeDescription(String biome) {
        return switch (biome == null ? "" : biome) {
            case "TEMPERATE_FOREST" -> "Tall trees close overhead, their trunks dark with damp and the floor deep in leaf litter.";
            case "WETLAND" -> "The ground is soft and waterlogged, reeds standing in slow, dark water.";
            case "RIVER_BANK" -> "A river runs past a bank of smoothed stone and packed earth.";
            case "COAST" -> "The ground gives out to shingle and wrack, and open water runs from it to the edge of sight.";
            case "CLAY_DEPOSIT" -> "The earth here is heavy and grey-brown, slick clay breaking the surface.";
            case "MOUNTAIN" -> "Bare rock rises in broken shelves, the air thin and cold against exposed stone.";
            case "HIGHLAND" -> "High, open ground rolls away in coarse grass and outcrops of weathered rock.";
            case "GRASSLAND" -> "Open grass runs to every horizon, bending in long waves under the wind.";
            case "OCEAN" -> "Water stretches beyond reach, grey and restless to the edge of sight.";
            default -> "The land around you is plain and unremarkable, holding little at first glance.";
        };
    }
    private String timeOfDay(Instant at) {
        int h = at.atZone(java.time.ZoneOffset.UTC).getHour();
        if (h < 5) return "It is deep night, the dark near total.";
        if (h < 8) return "Early light is only beginning to reach the ground.";
        if (h < 12) return "The morning is up, the light clear and growing.";
        if (h < 15) return "The day stands at its height, the light full overhead.";
        if (h < 19) return "The light is lengthening toward evening.";
        if (h < 22) return "Dusk is settling, colour draining from the land.";
        return "Night has closed in, and little can be made out at a distance.";
    }
    private String weatherPhrase(String kind, int intensity) {
        String strength = intensity >= 66 ? "heavy " : intensity >= 33 ? "" : "light ";
        return switch (kind == null ? "" : kind) {
            case "CLEAR" -> "The sky is clear.";
            case "OVERCAST" -> "A flat grey overcast holds the sky.";
            case "RAIN" -> "A " + strength + "rain falls, ticking against leaf and stone.";
            case "STORM" -> "A storm drives " + strength + "rain sidelong on a hard wind.";
            // No article before a bare "snow": at middling intensity the strength word is empty, and the sentence
            // read "A snow drifts down". Visible far more often now that this sentence reports the LOCAL fall,
            // since every chunk whose geography turns the front to snow reaches it.
            case "SNOW" -> (strength.isEmpty() ? "Snow drifts down" : "A " + strength + "snow drifts down") + ", muffling the ground.";
            default -> "";
        };
    }
    /** Directional hints drawn from adjacent chunks, so a survey reveals what lies nearby without naming an action to take. */
    private String neighbourHints(UUID world, int gx, int gy) {
        int[][] dirs = { {0,-1}, {0,1}, {1,0}, {-1,0} };
        String[] names = { "to the north", "to the south", "to the east", "to the west" };
        StringBuilder b = new StringBuilder();
        for (int i=0;i<dirs.length;i++) {
            String nb = jdbc.query("SELECT biome FROM world_chunk WHERE world_id=? AND grid_x=? AND grid_y=?", rs -> rs.next() ? rs.getString(1) : null, world, gx+dirs[i][0], gy+dirs[i][1]);
            String hint = neighbourPhrase(nb);
            if (hint != null) b.append(hint).append(" ").append(names[i]).append(". ");
        }
        return b.toString();
    }
    private String neighbourPhrase(String biome) {
        return switch (biome == null ? "" : biome) {
            case "RIVER_BANK", "WETLAND" -> "You catch the sound of water";
            case "MOUNTAIN", "HIGHLAND" -> "The ground rises toward higher, broken rock";
            case "TEMPERATE_FOREST" -> "The trees grow denser";
            case "GRASSLAND" -> "The land opens into grass";
            case "COAST" -> "You taste salt on the air and hear water working at a shore";
            case "OCEAN" -> "You sense open water and a colder air";
            case "CLAY_DEPOSIT" -> "The earth looks heavier and greyer";
            default -> null;
        };
    }
    /** Give the current chunk a name and a role, or rename it. The chronicle's sense of place is built from these designations. */
    /** The named zone in the chronicle's CURRENT chunk that the text refers to, or null — so "go to the Tool
     *  Shed" is a short walk within the settlement, not an inter-chunk journey (V70/F8). */
    private String matchLocalZone(ActiveChronicle chronicle, String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        return jdbc.query("SELECT name FROM chronicle_named_location WHERE chronicle_id=? AND chunk_id=? ORDER BY length(name) DESC",
            rs -> { while (rs.next()) { String n = rs.getString(1); if (lower.contains(n.toLowerCase(Locale.ROOT))) return n; } return null; },
            chronicle.id(), chronicle.location());
    }
    /** "a", "a and b", or "a, b, and c" — for listing a settlement's named zones. */
    private static String joinAnd(java.util.List<String> xs) {
        if (xs.isEmpty()) return "";
        if (xs.size() == 1) return xs.get(0);
        if (xs.size() == 2) return xs.get(0) + " and " + xs.get(1);
        return String.join(", ", xs.subList(0, xs.size() - 1)) + ", and " + xs.get(xs.size() - 1);
    }
    /**
     * What the Chronicle says this ground is for (V295) — read from {@code district_purpose}, not from a chain of
     * literals here.
     *
     * <p>V47 wrote down the nine purposes the Wolf Kingdom used, saying in as many words that it existed so a
     * future chronicle would not have to re-derive the vocabulary. It was re-derived: this method used to write
     * SLEEPING, WATER, STORAGE, WORKSHOP, KNOWLEDGE and SANITATION against a catalogue holding RESIDENTIAL,
     * DRINKING, WAREHOUSE, HEAVY_MANUFACTURING, TEXTILE, LIBRARY, ARSENAL, PARK and SANITATION. One word
     * overlapped, and `district_purpose` was the only table in the schema no Java file so much as named.
     *
     * <p>Longest phrase wins, so "drinking water" is a draw rather than merely water, and the migration refuses
     * to let two purposes claim the same phrase — a substring collision steals a designation exactly the way it
     * steals a process.
     */
    private String purposeNamedIn(String value) {
        return jdbc.query(
            "SELECT dp.purpose_tag FROM district_purpose dp, " +
            "  LATERAL unnest(string_to_array(dp.keywords, ',')) AS phrase " +
            "WHERE position(btrim(phrase) in ?) > 0 AND btrim(phrase) <> '' " +
            "ORDER BY length(btrim(phrase)) DESC LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, value);
    }

    private String[] designate(ActiveChronicle chronicle, String text, UUID actionId, Instant at) {
        String name = extractDesignatedName(text);
        if (name == null || name.isBlank()) return new String[]{"FAILED", "You mean to give this place a name, but no clear name forms."};
        String value = text.toLowerCase(Locale.ROOT);
        String purpose = purposeNamedIn(value);
        boolean memorize = value.contains("memoriz") || value.contains("memoris") || value.contains("remember") || value.contains("commit to memory") || value.contains("fix in") || value.contains("by heart");
        java.sql.Timestamp ts = java.sql.Timestamp.from(at);
        // Many named zones per chunk now (V70/F8): conflict on the name, so a chronicle may name several
        // distinct spots in one settlement, and re-naming the same one updates it. Standing at the place you
        // just named makes it your current zone.
        jdbc.update("INSERT INTO chronicle_named_location (chronicle_id,chunk_id,name,purpose_tag,designated_at,source_action_id,memorized,last_visited_at) VALUES (?,?,?,?,?,?,?,?) ON CONFLICT (chronicle_id,chunk_id,name) DO UPDATE SET purpose_tag=EXCLUDED.purpose_tag, designated_at=EXCLUDED.designated_at, source_action_id=EXCLUDED.source_action_id, memorized=chronicle_named_location.memorized OR EXCLUDED.memorized, last_visited_at=EXCLUDED.last_visited_at", chronicle.id(), chronicle.location(), name, purpose, ts, actionId, memorize, ts);
        jdbc.update("UPDATE chronicle SET current_zone=? WHERE id=?", name, chronicle.id());
        boolean markerHere = Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM location_marker WHERE chunk_id=?)", Boolean.class, chronicle.location()));
        String tail = memorize
            ? (markerHere ? " You fix it firmly in memory, and with a marker already standing here, you will find your way back to it without fail." : " You fix it firmly in memory — though without a marker or a map, memory alone may dim if you stay away too long.")
            : " But you leave no marker and do not commit the way to memory; unless you return often, this name may fade from you.";
        return new String[]{"SUCCEEDED", "You fix a name to this place: " + name + "." + tail};
    }
    /**
     * Words that are the SENTENCE's furniture rather than anybody's name for anywhere (#37).
     *
     * <p>"name this place" contains no name at all. The fallback pattern's optional demonstrative group makes
     * "this place" match, leaves nothing for the required tail, backtracks to "this", and captures the word
     * "place" — so the world answered "You fix a name to this place: place." and wrote that into
     * chronicle_named_location and the Chronicle's current zone. A confidently wrong answer, and a durable one:
     * the place is now called place.
     *
     * <p>Held as a set rather than another alternative in the regex, because the regex must keep capturing these
     * words when a real name follows them ("name this place the Long Meadow" is still the Long Meadow).
     */
    private static final java.util.Set<String> NOT_A_NAME = java.util.Set.of(
        "place", "area", "spot", "ground", "here", "this", "that", "it", "them", "thing",
        "this place", "this area", "this spot", "this ground", "the place", "the area", "the spot");

    private String extractDesignatedName(String text) {
        String raw = null;
        Matcher a = DESIGNATE_NAME.matcher(text);
        if (a.find()) raw = a.group(1);
        else { Matcher b = DESIGNATE_FALLBACK.matcher(text); if (b.find()) raw = b.group(1); }
        if (raw == null) return null;
        raw = raw.trim().replaceAll("[\\.\\!\\?\"']+$", "").trim();
        // A request to name somewhere is not itself a name (#37). Refused rather than accepted, so the Chronicle
        // is told no name formed instead of being left with a place called "place".
        if (NOT_A_NAME.contains(raw.toLowerCase(Locale.ROOT))) return null;
        return raw.length() > 60 ? raw.substring(0, 60).trim() : raw;
    }
    /**
     * HOW LONG ONE STEP TAKES, read from the country it crosses (#1042).
     *
     * <p>MOVE took a flat thirty minutes from its activity card while TRAVEL crossed the same ground by
     * {@code terrain_going}, so the two paths disagreed about the identical journey — and in both directions:
     * over grassland a compass step cost twice what travelling cost, and over a fen it cost less than wading
     * actually does. A player making short out-and-back supply trips by bearing paid the difference.
     *
     * <p>THE GOING OF THE GROUND YOU ARE ENTERING, which is where the effort is spent. Where the step leaves
     * the map, or no bearing was stated, the card's own figure stands — there is no ground to read.
     *
     * <p>WHAT A TILE IS (#1042's first requirement). These minutes now carry a stated meaning: <b>one tile is
     * one kilometre.</b> That is not a number invented to rationalise the table — it is read OUT of it.
     * Grassland is 15 minutes, and 1 km in 15 minutes is 4 km/h, which is an ordinary walking pace over open
     * ground. Every other row then falls out as a real speed: temperate forest 22 minutes is 2.7 km/h through
     * undergrowth, wetland 36 is 1.7 km/h wading, mountain 40 is 1.5 km/h climbing, ocean 60 is 1 km/h in the
     * water. A kilometre is also the right order for a chunk that holds a whole camp, a stand of willow and a
     * stretch of river bank without them being on top of one another.
     */
    private int goingOfTheStep(UUID from, String action) {
        Direction direction = Direction.from(action);
        if (direction == null) return durationFor(action, Intent.MOVE);
        Integer going = jdbc.query(
            "SELECT g.minutes_per_chunk FROM world_chunk current " +
            " JOIN world_chunk next ON next.world_id=current.world_id " +
            "   AND next.grid_x=current.grid_x+? AND next.grid_y=current.grid_y+? " +
            " JOIN terrain_going g ON g.biome = next.biome WHERE current.id = ?",
            rs -> rs.next() ? rs.getInt(1) : null, direction.dx, direction.dy, from);
        if (going == null) return durationFor(action, Intent.MOVE);
        // AND A DIAGONAL IS LONGER GROUND (#1055). The step crosses a tile corner to corner, √2 of its side,
        // so it costs that much more of the terrain's own minutes — 1.41 km against 1 km, by the tile this
        // world actually uses (#1042). Charging a diagonal as one tile would make the cheapest route across
        // open country a staircase.
        if (direction.diagonal()) going = (int) Math.round(going * Math.sqrt(2));
        return Math.max(5, going);
    }

    private String move(ActiveChronicle chronicle, String action, UUID actionId, Instant occurredAt) {
        Direction direction = Direction.from(action);
        String said = action.toLowerCase(Locale.ROOT);
        // Going back the way you came (#37). object_transition has recorded the direction, the from and the to of
        // every single move since the table existed, and nothing had ever read it for this: "retrace my steps",
        // "go back the way I came" and "follow my own tracks back" all reached nothing, and the last of those was
        // answered by TRACK — which hunts animal sign, so a player asking to go back the way they came was shown
        // somebody else's feathers in the low growth.
        //
        // The step is reversed rather than a bearing guessed: the record says which way the last one went, and
        // the way back is the opposite of it. If the ground has changed under you — a cave mouth closed, water
        // risen — the ordinary move checks below still apply, because this only chooses the direction.
        if (direction == null && BACKTRACKING.matcher(said).find()) {
            String last = jdbc.query(
                "SELECT payload->>'direction' FROM object_transition " +
                "WHERE object_id=? AND transition_type='MOVED' AND payload->>'toLocationId' = ?::text " +
                "ORDER BY occurred_at DESC LIMIT 1",
                rs -> rs.next() ? rs.getString(1) : null, chronicle.id(), chronicle.location().toString());
            if (last == null)
                return "You have not come to this ground from anywhere — there is no step behind you to take back.";
            Direction came = Direction.valueOf(last);
            direction = Direction.of(-came.dx, -came.dy);
            if (direction == null)
                return "You cannot work out which way you came onto this ground.";
        }
        // Taking the stock somewhere (#106). Ahead of the crossing, because "take the herd to the river" is a
        // drive and not a ford — the keeper is bringing the animals TO the water, not getting over it, and the
        // crossing rule would otherwise claim the sentence and ford them across. The bearing comes from the same
        // predicate the thirst and hunger ticks relieve on, so what the act reaches is what the model relieves.
        boolean drivingTheStock = drivingStock(said);
        if (direction == null && drivingTheStock) {
            Toward it = towardStock(chronicle.location(), stockWantsWater(said));
            if (it.refusal() != null) return it.refusal();
            direction = it.direction();
        }

        // A crossing names the WATER, not a bearing (#37). "wade across", "swim across" and "cross to the other
        // side" all reached nothing, while "can I get across here" answered in detail — the game could JUDGE a
        // crossing and not make one. judgeCrossing finds the water by looking at the neighbouring ground; so does
        // this, with the same query, so the act and the judgement can never disagree about what is there.
        if (direction == null && CROSSING_VERB.matcher(said).find()) {
            Toward water = toward(chronicle.location(), "OCEAN|WETLAND", null);
            if (water.refusal() != null) return water.refusal();
            direction = water.direction();
        }
        // Climbing, and following a feature (#37). Same shape as the crossing above and the same helper: the
        // GROUND names the direction. "climb the hill", "follow the stream", "follow the shore" and "go down into
        // the valley" all reached nothing, because the move rule wanted a bearing and a hill is not a bearing —
        // yet which way the hill lies is a thing world_chunk has always known.
        //
        // A named kind of ground decides it (the same vocabulary WHICH_WAY answers from, so what the game SAYS
        // lies north is what walking north reaches). Failing a name, bare "up" and "down" go by the elevation.
        // The CLASSIFIER's gate is wantsGroundStep, which wants a climbing or following verb; the HANDLER's is
        // wider on purpose. Anything that got here naming a kind of ground can be answered from the ground —
        // including a journey with no place to call to mind, which is sent here deliberately (see the TRAVEL
        // branch in resolve). Before that, "you do not commit to a direction" was the answer to a sentence that
        // had named the marsh.
        if (direction == null && (wantsGroundStep(said) || namesGroundAsked(said))) {
            String biomes = null;
            for (String[] kind : GROUND_ASKED_FOR)
                if (groundNamed(said, kind[0]) && (biomes == null || kind[0].length() > biomes.length())) biomes = kind[1];
            // Down beats up only when it is said: "climb down" descends, and a bare "climb" or "scramble" is up.
            Boolean upward = biomes != null ? null
                : said.contains("down") || said.contains("descend") ? Boolean.FALSE
                : said.contains("up") || said.contains("ascend") ? Boolean.TRUE
                : CLIMBING_VERB.matcher(said).find() ? Boolean.TRUE : null;
            if (biomes == null && upward == null)
                return "You could climb, or follow something, but you have not said what.";
            Toward it = toward(chronicle.location(), biomes, upward);
            if (it.refusal() != null) return it.refusal();
            direction = it.direction();
        }
        if (direction == null) return "You shift through the wet ground, but do not commit to a direction.";
        UUID destination = jdbc.query("SELECT next.id FROM world_chunk current JOIN world_chunk next ON next.world_id=current.world_id AND next.grid_x=current.grid_x+? AND next.grid_y=current.grid_y+? WHERE current.id=?", rs -> rs.next() ? rs.getObject(1, UUID.class) : null, direction.dx, direction.dy, chronicle.location());
        if (destination == null) return "The ground gives way toward the edge of what you can cross. You turn back before leaving the land behind.";
        String intoTheRock = caveEntry(chronicle.location(), destination);
        if (intoTheRock != null) return intoTheRock;
        String crossing = waterCrossing(chronicle.id(), destination);
        if (crossing != null) return crossing;
        java.sql.Timestamp occurredTs = java.sql.Timestamp.from(occurredAt);
        jdbc.update("UPDATE world_object SET current_location_id=?, updated_at=? WHERE id=?", destination, occurredTs, chronicle.id());
        jdbc.update("UPDATE chronicle SET current_zone=NULL WHERE id=?", chronicle.id()); // left the settlement's zones behind
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'MOVED',jsonb_build_object('fromLocationId',?::text,'toLocationId',?::text,'direction',?))", chronicle.id(), occurredTs, chronicle.location().toString(), destination.toString(), direction.name());
        jdbc.update("INSERT INTO chronicle_event (chronicle_id,occurred_at,event_type,payload) VALUES (?,?,'CHRONICLE_MOVED',jsonb_build_object('fromLocationId',?::text,'toLocationId',?::text,'direction',?))", chronicle.id(), occurredTs, chronicle.location().toString(), destination.toString(), direction.name());
        recordVisit(chronicle.id(), destination, occurredAt);
        if (drivingTheStock) return "You travel " + direction.description + wayItWalked(destination) + "."
            + stockCameToo(chronicle.id(), stockWantsWater(said));
        return "You travel " + direction.description + wayItWalked(destination) + ".";
    }
    /**
     * The sentence for a gather that came back empty (#896). A gather takes only what the load has room for, so a
     * full load and an empty ground both returned zero, and both were told as the ground's line. The load is asked
     * first: when it is the reason, say so (and which limit), because setting something down is then the remedy and
     * searching another tile is not. Otherwise the ground's own line stands.
     */
    /**
     * WHY THERE IS NO DRY WOOD, said in terms of what the player actually asked (#1018, reopened).
     *
     * <p>The one sentence was "You search the leaf litter for dry wood, then leave with empty hands" — offered
     * to a Chronicle who had said <i>"Cut small dead willow branches with my stone knife for firewood"</i>,
     * standing in front of a willow stand with a stone knife in the pack. Three things wrong with it at once:
     * they did not ask to search the floor, they named a tool, and they named a source.
     *
     * <p>The routing was never the fault — measured, that sentence reaches GATHER_BRANCHES — so this is where
     * the ticket's "no method/tool/source-specific refusal" actually lives. A refusal that describes an act
     * nobody requested reads as the game ignoring the request, which is exactly how it was reported.
     *
     * <p>What the world can honestly say: the loose fallen wood here is used up. If trees are standing and the
     * Chronicle asked to CUT with a blade they hold, then say that the standing wood is green — because it is,
     * and green wood is not firewood. That is a fact about the world and not a dodge.
     */
    private String noDryWoodLeft(UUID chronicle, UUID location, String text) {
        String v = text == null ? "" : text.toLowerCase(Locale.ROOT);
        boolean meantToCut = word(v,"cut")||word(v,"chop")||word(v,"saw")||word(v,"snap")
            ||word(v,"break")||word(v,"trim")||word(v,"prune")||word(v,"lop");
        boolean trees = standingTreesHere(location);
        if (meantToCut && trees) {
            boolean blade = items.hasCuttingTool(chronicle);
            return "The fallen wood here is picked clean — you work the ground over and there is nothing dry left "
                 + "lying on it. " + (blade
                     ? "The trees around you are standing and alive, and what you could cut from them is green: "
                     + "sap-heavy, and no use on a fire until it has dried."
                     : "You have no edge to cut with in any case, and what is standing is green wood.");
        }
        if (trees) return "You search the ground beneath the trees for dry wood, and the fallen stuff here is "
                        + "already picked clean.";
        return "You search the leaf litter for dry wood, then leave with empty hands.";
    }

    private String emptyHanded(UUID chronicle, String itemKey, String what, String groundLine) {
        String full = items.noRoomToCarry(chronicle, itemKey, what);
        return full != null ? full : groundLine;
    }
    /**
     * What the hands actually came away with (#30).
     *
     * <p>Every gather in the game announced itself in the same words whether it yielded one berry or nine — "a
     * small handful of ripe berries", "a few dry branches" — while the number it had just computed, which is the
     * whole physical outcome of the act and varies with the richness of the ground, the tool in hand and the
     * season, went unsaid. A player watched their inventory to find out what had happened, which is the opposite
     * of narration witnessing the act.
     *
     * <p>It reports the count and nothing else: no advice on where to gather better, no hint at a tool. Abundance
     * is remarked on only where it is plainly true of what was just taken.
     */
    private String tally(int count, String singular, String plural) {
        if (count <= 1) return " Just the one " + singular + ".";
        if (count >= 8) return " " + count + " " + plural + " in all — this ground is thick with it.";
        return " " + count + " " + plural + " in all.";
    }
    /**
     * How long the act took, as a person would say it (#30).
     *
     * <p>Resting and sleeping already know their span exactly — the player may have asked for two hours, and
     * {@code durationFor} settles it either way — and then said nothing about it, so a five-minute pause and an
     * afternoon on your back read identically. Rounded the way speech rounds, because "fifty-three minutes" is a
     * clock talking, not a body.
     */
    /**
     * How long a rest or a sleep actually lasted, said in full (#880).
     *
     * <p>{@link #humanSpan} rounds the way speech rounds, which is right for an estimate such as a walk still to
     * make. A rest or a sleep is not an estimate: its span is exactly what the clock advanced, and the player
     * asked for it. Rounded, {@code sleep for 90 minutes} read back as "2 hours" and 45 minutes as "an hour", so
     * the record of elapsed time disagreed with the time that elapsed, and that is the time a player plans the
     * fire's remaining fuel against. Whole hours still read as hours; only minutes that are really there are added.
     */
    /**
     * Whether the fire lasted the night, said after the fact (#1000) — and said about the RIGHT FUEL (#1020).
     *
     * <p>#1029 read the hearth inside the SLEEP branch, which runs AFTER {@code ticks.advanceBy} has already
     * called {@code fires.advanceTo} and burned the fire down by every minute of the night. So the number it
     * called "the fuel at bedtime" was the fuel LEFT, and the shortfall subtracted the night a second time:
     *
     * <pre>
     *   banked to "something over 3 hours"      -> 180-239 minutes before the night
     *   slept 2 hours                           -> about 95 left, which is what it read
     *   reported: "had an hour and 35 ... burned out 25 minutes short"
     *   `check the fire`, the very next action: "banked ... about an hour and a half of fuel in it"
     * </pre>
     *
     * <p>The arithmetic was sound and the input was wrong. Both numbers are passed in now, each read at the
     * moment it is true of: {@code before} captured ahead of the clock, {@code left} after the night. And the
     * sentence is settled by {@code left} rather than by a calculation — if there are coals in the pit, the
     * fire did not go out, whatever the sums say. That is the number {@code check the fire} will report on the
     * next action, so the two cannot contradict each other again.
     */
    static String theHearthThroughTheNight(int before, int minutesSlept, int left) {
        if (before <= 0 && left <= 0) return "";
        if (left > 0)
            return " The hearth was still holding when you woke, with " + exactSpan(left) + " of fuel in it yet.";
        // It really is out. How long it had is what it had, so the gap is only stated where the before-figure
        // is known and genuinely short of the night; otherwise the fact that it is cold stands on its own.
        if (before > 0 && before < minutesSlept) {
            int shortBy = minutesSlept - before;
            return " The hearth had " + exactSpan(before) + " of fuel in it against " + exactSpan(minutesSlept)
                 + " of sleep, and it burned out " + exactSpan(shortBy) + " short: you slept the last of the night cold."
                 + (shortBy >= 60 ? " Bank it with a poker, or put more on before you lie down." : "");
        }
        return " The hearth has burned down to cold ash while you slept.";
    }

    static String exactSpan(int minutes) {
        if (minutes <= 1) return "a minute";
        if (minutes < 60) return minutes + " minutes";
        int h = minutes / 60, m = minutes % 60;
        String hours = h == 1 ? "an hour" : h + " hours";
        if (m == 0) return hours;
        return hours + " and " + (m == 1 ? "a minute" : m + " minutes");
    }
    private String humanSpan(int minutes) {
        if (minutes < 10) return "a few minutes";
        if (minutes < 45) return minutes + " minutes";
        if (minutes < 90) return "an hour";
        return Math.round(minutes / 60.0) + " hours";
    }
    /**
     * What the ground you have just walked into is like to walk on (#30).
     *
     * <p>Every step in the world answered with the same eleven words — "the ground shifting under you as you go" —
     * whether the Chronicle had walked into a meadow, a fen or a cave. Repeated a hundred times in a playthrough it
     * is the most-read sentence in the game and the emptiest, which is precisely the robotic narration this ticket
     * is about.
     *
     * <p>The clause is not decoration invented per biome: it is {@code terrain_going.note}, the same row that
     * decides what the country COSTS to cross (V335). One definition of what this ground is like to walk over,
     * read by the clock and by the prose, so the sentence a player reads can never disagree with the time the
     * journey took. Ground with no going recorded keeps the line it always had.
     */
    /**
     * Whether a tree actually stands on this ground (#37) — the same question {@code ResourceEcologyService}
     * already asks to decide how much deadfall a chunk sheds, asked of the same rows, so the prose and the yield
     * can never disagree about whether there is a wood here.
     *
     * <p>Gathering firewood said "from beneath the trees" on open grassland running flat to every horizon, which
     * is the defect #30 named: narration must witness the world, and a wood that is not there is the plainest way
     * of failing that. Wooded biomes carry an unrecorded natural stand, matching the deadfall rule and fellTree's
     * lazy seeding — so a forest with no chunk_flora row yet still has trees in it, exactly as it does for yield.
     */
    /** Whether the words name getting UP something rather than merely looking about (#37). A bare "look around"
     *  is not a climb; "climb a tree to look around" is, and on bare ground it is a claim the world must refuse. */
    private static boolean climbsSomething(String text) {
        String v = text.toLowerCase(Locale.ROOT);
        return (v.contains("climb") || v.contains("shin up") || v.contains("get up into"))
            && (word(v, "tree") || word(v, "trees") || v.contains("trunk") || v.contains("branches"));
    }

    private boolean standingTreesHere(UUID location) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM chunk_flora cf JOIN flora_definition fd ON fd.flora_key=cf.flora_key " +
            "  WHERE cf.chunk_id=? AND fd.organism_type='TREE' AND cf.quantity > 0) " +
            " OR (NOT EXISTS(SELECT 1 FROM chunk_flora cf2 JOIN flora_definition fd2 ON fd2.flora_key=cf2.flora_key " +
            "                 WHERE cf2.chunk_id=? AND fd2.organism_type='TREE') " +
            "     AND EXISTS(SELECT 1 FROM world_chunk wc WHERE wc.id=? AND wc.biome IN " +
            "                ('FOREST','TEMPERATE_FOREST','MOUNTAIN','HIGHLAND','WETLAND','RIVER_BANK')))",
            Boolean.class, location, location, location));
    }

    private String wayItWalked(UUID destination) {
        String note = jdbc.query(
            "SELECT g.note FROM world_chunk c JOIN terrain_going g ON g.biome = c.biome WHERE c.id = ?",
            rs -> rs.next() ? rs.getString(1) : null, destination);
        if (note == null || note.isBlank()) return ", the ground shifting under you as you go";
        String clause = note.trim();
        if (clause.endsWith(".")) clause = clause.substring(0, clause.length() - 1);
        return " — " + Character.toLowerCase(clause.charAt(0)) + clause.substring(1);
    }
    /**
     * The rock has one way in (#158), or null when the step is not into a cave at all.
     *
     * <p>A cave interior is the chamber behind an entrance — the generator only ever makes one where the rock is
     * closed to the sky — so it is not something a Chronicle can walk into off an open mountainside. You go in
     * through the mouth, or along the passage from another chamber. Without this the biome would be a label: a
     * dark, sheltered square you could step onto from the summit as easily as from the doorway, which is not a
     * cave, only a differently-worded piece of mountain.
     *
     * <p>Coming back out is unrestricted, and deliberately so. Nothing about rock stops you leaving.
     */
    private String caveEntry(UUID from, UUID destination) {
        String into = jdbc.query("SELECT biome FROM world_chunk WHERE id=?", rs -> rs.next() ? rs.getString(1) : null, destination);
        if (!"CAVE_INTERIOR".equals(into)) return null;
        String standingOn = jdbc.query("SELECT biome FROM world_chunk WHERE id=?", rs -> rs.next() ? rs.getString(1) : null, from);
        if ("CAVE_MOUTH".equals(standingOn) || "CAVE_INTERIOR".equals(standingOn)) return null;
        return "The rock stands unbroken in front of you. Whatever hollow is behind it, there is no way into it "
             + "from here — a cave is entered at its mouth.";
    }

    /**
     * Water that has to be crossed rather than walked over (#156/#157), or null when the ground takes an ordinary step.
     *
     * <p>{@code move} used to hand over any adjacent chunk without ever asking what it was, so a Chronicle could
     * walk off a beach and stand in the open sea carrying a hundred kilos of stone. Nothing in the world said no.
     *
     * <p>What replaces that is not a wall. Open water can be swum — people have always swum — but not while
     * loaded: the load is what drowns you, which is why anybody crossing water puts it down first. So the sea
     * refuses a burdened Chronicle and takes an unburdened one, and the threshold is a fraction of what they can
     * carry on land rather than a fixed weight, because a stronger body swims a heavier load.
     *
     * <p>A marsh is the same question with a gentler answer. Soft ground will take a walker and will not take a
     * walker with a heavy pack — you sink to the thigh and there is nothing to push off — so the marsh allows far
     * more than the sea does and still has a limit. A shallow ford is the place where neither rule applies, which
     * is what a ford IS, and why fen causeways were built at all.
     *
     * <p>Both thresholds are fractions of what this body can shoulder on dry land rather than fixed weights,
     * because a stronger Chronicle swims and wades a heavier load than a weaker one.
     */
    /**
     * Whether the water ahead will let you over, and what is stopping you if it will not (#37).
     *
     * <p>The world sounds its own depth beautifully — <i>"it shelves off gradually, past a safe wade before
     * long"</i> — and then had no answer for "can I cross here". Crossing exists: {@link #waterCrossing} refuses
     * a Chronicle carrying more than a quarter of their capacity into the sea or three quarters into a fen, a
     * ford lifts the refusal outright, and a laid timber way lifts it over peat. All of it was reachable only by
     * walking into the water and being told no.
     *
     * <p>Answered from those same readers, and answered as a JUDGEMENT: it never moves the Chronicle. The same
     * rule as asking whether water is safe to drink, which used to be answered by drinking it (V392).
     */
    private String[] judgeCrossing(ActiveChronicle chronicle, String text) {
        Direction named = Direction.from(text.toLowerCase(Locale.ROOT));
        java.util.List<java.util.Map<String,Object>> ahead = jdbc.queryForList(
            "SELECT next.id, next.biome, " +
            "  EXISTS(SELECT 1 FROM ecology_site es WHERE es.chunk_id=next.id AND es.site_kind ILIKE '%ford%') AS ford " +
            "FROM world_chunk here JOIN world_chunk next ON next.world_id=here.world_id " +
            "  AND abs(next.grid_x-here.grid_x) + abs(next.grid_y-here.grid_y) = 1 " +
            (named == null ? "" : "  AND next.grid_x = here.grid_x + ? AND next.grid_y = here.grid_y + ? ") +
            "WHERE here.id=? AND next.biome IN ('OCEAN','WETLAND') ORDER BY next.biome",
            named == null ? new Object[]{chronicle.location()} : new Object[]{named.dx, named.dy, chronicle.location()});

        if (ahead.isEmpty())
            return new String[]{"SUCCEEDED", named == null
                ? "You look about for water that would have to be crossed, and there is none within a step of "
                  + "this ground — whatever lies ahead, it is walked over rather than waded."
                : "There is no water to the " + named.description.trim() + " — that ground is walked over, not waded."};

        java.util.Map<String,Object> water = ahead.get(0);
        UUID over = (UUID) water.get("id");
        boolean sea = "OCEAN".equals(water.get("biome"));
        String what = sea ? "the open water" : "the fen";
        if (Boolean.TRUE.equals(water.get("ford")))
            return new String[]{"SUCCEEDED", "There is a ford at " + what + " — the bottom comes up hard and shallow, "
                + "and you would cross it dryshod with whatever you are carrying."};
        if (!sea && laidCrossingAt(over))
            return new String[]{"SUCCEEDED", "A laid way runs out over " + what + ", pegged and planked. It will "
                + "carry you and your load both, which is the whole reason such roads were ever built."};

        var load = items.currentLoad(chronicle.id());
        int capacity = load.sustainedMassCapacityGrams();
        int allowed = sea ? capacity / 4 : capacity * 3 / 4;
        if (capacity <= 0 || load.massGrams() <= allowed)
            return new String[]{"SUCCEEDED", sea
                ? "You could swim " + what + " with what you have on you, though everything you carry goes into it with you."
                : "You could wade " + what + " with what you have on you — slow going, and every step found before it is taken."};

        int overweight = load.massGrams() - allowed;
        return new String[]{"SUCCEEDED", "Not with this load. " + (sea
            ? "The bottom falls away out there, and what you are carrying would take you down with it"
            : "The bog would have you before halfway, and what is on your back is the reason")
            + " — about " + (overweight / 1000) + " kg too much for it. Set that down, or find a ford."};
    }

    private String waterCrossing(UUID chronicle, UUID destination) {
        String biome = jdbc.query("SELECT biome FROM world_chunk WHERE id=?", rs -> rs.next() ? rs.getString(1) : null, destination);
        if (biome == null) return null;
        boolean ford = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM ecology_site WHERE chunk_id=? AND site_kind ILIKE '%ford%')", Boolean.class, destination));
        if (ford) return null; // a ford is where the water is crossed dryshod; that is the whole of what it is
        boolean sea = "OCEAN".equals(biome), marsh = "WETLAND".equals(biome);
        if (!sea && !marsh) return null;
        // The built counterpart of a ford (#77, V333). Until now only a crossing the WORLD happened to place could
        // lift the refusal, so a camp on the wrong side of a fen either found one or carried nothing across for
        // ever. A laid timber way — pegs driven in crossed pairs, a rail in the crotch, planks pinned along it —
        // makes the bog carry a full load, which is the whole reason such roads were ever built. Read from
        // construction_kind rather than named here, and NOT offered to the sea: a plank road on peat is not a span
        // over a channel. A rotted way carries nothing, which is what happens to a fen track nobody repairs.
        if (marsh && laidCrossingAt(destination)) return null;
        var load = items.currentLoad(chronicle);
        int capacity = load.sustainedMassCapacityGrams();
        if (capacity <= 0) return null;
        int allowed = sea ? capacity / 4 : capacity * 3 / 4;
        if (load.massGrams() <= allowed) return null;
        return sea
            ? "You wade out until the bottom falls away, and what you are carrying takes you straight down with it. "
            + "You struggle back to the shallows and stand there dripping. Not with this load."
            : "You start across the soft ground and sink to the knee, then the thigh. Loaded as you are there is no "
            + "bottom to push off. You work your way back to firmer ground — this wants a ford, a causeway, or a "
            + "lighter back.";
    }
    /** A sound built way laid over the soft ground here, standing and whole enough to walk loaded (#77, V333). */
    private boolean laidCrossingAt(UUID chunk) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN construction_kind ck ON ck.project_kind=cp.project_kind " +
            "JOIN world_object w ON w.id=cp.object_id " +
            "WHERE w.current_location_id=? AND ck.crosses_soft_ground AND cp.state='COMPLETED' " +
            "  AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE')", Boolean.class, chunk));
    }

    /**
     * The first water on the way that this body, loaded as it is, cannot get across (#77).
     *
     * <p>A single step into a fen has been refused a laden Chronicle since #156/#157 — soft ground will not take a
     * walker with a heavy pack — but a JOURNEY asked nothing at all. Naming a place on the far side of the same fen
     * and setting out carried a Chronicle straight over it with a full load on their back, so the rule held for the
     * step and not for the day's walk, which is the one place it matters most.
     *
     * <p>The line is sampled the way its cost is (V335): one point per chunk of distance, so what refuses passage is
     * the country actually crossed. The ground the Chronicle is already standing on is skipped — they are on it, so
     * it plainly took them. A ford or a laid causeway on the line lets the journey through exactly as it lets a step
     * through, which is what makes building one across the fen worth the timber.
     *
     * @return the refusal to tell the player, or null when the way is passable for what they are carrying.
     */
    private String impassableOnTheWay(UUID chronicle, UUID from, UUID to) {
        java.util.List<UUID> line = jdbc.queryForList(
            "WITH a AS (SELECT world_id, grid_x, grid_y FROM world_chunk WHERE id=?), " +
            "     b AS (SELECT grid_x, grid_y FROM world_chunk WHERE id=?), " +
            "     d AS (SELECT GREATEST(ABS(b.grid_x-a.grid_x), ABS(b.grid_y-a.grid_y)) AS n FROM a, b) " +
            "SELECT c.id FROM d, generate_series(1, d.n) s, a, b " +
            "  JOIN world_chunk c ON TRUE " +
            " WHERE c.world_id = a.world_id AND d.n > 0 " +
            "   AND c.grid_x = ROUND(a.grid_x + (b.grid_x - a.grid_x)::numeric * s / d.n) " +
            "   AND c.grid_y = ROUND(a.grid_y + (b.grid_y - a.grid_y)::numeric * s / d.n) " +
            " ORDER BY s", UUID.class, from, to);
        for (UUID step : line) {
            String refusal = waterCrossing(chronicle, step);
            if (refusal != null) return refusal;
        }
        return null;
    }

    /** Register the chronicle's presence in a chunk — the raw material of route memory and the decay clock on named places. */
    /**
     * What is waiting on you (#37) — the stage records first, then the material, then an honest nothing.
     *
     * <p>Three sources in the order a player means them. A begun assembly or an unfinished raising is work in
     * the proper sense and {@link AssemblyService#whatRemains} answers it in the terms advance refuses on. A
     * hide is not: it is a material, and the true answer is that nothing is happening to it and what the next
     * working would be. And when the sentence names neither, saying so is the answer — a reading that invents
     * work to report is worse than one that reaches nothing.
     */
    /**
     * Whether a sentence is asking what remains of a work (#37). One rule, because two callers need it: the
     * general classifier, and the lean-to branch, which diverts EVERY sentence holding the word to itself.
     *
     * <p>That branch sends questions to the camp stocktake on purpose — "is the lean-to still good" wants the
     * integrity it reports, and before #37's earlier act that sentence BUILT a lean-to. A progress question is
     * the one kind it answers badly: `how far along is the lean-to` was told what already stands, which is the
     * opposite of what was asked. So the exception lives here, where both paths can read the same rule.
     */
    /**
     * Whether a sentence is asking what this place is called (#37). One rule, two readers: the classifier sends
     * it to the survey, which opens "This is Reedwatch, a place you named and made your own" — and the survey
     * needs the same rule to know when the honest answer is that there is no name.
     */
    private static boolean asksWhatThisPlaceIsCalled(String value) {
        return value.contains("what did i name")||value.contains("what did i call")
            ||value.contains("what have i named")||value.contains("what is this place called")
            ||value.contains("whats this place called")||value.contains("what is this called")
            ||value.contains("did i name this")||value.contains("have i named this");
    }

    /**
     * What you have worked out for yourself (#37/#99).
     *
     * <p>{@code chronicle_discovery} has existed since the beginning and was written in exactly TWO places — a
     * woven basket and a stone fire pit — out of a hundred and forty intents and five hundred processes. So a
     * keeper who had tanned a hide, fired pottery, knapped a blade and raised a shelter had learned nothing by
     * the world's record: {@code what have I discovered} and {@code what do I know how to make} reached nothing
     * at all, and the journey summary's discovery count read 0 for every playthrough ever run.
     *
     * <p>Every completed process and every finished build is recorded now, and this is the reading of it. The
     * keys are resolved back through the catalogue, so the answer is in the names a keeper would use rather
     * than in process keys.
     */
    /**
     * What grows on this ground (#37/#99).
     *
     * <p>{@code chunk_flora} carries what grows where, how much of it stands and how much the patch can hold;
     * {@code flora_definition} says whether each wants a tool, whether it is poisonous and how many days it
     * takes to come back. Every gathering act reads all of it, and the QUESTION reached nothing: a keeper could
     * strip a patch of plantain and never once be told what was growing under their feet.
     *
     * <p>Says how much is LEFT as well as what is there, because the quantity against the capacity is the
     * difference between a patch untouched and one picked bare, and the days are the catalogue's own figures
     * rather than an adjective. The tree stand is left to {@link #groundWoodland}, which already says it and
     * says it from the natural stand where nothing has been recorded yet — so a forest is never reported bare
     * for want of a row.
     */
    /**
     * What could be raised on this ground (#37/#99).
     *
     * <p>{@code assembly_definition} holds 110 verified builds and {@code assembly_stage} the first stage of
     * each with exactly what it wants; eight of the builds are gated to particular ground by
     * {@code site_biomes}. Every bit of it is read when a keeper NAMES something to build, and the question
     * the other way round reached nothing — so the only way to learn what this ground would take was to guess
     * a name and be refused, one guess at a time.
     *
     * <p>One query, not a hundred and ten: what is within reach is counted once and the first stage's bill is
     * compared against it in the same statement. A build whose first stage wants nothing counts as ready,
     * which is what V427 settled for the pits and frames.
     *
     * <p>Names what could be begun NOW and counts the rest, because a list of a hundred and ten names is not
     * an answer. The ground's own refusals are kept separate: a thing that wants water you have not got here
     * is a different answer from a thing that wants materials you have not got yet.
     */
    private String[] judgeRaising(ActiveChronicle chronicle) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, chronicle.location());
        java.util.List<java.util.Map<String,Object>> rows = jdbc.queryForList(
            "WITH reach AS (" +
            "  SELECT i.item_key, COUNT(*) AS n FROM item_instance i JOIN world_object w ON w.id=i.object_id " +
            "   WHERE w.lifecycle_state='ACTIVE' AND (w.current_owner_id=? OR w.current_location_id=?) " +
            "   GROUP BY i.item_key) " +
            "SELECT d.display_name AS name, " +
            "       (d.site_biomes IS NULL OR (','||d.site_biomes||',') LIKE '%,'||?||',%') AS onThisGround, " +
            "       COALESCE(bool_and(COALESCE(r.n,0) >= req.quantity), TRUE) AS inHand " +
            "FROM assembly_definition d " +
            "  JOIN assembly_stage s ON s.assembly_key=d.assembly_key AND s.stage_order=1 " +
            "  LEFT JOIN assembly_stage_requirement req ON req.stage_key=s.stage_key " +
            "  LEFT JOIN reach r ON r.item_key=req.item_key " +
            "WHERE d.review_state='VERIFIED' " +
            "GROUP BY d.display_name, d.site_biomes " +
            "ORDER BY d.display_name", chronicle.id(), chronicle.location(), biome);

        java.util.List<String> ready = new java.util.ArrayList<>();
        int waitingOnMaterials = 0, wrongGround = 0;
        for (java.util.Map<String,Object> row : rows) {
            boolean here = Boolean.TRUE.equals(row.get("onthisground"));
            boolean inHand = Boolean.TRUE.equals(row.get("inhand"));
            if (!here) { wrongGround++; continue; }
            // Named with its article, because "you could begin earth oven" is not a sentence anybody says.
            if (inHand) {
                String name = ((String) row.get("name")).toLowerCase(Locale.ROOT);
                ready.add("aeiou".indexOf(name.charAt(0)) >= 0 ? "an " + name : "a " + name);
            }
            else waitingOnMaterials++;
        }

        StringBuilder b = new StringBuilder();
        if (ready.isEmpty()) b.append("There is nothing you could begin raising here with what is to hand.");
        else {
            java.util.List<String> named = ready.size() > 6 ? ready.subList(0, 6) : ready;
            b.append("With what is within reach you could begin ").append(joinAnd(named));
            if (ready.size() > named.size())
                b.append(" — and ").append(ready.size() - named.size()).append(" more besides");
            b.append('.');
        }
        if (waitingOnMaterials > 0)
            b.append(' ').append(waitingOnMaterials).append(waitingOnMaterials == 1
                ? " other thing wants materials you have not got yet."
                : " other things want materials you have not got yet.");
        if (wrongGround > 0)
            b.append(' ').append(wrongGround).append(wrongGround == 1
                ? " wants different ground than this." : " want different ground than this.");
        return new String[]{"SUCCEEDED", b.toString()};
    }

    private String[] judgeFlora(UUID location) {
        java.util.List<java.util.Map<String,Object>> growing = jdbc.queryForList(
            "SELECT cf.flora_key, cf.quantity, cf.capacity, fd.organism_type, fd.is_poisonous, " +
            "       fd.regrowth_days, COALESCE(fd.tool_required,'') AS tool " +
            "FROM chunk_flora cf JOIN flora_definition fd ON fd.flora_key=cf.flora_key " +
            "WHERE cf.chunk_id=? AND fd.organism_type <> 'TREE' AND cf.quantity > 0 " +
            "ORDER BY cf.quantity DESC, cf.flora_key", location);
        String wood = groundWoodland(location);

        if (growing.isEmpty())
            return new String[]{"SUCCEEDED", (wood.isBlank()
                ? "Nothing worth the picking is growing on this ground — no herb, no berry, no useful shrub "
                + "within sight of where you stand."
                : "Nothing low is growing here worth the picking. " + wood).trim()};

        java.util.List<String> said = new java.util.ArrayList<>();
        java.util.List<String> poisonous = new java.util.ArrayList<>();
        for (java.util.Map<String,Object> row : growing) {
            String name = ((String) row.get("flora_key")).replace('_', ' ');
            int left = ((Number) row.get("quantity")).intValue();
            int full = Math.max(1, ((Number) row.get("capacity")).intValue());
            int days = ((Number) row.get("regrowth_days")).intValue();
            String tool = (String) row.get("tool");
            StringBuilder one = new StringBuilder(name).append(" (").append(left);
            if (left < full) one.append(" of ").append(full).append(", the patch worked over");
            one.append(days > 0 && left < full ? "; it comes back in " + days + " days" : "");
            if (!tool.isBlank()) one.append("; it wants ").append(tool.toLowerCase(Locale.ROOT));
            said.add(one.append(')').toString());
            if (Boolean.TRUE.equals(row.get("is_poisonous"))) poisonous.add(name);
        }
        StringBuilder b = new StringBuilder("Growing here: ").append(joinAnd(said)).append('.');
        if (!poisonous.isEmpty())
            b.append(poisonous.size() == 1 ? " The " : " The ").append(joinAnd(poisonous))
             .append(poisonous.size() == 1 ? " is poison, whatever else it is good for." : " are poison.");
        if (!wood.isBlank()) b.append(' ').append(wood.trim());
        return new String[]{"SUCCEEDED", b.toString()};
    }

    private String[] judgeLearning(ActiveChronicle chronicle) {
        java.util.List<String> worked = jdbc.queryForList(
            "SELECT COALESCE(mp.display_name, ad.display_name, " +
            "                initcap(replace(replace(replace(d.discovery_key,'PROCESS:',''),'ASSEMBLY:',''),'_',' '))) AS said " +
            "FROM chronicle_discovery d " +
            "  LEFT JOIN material_process mp ON 'PROCESS:' || mp.process_key = d.discovery_key " +
            "  LEFT JOIN assembly_definition ad ON 'ASSEMBLY:' || ad.assembly_key = d.discovery_key " +
            "WHERE d.chronicle_id=? ORDER BY d.acquired_at", String.class, chronicle.id());
        if (worked.isEmpty())
            return new String[]{"SUCCEEDED", "You have worked nothing out yet that you could set your hand to "
                + "again from memory. It comes by doing: the first time you carry a piece of work through, you "
                + "have it."};
        java.util.List<String> said = new java.util.ArrayList<>();
        for (String w : worked) { String one = w.toLowerCase(Locale.ROOT); if (!said.contains(one)) said.add(one); }
        StringBuilder b = new StringBuilder("You have carried these through yourself, and could again: ");
        b.append(joinAnd(said)).append('.');
        if (said.size() == 1) b.append(" One thing, and it is more than you knew when you woke here.");
        return new String[]{"SUCCEEDED", b.toString()};
    }

    /**
     * Driving the stock out of the pen onto the ground they stand on (#37/V450) — not to anywhere.
     *
     * <p>A predicate rather than an inline rule because two places need it: this rule, and the welfare reading
     * above, which claims any sentence naming a beast and would otherwise answer "shut the beasts in" with a
     * report on their health. The welfare rule already holds a list of the ACTS that keep their own verbs —
     * tending, grooming, feeding, milking, shearing, building — and penning is now one of them.
     */
    /**
     * Killing a beast you keep (#37/#99), which until now no sentence could ask for.
     *
     * <p>Measured live on a keeper with three oxen of their own: {@code kill the ox}, {@code slaughter the ox},
     * {@code cull the herd}, {@code kill one of my oxen}, {@code take the ox for meat} and {@code butcher the
     * ox} reached NOTHING - nine of thirteen ordinary sentences answered with the generic witness line - and
     * {@code put the ox down} was read as setting an object on the ground. On a kept goat, which the hunt's
     * gate happens to name, {@code kill the goat} was read as a HUNT and the keeper's own tamed goat
     * <i>"breaks away through the cover"</i> from them.
     *
     * <p>THE DATA DECIDES, not the words, which is the same arrangement #106 used to stop taming from claiming
     * a keeper's {@code feed the goat}: the verbs here are shared with the hunt and always will be, and what
     * tells a slaughter from a hunt is whether the animal is YOURS.
     *
     * <p>THE BUTCHERING VERBS ARE NOT TAKEN. {@code butcher}, {@code skin}, {@code gut} and {@code dress} stay
     * with HARVEST_CARCASS, because {@code kill the ox} leaves a carcass and {@code butcher it} then works it -
     * that is the real order of the work, and claiming both words for one act would collapse two steps into
     * one and break butchering a wild kill in the process.
     *
     * <p>THE FAMILY WORDS NEED THE FLOCK TO EXIST. {@code cull the herd} names no species, so it is gated on
     * the keeper having stock at all; without that, a hunter with nothing of their own saying {@code kill one
     * of the animals} would be taken off the hunt and answered with a refusal about stock they never had. That
     * is the generic-word defect running backwards, and it is the half that is easy to miss.
     *
     * <p>WHOLE WORDS, because this project has been bitten by the substring four times. A plain
     * {@code contains("the stock")} is also inside <i>"put up a stock<b>ade</b>"</i>, which the suite already
     * asserts is a fence - found by reading the existing assertions before trusting the matcher, not after.
     */
    private boolean slaughteringStock(String value) {
        boolean theAct = word(value, "kill") || word(value, "kills") || value.contains("slaughter")
            || value.contains("cull") || value.contains("for meat") || value.contains("for the meat")
            || (value.contains("put") && value.contains("down"));
        if (!theAct) return false;
        // Named: the keeper's own flock answers for what they can have meant.
        if (items.keepsSuchABeast(value)) return true;
        // Or the keeper's own words for the whole of it, which name no species.
        boolean ownWords = word(value, "herd") || word(value, "flock") || value.contains("livestock")
            || value.contains("my animals") || value.contains("my beasts") || word(value, "stock")
            || value.contains("one of my");
        return ownWords && items.keepsAnyStock();
    }


    /**
     * A container named as a WORD, in either number — never found inside another word (#37/#99).
     *
     * <p>Written because {@code urn} is inside <i>t-urn</i>, and the container list beside it read half its
     * nouns as substrings. The plural is tried as {@code s} and {@code es} so going whole-word loses nothing:
     * {@code baskets}, {@code pots} and {@code boxes} are all still heard.
     *
     * <p>This is the sixth defect this project has taken from a bare {@code contains} on a short noun — after
     * {@code ox} inside {@code oxbow} and {@code fox}, {@code lame} inside {@code flame}, {@code hat} inside
     * {@code thatch}, {@code cap} inside {@code death cap}, and {@code fit} inside {@code profit}.
     */
    private static boolean containerSaid(String value, String noun) {
        return word(value, noun) || word(value, noun + "s") || word(value, noun + "es");
    }

    /**
     * THE KEEPER SAYS WHAT THEY KEEP (#37/#99). Both halves of this choice wanted a COLLECTIVE noun in a fixed
     * order — {@code animals out}, {@code stock out}, {@code herd out}, {@code them out} — so a keeper naming
     * the animals they actually have reached the act in neither direction, and word order alone could defeat it.
     * The slaughter rule directly above has asked {@link PhysicalItemService#keepsSuchABeast} since V453; these
     * two, added in the same migration, never did. Measured live with geese, goats and oxen kept:
     *
     * <pre>
     * turn the animals out            TURN_OUT_STOCK    "You open the way and drive them out — all 12 of them"
     * turn the goats out              UNKNOWN
     * let the goats out               UNKNOWN
     * turn out the goats              EMPTY_CONTAINER   the urn inside "turn", fixed with containerSaid
     * turn out the stock              EMPTY_CONTAINER   "stock" is a word this rule wants, but not in that order
     * bring the animals in            BRING_IN_STOCK    correct
     * bring the geese in              UNKNOWN
     * shut the geese in               CHECK_STOCK       a health report in place of the act
     * </pre>
     *
     * <p>Each miss landed on a different wrong act, which is what a rule with no reader of its own does. Asked
     * now the way the slaughter asks it: the direction word, and then either the keeper's own collective words
     * or a beast they actually keep. {@code word(value,"out")} keeps "about" and "outside" from counting as a
     * direction.
     *
     * <p>THE TWO MOVEMENTS SHARE ONE READER AND THE SLAUGHTER DELIBERATELY DOES NOT. Folding all three onto
     * {@link #namesTheKeepersOwn} was the first shape of this and it is wrong: that reader counts a bare
     * {@code them}, which is safe for <i>turn them out</i> — nothing else in the game is turned out — and
     * dangerous for <i>kill them</i>, where "them" beside a fight is wildlife and belongs to
     * {@code CONFRONT_WILDLIFE}. So {@link #slaughteringStock} keeps the stricter list on purpose. Two readers
     * here, not one, and the reason is written down rather than left for the next cycle to rediscover.
     */
    private boolean turningStockOut(String value) {
        boolean theAct = value.contains("let") || value.contains("turn") || value.contains("drive")
            || value.contains("put") || value.contains("graze") || value.contains("pasture");
        if (theAct && word(value, "out") && namesTheKeepersOwn(value)) return true;
        // THE GATE STANDS FOR THE ANIMALS BEHIND IT (#37). Both of these rules ask the sentence to name the
        // KEEPER'S OWN -- a species they keep, or "them", "the herd", "the flock" -- and a keeper who says
        // "open the pen" has named the structure instead. Measured with twelve goats standing in it, every one
        // of these reached nothing: `open the pen`, `open the gate`, `open the pen gate`, `close the pen`,
        // `shut the pen`, `close the gate`, `shut the gate`, `latch the gate`.
        //
        // THE ACT'S OWN PROSE IS WHAT SETTLES IT. `let them out` answers "You OPEN THE WAY and drive them out
        // -- all 12 of them", so opening is already what this act does; the sentence that says open is the one
        // that could not reach it. The same shape as #854, where `dry the herbs` hung the herbs up in its own
        // words while `hang the herbs to dry` went to the body.
        return openingTheEnclosure(value);
    }
    /** Opening the keeper's own enclosure, which is turning them out said from the gate's side (#37). */
    private boolean openingTheEnclosure(String value) {
        return (value.contains("open") || value.contains("unlatch") || value.contains("unbar"))
            && aKeepersEnclosure(value);
    }
    /** Shutting it, the same way round. */
    private boolean closingTheEnclosure(String value) {
        return (value.contains("close") || value.contains("shut") || value.contains("bar the")
                // ...and the latch, which must not answer to UNLATCH -- that is the opening, and it is
                // checked first in any case, so this is the second guard rather than the only one.
                || (value.contains("latch") && !value.contains("unlatch")))
            && aKeepersEnclosure(value);
    }
    /**
     * The keeper's own enclosure, named rather than the animals in it (#37).
     *
     * <p>Gated on {@code keepsAnyStock()} exactly as the "them"/"the herd" words above are, so a Chronicle who
     * keeps nothing does not start opening imaginary pens -- and on the making guard, because a pen is also a
     * thing a keeper BUILDS. {@code build a pen} and {@code make a goat pen} reach BUILD_PEN a few hundred lines
     * above either of these rules, and the guard holds them a second time rather than relying on that order.
     *
     * <p>A DOOR IS NOT HERE. Six assemblies own door and gate phrases -- door_hanging, reed_door, bark_door,
     * simple_gate -- and they advertise "hang a door", "raise a gate", "put up a gate". None of those is an
     * opening or a shutting, so none of them is claimed; but a bare "door" would start taking sentences about
     * a dwelling, which has nothing to do with the stock.
     */
    private boolean aKeepersEnclosure(String value) {
        return (word(value, "pen") || word(value, "pens") || word(value, "gate") || word(value, "gates")
                || word(value, "fold") || word(value, "paddock") || word(value, "byre"))
            && !MAKING_SOMETHING.matcher(value).find()
            && items.keepsAnyStock();
    }

    /** Gathering them off the grass and shutting them in, which is the other half of the same choice. */
    private boolean shuttingStockIn(String value) {
        boolean theAct = value.contains("bring") || value.contains("gather") || value.contains("get")
            || value.contains("shut") || value.contains("drive") || value.contains("pen");
        // SHUTTING THE GATE IS SHUTTING THEM IN, asked BEFORE the verb list above can refuse it, because
        // that list holds the verbs that take an ANIMAL -- bring, gather, get, shut, drive, pen -- and
        // `latch the gate` and `bar the gate` hold none of them. Both reached nothing until this moved up.
        if (closingTheEnclosure(value)) return true;
        if (!theAct) return false;
        // TO PEN IS ITSELF TO PUT IN, so the verb carries its own direction and `pen the goats` needs no "in".
        // It cannot take a construction with it: `make a goat pen` and `build a pen` both reach BUILD_PEN a few
        // hundred lines above this, because that rule asks for a real build verb and is checked first.
        boolean inward = word(value, "in") || value.contains("off the grass") || value.contains("up for the night")
            || word(value, "pen") || word(value, "penned");
        if (inward && namesTheKeepersOwn(value)) return true;
        return closingTheEnclosure(value);
    }

    /**
     * The keeper's own animals, named or spoken of as a whole — the one reader the two husbandry-MOVEMENT rules
     * share. A bare {@code them} counts here because turning out and bringing in are both addressed to a flock
     * already in mind and nothing else in the game is turned out; that is exactly why the slaughter rule does
     * not use this and keeps its own stricter list.
     */
    private boolean namesTheKeepersOwn(String value) {
        if (items.keepsSuchABeast(value)) return true;
        boolean ownWords = word(value, "herd") || word(value, "flock") || value.contains("livestock")
            || value.contains("my animals") || value.contains("the animals") || value.contains("my beasts")
            || value.contains("the beasts") || word(value, "stock") || word(value, "them")
            || value.contains("one of my");
        return ownWords && items.keepsAnyStock();
    }

    /**
     * Where there is to go (#37/#99) — what is known each way, and what is not.
     *
     * <p>The last miss on the release-gate sweep of ordinary sentences. Three records hold the answer and every
     * one of them is read by something else already: {@code chronicle_chunk_visit} knows which ground this
     * Chronicle has stood on, {@code chronicle_named_location} knows what they named and where it lies, and
     * {@code world_chunk}'s grid knows what kind of country each way is. A keeper could ask the bearing TO a
     * named place and could ask what kind of ground lay somewhere — and could not ask the plainest question of
     * all, which is what there is.
     *
     * <p><b>It reports and does not advise.</b> "You should go north" is a judgement this game has no business
     * making. What is known each way, and which ways are unwalked, is the same information with the choice left
     * where it belongs — and the unwalked directions are the half a player cannot get any other way, because
     * nothing else in the game will say "you have not been that way at all".
     */
    private String[] judgeWhereToGo(ActiveChronicle chronicle) {
        java.util.Map<String,Object> here = jdbc.queryForMap(
            "SELECT world_id, grid_x, grid_y FROM world_chunk WHERE id=?", chronicle.location());
        UUID world = (UUID) here.get("world_id");
        int gx = ((Number) here.get("grid_x")).intValue(), gy = ((Number) here.get("grid_y")).intValue();

        java.util.List<String> known = new java.util.ArrayList<>();
        java.util.List<String> unwalked = new java.util.ArrayList<>();
        int[][] steps = {{0,-1},{1,0},{0,1},{-1,0}};   // north, east, south, west
        for (int[] step : steps) {
            String bearing = com.devosphere.draugr.world.Compass.of(step[0], step[1]);
            java.util.Map<String,Object> next = jdbc.query(
                "SELECT c.biome, COALESCE((SELECT v.visit_count FROM chronicle_chunk_visit v " +
                "    WHERE v.chronicle_id=? AND v.chunk_id=c.id), 0) AS visits " +
                "FROM world_chunk c WHERE c.world_id=? AND c.grid_x=? AND c.grid_y=?",
                rs -> rs.next() ? java.util.Map.of("biome", rs.getString(1), "visits", rs.getInt(2)) : null,
                chronicle.id(), world, gx + step[0], gy + step[1]);
            if (next == null) { unwalked.add(bearing + ", where the country ends"); continue; }
            if (((Number) next.get("visits")).intValue() > 0)
                known.add(groundSaidPlainly((String) next.get("biome")) + " to the " + bearing);
            else unwalked.add(bearing);
        }

        // AND THE PLACES YOU NAMED, which is the other half of knowing where to go: a keeper who called a
        // marsh Fenwatch is owed its bearing without having to remember the grid.
        java.util.List<String> named = new java.util.ArrayList<>();
        for (java.util.Map<String,Object> place : jdbc.queryForList(
                "SELECT n.name, c.grid_x, c.grid_y FROM chronicle_named_location n " +
                "JOIN world_chunk c ON c.id=n.chunk_id " +
                "WHERE n.chronicle_id=? AND c.id <> ? ORDER BY n.designated_at DESC LIMIT 4",
                chronicle.id(), chronicle.location())) {
            int px = ((Number) place.get("grid_x")).intValue(), py = ((Number) place.get("grid_y")).intValue();
            String bearing = com.devosphere.draugr.world.Compass.of(px - gx, py - gy);
            int steps2 = Math.abs(px - gx) + Math.abs(py - gy);
            // SAID IN WALKING, not in chunks. "Fenwatch lies 3 chunks to the southeast" is the engine
            // talking: nobody in this world has ever used that word. The figure is the flat going the
            // travel reckoning itself starts from, and it is offered as the estimate it is — the real
            // walk is whatever the ground between turns out to be.
            named.add(place.get("name") + " lies " + humanSpan(steps2 * FLAT_MINUTES_PER_DISTANCE)
                + " of walking" + (bearing == null ? " away" : " to the " + bearing)
                + ", as the ground allows");
        }

        StringBuilder b = new StringBuilder();
        if (!known.isEmpty()) b.append("You know what lies next to you: ").append(joinAnd(known)).append('.');
        if (!unwalked.isEmpty())
            b.append(b.length() == 0 ? "You have walked none of the ground around you — nothing to the "
                                      : " You have not been ")
             .append(String.join(", nor ", unwalked)).append('.');
        if (!named.isEmpty()) b.append(" Of the places you have named, ").append(joinAnd(named)).append('.');
        b.append(" Which of them is worth the walking is yours to say.");
        return new String[]{"SUCCEEDED", b.toString()};
    }

    /** A biome in the words the prose uses for it, for a reading that lists several at once. */
    private static String groundSaidPlainly(String biome) {
        return switch (biome == null ? "" : biome) {
            case "GRASSLAND" -> "open grass";
            case "FOREST", "TEMPERATE_FOREST" -> "woodland";
            case "WETLAND" -> "marsh";
            case "RIVER_BANK" -> "a river bank";
            case "MOUNTAIN" -> "mountain";
            case "HIGHLAND" -> "high ground";
            case "COAST" -> "coast";
            case "OCEAN" -> "open water";
            case "CAVE_MOUTH" -> "a cave mouth";
            case "CAVE_INTERIOR" -> "the rock";
            case "DESERT" -> "dry waste";
            default -> biome.toLowerCase(Locale.ROOT).replace('_', ' ');
        };
    }

    private boolean asksWhatRemainsOfTheWork(String value) {
        return value.contains("what am i working on")||value.contains("what was i working on")
            ||value.contains("what is unfinished")||value.contains("whats unfinished")
            ||value.contains("what have i started")||value.contains("half done")||value.contains("half finished")
            ||value.contains("how is the work")||value.contains("how goes the work")
            ||value.contains("still in hand")||value.contains("what is left to do")||value.contains("whats left to do")
            ||value.contains("what remains to be done")||value.contains("what still needs doing")
            ||value.contains("still needs doing")||value.contains("how far along")
            // ...and the question asked of oneself rather than of the work (#99). `what should I do next` and
            // `what should I do` reached nothing; what is waiting on you is the honest answer to both, and
            // when nothing is begun the reading says exactly that rather than offering advice.
            ||value.contains("what should i do")||value.contains("what do i do next")
            ||value.contains("what is there to do")
            ||value.contains("how much more does")||value.contains("what next for")
            // AND "how long until", but only of a thing. The elapsed-time reading owns the hours — `how long
            // until dark` is its question and stays its own — while `how long until the hide is leather` was
            // being answered "you pace it out and reckon by eye". What settles it is whether the sentence names
            // something in the catalogue at all, which is the same resolver the gear reading is gated on.
            ||(value.contains("how long until")&&items.itemNamedIn(value)!=null)
            // ...and the plainest form of all, which is a question shape and a finishing word. The subjects that
            // have their own reading are claimed above the call site; food is kept out by name because
            // JUDGE_FOOD answers whether a thing is safe to eat and is the better answer to "is the food ready".
            ||((value.contains("finished")||value.contains("ready")||value.contains(" done"))
               &&(value.startsWith("is the")||value.startsWith("is my")||value.startsWith("is this")
                  ||value.startsWith("is it")||value.startsWith("are the"))
               &&!value.contains("food")&&!value.contains("safe")&&!value.contains("spoil")
               &&!value.contains("poison")&&!value.contains("water")&&!value.contains("drink"));
    }

    private String[] judgeWorkInHand(ActiveChronicle chronicle, String text, Instant resolvedAt) {
        boolean namesAThingOfItsOwn = items.itemNamedIn(text) != null;
        String[] begun = assembly.whatRemains(chronicle.id(), chronicle.location(), text, resolvedAt,
                                              !namesAThingOfItsOwn);
        if (begun != null) return begun;
        String[] material = items.whatWaitingWillNotDo(chronicle.id(), chronicle.location(), text);
        if (material != null) return material;
        return new String[]{"SUCCEEDED", "You have nothing begun and left standing: no piece part-made, no "
            + "raising half up. Whatever is waiting on you here, it is not work you have already started."};
    }

    /**
     * Whether this ground is worth camping on (#37/#99).
     *
     * <p>Five things decide it and the world records every one: water on the ground or a catchment standing on
     * it, a tree stand to burn, a roof that encloses, the biome you would be lying on, and the carnivores whose
     * range this is. Each is already read by some act — {@link #naturalWaterHere} by the drinking,
     * {@link #standingTreesHere} by the felling, {@code Shelters.ENCLOSING} by the sleeping, the species roles
     * by the hunting — and the QUESTION reached nothing, so the only way to learn whether ground was worth
     * camping on was to spend the night on it.
     *
     * <p>It REPORTS rather than advises. The verdict counts what is here and says what is missing by name,
     * because "poor ground" tells a keeper nothing they can act on, while "no water within reach and nothing
     * to burn" sends them twenty minutes downhill.
     */
    /**
     * What tools you still want (#37/#99).
     *
     * <p>Three tool classes gate two hundred works — CUTTING on 157 material processes, STRIKING on 34, AXE on
     * 9, and more again on the assembly stages — and {@code tool_profile} says exactly which items satisfy
     * each. The gear reading answers what a keeper HAS. Nothing answered what they lack, so the way to find out
     * was one refusal at a time, each costing the walk to the work.
     *
     * <p>Counted from the catalogue in one query per class rather than written down here, so a new process that
     * wants a cutting edge raises the figure by itself. The simplest thing that would do is named from
     * {@code tool_profile} — the shortest key, which in this catalogue is the stone flake and the field stone:
     * both are a morning's work, and that is the useful half of the answer.
     */
    /**
     * How unseen you are (#37/#93).
     *
     * <p>The ambush odds read a camouflage cloak, a set hide screen and a scent-mask bundle — twelve off for
     * the outline, eight for the scent — and {@code chronicle.trail_hidden_at} keeps the hours a covered trail
     * stays covered. None of it could be asked, so gear made expressly for not being seen was invisible in
     * both senses: a Chronicle who had spent a hide and an evening on a cloak had no way to learn it was doing
     * anything at all.
     *
     * <p><b>In the model's own numbers, and no others.</b> There is no stalking-DISTANCE model in this world —
     * nothing anywhere converts concealment into paces — so the reading says what the gear is worth against
     * being noticed and says plainly that it cannot give a distance. A true answer to the near question beats
     * an invented answer to the exact one, which is the rule the waterskin's fill level set.
     */
    private String[] judgeUnseen(ActiveChronicle chronicle, Instant at) {
        int unseen = wildlife.unseenBonus(chronicle.id());
        java.util.List<String> wearing = new java.util.ArrayList<>();
        if (items.hasAtLeast(chronicle.id(), "camouflage_cloak", 1)) wearing.add("the camouflage cloak breaks your outline");
        else if (items.hasAtLeast(chronicle.id(), "hide_screen", 1)) wearing.add("the hide screen breaks your outline");
        if (items.hasAtLeast(chronicle.id(), "scent_mask_bundle", 1)) wearing.add("the scent mask covers what your nose-led quarry would follow");

        Integer hoursLeft = jdbc.query(
            // The window is the hunting service\x27s own figure, asked for rather than repeated: a reading that
            // keeps its own copy of a number is a second source of truth, and this one would drift the first
            // time the trail rule changed. My first cut said twelve hours where the rule says four.
            "SELECT GREATEST(0, ? - FLOOR(EXTRACT(EPOCH FROM (?::timestamptz - c.trail_hidden_at)) / 3600))::int " +
            "FROM chronicle c WHERE c.id=? AND c.trail_hidden_at IS NOT NULL",
            rs -> rs.next() ? rs.getInt(1) : null,
            com.devosphere.draugr.ecology.WildlifeEncounterService.trailStaysHiddenHours(),
            java.sql.Timestamp.from(at), chronicle.id());

        StringBuilder b = new StringBuilder();
        if (wearing.isEmpty())
            b.append("You are carrying nothing that hides you: no cloak to break your outline, no screen, no "
                   + "scent mask. What sees you, sees you.");
        else b.append("What hides you: ").append(joinAnd(wearing))
              .append(wearing.size() == 1 ? ". It takes " : ". Together they take ")
              .append(unseen).append(" off the odds of anything closing on you unseen.");
        if (hoursLeft != null && hoursLeft > 0)
            b.append(" Your trail is covered for about ").append(hoursLeft)
             .append(hoursLeft == 1 ? " hour more." : " hours more.");
        // THE LIMIT, SAID OUT LOUD. Nothing in this world turns concealment into paces, and inventing a figure
        // here would be the catalogue token in prose: a number with nothing behind it.
        b.append(" How near you could come to a particular animal is not a thing you can reckon in paces —")
         .append(" it is cover, wind and patience, and you will know when it lifts its head.");
        return new String[]{"SUCCEEDED", b.toString()};
    }

    private String[] judgeTools(ActiveChronicle chronicle) {
        java.util.List<java.util.Map<String,Object>> classes = jdbc.queryForList(
            "SELECT t.tool_class, " +
            "       (SELECT COUNT(*) FROM material_process mp WHERE mp.tool_class=t.tool_class " +
            "          AND mp.review_state='VERIFIED') " +
            "     + (SELECT COUNT(*) FROM assembly_stage s WHERE s.tool_class=t.tool_class) AS works, " +
            "       EXISTS(SELECT 1 FROM tool_profile p JOIN item_instance i ON i.item_key=p.item_key " +
            "              JOIN world_object w ON w.id=i.object_id " +
            "              WHERE p.tool_class=t.tool_class AND w.lifecycle_state='ACTIVE' " +
            "                AND w.current_owner_id=?) AS carried, " +
            // WHAT WOULD DO IS THE ONE A KEEPER CAN GET TODAY, not the shortest name. Ordering by key
            // length first said "an iron axe would do" to somebody with no axe at all, which is true and
            // useless. So: a tool that is simply PICKED UP off the ground first (a field stone is a
            // striking tool and costs a stoop), then one the catalogue can make with NO tool in hand
            // (the knapped blades), and only then the shortest name.
            "       (SELECT replace(p2.item_key,'_',' ') FROM tool_profile p2 WHERE p2.tool_class=t.tool_class " +
            "         ORDER BY (NOT EXISTS(SELECT 1 FROM item_source s WHERE s.item_key=p2.item_key " +
            "                                AND s.source_kind IN ('CODE','MINERAL'))), " +
            "                  (NOT EXISTS(SELECT 1 FROM material_process m2 WHERE m2.output_item_key=p2.item_key " +
            "                                AND m2.review_state='VERIFIED' AND COALESCE(m2.tool_class,'')='')), " +
            "                  length(p2.item_key), p2.item_key LIMIT 1) AS simplest " +
            "FROM (SELECT DISTINCT tool_class FROM tool_profile) t ORDER BY works DESC", chronicle.id());

        java.util.List<String> wanting = new java.util.ArrayList<>();
        java.util.List<String> carried = new java.util.ArrayList<>();
        for (java.util.Map<String,Object> row : classes) {
            String said = toolSaidPlainly((String) row.get("tool_class"));
            if (Boolean.TRUE.equals(row.get("carried"))) { carried.add(said); continue; }
            int works = ((Number) row.get("works")).intValue();
            String simplest = (String) row.get("simplest");
            wanting.add(said + " — " + works + (works == 1 ? " piece of work wants one" : " pieces of work want one")
                + (simplest == null ? "" : ", and a " + simplest + " would do"));
        }

        StringBuilder b = new StringBuilder();
        if (wanting.isEmpty())
            b.append("You are carrying something for every kind of work the world asks a tool for: ")
             .append(joinAnd(carried)).append('.');
        else {
            // Semicolons between the classes: each clause already holds a comma of its own, and joinAnd made
            // one long sentence out of three readings.
            b.append("You have nothing to answer for ").append(String.join("; ", wanting)).append('.');
            if (!carried.isEmpty()) b.append(" You do carry ").append(joinAnd(carried)).append('.');
        }
        return new String[]{"SUCCEEDED", b.toString()};
    }

    /** A tool class in the words a keeper uses, for a reading that is about what they have not got. */
    private static String toolSaidPlainly(String toolClass) {
        return switch (toolClass == null ? "" : toolClass) {
            case "CUTTING" -> "a cutting edge";
            case "STRIKING" -> "something to strike with";
            case "AXE" -> "an axe";
            default -> toolClass.toLowerCase(Locale.ROOT).replace('_', ' ');
        };
    }

    private String[] judgeCampGround(ActiveChronicle chronicle, Instant at) {
        UUID loc = chronicle.location();
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, loc);
        boolean water = naturalWaterHere(loc) || catchmentInReach(loc);
        boolean wood = standingTreesHere(loc);
        boolean roof = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "WHERE w.current_location_id=? AND w.lifecycle_state='ACTIVE' AND cp.state='COMPLETED' " +
            "  AND cp.integrity_percent > 0 AND " + com.devosphere.draugr.construction.Shelters.ENCLOSING + ")",
            Boolean.class, loc));
        boolean inTheRock = "CAVE_MOUTH".equals(biome) || "CAVE_INTERIOR".equals(biome);
        boolean wetBed = "WETLAND".equals(biome) || "RIVER_BANK".equals(biome) || "OCEAN".equals(biome);
        java.util.List<String> carnivores = jdbc.queryForList(
            "SELECT DISTINCT replace(p.species_key,'_',' ') FROM wildlife_population p " +
            "JOIN ecology_site s ON s.id=p.site_id JOIN wildlife_species sp ON sp.species_key=p.species_key " +
            "WHERE s.chunk_id=? AND p.population_count > 0 AND sp.ecological_role='CARNIVORE' ORDER BY 1 LIMIT 3",
            String.class, loc);

        java.util.List<String> has = new java.util.ArrayList<>();
        java.util.List<String> wants = new java.util.ArrayList<>();
        (water ? has : wants).add(water ? "water within reach" : "no water within reach");
        (wood ? has : wants).add(wood ? "standing timber to burn" : "nothing standing to burn");
        if (roof) has.add("a roof already up");
        else if (inTheRock) has.add("rock over your head");
        else wants.add("no roof but what you raise");
        if (wetBed) wants.add("wet ground to lie on");

        StringBuilder b = new StringBuilder();
        b.append(has.isEmpty() ? "This ground gives you nothing to camp by: " : "For a camp here you have ");
        if (!has.isEmpty()) b.append(joinAnd(has)).append('.');
        if (!wants.isEmpty()) b.append(has.isEmpty() ? joinAnd(wants) + "." : " Against it: " + joinAnd(wants) + ".");
        if (!carnivores.isEmpty())
            b.append(carnivores.size() == 1 ? " This is " : " This is ").append(joinAnd(carnivores))
             .append(carnivores.size() == 1 ? " country, which is worth knowing before dark." : " country, which is worth knowing before dark.");
        // The verdict in the keeper's own terms: the two that decide a night are water and fuel, and the roof
        // decides whether the night is survivable in weather. Counted, never invented.
        int kept = (water ? 1 : 0) + (wood ? 1 : 0) + (roof || inTheRock ? 1 : 0);
        b.append(kept >= 3 ? " As good a place as you will find to stop."
               : kept == 2 ? " It would serve for a night."
               : kept == 1 ? " It would be a hard night here."
               : " Better ground is worth the walk.");
        return new String[]{"SUCCEEDED", b.toString()};
    }

    /** How many visits make a way routine — planTravel's own figure, shared so the two cannot disagree. */
    private static final int VISITS_THAT_MAKE_A_ROUTINE = 5;

    /**
     * What you know of the ground you stand on, and whether you could find it again (#37).
     *
     * <p>{@link #planTravel} already decides the second question, carefully: a place is locatable if it is on
     * a map you carry, or marked AND memorised, or walked often enough to be routine, or memorised and visited
     * recently. {@code chronicle_chunk_visit} has counted every arrival since the table existed and
     * {@code chronicle_named_location} knows which names were committed to memory — and none of it could be
     * asked. The only way to learn that a name had faded was to try to travel to it and be told "you cannot
     * call the way to mind clearly enough to set out", by which time the Chronicle is standing somewhere else
     * with a day spent.
     *
     * <p>Every clause here is the clause travel uses, including the five-visit threshold, which is shared as a
     * constant rather than written twice.
     */
    private String[] judgePlace(ActiveChronicle chronicle) {
        java.util.Map<String,Object> here = jdbc.queryForMap(
            "SELECT c.biome, COALESCE(v.visit_count,0) AS visits, v.last_visited_at, " +
            // THE LATEST NAME, because a chunk can carry MORE THAN ONE. The naming act inserts rather than
            // replaces, so a place named twice has two rows — and the first cut of this reading used a bare
            // scalar subquery and died on "more than one row returned by a subquery used as an expression" the
            // moment it met one. planTravel iterates every named row and so never noticed. Recorded on the
            // ticket; here the most recent name is the one a person would give you.
            "       (SELECT n.name FROM chronicle_named_location n WHERE n.chronicle_id=? AND n.chunk_id=c.id " +
            "         ORDER BY n.designated_at DESC LIMIT 1) AS name, " +
            "       COALESCE((SELECT n.memorized FROM chronicle_named_location n WHERE n.chronicle_id=? AND n.chunk_id=c.id " +
            "                  ORDER BY n.designated_at DESC LIMIT 1), FALSE) AS memorized, " +
            "       EXISTS(SELECT 1 FROM location_marker m WHERE m.chunk_id=c.id) AS marker " +
            "FROM world_chunk c LEFT JOIN chronicle_chunk_visit v ON v.chunk_id=c.id AND v.chronicle_id=? " +
            "WHERE c.id=?", chronicle.id(), chronicle.id(), chronicle.id(), chronicle.location());
        int visits = ((Number) here.get("visits")).intValue();
        String name = (String) here.get("name");
        boolean memorized = Boolean.TRUE.equals(here.get("memorized"));
        boolean marker = Boolean.TRUE.equals(here.get("marker"));
        boolean onMap = name != null && Boolean.TRUE.equals(jdbc.queryForObject(
            "WITH RECURSIVE reachable(id) AS (SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE' " +
            " UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reachable r ON r.id=ic.container_id " +
            " JOIN world_object nested ON nested.id=ic.item_id WHERE nested.lifecycle_state='ACTIVE') " +
            "SELECT EXISTS(SELECT 1 FROM reachable x JOIN literature_document d ON d.object_id=x.id " +
            " JOIN literature_revision rv ON rv.id=d.current_revision_id " +
            " WHERE d.document_kind='MAP' AND rv.content ILIKE ?)", Boolean.class, chronicle.id(), "%" + name + "%"));
        boolean routine = visits >= VISITS_THAT_MAKE_A_ROUTINE;

        StringBuilder b = new StringBuilder();
        b.append(visits <= 1 ? "You have not stood here before today"
               : visits == 2 ? "You have been here once before"
               : routine ? "You have walked this ground often enough to know it"
               : "You have been here " + (visits - 1) + " times before").append(". ");

        if (name == null) b.append("You have put no name to it. ");
        else b.append("You call it ").append(name)
              .append(memorized ? ", and you have it by heart. " : ", though you have not fixed it in memory. ");
        if (marker) b.append("There is a marker standing here. ");
        if (onMap) b.append("It is on a map you are carrying. ");

        // AND THE ANSWER THE TRAVEL RULE WOULD GIVE, which is the point of asking.
        boolean locatable = onMap || (marker && memorized) || routine || memorized;
        b.append(name == null
            ? "Unnamed, there is nothing to call to mind from a distance: you would have to find your way back by the country itself."
            : locatable
              ? "You could make your way back to it from elsewhere" + (onMap ? ", by the map." : routine ? ", by feet that know the way." : marker && memorized ? ", by the marker and by memory." : ", so long as the memory stays fresh.")
              : "You could not call the way back to mind from elsewhere — it wants a marker, a map, or walking often enough to learn it.");
        return new String[]{"SUCCEEDED", b.toString().trim()};
    }

    private void recordVisit(UUID chronicle, UUID chunk, Instant at) {
        java.sql.Timestamp ts = java.sql.Timestamp.from(at);
        jdbc.update("INSERT INTO chronicle_chunk_visit (chronicle_id,chunk_id,visit_count,last_visited_at) VALUES (?,?,1,?) ON CONFLICT (chronicle_id,chunk_id) DO UPDATE SET visit_count=chronicle_chunk_visit.visit_count+1, last_visited_at=EXCLUDED.last_visited_at", chronicle, chunk, ts);
        jdbc.update("UPDATE chronicle_named_location SET last_visited_at=? WHERE chronicle_id=? AND chunk_id=?", ts, chronicle, chunk);
    }
    /**
     * Decide whether the chronicle can find its way to a place named in the action,
     * and how far it is. A place is locatable only if it is on a carried map, marked
     * and memorized, walked often enough to be routine, or memorized and visited
     * recently. A name without any of these has faded, and returns null.
     */
    private TravelPlan planTravel(ActiveChronicle chronicle, String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        java.util.List<java.util.Map<String,Object>> named = jdbc.queryForList("SELECT nl.chunk_id, nl.name, nl.memorized, nl.last_visited_at, c.grid_x, c.grid_y FROM chronicle_named_location nl JOIN world_chunk c ON c.id=nl.chunk_id WHERE nl.chronicle_id=? ORDER BY length(nl.name) DESC", chronicle.id());
        java.util.Map<String,Object> cur = jdbc.queryForMap("SELECT grid_x, grid_y FROM world_chunk WHERE id=?", chronicle.location());
        int cx=(int)cur.get("grid_x"), cy=(int)cur.get("grid_y");
        for (java.util.Map<String,Object> n : named) {
            String name = (String) n.get("name");
            if (!lower.contains(name.toLowerCase(Locale.ROOT))) continue;
            UUID chunk = (UUID) n.get("chunk_id");
            boolean memorized = Boolean.TRUE.equals(n.get("memorized"));
            java.sql.Timestamp last = (java.sql.Timestamp) n.get("last_visited_at");
            // Measured on the world's clock, not this machine's. last_visited_at is stamped in simulated time by
            // recordVisit, so comparing it to the wall clock asked whether the visit was recent in OUR days —
            // meaningless in a world whose clock runs at its own rate and sits years from today's date, and it
            // could make a place walked yesterday unfindable or one last seen a decade ago fresh in mind.
            boolean recent = last != null
                && last.toInstant().isAfter(ticks.current().simulatedAt().minus(java.time.Duration.ofDays(4)));
            boolean markerHere = Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM location_marker WHERE chunk_id=?)", Boolean.class, chunk));
            boolean onMap = Boolean.TRUE.equals(jdbc.queryForObject("WITH RECURSIVE reachable(id) AS (SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE' UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reachable r ON r.id=ic.container_id JOIN world_object nested ON nested.id=ic.item_id WHERE nested.lifecycle_state='ACTIVE') SELECT EXISTS(SELECT 1 FROM reachable x JOIN literature_document d ON d.object_id=x.id JOIN literature_revision rv ON rv.id=d.current_revision_id WHERE d.document_kind='MAP' AND rv.content ILIKE ?)", Boolean.class, chronicle.id(), "%"+name+"%"));
            Integer visits = jdbc.queryForObject("SELECT COALESCE((SELECT visit_count FROM chronicle_chunk_visit WHERE chronicle_id=? AND chunk_id=?),0)", Integer.class, chronicle.id(), chunk);
            boolean routine = visits != null && visits >= VISITS_THAT_MAKE_A_ROUTINE;  // shared with judgePlace, which reports it
            boolean locatable = onMap || (markerHere && memorized) || routine || (memorized && recent);
            if (!locatable) continue;
            int gx=(int)n.get("grid_x"), gy=(int)n.get("grid_y");
            int distance = Math.max(Math.abs(gx-cx), Math.abs(gy-cy));
            String reason = onMap ? "map" : routine ? "routine" : markerHere ? "marker" : "memory";
            return new TravelPlan(chunk, distance, reason, goingBetween(chronicle.location(), cx, cy, gx, gy, distance));
        }
        return null;
    }
    /**
     * How hard the country between here and there is to walk, in minutes per chunk (#77/#155, V335).
     *
     * <p>A journey used to cost eighteen minutes a chunk whatever it crossed, so a meadow, a fen and a mountainside
     * were the same walk. The line between the two places is sampled at one point per chunk of distance and the
     * going of the ground under each point averaged, so the cost is the country actually crossed rather than the
     * two ends of it: a road round the head of a marsh is not the same journey as one straight through it.
     *
     * <p>Falls back to the historical flat rate when the ground has no going recorded, so a biome added to the
     * generator before it is added to the table behaves exactly as it always did instead of faulting mid-journey.
     *
     * <p>A WAY SOMEBODY LAID takes time off the ground it lies on (#77, V336), so the labour of building a road is
     * repaid every time anybody walks it — which is the only reason roads have ever been built. Read per sampled
     * chunk, so a path laid over the worst mile of a route improves that mile and no other; a sound way only, so a
     * road nobody repairs stops being a road. It can never bring any ground below the going of open grass: a path
     * through a wood makes the wood walkable, it does not make it a meadow.
     */
    private int goingBetween(UUID from, int cx, int cy, int gx, int gy, int distance) {
        if (distance <= 0) return FLAT_MINUTES_PER_DISTANCE;
        Double average = jdbc.query(
            "SELECT AVG(GREATEST((SELECT MIN(minutes_per_chunk) FROM terrain_going), " +
            "                    g.minutes_per_chunk - COALESCE(laid.eased, 0)))::float8 " +
            "  FROM generate_series(0, ?) s " +
            "  JOIN world_chunk c ON c.world_id=(SELECT world_id FROM world_chunk WHERE id=?) " +
            "   AND c.grid_x = ROUND(?::numeric + (?::numeric - ?::numeric) * s / ?::numeric) " +
            "   AND c.grid_y = ROUND(?::numeric + (?::numeric - ?::numeric) * s / ?::numeric) " +
            "  JOIN terrain_going g ON g.biome = c.biome " +
            "  LEFT JOIN LATERAL (SELECT MAX(ck.eases_going) AS eased FROM construction_project cp " +
            "     JOIN construction_kind ck ON ck.project_kind = cp.project_kind " +
            "     JOIN world_object o ON o.id = cp.object_id " +
            "    WHERE o.current_location_id = c.id AND cp.state = 'COMPLETED' AND cp.integrity_percent > 0 " +
            "      AND o.lifecycle_state = 'ACTIVE') laid ON TRUE",
            rs -> rs.next() ? (Double) rs.getObject(1) : null,
            distance, from, cx, gx, cx, distance, cy, gy, cy, distance);
        return average == null ? FLAT_MINUTES_PER_DISTANCE : Math.max(5, (int) Math.round(average));
    }
    private String[] travelTo(ActiveChronicle chronicle, TravelPlan plan, Instant at) {
        return travelTo(chronicle, plan, at, 0, 0, 100);
    }
    private String[] travelTo(ActiveChronicle chronicle, TravelPlan plan, Instant at,
                              int minutes, double ladenness, int strengthLeft) {
        if (plan == null) return new String[]{"FAILED", "You try to fix the place in your mind and make for it, but you cannot call the way to mind clearly enough to set out. Some places, once, are not places you can find again."};
        if (plan.destination().equals(chronicle.location())) return new String[]{"SUCCEEDED", "You are already at the place you meant to reach."};
        // Water on the way stops a journey as surely as it stops a step (#77). Knowing where a place is has never
        // been the same as being able to get to it with what you are carrying, and until now it was: the load rule
        // held for one pace into a fen and not for a day's walk across one.
        String barred = impassableOnTheWay(chronicle.id(), chronicle.location(), plan.destination());
        if (barred != null) return new String[]{"FAILED",
            "You set out, and the way brings you up against water. " + barred + " You come back the way you went, "
            + "no nearer the place you meant to reach."};
        java.sql.Timestamp ts = java.sql.Timestamp.from(at);
        jdbc.update("UPDATE world_object SET current_location_id=?, updated_at=? WHERE id=?", plan.destination(), ts, chronicle.id());
        jdbc.update("UPDATE chronicle SET current_zone=NULL WHERE id=?", chronicle.id()); // arrived at a new place; old zones are behind
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'MOVED',jsonb_build_object('fromLocationId',?::text,'toLocationId',?::text,'wayfinding',?))", chronicle.id(), ts, chronicle.location().toString(), plan.destination().toString(), plan.reason());
        jdbc.update("INSERT INTO chronicle_event (chronicle_id,occurred_at,event_type,payload) VALUES (?,?,'CHRONICLE_MOVED',jsonb_build_object('fromLocationId',?::text,'toLocationId',?::text,'wayfinding',?))", chronicle.id(), ts, chronicle.location().toString(), plan.destination().toString(), plan.reason());
        recordVisit(chronicle.id(), plan.destination(), at);
        String how = switch (plan.reason()) { case "map" -> "following the trails you sketched on your map"; case "routine" -> "along a way your feet have walked many times"; case "marker" -> "guided by the marker you once left"; default -> "holding the place firmly in memory"; };
        // What the journey was like is not invented for the sentence: it is the going the clock just charged the
        // Chronicle for (#30/V335). A walk over open grass and a scramble over forty minutes of mountain a chunk
        // arrived with the same nine words, which told a player nothing about the day they had just spent — and a
        // laid way now shortens that number, so the line moves when the road does.
        String country = plan.minutesPerChunk() <= 17 ? ", over ground that gave you no trouble,"
            : plan.minutesPerChunk() >= 34 ? ", and the country between took everything you had,"
            : plan.minutesPerChunk() >= 26 ? ", over ground that made you work for it," : ",";
        // AND IT SAYS HOW FAR AND HOW LONG (#1042, requirement 6). The journey reported the COUNTRY it
        // crossed and nothing else: a Chronicle who had just lost three hours to a nine-kilometre wade was
        // told "you set out, holding the place firmly in memory, and the country between took everything you
        // had, and come at last to the place you meant to reach" -- true, and no use at all for learning what
        // a tile costs or for planning the next trip. The scale has been stated in the code since the going
        // was unified; this is the first place the player hears it.
        //
        // Both figures are the ones already spent, not a second estimate: the distance is the plan the route
        // was sampled along and the span is the minutes the clock was actually advanced by, so the sentence
        // cannot disagree with the time the Chronicle lost. In words, never in figures, as all narration here.
        String reckoning = minutes <= 0 ? ""
            : " It was " + com.devosphere.draugr.world.TravelPace.farInWords(plan.distance())
              + ", and it took you " + com.devosphere.draugr.world.TravelPace.longInWords(minutes) + ".";
        String told = com.devosphere.draugr.world.TravelPace.whatSlowedYou(ladenness, strengthLeft);
        return new String[]{"SUCCEEDED", "You set out, " + how + country + " and come at last to the place you meant to reach." + reckoning + (told == null ? "" : " " + told)};
    }
    /**
     * Leave a physical marker at the current place — a blaze carved on a tree, a
     * cairn of stones, a driven stake. A marker makes a spot recognizable and can
     * later anchor a name; on its own it carries no name.
     */
    private String[] markLandmark(ActiveChronicle chronicle, String text, UUID actionId, Instant at) {
        String v = text.toLowerCase(Locale.ROOT);
        String kind; String need;
        // A bundle made for this comes first (#75). The three kinds below are all improvisations — stones you
        // gather, a branch you cut, a blaze you need a blade for — and the catalogue carries a
        // tracking_marker_bundle, "a bundle to mark a trail", which nothing read. So a Chronicle could make the
        // one thing meant for marking a way and still be told they had nothing to mark with, or need a knife to
        // do it. Named explicitly rather than used as a silent fallback: a marker bundle is what you reach for
        // when marking a trail, and stones are what you reach for when you have no bundle.
        if (v.contains("trail") || v.contains("marker") || v.contains("tag") || v.contains("flag")) { kind = "TRAIL_MARK"; need = "tracking_marker_bundle"; }
        else if (v.contains("cairn") || v.contains("pile") || v.contains("stack") || (v.contains("stone") && !v.contains("carve"))) { kind = "CAIRN"; need = "field_stone"; }
        else if (v.contains("stake") || v.contains("post") || v.contains("stick") || v.contains("stave")) { kind = "STAKE"; need = "dry_branch"; }
        else { kind = "BLAZE"; need = "tool"; }
        if (kind.equals("TRAIL_MARK")) { if (!items.hasAtLeast(chronicle.id(),"tracking_marker_bundle",1)) return new String[]{"FAILED","You reach for a trail marker and find none — the bundle is spent, or you never made one. Stones or a cut stake would do instead."}; items.consumeOne(chronicle.id(),"tracking_marker_bundle",at); }
        else if (kind.equals("CAIRN")) { if (!items.hasAtLeast(chronicle.id(),"field_stone",3)) return new String[]{"FAILED","You cast about for stones to pile, but you do not have enough to raise anything that would stand and be seen."}; for (int i=0;i<3;i++) items.consumeOne(chronicle.id(),"field_stone",at); }
        else if (kind.equals("STAKE")) { if (!items.hasAtLeast(chronicle.id(),"dry_branch",1)) return new String[]{"FAILED","You have nothing to drive into the ground as a marker."}; items.consumeOne(chronicle.id(),"dry_branch",at); }
        else { if (!items.hasCuttingTool(chronicle.id())) return new String[]{"FAILED","You set a hand to the bark, but with no blade you can cut no lasting mark."}; }
        String shape = extractShape(v);
        UUID id = UUID.randomUUID();
        String label = kind.equals("TRAIL_MARK") ? "Trail marker" : kind.equals("CAIRN") ? "Stone cairn" : kind.equals("STAKE") ? "Driven stake" : "Carved blaze";
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'MARKER',?,?)", id, label, chronicle.location());
        jdbc.update("INSERT INTO location_marker (object_id,chunk_id,marker_kind,description,created_by_chronicle_id,created_at) VALUES (?,?,?,?,?,?)", id, chronicle.location(), kind, shape, chronicle.id(), java.sql.Timestamp.from(at));
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'MARKED',jsonb_build_object('kind',?))", id, java.sql.Timestamp.from(at), kind);
        String made = kind.equals("TRAIL_MARK") ? "You set a marker from the bundle where it will be seen from the way you came"
            : kind.equals("CAIRN") ? "You stack stones into a cairn that will stand and be seen" : kind.equals("STAKE") ? "You drive a stake firmly into the ground" : "You cut a clear blaze into the bark of a tree";
        // If the same act also names the place, register it — a marked, named, and
        // (if asked) memorized spot is the surest kind to find one's way back to.
        String name = namesInMarking(v) ? extractDesignatedName(text) : null;
        if (name != null && !name.isBlank()) {
            boolean memorize = v.contains("memoriz")||v.contains("memoris")||v.contains("remember")||v.contains("commit to memory")||v.contains("by heart");
            jdbc.update("INSERT INTO chronicle_named_location (chronicle_id,chunk_id,name,purpose_tag,designated_at,source_action_id,memorized,last_visited_at) VALUES (?,?,?,?,?,?,?,?) ON CONFLICT (chronicle_id,chunk_id,name) DO UPDATE SET designated_at=EXCLUDED.designated_at, source_action_id=EXCLUDED.source_action_id, memorized=chronicle_named_location.memorized OR EXCLUDED.memorized, last_visited_at=EXCLUDED.last_visited_at", chronicle.id(), chronicle.location(), name, null, java.sql.Timestamp.from(at), actionId, memorize, java.sql.Timestamp.from(at));
            return new String[]{"SUCCEEDED", made + (shape==null?"":", in the shape of a "+shape) + ", and name this place " + name + ". Marked and named" + (memorize?" and fixed in memory":"") + ", it is a place you will find again."};
        }
        return new String[]{"SUCCEEDED", made + (shape==null?"":", in the shape of a "+shape) + " — a mark on this place that will outlast your passing. It bears no name until you give it one."};
    }
    private boolean namesInMarking(String v) { return v.contains(" as ")||v.contains("name it")||v.contains("name this")||v.contains("call it")||v.contains("call this")||v.contains("named"); }
    private String extractShape(String v) { for (String s : new String[]{"triangle","circle","cross","square","arrow","spiral","line","star","diamond","chevron"}) if (v.contains(s)) return s; return null; }
    /**
     * How long the act takes (#216).
     *
     * <p>Two rules, and only the second is catalogue. A player who writes an explicit span — "rest for two
     * hours", "work at it for forty minutes" — gets that span, clamped between a minute and a day; that is
     * parsing and stays here. When they did not say, the act's own impact card answers.
     *
     * <p>That per-intent default was the fourth and last switch over the Intent enum in this file, alongside the
     * three the card has already absorbed. Four lists over the same 128 values, each ending in a {@code
     * default}, is four independent chances to forget an intent — and forgetting is silent, because a default
     * arm looks exactly like a decision. Both defects found while moving them were of that kind and neither was
     * visible from inside the switch that was wrong: {@code COPPICE} cost nothing while taking the canopy down,
     * and {@code REPAIR_LEAN_TO} spent twelve energy and eight hygiene in five minutes.
     *
     * <p>Five minutes when a card is missing, which is what the switch's own default gave, so a catalogue gap
     * behaves as it always did rather than faulting mid-action.
     */
    private int durationFor(String action, Intent intent) {
        Integer asked = requestedMinutes(action);
        if (asked != null) return asked;
        Integer carded = jdbc.query("SELECT duration_minutes FROM activity_impact WHERE intent_key = ?",
            rs -> rs.next() ? rs.getInt(1) : null, intent.name());
        return carded == null ? 5 : carded;
    }
    /** The span the sentence itself asks for, in digits or words, clamped to a day; null when it names none. */
    static Integer requestedMinutes(String action) {
        Matcher match = DURATION.matcher(action);
        if (!match.find()) return null;
        // A SPAN THAT IS THE GOAL IS NOT THE SPAN OF THE WORK (#1041).
        //
        // This was #1008's fix doing harm. A Chronicle asked, with a poker in hand and a banked hearth holding
        // over five hours:
        //
        //   "tend and bank the fire UNTIL IT HOLDS ENOUGH EMBERS FOR NINE HOURS, repeating the necessary
        //    adjustments as one continuous task and reporting if the available fuel cannot support that
        //    duration."
        //
        // "nine hours" was read as the duration of the ACT. The world advanced nine hours, the hearth burned
        // out during them, and the bank then failed with "There is no fire here to bank down." Morning became
        // afternoon and the body came out of it Hypothermic, Thirsty and at a Critical bladder — the whole
        // day spent to achieve the opposite of what was asked.
        //
        // The player named a STATE they wanted the fire to reach, not a stretch of time to spend. Where a span
        // is framed that way the card's own duration stands, which for banking is ten minutes. Judged by what
        // sits BEFORE the span, because that is where the framing lives: "until", "enough ... for", "so that
        // it lasts", "will hold". "tend the fire for nine hours" has none of it and still charges nine hours,
        // which is the contrast #1041 asks to be kept.
        // Up to the NUMBER, not to the start of the match: DURATION swallows an optional leading "for", so a
        // prefix cut at match.start() ends at "good " and loses the "for" that makes "good for 9 hours" a goal.
        String before = action.substring(0, match.start(1)).toLowerCase(Locale.ROOT);
        if (before.contains("until") || before.contains("enough") || before.contains("so that")
            || before.contains("last") || before.contains("hold") || before.contains("endure")
            || before.contains("sustain") || before.contains("good for") || before.contains("see out")) return null;
        String said = match.group(1).toLowerCase(Locale.ROOT);
        boolean inHours = match.group(2).toLowerCase(Locale.ROOT).startsWith("h");
        // "half an hour" is thirty minutes and "an hour" is sixty, which is how people say them. Said of
        // minutes instead, both mean the one minute that "half a minute" and "a minute" colloquially are.
        int minutes = "half an".equals(said) ? (inHours ? 30 : 1)
                    : "an".equals(said)      ? (inHours ? 60 : 1)
                    : (Character.isDigit(said.charAt(0)) ? Integer.parseInt(said) : NUMBER_WORD_VALUES.get(said))
                      * (inHours ? 60 : 1);
        return Math.max(1, Math.min(minutes, 24 * 60));
    }
    private Intent classify(String action) {
        // A FULL STOP IS NOT PART OF THE REQUEST (#1012). This lowercased the sentence and did nothing else, so
        // the terminating punctuation a player naturally types rode into every rule below. One rule is written
        // as whole-string equality — the bare "fish", which is what a person says when they mean to go fishing —
        // and `Fish.` therefore missed it, fell the length of the chain to the material matcher, and was
        // answered by a recipe asking for bark strips. Stripped once, here, so no rule has to carry it and no
        // rule written later can be caught by it. Nothing in the chain reads punctuation for meaning.
        String value=TRAILING_PUNCTUATION.matcher(action.toLowerCase(Locale.ROOT)).replaceFirst("");
        // A BARE "CARRY ON" IS NEVER A MAKING (#876). resolvePlan takes it up when something is set aside, and
        // until now anything else fell straight through this chain to the catalogue — so written as a STEP of a
        // procedure, where the plan it belongs to has just replaced whatever was set aside, it reached the
        // material matcher and was answered by a recipe. Live: `urinate; gather plant fiber; prepare a tinder
        // nest; carry on` wound the player's FIRE SPINDLE into a fibre-wound spindle, and the ignition they
        // were building toward then failed for want of the spindle it had consumed.
        //
        // First in the chain, because the phrase is a whole submission and nothing else can be meant by it.
        if(ActionPlan.isResumeRequest(action)) return Intent.TAKE_UP_AGAIN;
        if(DOCUMENT_EDIT.matcher(action).matches()) return Intent.EDIT_DOCUMENT;
        // A TRAP THAT COULD BE SET IS NOT A TRAP THAT IS SET (#1160). Live, Chronicle 60 at a spring outflow:
        // `inspect the spring outflow for fish and a shallow flowing channel where a fish trap could be set`
        // reached CHECK_TRAP and was told "There is nothing of yours standing here to check". The player owned no
        // trap and claimed none; they were choosing a site. Without the trap clause the same sentence went to
        // FISH, which FISHES — the very thing #1026 says an inspection must never become. Asked first, because
        // the trap rules below and the catalogue-name rule ("fish trap" is an item) each claim these words.
        Intent site = askingWhereATrapWouldGo(value);
        if(site != null) return site;
        // THE CATALOGUE'S OWN NAME FOR A THING IS A REQUEST FOR IT (#37/#99).
        //
        // This chain is a hundred and twenty-six branches of raw `contains` with no word boundaries, and it is
        // consulted BEFORE the two-axis matcher ever sees the sentence. So it had first claim on every phrase
        // the catalogue advertises, and a sentence that was a recipe's own name word for word was answered by
        // whichever branch happened to share a substring with it. Swept all 2,337 distinct material_process
        // keywords through a running stack, 0 no-reply: 66 were taken by an intent here before the catalogue
        // was asked. The shape of it:
        //
        //   slake the quicklime           -> DRINK              (slake_lime_mortar)
        //   drop spindle                  -> DROP               (make_drop_spindle)
        //   recover the iron              -> PICK_UP            (reforge_iron_scrap)
        //   fix a meal                    -> REPAIR_ITEM        (cook_greens)
        //   ox yoke                       -> JUDGE_HAULAGE      (make_draft_yoke)
        //   make a tracking marker bundle -> TRACK              (make_tracking_marker_bundle)
        //   water dipper                  -> COLLECT_WATER      (carve_water_ladle)
        //   covered basket                -> CLOSE_CONTAINER    (weave_lidded_basket)
        //
        // The last two are the clearest reading of the whole seam: a dipper and a basket are OBJECTS, and the
        // sentence naming one was taken as an act done with it.
        //
        // UNKNOWN rather than PROCESS_MATERIAL, because that is the fall-through the catalogue already owns,
        // and it tries AssemblyService.advance BEFORE runProcess — so an assembly's own name (`build a lime
        // kiln`, `reed screen`, `smoke hood`) reaches the same ADVANCE_ASSEMBLY it always did, by the other
        // road, with nothing written here to special-case it.
        //
        // The guard asks whether the catalogue can actually ANSWER the phrase, not merely whether it
        // advertises it, so this can never trade a wrong answer for no answer — see
        // PhysicalItemService.aRecipesOwnNameTheCatalogueCanAnswer, which also explains why the bare verbs
        // `fix`, `dress`, `carve` and `reinforce` keep their intents here with no list of exceptions.
        if(items.aRecipesOwnNameTheCatalogueCanAnswer(action)) return Intent.UNKNOWN;
        // WHAT A JOURNAL ENTRY SAYS IS NOT WHAT THE PLAYER DOES (#891). The write rules sat two thousand lines
        // down this chain, so every rule above them read the ENTRY as well as the request. Live:
        //
        //   "Write a field journal: The oak stand is two tiles east of camp across grassland, ..."
        //
        // moved the Chronicle a tile east — a direction and a biome name together are how a player asks to
        // cross country — and the ticket's own control, "...two beside the felled oak", was FELL_TREE.
        //
        // Settled here, the #897 way: a write verb that OPENS the sentence and governs a writing noun decides
        // it, and nothing the entry mentions gets a vote. Opening, not anywhere, so "head east across the
        // grassland and write a note there" is still the walk it begins with.
        if(aWriteOpensTheSentence(value)) return Intent.WRITE;
        // A HUNT TOLD IN DETAIL IS STILL A HUNT (#1151), settled the same way as the write above: the verb that
        // OPENS the sentence decides the act, and the clauses after it describe how. Live, Chronicle 60 with a
        // Primitive spear in hand:
        //
        //   hunt an ibex with my equipped spear, approaching from downwind ...  -> EQUIP / FAILED
        //   Hunt an ibex with the spear, approaching quietly from downwind ...  -> TAME / PARTIAL, 30 minutes
        //   Hunt an ibex with my spear.                                         -> CONFRONT_WILDLIFE
        //
        // The hunt rule lives at the bottom of classifyLegacy, so every rule above it read the method words as
        // the act: contains("equip") took "equipped", and approach + quiet is how TAME recognises winning a wild
        // animal over. Those rules are right about their own sentences. They were simply asked first about a
        // sentence whose act had already been said in its first word.
        //
        // Bounded three ways. The opening word must be a hunting verb, so "approach the deer quietly" is still
        // taming. An animal must be named, by the same vocabulary the legacy hunt rule reads, so "hunt for
        // firewood" is not a fight. And a beast the Chronicle KEEPS, or a sentence that says tame/befriend,
        // is left to the rules that own those, so a keeper is never sent to hunt their own goat.
        // A REST TOLD IN DETAIL IS STILL A REST (#1154), the same settlement as the hunt below. Live, Chronicle 60:
        //
        //   Set a small-game snare; rest for two hours inside the hut beside the banked fire; check the snare.
        //       -> step 2 BANK_FIRE / SUCCEEDED, 120 minutes, "You rake the coals into a tight heap..."
        //   Rest for two hours inside the debris hut.     -> REST / SUCCEEDED, 120 minutes (the control)
        //
        // REST and SLEEP are decided at the very bottom of classifyLegacy, so every rule above them reads the
        // surroundings as the act: "banked" said where the fire was, and the banking rule heard an order. The verb
        // that OPENS the sentence is the act; "beside the banked fire" is where it happens.
        String opensWithRest = aRestOpensTheSentence(value);
        if ("SLEEP".equals(opensWithRest)) return Intent.SLEEP;
        // A SLEEPING PLACE IS A PLACE, NOT AN ORDER TO SLEEP (#1169). Live, Chronicle 60, ill and in the cold:
        //   Use the fox pelts and animal hide to line my sleeping place inside the debris hut ...
        //       -> SLEEP / SUCCEEDED, 480 minutes; the banked fire ran out 1h40 short and the body went hypothermic.
        // Nothing above claimed the sentence, so it fell to the bottom, where the word "sleeping" is a sleep. Work on
        // the bed -- lining, padding, insulating, preparing, mending it -- is making the bed. A sentence that OPENS
        // with sleep or rest was settled on the line above, so "sleep in my sleeping place" is still a sleep.
        if (opensWithRest == null && workingOnASleepingPlace(value)) return Intent.MAKE_BED;
        // "rest by the fire" stays WARM_BODY (act ten, #37): the warming rule below claims sit/stand/stay/rest "by",
        // "at" or "near the fire", and that settlement is kept. Only the rest it never claimed is decided here.
        if ("REST".equals(opensWithRest)
            && !(value.contains("by the fire")||value.contains("at the fire")||value.contains("near the fire"))) return Intent.REST;
        if(aHuntOpensTheSentence(value) && namesQuarryToHunt(value) && !items.keepsSuchABeast(value)
           && !value.contains("tame") && !value.contains("befriend") && !value.contains("domesticate"))
            return Intent.CONFRONT_WILDLIFE;
        // ASKING WHAT A PIECE OF WORK TAKES IS NOT DOING IT (#1152). Live, Chronicle 60:
        //
        //   What materials am I missing to set a small-game snare?   -> SET_TRAP / FAILED, 35 minutes
        //   What materials do I need for a latrine screen?           -> BUILD_LATRINE / FAILED, 40 minutes
        //
        // Both built, or tried to: the trap rule reads "set" + "snare" and the latrine rule reads "latrine" +
        // "screen", and neither can tell a question from an order. The trap rule has carried question guards since
        // #37, each added for the phrasing that had just failed, and this one was missing; the latrine rule had
        // none. So the question is settled here, once and ahead of every building rule, by its SHAPE: a
        // requirement question (what do I need / what am I missing / what materials / what are the requirements)
        // about a named piece of work. JUDGE_MAKING then reads the bill against what is in reach and changes
        // nothing.
        if(askingWhatAWorkTakes(value)) return Intent.JUDGE_MAKING;
        if((value.contains("craft")||value.contains("make"))&&value.contains("spear")&&!namedOnlyAsTheToolUsed(value,"spear")) return Intent.CRAFT_SPEAR;
        // DRILLING WITH A WEAPON (#965). Deliberately a VERB-first rule and deliberately above the craft
        // rules, because "practise with my stone knife" is not a request to make one. A weapon word is not
        // required: the act reads what is in the hand, and bare-handed drill is footwork.
        // EVERY TRIGGER IS A PAIR, not a bare word. The first cut of this rule used contains("spar") and
        // contains("drill "), and the suite caught both within the minute: "shoo the SPARrows off the
        // seedlings" became weapon practice, and so did "work the hand DRILL between my palms" -- a
        // fire-making technique. This classifier matches with raw contains(), and a four-letter token is
        // inside a dozen innocent words.
        if ((value.contains("practis with") || value.contains("practise with") || value.contains("practice with")
             || value.contains("practise my") || value.contains("practice my")
             || value.contains("practise the") || value.contains("practice the")
             || value.contains("practising with") || value.contains("practicing with")
             || value.contains("practise swordplay") || value.contains("practice swordplay")
             || value.contains("drill with") || value.contains("drill the guards")
             || value.contains("shadow drill") || value.contains("sword drill")
             || value.contains("train with") || value.contains("training with")
             || value.contains("spar with") || value.contains("sparring")
             || value.contains("work the guards") || value.contains("swing at a post")
             || value.contains("swing at the post"))
            && !value.contains("make ") && !value.contains("craft ") && !value.contains("carve "))
            return Intent.PRACTISE_WEAPON;
        // THE PRODUCT, NOT THE INSTRUMENT (#1053). See namedOnlyAsTheToolUsed: a tool named only inside
        // "using…"/"with…" is what the work is done WITH, and the thing being made is elsewhere.
        if((value.contains("craft")||value.contains("make"))&&value.contains("knife")&&!namedOnlyAsTheToolUsed(value,"knife")) return Intent.CRAFT_KNIFE;
        if((value.contains("craft")||value.contains("make"))&&value.contains("hammer")&&!namedOnlyAsTheToolUsed(value,"hammer")) return Intent.CRAFT_HAMMER;
        if((value.contains("craft")||value.contains("make"))&&(value.contains("pickaxe")||value.contains("pick axe"))&&!namedOnlyAsTheToolUsed(value,"pickaxe")&&!namedOnlyAsTheToolUsed(value,"pick axe")) return Intent.CRAFT_PICKAXE;
        // A hatchet is the accessible felling tool: a single hafted stone edge from raw
        // materials, unlike the two-handed stone axe which needs prepared components.
        if((value.contains("craft")||value.contains("make")||value.contains("knap"))&&value.contains("hatchet")&&!namedOnlyAsTheToolUsed(value,"hatchet")) return Intent.CRAFT_HATCHET;
        if((value.contains("craft")||value.contains("make")||value.contains("carve")||value.contains("prepare"))&&((value.contains("fire")&&(value.contains("kit")||value.contains("drill")||value.contains("board")))||(value.contains("hearth")&&!value.contains("clay hearth")&&!value.contains("clay-lined"))||value.contains("spindle"))) return Intent.CRAFT_FIRE_KIT;
        // Charred tinder is its own thing (V49) — made by smothering fiber rather than
        // teasing it loose — so it goes to the ignition-kit path, not the tinder nest.
        //
        // THE VERB HAS TO GOVERN THE TINDER (#902). This asked whether a making word appeared ANYWHERE in the
        // sentence and whether "tinder" appeared anywhere, which are two unrelated questions. Live:
        //
        //   "Light the fire with the bow drill, pressing steadily downward on the spindle in the hearth board
        //    until a glowing ember FORMS, easing the ember into the dry TINDER nest..."
        //
        // "forms" belongs to the ember and "tinder" to the nest the ember is going into, and the sentence as a
        // whole is an ignition — it opens with "Light the fire with the bow drill", which LIGHT_FIRE claims
        // further down and which even names "tinder nest" as an ignition signal. The player was answered with
        // the refusal for MAKING tinder while holding the nest they had already made.
        //
        // So the question is asked properly: the making verb must stand just before the word, with nothing
        // between the two but the words that decorate a noun. "make tinder", "prepare a dry tinder nest" and
        // "form a tinder bundle" are makings; an ember forming nine words earlier is not.
        if(makingGoverns(value, "tinder", "make","making","craft","crafting","fashion","prepare","preparing","gather","gathering","form","forming","bundle","tease","teasing","build","work","twist")
           &&!value.contains("char")) return Intent.CRAFT_TINDER;
        // A "drying rack" is a staged structure (V58), not a shelf — let it fall through
        // to the assembly engine rather than being caught by "rack" here.
        // Workstations (V69) before the generic desk/table rule, which also matches "bench"/"table": a
        // woodworking/stoneworking bench, a workbench, or a loom is a workstation (it eases the crafts it
        // serves); a plain "bench" or "table" is still a desk.
        // A furnace is not a workstation (#37). This claimed "build a bloomery furnace" -- a keyword the
        // furnace itself declares -- and answered with a workbench's requirements, branches and fibre, when a
        // furnace wants clay. The bloomery is the station the ENTIRE metal chain turns on: smelt_copper and
        // alloy_bronze both name it, so nothing metal is reachable without one.
        if(!value.contains("furnace")&&!value.contains("bloomery")
           &&(value.contains("craft")||value.contains("make")||value.contains("build")||value.contains("construct")||value.contains("assemble")||value.contains("set up"))&&(value.contains("loom")||value.contains("workbench")||value.contains("work bench")||((value.contains("woodworking")||value.contains("stoneworking")||value.contains("weaving")||value.contains("sewing")||value.contains("leatherwork"))&&(value.contains("bench")||value.contains("table")||value.contains("station"))))) return Intent.CRAFT_WORKSTATION;
        // A BARE "rack" IS NO LONGER A SHELF (#77). It was, so one stone shelf answered for the four racks the
        // catalogue raises -- drying, smoke, hay and harness -- and none of them is a shelf. `build a rack` now
        // falls through to the assembly matcher, which names the four and asks which (V427). A shelf is still
        // asked for as one: shelf, shelves, archive.
        //
        // The same disease as the desk rule below, and found by the same probe: "rack" sat inside TRACK and
        // RACKET, so `build a track` asked for a shelf — and a laid track is a real staged structure in this
        // catalogue, which is as wrong as an answer gets. Held as a word now.
        //
        // The named exclusions BELOW are a different thing and all still needed: a hay rack, a fuel rack and a
        // harness rack are genuine uses of the whole word "rack" that belong to other structures. Word boundaries
        // fix the accidents; only a name can settle a real collision.
        if((value.contains("craft")||value.contains("make")||value.contains("build")||value.contains("construct")||value.contains("assemble"))&&(word(value,"shelf")||word(value,"shelves")||word(value,"archive"))&&!value.contains("drying")&&!value.contains("fuel rack")&&!value.contains("wood rack")&&!value.contains("firewood rack")&&!value.contains("log rack")&&!value.contains("kindling rack")&&!value.contains("hay rack")&&!value.contains("fodder rack")&&!value.contains("smoke rack")
           // "smoking rack" is the smoke rack's FIFTH declared keyword and the exclusion above names only "smoke
           // rack", so four of its five phrasings reached the assembly matcher and one came here instead. Found
           // by auditing this list against the catalogue rather than reading it: a list of literal exceptions is
           // only ever as good as its last audit, which is the argument for word boundaries doing the general
           // work and names settling only the genuine collisions.
           &&!value.contains("smoking rack")
           // A harness, yoke or tack rack is a staged structure (V410), not a shelf. Same exclusion as the nine
           // above it and for the same reason: this rule owns the word "rack" and runs before the assembly
           // matcher, so a structure whose own keyword contains it is unreachable until named here (#513).
           &&!value.contains("harness rack")&&!value.contains("yoke rack")&&!value.contains("tack rack")) return Intent.CRAFT_SHELF;
        // HELD AS WORDS, not substrings (#37/#108). "table" sits inside stable, portable, comfortable, suitable
        // and notable, and this rule ran on a bare contains, so a whole family of ordinary sentences built a desk:
        //
        //   make a comfortable bed          -> CRAFT_DESK
        //   construct a portable windbreak  -> CRAFT_DESK
        //   build a notable marker          -> CRAFT_DESK
        //   build a portable shelter        -> CRAFT_DESK
        //   build a stable                  -> CRAFT_DESK, which is how this was found
        //
        // Every one of those is a confidently WRONG answer rather than a missing one, and a player who asked for a
        // comfortable bed and got a desk has no way to tell why. Plurals are named explicitly because word() is a
        // whole-word match and "tables" is not "table".
        //
        // What they become is NOT automatically the right intent, and that is worth stating rather than implying.
        // "construct a portable windbreak" does now reach PLACE_WINDBREAK, because that rule's verb list was
        // widened here too. The other two fall through to UNKNOWN: MAKE_BED wants the literal "a bed" or "the
        // bed", and MARK wants its own phrasings. Those are missing answers where there were wrong ones, which is
        // the trade this change makes deliberately — an unreachable sentence costs a turn, and a desk costs the
        // player their understanding of what the game heard. Both gaps are recorded on #37.
        //
        // MAKE_BED is deliberately NOT widened to the bare word "bed": a bed is also a thing you dig for a crop,
        // and the tillage rule below owns that sense. Settling that needs the subject, not a looser keyword.
        if((value.contains("craft")||value.contains("make")||value.contains("build")||value.contains("construct")||value.contains("assemble"))&&(word(value,"desk")||word(value,"desks")||word(value,"table")||word(value,"tables")||value.contains("workbench")||word(value,"bench")||word(value,"benches"))&&!value.contains("sleeping bench")) return Intent.CRAFT_DESK;
        if((value.contains("craft")||value.contains("make")||value.contains("build")||value.contains("construct")||value.contains("assemble"))&&(value.contains("chair")||value.contains("stool")||value.contains("seat"))) return Intent.CRAFT_CHAIR;
        // A primitive utility belt (#35): a fibre strap with tool loops. A making verb + "belt" — never the
        // wearing of one (that carries no craft verb and falls to EQUIP below).
        // "girdle" beside "belt" (#37). The catalogue's own word for one of these is a GIRDLE —
        // `make_cordage_belt` declares "cordage girdle", "make a cordage girdle", "tie a cordage girdle" — and
        // the rule knew only "belt", so `make a girdle` reached nothing at all while `make a belt` worked. The
        // game's word and the player's word were both right and only one of them was heard.
        // The girdle half deferred to the catalogue and "belt" deliberately did not. `make_cordage_belt`
        // declares "cordage girdle", "make a cordage girdle" and "tie a cordage girdle" — so claiming the word
        // outright would have taken a recipe's own three phrases, which is the fault this very rule is meant to
        // avoid. "make a girdle", which no recipe claims, still reaches the belt.
        // AND NEITHER HALF CLAIMS THE WORD OUTRIGHT NOW (#37, V456). The asymmetry above was deliberate and
        // the reasoning only ran one way: it asked whether claiming "girdle" would steal a recipe's phrases,
        // and never whether the ungated "belt" arm already did. It did, twice over.
        //
        // EIGHT processes produce an item whose own display_name ends in "belt" — bark, cordage, cordage tool,
        // fibre, leather, leather pouch, leather utility, rawhide — and not one of them answered to that word,
        // because seven advertise GIRDLE phrases and the eighth advertises STRAP ones. So every material-named
        // belt sentence landed here and was answered with one generic fibre belt:
        //
        //   make a leather belt   -> "You lay out the FIBRE to make a belt…"   a leather belt made of fibre
        //   make a leather girdle -> "Fit a leather girdle…"                   correct, same garment
        //   make a belt bag       -> a belt, while `belt bag` alone reaches sew_leather_pouch
        //
        // That last pair is the sharpest reading of it: ADDING THE MAKING VERB IS WHAT BROKE IT. V456 gives the
        // eight recipes the player's word as well as the catalogue's, and this arm now defers exactly as the
        // girdle arm does, so a sentence the catalogue can answer goes to the catalogue. `make a belt` and
        // `make a girdle` name no material, no recipe claims either, and both still reach the belt here.
        if((value.contains("make")||value.contains("craft")||value.contains("assemble")||value.contains("fashion")||value.contains("weave")||value.contains("build"))
           &&((value.contains("belt")||value.contains("girdle"))&&!items.actionMatchesProcess(value))&&!value.contains("belt out")) return Intent.CRAFT_BELT;
        // Physical logistics (#29/#40/#41). Storing something IN a container is checked before DROP and before
        // the gather verbs, so "put the stones in the basket" is containment, not dropping or gathering. It
        // needs a store verb, an in/into/inside, and a container noun together.
        // A WATERSKIN IS A CONTAINER (#37). This list held every dry container in the game and not one thing you
        // carry liquid in, so "empty the waterskin" and "put the water in the gourd" reached nothing while the
        // "waterskin" and "water skin" are named in full rather than a bare "skin", which belongs to the hide and
        // the fish — the substring lesson this file has learned several times over.
        //
        // AND NOW IT IS LEARNED HERE TOO, because "urn" is inside "t-URN" (#37/#99). The list read half of these
        // as substrings and only `jar` and `vessel` as words, so every one of the five rules that consults it —
        // STORE, EMPTY_CONTAINER, PICK_UP, OPEN_CONTAINER, CLOSE_CONTAINER — saw a container in any sentence
        // carrying the word "turn". Measured live, and the worst case is the plainest: "turn out" is ITSELF one
        // of the emptying verbs, so it satisfied both halves of the EMPTY_CONTAINER condition by itself and
        // every `turn out …` sentence became a request to empty a container, whatever followed it:
        //
        //   turn out the goats  ->  "There is no container within reach to empty."
        //   turn out the stock  ->  the same
        //
        // A keeper putting their animals out to graze was offered an empty urn. Whole words in either number
        // now, which is what `jar`/`jars` and `vessel`/`vessels` beside them were already doing — and it loses
        // nothing but gains the words it should never have had: a chestNUT is not a chest, RANSACK is not a
        // sack, POTTERY is not a pot, BAGGAGE is not a bag, and QUIVERing is not a quiver.
        boolean containerNoun = containerSaid(value, "basket") || containerSaid(value, "container")
            || containerSaid(value, "pouch") || containerSaid(value, "bag") || containerSaid(value, "sack")
            || containerSaid(value, "pot") || containerSaid(value, "crate") || containerSaid(value, "chest")
            || containerSaid(value, "quiver") || containerSaid(value, "box") || containerSaid(value, "pannier")
            || containerSaid(value, "backpack") || containerSaid(value, "storage")
            || containerSaid(value, "waterskin") || containerSaid(value, "water skin")
            || containerSaid(value, "gourd") || containerSaid(value, "flask")
            || containerSaid(value, "jug") || containerSaid(value, "urn")
            || containerSaid(value, "jar") || containerSaid(value, "vessel");
        // STORE (#67 store/pack): put/stow/cache/stockpile something into a container, or the container-less
        // storage verbs that imply the settlement's store ("put it away", "cache the meat", "stockpile the wood").
        if((value.contains(" in ")||value.contains(" into ")||value.contains(" inside "))&&(value.contains("put")||value.contains("place")||value.contains("store")||value.contains("stow")||value.contains("stash")||value.contains("load")||value.contains("pack")||value.contains("drop"))&&containerNoun) return Intent.STORE;
        // AND IF IT IS NOT GOING INTO SOMETHING, IT IS BEING PUT DOWN (#1002/#1011). This sits here, right
        // after STORE, because an inventory operation is governed by its verb and not by what the object is
        // called — and three later rules claimed these sentences by the NAME of the thing: a woven fishing
        // net was fished with because "fish" is in it, and a fire bow was struck for a light because "fire"
        // is in it. Asked before them, the verb wins, which is what the player said.
        // TWO IDIOMS ARE NOT DISPOSALS AND THE SUITE CAUGHT BOTH: "put the ox down" is a slaughter, and
        // "put down a bed of bracken" is making one. Neither is about setting a carried thing on the ground.
        if(isPuttingSomethingDown(value)&&!slaughteringStock(value)&&!value.contains("bed")) return Intent.DROP;
        // "put it by" is the oldest English for storing a thing (#106), and the only phrasing of the fodder chain
        // that still reached nothing — `store the hay` worked and `put the hay by` did not. Matched on the
        // sentence ENDING in "by", which is what distinguishes it from placing something beside something else:
        // "put the pot by the fire" carries on past the preposition and means nowhere near this.
        // Keeping seed back for next year IS putting grain by (#37): sowing consumes the grain a Chronicle
        // carries, so seed held for a season is grain in a store and nothing else. Both reached nothing.
        if((value.contains("save")||value.contains("keep")||value.contains("hold back"))
           &&value.contains("seed")&&!value.contains("sow")&&!value.contains("plant")) return Intent.STORE;
        // "CACHE" AND "STOCKPILE" ARE ANCHORED AS VERBS, which is the rule the sibling below already follows and
        // states the reason for: as a NOUN the same word is a BUILDING. A wood store, a hay store and a fodder
        // store are assemblies with their own keywords, and the catalogue now has a root fodder cache too.
        //
        // A bare contains("cache") took three of fodder_store's own words — "root fodder cache", "fodder cache",
        // "root cache" — and noJavaIntentShadowsAnAssemblysOwnKeywords is the standing guard that exists to
        // catch exactly that: an assembly that cannot be reached by its own name because a hard intent runs
        // first. A build-verb exclusion was not enough, because the keyword IS A BARE NOUN PHRASE with no verb
        // in it to exclude on; `build a root fodder cache` escaped while `root fodder cache` did not.
        //
        // The build-verb exclusion is kept as well: it costs nothing and covers "build a stockpile", which is a
        // structure rather than an act of stowing.
        String stowVerb = value.trim();
        if(((value.contains("put")&&value.contains("away"))
            ||stowVerb.startsWith("cache ")||value.contains(" cache the ")||value.contains(" cache my ")||value.contains("cache it")
            ||stowVerb.startsWith("stockpile ")||value.contains(" stockpile the ")||value.contains(" stockpile my ")||value.contains("stockpile it")
            ||value.contains("put in storage")||value.contains("stow away")||value.contains("stash away")
           ||(value.contains("put")&&value.strip().endsWith(" by")))
           &&!value.contains("build")&&!value.contains("construct")&&!value.contains("raise")
           &&!value.contains("set up")&&!value.contains("put up")&&!value.contains("erect")&&!value.contains("dig")) return Intent.STORE;
        // "store the food" with no container named (#37). The rules above want a container noun or the words
        // "away"; a bare storage verb — the most ordinary way to say it — reached nothing.
        //
        // Anchored on store/stow/stash as a VERB, because as a NOUN the same word is a building: a wood store, a
        // log store, a fodder store, a hay store are all assemblies with their own keywords, and "designate this
        // the store ground" is a DESIGNATE. A first cut of this rule used word(value,"store") and took all five
        // of them — caught by noJavaIntentShadowsAnAssemblysOwnKeywords, which is exactly the #513 trap it is
        // there to catch. No assembly keyword begins with the bare verb, so the phrase must.
        String storeVerb = value.trim();
        if((storeVerb.startsWith("store ")||storeVerb.startsWith("stow ")||storeVerb.startsWith("stash ")
            ||value.contains(" store the ")||value.contains(" stow the ")||value.contains(" stash the ")
            ||value.contains(" store my ")||value.contains(" stow my ")||value.contains(" stash my "))
           &&!value.contains("build")&&!value.contains("construct")&&!value.contains("make")&&!value.contains("raise")
           &&!value.contains("set up")&&!value.contains("put up")&&!value.contains("erect")&&!value.contains("dig")) return Intent.STORE;
        // The rest of how a person says it (#37). "store the meat", "put it away", "stow it", "cache it" and
        // "put it in the basket" all worked; these seven reached nothing at all, across every thing you would
        // put by — 26 of 75 phrasing/thing pairs dead, over a mechanism that was finished.
        //
        // Gated on a thing worth keeping, so that "bring the stock in" stays the animals' own rule and "bring
        // in the harvest" stays the crop's.
        //
        // Fuel is included, because firewood is a thing you lay up — but the three phrasings GATHER_BRANCHES
        // claims for it are held back by name, since "bring in more wood" is going out to get some and "bring
        // the firewood in" is putting away what you already gathered. Leaving fuel out entirely left seven of
        // these phrasings dead for it; taking the gather's phrasings would have broken the gather.
        if((value.contains("bring in")||value.contains("bring the")&&value.contains(" in")
            ||value.contains("take")&&value.contains("inside")||value.contains("set")&&value.contains(" by")
            ||value.contains("by for later")||value.contains("under cover")||value.contains("lay")&&value.contains(" up")
            ||value.contains(" in the store")||value.contains(" in my store"))
           &&(value.contains("meat")||value.contains("fish")||value.contains("grain")||value.contains("food")
              ||value.contains("hide")||value.contains("stores")||value.contains("catch")||value.contains("game")
              ||value.contains("firewood")||value.contains("fuel")||value.contains("wood"))
           // Each phrasing another rule claims for these things is held back BY NAME, with the rule that
           // claims it. "bring in more wood" is going out to get some and "bring in the grain" is reaping a
           // standing crop, while "bring the firewood in" and "bring the grain in" are putting away what you
           // already have. The local suite caught the grain one, which is what that regression test is for.
           &&!((value.contains("firewood")||value.contains("fuel")||value.contains("wood"))
               &&(value.contains("bring in")||value.contains("lay in")||value.contains("stock up")||value.contains("gather")))
           &&!((value.contains("grain")||value.contains("harvest"))
               &&(value.contains("bring in")||value.contains("reap")||value.contains("harvest the")))
           &&!value.contains("stock")&&!value.contains("herd")&&!value.contains("flock")&&!value.contains("crop")
           &&!value.contains("the field")&&!items.namesAKeptAnimal(value)) return Intent.STORE;
        // Taking everything out of a container (#37). The container system could open, close, seal, put a named
        // thing in and take a named thing out — and had no way to EMPTY one, so "empty the pot" reached nothing
        // and a Chronicle who could not remember what they had put by had to name each thing in turn.
        //
        // Before the access rules, or "empty the pot" would be read as closing it; and before the storage rules,
        // so that "empty" is never taken for a storage verb.
        if((value.contains("empty")||value.contains("turn out")||value.contains("tip out")||value.contains("take everything out")
            ||value.contains("take it all out")||value.contains("unpack everything")||value.contains("empty out")
            // Pouring is how you empty a thing that holds liquid, and no verb here covered it (#37).
            ||value.contains("pour out")||value.contains("pour the water out")||value.contains("pour it out")
            ||value.contains("pour away")||value.contains("tip it out"))
           &&(containerNoun||value.contains("container")||value.contains("the water out"))
           // SAYING A VESSEL IS EMPTY IS NOT ASKING TO EMPTY IT — the plainest inversion in the composer.
           // "my waterskin is empty" matched this rule's own word and was answered "There is no container
           // within reach to empty": offered the chance to empty the thing whose emptiness was being reported.
           // The statement is a request to FILL, and is routed as one below. Both sites read the same two
           // lists, so they cannot drift into disagreeing about what a vessel is.
           &&!saysOfThing(value, VESSELS, VESSEL_EMPTY)) return Intent.EMPTY_CONTAINER;
        // PICK_UP (#67 take/retrieve/unpack): explicit retrieval verbs, or "take/get/remove/unpack X out of/from
        // the <container/storage/ground>" — distinct from gathering raw growth from the world.
        if(value.contains("pick up")||value.contains("pick it up")||value.contains("pick them up")||value.contains("pick it back")||value.contains("picked up")||value.contains("grab")||value.contains("retrieve")||value.contains("recover")||value.contains("take back")||value.contains("take it back")||(value.contains("fetch")&&!value.contains("water"))||value.contains("lift the")||value.contains("lift it")||value.contains("lift up")
           ||((value.contains("take")||value.contains("get")||value.contains("remove")||value.contains("pull")||value.contains("unpack")||value.contains("empty"))&&(value.contains(" out of ")||value.contains(" from the ")||value.contains(" from storage")||value.contains(" off the ground")||value.contains(" from where"))&&(containerNoun||value.contains("ground")||value.contains("storage")||value.contains("where i")||value.contains("where it")))) return Intent.PICK_UP;
        // Container access (#67): open/close/seal a reachable container. Scoped to a container noun so the common
        // verbs open/close/cover/seal do not collide with reading, sheltering, or other uses.
        if(value.contains("take the lid off")||value.contains("remove the lid")||value.contains("lift the lid")||value.contains("get the lid off")) return Intent.OPEN_CONTAINER;
        if((value.contains("open")||value.contains("unfasten")||value.contains("uncover")||value.contains("unlatch")||value.contains("unseal")||value.contains("unstopper"))&&containerNoun) return Intent.OPEN_CONTAINER;
        if((value.contains("close")||value.contains("shut")||value.contains("cover")||value.contains("fasten")||value.contains("seal")||value.contains("stopper")||value.contains("put the lid on")||value.contains("put a lid on")||value.contains("the lid on")||value.contains("its lid"))&&containerNoun) return Intent.CLOSE_CONTAINER;
        // Taking a construction apart (#70 dismantle/salvage) — before the lean-to check, so "dismantle the
        // lean-to" is a dismantle rather than a build stage. Recovers only a fraction of the materials.
        if(value.contains("dismantle")||value.contains("take apart")||value.contains("pull down")||value.contains("tear down")||SALVAGE_VERB.matcher(value).find()||A_PRONOUN_TAKEN_APART.matcher(value).find()||(value.contains("recover")&&value.contains("material"))) return Intent.DISMANTLE;
        // ("reclaim"/"salvage" are read as verbs only, #1173: see SALVAGE_VERB.)
        if(value.contains("lean-to") || value.contains("lean to")) return classifyLeanTo(value);
        // Garment work before the generic craft rules, so "sew a hide coat" is not
        // swallowed by the furniture or tool branches.
        // AND IT DEFERS TO THE CATALOGUE, which it never did (#37, V457). This rule names "legging", "trouser"
        // and "tunic" outright and had no gate at all, while NINE processes make an item called exactly one of
        // those and advertised only the other word for it:
        //
        //   make_leather_tunic     "Sew a leather jerkin"      makes "Leather tunic"
        //   make_fur_leggings      "Sew fur chaps"             makes "Fur leggings"
        //   make_hide_trousers     "Lace hide breeches"        makes "Hide trousers"
        //
        // jerkin/tunic, chaps/leggings, breeches/trousers, strap/sling. The game's word reached the recipe and
        // the player's word reached this one generic garment — the same defect the belt rule above carried, and
        // for the same reason: a noun-driven rule with no gate has first claim on phrases the catalogue owns.
        //
        // THE ORDER MATTERED AND MEASUREMENT SETTLED IT. Before V457 those phrases did not merely miss their
        // recipe, they resolved to a STRANGER — `make a leather tunic` and `make leather leggings` both reached
        // make_waterskin, `make a bark tunic` reached make_bark_container, `fur leggings` reached line_with_fur.
        // So gating this rule on its own would have traded a generic garment for a water bottle. The keywords
        // and subjects had to be in the catalogue first, and they are.
        //
        // `make a tunic`, `make leggings` and `make trousers` name no material, no recipe claims them, and they
        // still reach the generic garment here — which is the honest answer to a sentence that names no stuff.
        if((value.contains("sew")||value.contains("stitch")||value.contains("craft")||value.contains("make")||value.contains("weave"))&&(value.contains("coat")||value.contains("cloak")||value.contains("legging")||value.contains("trouser")||value.contains("tunic")||value.contains("boot")||value.contains("shoe")||value.contains("garment")||value.contains("clothing")||(value.contains("hide")&&value.contains("wear")))
           &&!items.actionMatchesProcess(value)
           // A snowshoe is not a shoe (#37). Adding "shoe" in #708 so that "sew a pair of shoes" would reach the
           // maker also handed it "snowshoes", which CONTAINS it -- so asking for snowshoes made a pair of hide
           // boots, silently and successfully, which is the worst way for an answer to be wrong. They are their
           // own two processes (make_snowshoe_left/right) and belong to the material matcher, not to garments.
           &&!value.contains("snowshoe")) return Intent.CRAFT_GARMENT;
        // Making a piece of ignition kit must be heard before the rule that treats
        // naming a technique as asking for fire — "carve a fire bow" is preparation,
        // not an attempt to light something.
        if((value.contains("craft")||value.contains("make")||value.contains("carve")||value.contains("cut")||value.contains("build")||value.contains("prepare")||value.contains("shape")||value.contains("pack"))
           &&(value.contains("fire bow")||value.contains("bearing block")||value.contains("socket")||value.contains("handhold")||value.contains("plough board")||value.contains("plow board")||value.contains("fire saw")||value.contains("char tinder")||value.contains("charred")||value.contains("ember bundle")
              ||((value.contains("bow")||value.contains("plough")||value.contains("plow"))&&value.contains("fire")))) return Intent.CRAFT_FIRE_TOOL;
        // Prospecting before the ignition rules, so "search the rocks for pyrite" is
        // heard as looking for the mineral rather than as trying to strike a light
        // with one the chronicle does not yet have.
        // "split" and "break" are working verbs before they are prospecting ones (#897). When they could appear
        // anywhere in the sentence, `Split the end of my dry branch and seat ... the precision tool stone in it`
        // was taken as a search for a tool-stone exposure, although "split" was about the branch and the stone
        // was already carried. Those two verbs now count only when they GOVERN the mineral (`split flint`,
        // `break off a flake of chert`). The searching verbs keep their old reach, because
        // `search the rocks for pyrite` has a whole phrase between the verb and the mineral.
        if((value.contains("search")||value.contains("look for")||value.contains("prospect")||value.contains("dig for")||value.contains("find")||value.contains("gather")||value.contains("collect")
            ||breaksOutAMineral(value))
           // "ore" needs a word boundary — without it "forest" matches, and gathering
           // mushrooms in a forest was being heard as prospecting for ore.
           // "salt" makes rock/sea salt reachable by phrasing (gather sea salt, dig for rock salt);
           // it can't steal "salt the fish/meat" — that carries no gathering verb and falls through
           // to the preservation process.
           &&(namesAMineralLiterally(value)
           // ...or the catalogue itself knows the name. The literals above are a hand-kept copy of part of
           // mineral_definition, and a copy goes stale the moment a mineral is added: V305's fire clay is dug
           // by nobody without this, and limestone — never in the list at all — has been undiggable by name
           // since it was catalogued. Asking the table instead is the same fix this codebase has needed
           // everywhere else a capability was declared in data and named as literals in code.
           ||items.namesADugMineral(value))
           // AND THE SEARCHING VERB MUST BE ABOUT THE MINERAL (#897). "Split the end of my dry branch and
           // seat the keen edge of the precision tool stone in it" was answered "you work over the ground
           // looking for precision tool stone": the verb was "split", which belongs to the branch, and the
           // mineral was named as a thing already in the hand. Asked properly, nothing in that sentence is
           // prospecting — while "split a quartz", "dig for flint" and "search the rocks for pyrite" all
           // still are.
           && !aMakingGovernsThisSentence(value)) return Intent.GATHER_MINERAL;
        // Fire management (#71): put out, bank, or tend a fire — checked before the ignition rules so "put out
        // the fire" is not read as making one.
        // "smother it" and "kick it out" reached nothing (#37): the rule wanted the word "fire" beside the verb,
        // and a person standing over one says "it". Gated on the verb being unambiguous about killing a flame —
        // smother, stamp out and douse are nothing else's words — so "it" is safe to allow.
        if(value.contains("extinguish")||value.contains("put out the fire")||value.contains("put the fire out")||value.contains("douse")||value.contains("smother the fire")||value.contains("stamp out the fire")||value.contains("quench the fire")||((value.contains("put out")||value.contains("kill"))&&value.contains("fire"))
           ||value.contains("smother it")||value.contains("smother the")||value.contains("stamp it out")||value.contains("kick it out")
           ||value.contains("put it out")||value.contains("quench it")
           // BLOWING IT OUT is how most people put a small flame out, and it reached nothing (#37): this rule
           // knew extinguish, put out, douse, smother, stamp and quench, and not the plainest one of all.
           //
           // "blow" is the one killing word here that is NOT unambiguous — `blow on the fire` is the opposite
           // act, breathing a banked fire back up, and LIGHT_FIRE owns it below. So blowing only counts as
           // killing when the sentence also says OUT, and the bare "it" form is taken as the whole phrase
           // rather than as blow-plus-out-plus-it, which would have claimed any sentence about blowing dust
           // off something. "snuff" is nothing else's word and needs no such care.
           ||value.contains("blow it out")||value.contains("snuff it")
           ||((value.contains("blow")&&word(value,"out"))||value.contains("snuff"))
             &&(value.contains("fire")||value.contains("flame")||value.contains("ember")||value.contains("coal"))) return Intent.EXTINGUISH_FIRE;
        // UNBANKING IS THE OPPOSITE ACT, AND IT CONTAINS THE WORD (#991). "unbank the fire" has "bank" in it, and
        // "uncover the coals" has "cover the coals" in it, so both were answered by banking the fire AGAIN. They
        // are checked first, so the rule below never sees them. The raking-the-ash-off phrases need a fire noun,
        // because "uncover" and "open up" also open containers.
        if(value.contains("unbank")||value.contains("un-bank")
           ||((value.contains("uncover")||value.contains("rake the ash off")||value.contains("rake the ash back")||value.contains("rake back the ash")
               ||value.contains("clear the ash off")||value.contains("open up the")||value.contains("open the fire up")||value.contains("open it up"))
              &&(value.contains("coal")||value.contains("ember")||word(value,"fire")))
           ||value.contains("wake the fire")||value.contains("wake the coals")||value.contains("wake the embers")
           ||value.contains("rouse the fire")||value.contains("rouse the coals")||value.contains("rouse the embers")) return Intent.UNBANK_FIRE;
        // And "bank it for the night" and "damp it down", which are how banking is actually said.
        if((BANKING_IT.matcher(value).find()||value.contains("cover the coals")||value.contains("cover the embers")||value.contains("preserve the ember")||value.contains("rake the coals"))&&(value.contains("fire")||value.contains("coal")||value.contains("ember"))
           ||value.contains("bank it")||value.contains("bank them")||value.contains("damp it down")||value.contains("damp down the")
           ||value.contains("let it burn down")||value.contains("let the fire burn down")) return Intent.BANK_FIRE;
        if((value.contains("tend")||value.contains("keep the fire")||value.contains("keep it going")||value.contains("maintain")
            // Act eleven, with wolves close: "build up the fire against them" reached nothing at all, while
            // "feed the fire" worked. Both are the same act, and this is the one a person says under pressure.
            ||value.contains("build up")||value.contains("pile more")||value.contains("more wood on")
            // "build the fire up" puts the noun between the verb and the particle, which "build up" misses.
            ||(value.contains("build")&&value.contains(" up")))
           &&word(value,"fire")) return Intent.FEED_FIRE;
        // ...and the ones that name the WOOD instead of the fire (#37). "put more wood on" reached nothing while
        // "stoke the fire" worked, because the rule above wants the word "fire" beside the verb — and a person
        // standing over one talks about the wood. Nothing else in this world is something you put more of "on".
        if((value.contains("more wood")||value.contains("more fuel")||value.contains("another branch")
            ||value.contains("more branches")||value.contains("more sticks"))
           &&(value.contains("on")||value.contains("put")||value.contains("add")||value.contains("throw"))
           &&!value.contains("gather")&&!value.contains("collect")&&!value.contains("find")
           &&!value.contains("need")&&!value.contains("enough")&&!value.contains("how much")) return Intent.FEED_FIRE;
        // ...and the ones that COUNT the wood (#895). The rules above know "more" and "another" and nothing
        // else, so `add one dry branch to the fire` — said four times in one live Chronicle, at a lit pit, with
        // dry branches in the pack — reached neither of them. It fell out of the fire rules entirely and was
        // answered somewhere else, and the Chronicle ended up carrying four "Burning branch" items that
        // survived the fire going cold and two days of travel, while the narration said each branch had settled
        // across the coals.
        //
        // A number is not a different act from "another". The shape is a putting verb, a word for fuel, and
        // the fire it goes on; the guards are the same ones the rule above needs, plus the OPPOSITE act —
        // taking something back OFF the fire is not feeding it.
        if((value.contains("put")||value.contains("add")||value.contains("throw")||value.contains("toss")
            ||value.contains("lay")||value.contains("set")||value.contains("place")||value.contains("settle")
            ||value.contains("feed"))
           &&(word(value,"branch")||word(value,"branches")||word(value,"wood")||word(value,"stick")||word(value,"sticks")
              ||word(value,"log")||word(value,"logs")||word(value,"fuel")||word(value,"kindling")||word(value,"firewood"))
           &&(word(value,"fire")||word(value,"coals")||word(value,"embers")||word(value,"flames")||value.contains("hearth")
              ||value.contains("fire pit")||value.contains("firepit"))
           &&!value.contains("gather")&&!value.contains("collect")&&!value.contains("find")&&!value.contains("pick up")
           &&!value.contains("need")&&!value.contains("enough")&&!value.contains("how much")
           &&!value.contains("off the fire")&&!value.contains("out of the fire")&&!value.contains("away from the fire")
           &&!value.contains("build a fire")&&!value.contains("build the fire pit")) return Intent.FEED_FIRE;
        // Naming a real ignition technique IS asking for fire (V49). A player who
        // writes "strike flint against pyrite" or "spin the bow drill" should not
        // have to also say the word "fire" to be understood.
        if(value.contains("bow drill")||value.contains("hand drill")||value.contains("fire plough")||value.contains("fire plow")||value.contains("fire saw")||value.contains("fire piston")||value.contains("pyrite")||value.contains("tinder nest")
           ||((value.contains("strike")||value.contains("spark")||value.contains("scrape"))&&(value.contains("flint")||value.contains("steel")||value.contains("stone")))
           ||((value.contains("focus")||value.contains("lens")||value.contains("magnify"))&&(value.contains("sun")||value.contains("tinder")))
           ||(value.contains("ember")&&(value.contains("carry")||value.contains("transfer")||value.contains("bring")||value.contains("nurse")))
           // Breathing a banked fire back up is how a fire is kept overnight, and it reached nothing (#37).
           //
           // THE VERBS KNEW ONE NOUN. Both halves above hung off the word "ember", so `fan the embers` and
           // `blow on the embers` were answered while `fan the fire`, `blow on the fire`, `coax the fire` and
           // `fan the flame` reached nothing at all — the same act, said the way most people say it. The
           // breathing verbs belong to the fire however it is named; the CARRYING verbs stay on "ember" above,
           // because an ember is the thing you pick up and carry and a fire is not.
           //
           // Guarded against the OPPOSITE act, which is the one thing these verbs could wrongly claim: blowing
           // a flame OUT kills it. EXTINGUISH_FIRE stands further up the chain but knows nothing of "blow", so
           // without this guard `blow out the fire` would have been answered by lighting one.
           ||((value.contains("blow")||value.contains("fan")||value.contains("breathe")||value.contains("coax"))
              &&(value.contains("ember")||value.contains("coal")||value.contains("flame")||word(value,"fire"))
              &&!word(value,"out")&&!value.contains("snuff")&&!value.contains("smother"))) return Intent.LIGHT_FIRE;
        // How the fire IS (#37). fire_state.fuel_minutes is the burning time remaining TO THE MINUTE — light()
        // sets it, feed() adds to it, bank() raises it and its ceiling, the tick counts it down every turn, the
        // body reads it when it decides how fast you lose heat, and the Auditor holds that a fire cannot be
        // alight with none of it left. NOT ONE SENTENCE COULD ASK. Placed before the acts, so tending keeps its
        // verbs and only the questions come here.
        if((value.contains("is the fire")||value.contains("how is the fire")||value.contains("still going")
            ||value.contains("still burning")||value.contains("still alight")||value.contains("any heat left")
            ||value.contains("how long will it burn")||value.contains("how long will the fire")
            ||value.contains("last the night")||value.contains("see the night out")||value.contains("enough wood")
            ||value.contains("enough fuel")||value.contains("how much firewood")||value.contains("how much fuel")
            ||value.contains("check the fire")||value.contains("look at the fire")||value.contains("how is my fire")
            // What a roaring fire will do to what stands beside it (#219). construction_kind.flammable, the
            // 120-fuel-minute threshold and the dry sky are all simulated, and a keeper whose lean-to was
            // quietly losing 4% an hour to their own hearth was told nothing at all.
            ||value.contains("safe to leave it")||value.contains("safe to leave the fire")
            ||value.contains("will it spread")||value.contains("catch fire")||value.contains("too close to the fire"))
           &&!value.contains("light")&&!value.contains("put out")&&!value.contains("feed")) return Intent.CHECK_FIRE;
        // GETTING ONE GOING, by the words people use (#37). The rule above knows the METHODS and the legacy rule
        // knows "light"/"ignite" — so `light a fire` worked and `start a fire`, `make a fire`, `kindle a fire`
        // and `get a fire going` ALL REACHED NOTHING. Two of those are the commonest ways of saying the
        // commonest thing a cold person does.
        //
        // The fire-TOOL crafts run earlier and keep their sentences (a fire kit, a tinder bundle, a fire bow);
        // the pit is excluded by name here because BUILD_FIRE_PIT is claimed later, in the legacy rule.
        // AND "fire-heated" IS NOT A FIRE (#1063). word() treats the hyphen as a boundary, so
        // `make a fire-heated stone by placing a field stone among the hot coals` satisfied make + fire and
        // was answered by crouching to light one — reported as an ember fading for want of dry fuel, to a
        // Chronicle standing at a fire that was already burning and asking for a stone to be heated in it.
        // See askedToLightAFireAtAll: a hyphenated fire- compound is attributive, and the sentence has to
        // name a fire of its own for the ignition reading to be the one meant.
        if(((value.contains("start")||value.contains("make")||value.contains("kindle")||value.contains("set")
             ||value.contains("get")||value.contains("build"))&&word(value,"fire")&&askedToLightAFireAtAll(value)
            // A THING MADE FOR THE FIRE IS NOT THE FIRE (#1125): `make a poker for the fire` was answered by crouching
            // to light one. The sentence names its own object before "for the fire".
            &&!A_THING_MADE_FOR_THE_FIRE.matcher(value).find()
            &&!value.contains("pit")&&!value.contains("firepit")&&!value.contains("hearth")&&!value.contains("ring")
            // "set fire to THEIR store" is arson against a people, which ConductService owns and prices. The
            // conduct pre-pass takes it whenever a community is in reach — but off the isle this rule would have
            // answered it by crouching down to light a campfire, which is not what was said.
            &&!value.contains("their")&&!value.contains("the village")&&!value.contains("the store")
            &&!value.contains("the houses")&&!value.contains("the hut"))
           ||value.contains("strike a spark")||value.contains("strike sparks")||value.contains("light the tinder")
           ||value.contains("get a blaze")||value.contains("coax it alight")||value.contains("coax a flame")) return Intent.LIGHT_FIRE;
        // Gathering FUEL, by the plain word for it (#37). `gather firewood`, `collect firewood`, `gather
        // branches` and `lay in firewood` all worked — and `gather wood`, `gather more wood`, `gather fuel` and
        // `get some firewood` reached nothing, because the rule wanted "firewood" or "branch" and a person
        // picking up sticks for the fire says "wood". The commonest survival act there is, half unsayable.
        //
        // Held as a WORD: "wood" sits inside "wooden", "woodland" and "deadwood", and gathering a wooden
        // component is a different act from picking up sticks. Found by a test written for the fire.
        if((value.contains("gather")||value.contains("collect")||value.contains("fetch")||value.contains("bring")
            ||value.contains("get ")||value.contains("pick up")||cutsPicksOrPulls(value))
           &&(word(value,"wood")||word(value,"fuel")||word(value,"firewood")||value.contains("more wood"))
           &&!value.contains("wooden")&&!value.contains("woodland")
           // The questions about fuel are CHECK_FIRE's, above, and the making verbs are the crafts'.
           &&!value.contains("how much")&&!value.contains("enough")&&!MAKING_SOMETHING.matcher(value).find()
           // GREEN WOOD IS NOT DEAD WOOD (#1064). See namesFreshWoodRatherThanDeadWood.
           &&!namesFreshWoodRatherThanDeadWood(value)) return Intent.GATHER_BRANCHES;
        // Ringing a hearth with stone IS building the pit (#37). BUILD_FIRE_PIT is claimed by the words "fire
        // pit" and "firepit" only, so the act described rather than named reached nothing — and a ring of stone
        // is the first thing a fire needs, which every refusal above says.
        if((value.contains("ring")||value.contains("circle")||value.contains("lay out")||value.contains("set out"))
           &&(value.contains("stone")||value.contains("rock"))
           &&(word(value,"fire")||value.contains("hearth")||value.contains("flame"))) return Intent.BUILD_FIRE_PIT;
        // TAKING THE CATCH OUT, AS DISTINCT FROM LOOKING AT IT (#1026). Both used to be CHECK_TRAP, which is
        // how checking came to harvest: there was one act, so it did everything. The words are plainly
        // different — you empty, clear or collect FROM a set, and you check or look at one — and the ticket
        // asks for the distinction in so many words ("inspection requests must not become active fishing or
        // trap construction", and harvest as its own effort).
        //
        // Tested first, because "empty the trap" and "collect the catch from the snare" contain the check
        // rule's own nouns and would otherwise be read as looking.
        //
        // By POSITION and whole word, not by substring. The first cut asked contains("harvest") && contains("net"),
        // so `harvest the nettles` emptied a trap; contains("clear") && contains("snare") read `set a snare in the
        // clearing` as emptying one; and contains("retrieve") stole `retrieve the snare`, which is the LIFT
        // phrase (#37) and must reach liftTrap with its components, not emptyTrap.
        // LETTING IT GO IS THE OPPOSITE OF SNARING (#1163). Live: `Release the harpy from the snare without harming
        // it` reached SNARE, which "set the snare across a run" and charged twenty-five minutes, and the harpy stayed
        // in the trap. The words name a snare, so the snare rule took them; the verb asked for the opposite act.
        // Asked here, before emptying and every trap rule, because each of them claims the same nouns.
        if(lettingACatchGo(value)) return Intent.RELEASE_CATCH;
        if(emptyingASet(value)) return Intent.EMPTY_TRAP;
        if((value.contains("check")||value.contains("inspect")||value.contains("look at")||value.contains("collect from")||value.contains("return to"))&&(value.contains("trap")||value.contains("snare")||value.contains("deadfall"))) return Intent.CHECK_TRAP;
        // LOOKING INTO A WEIR IS NOT FISHING IT (#1026, V501).
        //
        // The ticket asks for this by name — "inspection requests must not become active fishing" — and
        // `check the weir`, `look in the weir` and `look for fish in the weir` all became active fishing,
        // because the weir reached no inspection rule at all and the fishing rule claimed the ground.
        //
        // THE VERB DECIDES, which is why this cannot be a phrase list. "Fish" is both the verb of fishing
        // and the name of the thing in the weir, so `look for fish in the weir` carries the fishing word
        // while asking for nothing of the kind, and `fish at the weir` carries the looking preposition
        // while asking for exactly it. A looking verb with a weir named is a look; anything else beside a
        // weir is left to the fishing rule below, which keeps deliberate active fishing available as the
        // distinct choice #1026 item 6 requires.
        if(LOOKING_INTO_A_WEIR.matcher(value).find()) return Intent.CHECK_TRAP;
        // Placing a trap and working a snare by hand both mention "snare", so the
        // deciding signal is whether the chronicle is LEAVING something behind. A
        // setting/building verb means a persistent placed trap (V46); a bare
        // "snare a rabbit" is the immediate hand-worked attempt (V42).
        // BUTCHERING, by the words somebody kneeling over a carcass uses (#37). `butcher the deer` and `take the
        // hide` worked; `skin it` reached the material matcher, which offered to SKIN A FISH, and `gut it`,
        // `break it down` and `carry the carcass` reached nothing. The fish has its own process and keeps it —
        // the exclusion is by name, because "skin the fish" is a real recipe and "skin it" over a carcass is not.
        if((value.contains("skin it")||value.contains("skin the")||value.contains("gut it")||value.contains("gut the")
            ||value.contains("break it down")||value.contains("break down the")||value.contains("dress out")
            ||value.contains("carry the carcass")||value.contains("drag the carcass")||value.contains("leave the offal"))
           &&!value.contains("fish")&&!MAKING_SOMETHING.matcher(value).find()
           &&!value.contains("hide boots")&&!value.contains("skin bag")) return Intent.HARVEST_CARCASS;
        // And ASKING what is on it is a look, not a taking: "what can I get off this" and "how much meat is on
        // it" were answered by neither. Examining a thing is the rule that exists for exactly this.
        if((value.contains("what can i get off")||value.contains("what will it give")||value.contains("how much meat")
            ||value.contains("what is on it")||value.contains("what is left on")
            // "off" was in and "from" was not, which is the same preposition said the other way. `what can I get
            // FROM this carcass` reached nothing while `what can I get OFF this carcass` was answered.
            ||value.contains("what can i get from")||value.contains("what can i take from")
            ||value.contains("what can i take off")||value.contains("what is there on"))
           &&!value.contains("cook")&&!value.contains("eat")) return Intent.EXAMINE;
        // ASKING ABOUT A TRAP IS NOT SETTING ONE, and TAKING ONE UP is not building it (#37). The same family as
        // the lean-to question that built a hut: `is the snare still set` and `where should I set a snare` were
        // both answered by an ATTEMPT to build one, and `take up the snare` — which is removing it — reached the
        // hand-worked snaring instead. A question goes to the check, which walks the ground and reports what of
        // yours is standing on it, and that is exactly what all three of these want to know.
        if((value.startsWith("is ")||value.startsWith("where ")||value.startsWith("has ")||value.startsWith("are ")
            ||value.contains("still set")||value.contains("still standing")||value.contains("anything in")
            ||value.contains("take up")||value.contains("take in")||value.contains("pick up the snare")
            ||value.contains("lift the snare")||value.contains("pull up the snare")
            // THE OPENERS THE LIST ABOVE MISSED, and the reason this comment is longer than the code. That list
            // was written from the phrasings I had tested, so it covered "is", "where", "has" and "are" — and
            // "how many traps have I set" went on to SET_TRAP, which tried to BUILD ANOTHER ONE in reply to a
            // question about the count. It failed only for want of cordage; with fibre in hand it would have
            // changed the world to answer a question. "did anything come to my snare" reached SNARE the same
            // way. A guard assembled from the sentences in front of you covers those sentences and no others.
            ||askingAfterTheLine(value))
           &&(value.contains("snare")||value.contains("trap")||value.contains("deadfall"))
           &&!value.contains("bait")) return Intent.CHECK_TRAP;
        // "what did I catch" names no trap at all, and nothing else in the composer claims it. It is the trap
        // line's tally — the one question whose whole subject is what the line has taken — so it is claimed here
        // rather than left to the generic miss. Gated away from fishing and cooking, which have their own
        // answers for a fish already in hand.
        if((value.contains("what did i catch")||value.contains("what have i caught")||value.contains("what did i take"))
           &&!value.contains("fish")&&!value.contains("cook")) return Intent.CHECK_TRAP;
        // RESETTING IS NOT BUILDING, AND IT HAD TO BE TESTED FIRST (#1026 item 5, V502).
        //
        // The setting rule below asks contains("set"), and "set" sits inside RESET. So `reset the snare` was
        // read as building a new one and charged the full 35 minutes, six energy and a fresh set of
        // materials — which is the one thing the ticket names: "do not charge full construction again to
        // reuse an existing trap". The substring defect, shipped once more.
        //
        // And the rule after it claims contains("bait the"), so `bait the trap` placed a LURE on the open
        // ground instead of putting bait in the set standing on it. A lure is bait left out to draw animals
        // toward a place; bait in a trap is the trap's own. Both are wanted and they are not the same act.
        if(RESETTING_A_SET.matcher(value).find()) return Intent.RESET_TRAP;
        // A PIT TRAP IS DUG (#1165). Live: `dig a small-game pit trap` reached SNARE (the line below says "trap" and
        // "small"), and a snare that had already held a wildcat was emptied in its place: meat, and no pit. "Dig"
        // was the one verb the building rule did not know, and digging is how a pit is built. Only a pit: digging
        // makes no snare or cage, and "dig" alone (roots, clay, a latrine, a bed) is someone else's.
        if(diggingAPitTrap(value)) return Intent.SET_TRAP;
        if((value.contains("build")||value.contains("set")||value.contains("make")||value.contains("place")||value.contains("construct")||value.contains("lay"))&&(value.contains("deadfall")||value.contains("pit trap")||value.contains("fish trap")||value.contains("cage trap")||value.contains("box trap")||value.contains("snare")||(value.contains("trap")&&!value.contains("check")))) return Intent.SET_TRAP;
        if(value.contains("lure")||value.contains("bait the")||((value.contains("leave")||value.contains("put")||value.contains("place")||value.contains("set"))&&(value.contains("bait")||value.contains("draw them")||value.contains("draw it")))) return Intent.LURE;
        // Taming by offering food, and the one case where the same words are not taming at all (#106). A keeper
        // feeding their OWN goat says "feed the goat", exactly as someone winning a wild one over does, and was
        // answered "it lets you come nearer than last time, and holds there, watching" — the approach to a wild
        // animal, offered to someone whose goat is already theirs. No wording tells the two apart; the data does,
        // so the feeding branch yields the sentence once a beast of that kind is kept, and FEED_ANIMAL takes it.
        //
        // Only the FEEDING branch yields. "tame the goat" is unambiguous whatever is in the pen, and a keeper who
        // says it about a second, wild goat means it.
        if(value.contains("tame")||value.contains("befriend")||value.contains("domesticate")||value.contains("gain its trust")||value.contains("earn its trust")
           ||(((value.contains("approach")||value.contains("offer")||value.contains("feed")||value.contains("hold out"))&&(value.contains("calm")||value.contains("slow")||value.contains("gentl")||value.contains("quiet")||value.contains("trust")||value.contains("goat")||value.contains("rabbit")||value.contains("fowl")||value.contains("turtle")||value.contains("hedgehog")||value.contains("pigeon")||value.contains("deer")||value.contains("reindeer")||value.contains("duck")))
              &&!items.keepsSuchABeast(value)&&!refused(value,"approach")&&!refused(value,"feed")&&!refused(value,"tam"))) return Intent.TAME;
        // Marking a trail is not following one (#75). TRACK's trail branch fires on "trail" beside find/read/follow,
        // so "mark the trail so I can find my way back" — the most natural way to say it — was read as tracking on
        // the strength of the word "find". A marking verb beside a trail is marking; TRACK is left untouched.
        if((value.contains("mark")||value.contains("tag")||value.contains("flag"))&&value.contains("trail")) return Intent.MARK;
        // Covering a trail is the OPPOSITE of reading one (#37). TRACK owns the word "tracks", so "cover my
        // tracks" was answered by finding prints — success at the very thing the asker was trying to prevent.
        // Placed before it, and gated on a hiding verb so that reading a trail is untouched.
        if((value.contains("cover")||value.contains("hide")||value.contains("brush out")||value.contains("wipe out")
            ||value.contains("sweep away")||value.contains("erase")||value.contains("conceal"))
           &&(value.contains("track")||value.contains("trail")||value.contains("print")||value.contains("my sign")
              ||value.contains("where i")||value.contains("passage"))
           &&!value.contains("follow")&&!value.contains("read")) return Intent.HIDE_TRAIL;
        // Your OWN tracks are not quarry (#37). Placed above TRACK, which hunts animal sign and answered "follow
        // my own tracks back" with "you find feathers caught in the low growth" — a player asking to go back the
        // way they came was shown somebody else's feathers. object_transition has recorded the direction of every
        // move since the table existed, so the way back is a thing the world knows.
        if(BACKTRACKING.matcher(value).find()) return Intent.MOVE;
        // WHAT CAME THROUGH, which is the question form of reading the ground (#37/#99). `what tracks are
        // here` and `read the tracks` both reach the tracking reading; `what has been through here` reached
        // nothing, and it is the way a person asks it when they have not thought of the word "tracks".
        if(value.contains("been through here")||value.contains("what came through")
           ||value.contains("what has been here")||value.contains("anything been through")
           ||value.contains("what passed through")) return Intent.TRACK;
        if(value.contains("track")||value.contains("follow the trail")||value.contains("read the ground")||value.contains("look for sign")||value.contains("look for tracks")||((value.contains("print")||value.contains("spoor")||value.contains("scat")||value.contains("droppings")||value.contains("trail"))&&(value.contains("find")||value.contains("read")||value.contains("follow")||value.contains("search")||value.contains("look")))) return Intent.TRACK;
        // Scan the boundary of the ground for a way clear of danger before moving into it (#128/#123: grounded
        // evidence before forced contact). Reads a predator ONE tile out by directional sense — scent on the
        // wind, boundary trees scored, prey gone quiet — never a map. Distinct from OBSERVE (reads THIS ground)
        // and TRACK (sign on THIS ground); owns the boundary / escape-route / scouting phrasing.
        // Watching a dangerous place from cover is scouting, which is exactly the act that exists for it (#37).
        if(((value.contains("watch")||value.contains("observe")||value.contains("study"))&&(value.contains("lair")||value.contains("den")||value.contains("from cover")||value.contains("under cover")))
           // ...AND WHAT LIES BEYOND A RIDGE OR A TREELINE, asked as a question (#37/#99). `scout the
           // ridge` reached this and `what is over that ridge` reached nothing. Only the question forms are
           // taken, so `look over the ridge` keeps the survey it has always had.
           ||((value.startsWith("what is")||value.startsWith("whats")||value.startsWith("what lies"))
              &&(value.contains("over that ridge")||value.contains("over the ridge")
                 ||value.contains("beyond that ridge")||value.contains("beyond the ridge")
                 ||value.contains("beyond the treeline")||value.contains("over the hill")))
           ||value.contains("scout")||value.contains("observe the boundary")||value.contains("read the boundary")||value.contains("check the boundary")||value.contains("survey the boundary")||value.contains("escape route")||value.contains("survey the escape")||value.contains("safe route")||value.contains("safe way")||value.contains("way out")||value.contains("which way is safe")||value.contains("scan the ridge")||value.contains("scan the treeline")||value.contains("scan the tree line")||value.contains("scan the horizon")||((value.contains("scan")||value.contains("check the way")||value.contains("look"))&&(value.contains("for danger")||value.contains("for a way out")))) return Intent.SCOUT;
        // "salt the fish", "gut the fish", "weave a fish trap" all contain "fish" but
        // are processing, not angling. Defer to the material-process matcher, which
        // agrees on category, keyword and subject before it claims anything; only text
        // that resolves to no process is heard as an attempt to catch one.
        // Mending a worn/broken item (#69 repair/fix/mend/reinforce/sharpen) — checked before the net/fish block
        // so "repair my fishing net" is a repair, not angling. Distinct from REPAIR_LEAN_TO (a shelter, routed by
        // the lean-to check above) and from REFINE (improving an already-sound thing).
        // SAYING WHAT A THING IN THE CAMP IS DOING (#37). The same shape as a statement about one's own body,
        // one level out — and two of these were not misses but acts in the wrong direction: `the trap is sprung`
        // reached SNARE and tried to BUILD one, and `my waterskin is empty` reached EMPTY_CONTAINER and offered
        // to EMPTY it, which is the plainest inversion in the composer. `the roof is leaking` and `the wall is
        // crumbling` were answered with timber and wattle RECIPES.
        //
        // Each family goes where the camp's own nearest verb already goes, so nothing is invented here:
        // `add wood to the fire` is FEED_FIRE, `relight the fire` is LIGHT_FIRE, `mend the fence` is
        // REPAIR_STRUCTURE, `check the trap` is CHECK_TRAP, `fill my waterskin` is COLLECT_WATER. Every one of
        // those answers a bare statement honestly when there is nothing to be done — "you look for something
        // built here to set right, but the ground is bare" — so a statement is reported on when it is only a
        // statement and acted on when there is something to act on.
        //
        // Placed BEFORE the repair rule and the trap and container rules, because those are what the wrong
        // answers came from.
        if(saysOfThing(value,"fire|fires|flames|embers|coals|hearth|fire pit|firepit","dying|low|burning low|down|guttering|weak|going out|getting low|sinking|failing"))
            return Intent.FEED_FIRE;
        if(saysOfThing(value,"fire|fires|flames|embers|coals|hearth|fire pit|firepit","out|gone out|dead|cold|gone cold|been out|stone cold"))
            return Intent.LIGHT_FIRE;
        if(saysOfThing(value,"shelter|shelters|lean to|lean-to|roof|wall|walls|fence|fences|hut|pen|gate|door|thatch|cabin|byre|coop|sty|stable|shed|barn|screen|windbreak|platform|rack|bridge|footbridge|catchment|wood store",
                       "leaking|falling apart|broken|crumbling|sagging|coming apart|damaged|collapsing|wrecked|ruined|coming down|in a bad way|letting the rain in|letting in the rain|going to fall"))
            return Intent.REPAIR_STRUCTURE;
        if(saysOfThing(value,"trap|traps|snare|snares|deadfall|deadfalls|trap line|fish trap|pit trap","sprung|gone off|been sprung|triggered|tripped|shut|closed"))
            return Intent.CHECK_TRAP;
        if(saysOfThing(value, VESSELS, VESSEL_EMPTY))
            return Intent.COLLECT_WATER;
        // THE THREE THE FIRST CUT LEFT OUT, each going where its own nearest verb already goes. `the crop needs
        // water` reached WATER_CROP all along and `the crop is dry` reached nothing; `weed the crop` reached
        // WEED_CROP and `the crop needs weeding` reached nothing. The repair rule above was given the gate, pen
        // and fence NOUNS without the conditions a person actually reports them in, so `the gate is open` and
        // `the fence is down` still fell through — a fence that is down and a pen standing open are the two
        // failures a keeper notices first, and they are what lets the stock out.
        if(saysOfThing(value,"crop|crops|field|fields|barley|wheat|grain|seedlings|sowing","dry|parched|wilting|drooping|thirsty|withering"))
            return Intent.WATER_CROP;
        if(saysOfThing(value,"crop|crops|field|fields|barley|wheat|grain","choked|overgrown|full of weeds|weedy|weeding|thick with weeds"))
            return Intent.WEED_CROP;
        if(saysOfThing(value,"pen|pens|gate|gates|fence|fences|paddock|fold|enclosure","open|standing open|down|flat|unlatched|unfastened|ajar|wide open"))
            return Intent.REPAIR_STRUCTURE;
        // SAYING A TOOL IS FAILING (#37). The third face of this family: the body has one, the camp has one, and
        // the gear in your hands had none. `mend my boots` and `sharpen my knife` both reach REPAIR_ITEM, while
        // the way a person actually reports the trouble reached nothing at all:
        //
        //   my knife is broken        -> nothing   |  mend my boots    -> REPAIR_ITEM
        //   my boots are worn through -> nothing   |  sharpen my knife -> REPAIR_ITEM
        //   the handle has come loose -> nothing
        //
        // Placed AFTER the structure rule above, so a fence that is broken stays a structure and does not become
        // an item in the pack — the two share the word and differ only in the noun.
        //
        // "empty" is deliberately absent from the conditions: a vessel that is empty wants filling, not mending,
        // and that rule is the one above.
        if(saysOfThing(value,
                "knife|axe|hatchet|spear|bow|arrow|arrows|haft|handle|blade|edge|shaft|hammer|pick|awl|needle"
                + "|boots|boot|shoes|shoe|cloak|coat|shirt|trousers|mittens|gloves|belt|strap|sling|pack|basket"
                + "|rope|cord|cordage|net|snare line|waterskin|pot|bowl|cup|ladle|tools|gear|kit",
                "broken|snapped|cracked|split|splitting|worn through|worn out|come loose|loose|coming apart"
                + "|blunt|dull|frayed|fraying|torn|tearing|bent|chipped|rotten|perished|past mending|failing|giving out"))
            return Intent.REPAIR_ITEM;
        // Repairing / maintaining a standing structure here (#70) — before item repair, and scoped to structure
        // nouns, so "mend the fence" or "weatherproof the hut" works a construction, not a carried tool.
        if((value.contains("repair")||value.contains("mend")||value.contains("patch")||value.contains("restor")||value.contains("shore up")||value.contains("reinforce")||value.contains("weatherproof")||value.contains("maintain")||(word(value,"fix")&&!value.contains("memory")&&!value.contains("mind")))
           // "shelter" was not among the structure nouns, so `repair the shelter` reached nothing at all while
           // `mend the fence` and `fix the roof` both worked — and a lean-to is the first thing most Chronicles
           // build and the first thing the weather takes apart. The rest are the other roofed forms the
           // catalogue holds, by the same omission.
           &&(value.contains("hut")||value.contains("wall")||value.contains("roof")||value.contains("thatch")||value.contains("fence")||value.contains("gate")||value.contains("hearth")||value.contains("bridge")||value.contains("platform")||value.contains("screen")||value.contains("catchment")||value.contains("wood store")||value.contains("landing")||value.contains("structure")||value.contains("daub")
             ||value.contains("shelter")||value.contains("lean-to")||value.contains("lean to")||value.contains("tent")||value.contains("cabin")||value.contains("byre")||value.contains("coop")||value.contains("sty")||value.contains("stable")||value.contains("shed")||value.contains("barn")||value.contains("pen")||value.contains("windbreak")
             // AND EVERY OTHER NAME THE CATALOGUE GIVES A STANDING THING. The twenty-eight nouns above were the
             // whole list, against 115 construction kinds: `repair the drainage ditch` reached nothing, and
             // `repair the ditch` fell through to item repair and went looking for a ditch in the pack. The data
             // knows all 212 names, so it is asked. Kept last so the literal nouns above still decide first and
             // nothing here can change what already worked.
             // Null-guarded like the assembly matcher beside it: IntentClassificationRegressionTest builds this
             // service with null collaborators so routing can be asserted purely over text, with no world and no
             // Docker. A DB-driven name therefore cannot be tested there, and is held in the integration test.
             ||namesAStructureAndTheVerbIsNotPartOfItsName(value))) return Intent.REPAIR_STRUCTURE;
        // The words for putting an edge back on a tool (#37). The rule knew "sharpen" and "abrade", and `hone the
        // blade` and `whet the blade` reached the MATERIAL MATCHER instead — which offered to **forge a bronze
        // knife**. Asked to sharpen what they hold, the player was offered to make a new one; `grind the axe`,
        // `strop the knife` and `put an edge on it` reached nothing at all.
        //
        // As words where they are short or live inside other words: "hone" sits in "honey" and "whet" in
        // "whether", and this project has shipped the substring defect four times over.
        boolean mendsSomething = value.contains("repair")||value.contains("mend")||value.contains("patch")
            // ...and REINFORCING, which is also a recipe (#37). reinforce_timber lashes planks face to face out
            // of fiber cordage, and `lash the planks` and `bind the planks` already reached it -- but
            // `reinforce` and `reinforce the beam` are two of its own declared keywords, and this bare arm took
            // them both, answering "You have nothing by that name within reach to mend" to a Chronicle holding
            // the cordage and the planks. Found by arming every declared input of all 332 input-bearing
            // processes and saying each one's own first keyword: 327 ran, and this was one of only three that
            // could not.
            //
            // ONE ARM, NOT THE WHOLE RULE. The comment a few lines below records what happened the last time a
            // shared predicate was reused here without reading what it MEANT -- it sent `repair my stone knife`
            // and `mend the woven basket` to nothing at all. Those must keep reaching REPAIR_ITEM whatever the
            // catalogue also says, so only the one colliding word defers.
            ||(value.contains("reinforce")&&!items.actionMatchesProcess(value))||value.contains("sharpen")||value.contains("abrade")||value.contains("darn")
            ||word(value,"hone")||word(value,"honing")||word(value,"whet")||word(value,"whets")||word(value,"whetting")
            ||word(value,"strop")||word(value,"strops")||word(value,"stropping")
            ||(word(value,"grind")&&(value.contains("axe")||value.contains("blade")||value.contains("knife")||value.contains("edge")||value.contains("adze")||value.contains("chisel")))
            ||value.contains("put an edge")||value.contains("get an edge")||value.contains("take the burr")
            // Rehafting IS mending: a head is sound and the handle it sits on has split, which is the commonest
            // repair there is and reached nothing by any of its names.
            ||value.contains("rehaft")||value.contains("re-haft")||value.contains("new handle")
            ||value.contains("replace the handle")||value.contains("replace the haft")||value.contains("the handle again");
        // MAKING one of these things is the matcher's, not a mend. "assemble a honing kit" produces a
        // sharpening_kit and must SUCCEED at it, and "honing" in the name of the kit was all this rule needed to
        // take it away. Found by replaying every phrase the test tree gives the composer — before pushing, this
        // time, rather than 65 minutes later.
        //
        // Named as locals rather than threaded into one condition: the first cut put the new clause inside the
        // existing parentheses and closed the `if` a line early, which the compiler caught but which a reader
        // would not have. A condition this long is easier to get right in pieces.
        boolean fixesSomething = word(value,"fix")&&!value.contains("memory")&&!value.contains("mind")&&!value.contains("place");
        // CONSTRUCTING one, specifically — not MAKING_SOMETHING, which also holds repair, mend and dismantle
        // because it means "working on a thing" rather than "building one". Excluding that pattern excluded
        // repair itself and sent "repair my stone knife" and "mend the woven basket" to nothing at all, which the
        // routing regression caught at once. The lesson is to read what a shared predicate MEANS before reusing
        // it: its name said making, its body said working.
        boolean buildingOne = value.contains("assemble")||value.contains("craft")||value.contains("make ")
            ||value.contains("build")||value.contains("put together")
            // ...and the words people use when they describe the making in their own hands (#897). "Abrade a
            // shallow socket and a dust notch into a dry stick with the keen stone I carry, shaping a hearth
            // board for a friction drill" was answered "You have nothing by that name within reach to mend":
            // "abrade" is a sharpening word, and nothing here knew that SHAPING A board is making one.
            // Fashion and whittle are making whatever follows them. Shape counts only before an indefinite
            // article — a NEW thing — and never before the edge, point or bevel, because "shape a new edge on
            // the knife" is still putting the edge back on a tool.
            ||SHAPING_A_NEW_THING.matcher(value).find();
        if((mendsSomething&&!buildingOne&&!namesAnAssembly(value) || fixesSomething)
           &&!value.contains("shelter")&&!value.contains("frame")&&!value.contains("lean")
           // GIVING A STONE AN EDGE IS NOT PUTTING ONE BACK (#916). This rule owns "sharpen" and "put an
           // edge on" because they mean a tool gone blunt -- and a raw field stone is not a tool gone
           // blunt, it is a blank that never had an edge. Measured: `sharpen the stone` and `put an edge
           // on the stone` both reached REPAIR_ITEM and were answered "You have nothing by that name
           // within reach to mend", while the stone in the player's hand was exactly the thing the
           // sentence meant. `sharpen my knife on the stone` names a knife and stays here.
           &&!onlyARawStoneIsNamed(value)) return Intent.REPAIR_ITEM;


        // "fishing net" / "weave a fish net" contain "fish" but are CRAFTING a net, not angling (#36/#43/#44).
        // Making a net is an explicit craft (CRAFT_NET) — a mesh knotted from cordage — distinct from USING a
        // net to fish, which stays FISH. The using verbs (cast/throw/haul/set/with the net) keep it angling.
        boolean usingNet = value.contains("net")&&(value.contains("cast")||value.contains("throw")||value.contains("haul")||value.contains("set the net")||value.contains("use the net")||value.contains("with the net")||value.contains("with a net"));
        boolean craftingNet = value.contains("net")&&!usingNet&&(value.contains("weave")||value.contains("craft")||value.contains("make")||value.contains("knot")||value.contains("braid")||value.contains("tie")||value.contains("assemble")||value.contains("mesh"));
        if(craftingNet) return Intent.CRAFT_NET;
        // Fishing is an ACT, not a noun (#37). This asked only whether the sentence contained "fish", so every
        // sentence about a fish you had already caught was answered by sending you back to the water:
        //
        //   eat the fish        -> FISH      cook the fish     -> FISH
        //   carry the fish      -> FISH      count the fish    -> FISH
        //   look at the fish    -> FISH      bring the fish in -> FISH
        //
        // Now the sentence must be about going after one: fishing as a verb, a line or a rod, or a taking verb
        // against a fish or a named species. The bare word "fish" on its own still means it, because that is
        // what a person says when they mean to go — but "the fish" in the middle of a sentence does not.
        boolean fishingAct = value.trim().equals("fish") || value.contains("fishing")
            || value.contains("fish for") || value.contains("for fish") || value.contains("fish with") || value.contains("fish the ")
            // WHERE YOU ARE FISHING IS STILL FISHING (#1012). "fish with" and "fish the" were here and the
            // PLACES were not, so `Fish at the weir.` — said beside a weir the Chronicle had just finished
            // building, which the resolver already knows how to work — reached nothing at all and answered
            // "It does not come to anything." A player who builds a fixed trap and then asks to use it by
            // name has been as clear as they can be.
            //
            // FISH_AS_THE_ACT requires the word to open a clause, because every preposition a person uses for
            // the water is also one they use for a fish they have already caught: `take the fish from the
            // basket` and `put the fish in the pot` both contain the bare pair, and a plain contains() would
            // have sent a cooked supper back into the river. This is the same line the rule already draws
            // just above for "the fish" in the middle of a sentence — only now it is drawn by position
            // rather than by listing every phrase that could go wrong.
            || FISH_AS_THE_ACT.matcher(value).find()
            || value.contains("cast a line") || value.contains("cast the line") || value.contains("a line in")
            || ((value.contains("catch")||value.contains("land ")||value.contains("hook")||value.contains("net ")
                 ||value.contains("spear")||value.contains("take")||value.contains("get"))
                && (value.contains("fish")||value.contains("trout")||value.contains("perch")||value.contains("pike")
                    ||value.contains("carp")||word(value,"eel")||value.contains("catfish")||value.contains("crayfish")));
        // MAKING THE TACKLE IS NOT FISHING WITH IT (#37). Measured: `make a fishing line` and `make a fish hook`
        // both answered "You watch the ground a while. There is no water here that holds anything worth taking"
        // — the request to MAKE a thing performed the activity its noun names. The recipes exist and declare
        // plain keywords ("fish hook", "fish trap", "bast fishing line"), so they were reachable all along by
        // any verb this rule does not claim: `carve a fish hook` worked the whole time.
        //
        // This is the inverse of the asking-is-not-doing family that has turned up seven times now, and it has
        // the same cause: a sentence carries the NOUN of the thing it is about, and whatever owns that noun runs
        // before the matcher. MAKING_SOMETHING is the predicate this file already keeps for it.
        if((usingNet||(fishingAct&&!value.contains("landing")&&!value.contains("jetty")&&!value.contains("shellfish"))||value.contains("angle")||((value.contains("catch")||value.contains("spear"))&&(value.contains("trout")||value.contains("perch")||value.contains("pike")||value.contains("carp")||value.contains("eel")||value.contains("catfish")||value.contains("crayfish"))))
           // A SENTENCE THAT NAMES A FISH BY SPECIES IS FISHING, and does not defer to the material matcher
           // (#37, V417). That deferral exists so a craft phrase can reach its recipe, and it was right until
           // "hook" became a declared keyword for the four fish hooks — at which point `hook an eel` stopped
           // being a fishing act and became an offer to carve tackle. The standing suite caught it:
           // AFishYouAlreadyCaughtIntegrationTest has asserted that sentence as FISH all along.
           //
           // The SPECIES and not the bare word "fish": "make a fish hook" names a fish too, and letting that
           // win would put back the very defect the MAKING_SOMETHING guard beside it just removed. Word-bounded
           // because "eel" sits inside STEEL, WHEEL and PEELED — the rule already used word() for it in one
           // place and a raw contains() in another, and only one of those was safe.
           &&!MAKING_SOMETHING.matcher(value).find()
           // ASKING ABOUT THE FISHING IS NOT FISHING (#37). `ask about the fishing` put the Chronicle in the
           // water — "You stand in the cold water with your hands open, and whatever moves past is gone before
           // you close them" — in answer to a question that was plainly addressed to somebody. The same shape as
           // the MAKING_SOMETHING gate this rule already carries: a noun-driven activity must not claim a
           // sentence whose verb belongs to someone else. Held here as well as in the people vocabulary, because
           // the people phrases only fire within reach of an isle and this must hold on empty country too.
           &&!askingAboutSomething(value)
           // AN UNQUALIFIED FISHING VERB DOES NOT YIELD TO THE MATCHER (#1012). The deferral exists so a craft
           // phrase can reach its recipe, and it is right for the AMBIGUOUS forms — "net", "hook", "spear",
           // "catch X" all name tackle that the catalogue can make. It was never right for the plain verb.
           //
           // Live: `Fish.` was answered by a material process demanding "bark strips ce830be15" — a recipe the
           // Architect had authored and scoped to that Chronicle, whose keyword matched the bare verb. The
           // species test below could not save it, because the bare word "fish" names no species, so the whole
           // condition failed and the plainest fishing request in the language fell through to a recipe.
           //
           // So the forms that can only be the ACT now win outright: the bare verb, "fishing", and fishing
           // somewhere. Making is already excluded by MAKING_SOMETHING two lines up, and asking by
           // askingAboutSomething one line up — this adds nothing those two gates let through.
           &&(namesAFishByName(value) || plainlyTheActOfFishing(value) || !items.actionMatchesProcess(action))) return Intent.FISH;
        if(value.contains("snare")||value.contains("set a trap")||value.contains("set trap")||((value.contains("trap")||value.contains("noose"))&&(value.contains("rabbit")||value.contains("hare")||value.contains("bird")||value.contains("fowl")||value.contains("small")||value.contains("run")))) return Intent.SNARE;
        // A bird's nest and an insect's nest are the same word and not the same act (#122). The bird takes it when
        // the words name eggs or a bird and name nothing of a hive, so "rob the nest" beside a hive is still the hive.
        if((value.contains("raid")||value.contains("rob")||value.contains("take")||value.contains("collect")||value.contains("gather")||value.contains("steal"))
           &&(value.contains("nest")||value.contains("clutch"))
           &&(value.contains("egg")||value.contains("bird")||value.contains("fowl")||value.contains("duck")||value.contains("clutch"))
           &&!(value.contains("hive")||value.contains("honey")||value.contains("beeswax")||value.contains("bees")||value.contains("hornet")||value.contains("wasp"))) return Intent.RAID_NEST;
        if((value.contains("raid")||value.contains("harvest")||value.contains("smoke")||value.contains("rob")||value.contains("take")||value.contains("collect")||value.contains("gather"))&&(value.contains("hive")||value.contains("nest")||value.contains("honey")||value.contains("beeswax")||value.contains("bees")||value.contains("hornet"))) return Intent.RAID_HIVE;
        if((value.contains("collect")||value.contains("gather")||value.contains("catch")||value.contains("dig")||value.contains("pick")||value.contains("forage")||value.contains("harvest"))&&(value.contains("bait")||value.contains("insect")||value.contains("silk")||value.contains("cocoon")||value.contains("silkworm")||word(value,"ant")||word(value,"ants")||value.contains("chitin")||value.contains("shellfish")||word(value,"mussel")||value.contains("mussels")||word(value,"snail")||value.contains("snails")||word(value,"clam")||value.contains("clams")||value.contains("caddis")||value.contains("grasshopper")||value.contains("cricket")||value.contains("earthworm")||word(value,"worm")||word(value,"worms")||value.contains("spider")||word(value,"grub")||word(value,"grubs")||value.contains("larva"))) return Intent.COLLECT_INSECTS;
        // Felling needs a felling verb — bare "log" is not one. "split the oak log into
        // planks" is log *processing*, and the two-axis matcher claims it (split_planks);
        // only text that resolves to no process is heard as an attempt to fell (#17).
        // Coppicing cuts rods from living stools rather than felling the tree — a distinct woodland craft (#204).
        // Pruning and trimming are coppicing by the words a person actually uses (#37). `coppice the hazel` and
        // `pollard` worked — both terms of art — while `prune the branches` and `trim the branches` reached
        // nothing, and the refusal for the working phrasing is already exactly right ("there is no wood here to
        // coppice"). Gated on the wood so that trimming a wick, a hoof or a hide stays with its own work.
        if(value.contains("coppice")||value.contains("cut rods")||value.contains("cut the rods")||value.contains("pollard")
           ||((value.contains("prune")||value.contains("trim")||value.contains("cut back"))
              &&(value.contains("branch")||value.contains("bough")||value.contains("hazel")||value.contains("willow")
                 ||value.contains("coppice")||value.contains("the tree")||value.contains("the shrub")))
           // A willow's branches are cut from the living tree (#879). The rule further down sent "gather willow
           // branches" to the plant gatherer, which excludes trees by design, so on ground where the willow stands
           // it answered "the wrong ground for it" and the catalogued willow_branch was taken by no act at all.
           // Coppicing is the act that cuts withies from a named willow stand (#906), with the blade and rest it
           // already asks for. Bark stays with bark-stripping, and a sentence that is a process keeps its process.
           // AND COPPICING IS CUTTING LIVE STEMS SO THEY GROW BACK (#1018). A sentence about DEAD willow
           // branches is firewood gathering: nothing regrows from a dead limb, and the player who said
           // "cut small dead willow branches with the stone knife" was asking for fuel, not for withies.
           ||(value.contains("willow")&&!value.contains("bark")&&!value.contains("bast")
              &&!word(value,"dead")&&!value.contains("deadwood")&&!word(value,"dry")&&!word(value,"fallen")
              &&(value.contains("branch")||value.contains("bough")||value.contains("withy")||value.contains("withies")
                 ||word(value,"rod")||word(value,"rods")||word(value,"pole")||word(value,"poles")||value.contains("wand"))
              &&(value.contains("gather")||value.contains("collect")||value.contains("forage")||value.contains("harvest")
                 ||word(value,"cut")||value.contains("get ")||value.contains("fetch ")||value.contains("take some"))
              &&!items.actionMatchesProcess(action))) return Intent.COPPICE;
        if((value.contains("fell")||value.contains("cut down")||value.contains("chop down")||value.contains("drop the tree"))&&(value.contains("tree")||value.contains("oak")||value.contains("birch")||value.contains("pine")||value.contains("ash")||value.contains("willow")||value.contains("maple")||value.contains("hazel")||value.contains("spruce")||value.contains("juniper"))&&!items.actionMatchesProcess(action)) return Intent.FELL_TREE;
        // Plant a tree seed to establish or restore a stand (#200/#204) — the counter-play to felling/clear-cutting.
        // A plant/sow/replant verb with a seed or tree noun; placed before GATHER_PLANT (which also matches
        // "acorn"/"sapling") so "plant an acorn" sows rather than forages — the distinguisher is the verb.
        // Till a seedbed (#165) — break/turn open ground before sowing. "till" whole-word (not "still"/"until"/"tiller").
        // Produce a tamed animal gives (#52/#79/#106): milking, gathering eggs, taking a fleece. Checked before the
        // gather intents so "collect the eggs" is husbandry rather than foraging the ground for them.
        // 'milk' must be whole-word: milkweed is a fibre plant that belongs to GATHER_PLANT, and a substring match
        // stole it. Wool is deliberately NOT a trigger noun either — "weave wool cloth" is weaving, not shearing —
        // so a fleece is asked for by the act (shear) or the thing taken (fleece).
        // 'milk' must be whole-word: milkweed is a fibre plant belonging to GATHER_PLANT, and a substring match stole
        // it. Wool is not a trigger noun — "weave wool cloth" is weaving — and a bare 'fleece' is not either, since
        // rinsing a fleece is washing it, not taking it off an animal. So a fleece needs a taking verb.
        // "wool" is what a keeper calls a fleece once it is off the animal (#106), and the rule knew only
        // "fleece": `shear the sheep` worked and `take the wool` reached nothing, over the same mechanism.
        // AND MILK IS A NOUN AS WELL AS A VERB (#962). Goat milk is in the FOOD catalogue, and because
        // `milk` here is a trigger wherever it appears, BOTH `drink the goat milk` and `eat the goat milk`
        // were answered "you have nothing to milk into" -- so a food the game can produce could not be
        // consumed by any sentence at all. A catalogue token, and the plainest kind.
        //
        // The grammar settles it rather than a list: in a MILKING sentence `milk` is the verb and comes
        // first, and in a DRINKING one a consumption verb comes before it. `milk the goat and drink it`
        // is still milking, which is right, because that is the order the words are in.
        if((word(value,"milk") && !saidBeforeMilking(value))||value.contains("shear")
           ||((value.contains("fleece")||word(value,"wool"))&&(value.contains("take")||value.contains("clip")||value.contains("cut")||value.contains("pull")))
           ||((value.contains("collect")||value.contains("gather")||value.contains("take")||value.contains("check"))
              &&(word(value,"egg")||word(value,"eggs")))) return Intent.TAKE_ANIMAL_YIELD;
        // Tending a sick beast (#106/#108). Needs BOTH a tending verb and an animal, so it cannot steal
        // "tend the crop" from WEED_CROP or "bind the wound" from TREAT_WOUND — the nouns keep them apart.
        // How the stock ARE (#106). wildlife_bond keeps hunger, thirst, fatigue and sickness on every tamed beast,
        // the tick moves all four, and haulage, breeding and yield are each gated on them — and the plainest
        // question a keeper asks reached nothing: "how is the goat", "is the goat sick", "check on the animals".
        // Worse, "water the animals" was answered "none of your draft beasts is hungry", which is an answer about
        // appetite to a question about thirst.
        //
        // Placed before tending, grooming and feeding, and sharing their one species vocabulary. It takes the
        // ASKING and the watering; the three acts below keep their verbs, so "tend the goat" still tends and
        // "feed the goat" still feeds. Thirst falls by place and by structure rather than by a bucket, so the
        // honest answer to watering is what the animals' water depends on — which is what this says.
        // PARING A FOOT (#106, V414) — the last model gap on that ticket, and it runs AHEAD of both the welfare
        // reading and grooming, because a sentence that names a FOOT is the more specific claim. "see to the
        // goat's feet" went to CHECK_STOCK on the first try: that rule owns a generic "see to the", which is
        // right for "see to the goats" and wrong the moment a foot is named. And routing this to GROOM_ANIMAL is
        // exactly the lie the ticket warned about for four comments — it would report that the COAT came up clean
        // when the keeper had asked about a hoof.
        //
        // Named locals, one claim each, as every rule in this file now is. The foot words are specific enough to
        // stand alone — nothing else in this world has a hoof — but the verbs are not: "trim" belongs to a wick,
        // a hide and a coppice stool as well, so it is held to a FOOT. (The coppice rule already carries the
        // other side of that bargain: its own comment says it is gated on the wood "so that trimming a wick, a
        // hoof or a hide stays with its own work".)
        boolean theFoot = value.contains("hoof")||value.contains("hooves")||value.contains("hoofs")
            ||value.contains("feet")||value.contains("foot");
        boolean paringWork = value.contains("pare")||value.contains("paring")||value.contains("trim")
            ||value.contains("rasp")||value.contains("clip")||value.contains("file down")
            ||value.contains("see to")||value.contains("sort out")||value.contains("do the");
        // A FOOT ON AN ANIMAL, not the player's own. "my feet are sore" is the body's business and SENSE_BODY
        // owns it; so is "warm my feet". Held to a beast, or to a hoof, which only an animal has.
        boolean someoneElsesFoot = namesABeast(value)||value.contains("hoof")||value.contains("hooves")
            ||value.contains("hoofs");
        if(theFoot && paringWork && someoneElsesFoot
           && !value.contains("my foot")&&!value.contains("my feet")&&!value.contains("own feet"))
            return Intent.PARE_HOOVES;
        // TAKING THE STOCK TO WATER OR TO GRASS (#106). The model for this already works and only the player had
        // no way into it: thirst and hunger both fall by WHERE THE KEEPER STANDS — the ticks read the bond's
        // chronicle_id, not the animal — so a kept herd already goes where its keeper goes. What reached nothing
        // was the saying of it: "take the stock to water", "drive the herd to the stream", "move the animals to
        // fresh grass" and "take the goats to grass" all reached nothing, while "water the stock" answered with
        // what their water depends on. The game could DESCRIBE the watering and not do it.
        //
        // So it is a MOVE, and the ground names the bearing exactly as it does for a crossing or a climb. The
        // rule wants a verb of taking, a word for the stock AND a destination — a drive is only a drive if it has
        // somewhere to go. "bring the herd in" names no destination and still reaches nothing; housing stock is
        // the stall and pen work, not this.
        //
        // Placed ahead of CHECK_STOCK because that one answers on "the goats" alone, and ahead of FEED_ANIMAL
        // because "put the animals out to graze" is a drive and not a feeding.
        if(drivingStock(value)) return Intent.MOVE;
        // Two named locals for the welfare gate below, because that gate is already four clauses deep and the
        // last five precedence faults in this file were all one-line conditions.
        // word() because "lame" sits inside FLAME, LAMELLA and LAMELLAR, and this rule only needs the ailment.
        // Measured: `fan the flame`, `blow on the flame`, `the flame is low` and `how is the flame` were every
        // one of them answered "You keep no tamed animals, and there is nothing of yours to look over" — a
        // Chronicle tending their fire was handed a livestock report. So were `lamellar armour` and `lace the
        // lamellae`, which is how this was found: they are assemble_lamellar_armor's and cut_lamellae's OWN
        // advertised keywords, and the recipes were unreachable by their own names. The line directly below
        // already reached for word() because "fit" sits inside PROFIT and OUTFIT; this one had not.
        boolean husbandryOnlyAilment = word(value,"lame")||word(value,"limping")||word(value,"limps");
        // "is the ox fit" asks after the animal's condition and reached nothing — the welfare words knew "how
        // is", "what state" and "are they well" and not the plainest one a keeper uses. Held OFF any sentence
        // that names draught gear, because "does the harness fit" is a question about the strap and the haulage
        // reading answers it; the two rules share one gear vocabulary so they cannot drift apart on which is
        // which (#106). word() because "fit" sits inside PROFIT, OUTFIT and BENEFIT.
        boolean askingIfInCondition = (word(value,"fit")||value.contains("in condition")
            ||value.contains("out of condition")) && !namesDraughtGear(value);
        boolean aboutTheirOwnBody = value.contains(" my ")||value.startsWith("my ")||value.contains("am i")
            ||value.contains("i am")||value.contains("my own");
        // WHAT THE KEEPER SAYS ABOUT THEIR STOCK (#37). #783 built the statement frame for the player's own
        // body — "I am hungry", "I am tired" — and #37 recorded the keeper's half as still open, leaving it to
        // #106, which has since closed without it. Measured on a booted world: `the goats are thirsty` and
        // `the goat is sick` reach this reading (THIRSTY and SICK are in the frame below), while
        //
        //     the goat is hungry        -> nothing at all
        //     my goat is starving      -> nothing at all
        //     the ox is tired          -> nothing at all
        //     the animals need water   -> nothing at all
        //
        // every one of which is a real, maintained number this reading already reports — draft_hunger,
        // draft_fatigue, draft_thirst — and three of the four are the plainest words a keeper would use.
        //
        // Reported rather than acted on, as the body statements are: the acts keep their own verbs below, so
        // `feed the goat` still feeds and `water the stock` still takes them to water. The report answers a
        // want with the want AND what it depends on, which is the half the keeper can do something about.
        boolean keeperSaysOfTheirStock = word(value,"hungry")||word(value,"starving")||word(value,"famished")
            ||word(value,"underfed")||word(value,"tired")||word(value,"weary")||value.contains("worn out")
            ||value.contains("need water")||value.contains("needs water")||value.contains("want water")
            ||value.contains("wants water")||value.contains("need feeding")||value.contains("needs feeding")
            ||value.contains("need fodder")||value.contains("needs fodder");
        if((value.contains("how is")||value.contains("how are")||value.contains("how do the")||value.contains("check on")
            ||value.contains("check over")||value.contains("look over")||value.contains("look in on")||value.contains("see to the")
            ||value.contains("are they well")||value.contains("are they all right")||value.contains("what state")
            ||value.contains("do they need")||value.contains("what do they need")||value.contains("sick")||value.contains("ailing")
            ||value.contains("limping")||value.contains("lame")||value.contains("off its feed")||value.contains("off their feed")
            ||askingIfInCondition
            ||value.contains("thirsty")||keeperSaysOfTheirStock
            ||value.contains("water the")||value.contains("give the")&&value.contains("water")
            ||value.contains("check the")&&(value.contains(" over")||value.contains("for tick"))
            // ...AND THE PLAINEST CHECK A KEEPER MAKES (#37). Measured against a real keeper standing beside
            // nine tamed bighorn sheep, which is the only way this family can be measured at all — these rules
            // consult keepsAnyStock(), so a sweep over a Chronicle with no animals proves nothing:
            //
            //   check on the stock   -> "The bighorn sheep, 9 of them, are in good order"
            //   look over the stock  -> the same
            //   see to the stock     -> the same
            //   check the stock      -> NOTHING AT ALL
            //   check the herd       -> NOTHING AT ALL
            //   check the flock      -> NOTHING AT ALL
            //   count the stock      -> MEASURE, "nothing by that name is here to count"
            //
            // The subject half was never the problem: `herd`, `flock` and `stock` are all in KEPT_STOCK_WORDS,
            // so namesABeast already said yes to every one of those sentences. It was the VERB list, which had
            // `check on`, `check over` and `look over` but no plain `check the` — the same shape as #854's herbs
            // and #856's pen gate, where one phrasing in a family reached the act and its neighbours did not.
            //
            // `count the stock` is the worse of them, because it was ANSWERED: a keeper with nine sheep was
            // told nothing by that name was there to count, which is a true sentence about the wrong thing.
            //
            // GATED ON ACTUALLY KEEPING SOMETHING, which is what settles the one genuinely ambiguous word here.
            // "Stock" is camp stores as readily as livestock, so the herd claims the sentence only when there IS
            // a herd. Verified by releasing the bond, exactly as #856's gate was checked: "check the stock",
            // "check the herd" and "check the flock" reach nothing again and "count the stock" goes back to
            // MEASURE, so this arm contributes nothing to a Chronicle who keeps no animals.
            //
            // AND THAT FALLBACK IS TO NOTHING, NOT TO THE CAMP STOCKTAKE — measured, because it would have been
            // easy to write the comfortable version. The camp reading does not take "check the stock" either.
            // Whether it should is a separate question about the STORES and this does not answer it; what this
            // gate promises is only that the sentence is left exactly where it was for anyone without a herd.
            ||checkingOnTheirStock(value)
            // ...and what a beast can be HELD with (#106). animal_restraint works by being CARRIED and no
            // sentence could reach it, so these are answered with what you have for it and what it does. There
            // is no restrained state in this world and an invented one would change nothing and claim it had.
            ||value.contains("tether")||value.contains("hobble")||value.contains("halter")||value.contains("tie up")
            ||value.contains("restrain")||value.contains("lead the")||value.contains("catch the")||value.contains("hold the")
            ||value.contains("shut the")||value.contains("shut in")||value.contains("keep hold of")
            // TAKING STOCK OF THE STOCK (#37). The camp stocktake owned the phrase and, through a precedence
            // fault, owned it without its animal exclusions — so "take stock of the animals" answered with an
            // account of the lean-to. Fixing that made the sentence reach nothing, which is better and still not
            // right: this is the reading that walks the herd.
            //
            // It demands a REAL animal word and not the subject gate below, because that gate counts the bare
            // word "stock" — which every one of these sentences contains, camp or herd. "take stock of the camp"
            // must keep falling through, and does.
            ||((value.contains("take stock")||value.contains("taking stock")||value.contains("stocktake"))
               &&(value.contains("animal")||value.contains("beast")||value.contains("the herd")
                  ||value.contains("the flock")||value.contains("livestock")||items.namesAKeptAnimal(value))))
           // The subject is normally a beast NAMED, but two words carry it on their own (#106, V414): in this
           // world nothing limps and nothing goes lame except a kept animal, and a keeper standing beside their
           // goat says "is he limping" rather than naming the species twice. Found by measurement — `is the goat
           // lame` routed and `is he limping` reached nothing, which is the pronoun half of the same sentence.
           //
           // GUARDED AGAINST THE PLAYER'S OWN LEG, because that is the one thing it could wrongly claim: "my leg
           // is lame" is the body's business and answering it with a stock report would be face 6 exactly. The
           // Chronicle's own hurts belong to TREAT_WOUND and the body reading, which keep them.
           &&(namesABeast(value) || (husbandryOnlyAilment && !aboutTheirOwnBody))
           // The acts keep their own verbs. Asking after a beast is not tending, grooming, feeding or milking one.
           &&!value.contains("tend")&&!value.contains("treat")&&!value.contains("groom")&&!value.contains("curry")
           &&!value.contains("feed the")&&!word(value,"milk")&&!value.contains("shear")
           // ...and TURNING THEM OUT or SHUTTING THEM IN, which became acts in V450. Without this,
           // "shut the beasts in" was answered with a report on their health — a question the keeper did not
           // ask, in place of the act they did.
           &&!turningStockOut(value)&&!shuttingStockIn(value)
           // ...and BUILDING something is the assembly matcher's, never a question about the stock. A sick
           // animal shelter is a thing a keeper raises, and "sick" plus "animal" is all this rule needed to
           // steal all three of its own keywords — which noJavaIntentShadowsAnAssemblysOwnKeywords caught.
           &&!value.contains("build")&&!value.contains("raise")&&!value.contains("put up")
           &&!value.contains("make ")&&!value.contains("construct")&&!value.contains("erect")
           // ...and a sentence that IS an assembly's own keyword belongs to the assembly matcher, verb or no
           // verb. The bare "sick animal shelter" is the NAME of a thing a keeper raises, and no list of
           // building words would have caught it. Asked of the matcher, so that every assembly added after this
           // one is protected too — which a hand-kept list could never promise.
           &&!namesAnAssembly(value)) return Intent.CHECK_STOCK;
        // WHAT A KEEPER KEEPS (#37/#99). The welfare rule above answers "how are they", and its answer already
        // names every kind and what each one wants — but it is reached only by a sentence that NAMES a beast or
        // an ailment, so the plainest inventory question a keeper has reached nothing at all:
        //
        //   what do I keep            -> UNKNOWN
        //   how many geese do I keep  -> MEASURE, "You look over what you carry, but nothing by that name is here"
        //
        // The second is the worse of the two: a question about the flock answered by counting carried items.
        // JUDGE_RAISING is not the home for it either — that is "what can be BUILT here", raise as in raise a
        // roof. So these phrasings join the stock report, which is what they were always asking for.
        //
        // GUARDED AGAINST THE STOREROOM, which is the one thing "keep" could wrongly claim: "what do I keep in
        // the basket" is a question about storage and belongs to the container rules. A kept-stock word carries
        // the other phrasings on its own, and `keepsAnyStock` keeps all of them off a Chronicle who keeps
        // nothing, so a lone traveller asking what they keep is not answered about livestock they have not got.
        boolean asksWhatIsKept =
            ((value.contains("what do i keep") || value.contains("what am i keeping"))
                && !value.contains(" in ") && !value.contains(" inside "))
            || value.contains("what animals do i") || value.contains("what stock do i")
            || value.contains("what livestock do i") || value.contains("what beasts do i")
            || (value.contains("how many") && namesABeast(value));
        if (asksWhatIsKept && !namesAnAssembly(value) && items.keepsAnyStock()) return Intent.CHECK_STOCK;
        // The dressing verbs belong here too (#106): tendSickAnimal works a poultice, an infusion or a dried herb
        // bundle into an ailing beast, which is exactly what "bandage the goat" and "put a poultice on the ewe"
        // ask for, and both reached nothing. Gated on the beast as everything in this block is, so "bind the
        // wound" and "bandage my arm" stay TREAT_WOUND — the noun is the whole of the difference.
        if((value.contains("tend")||value.contains("treat")||value.contains("doctor")||value.contains("physic")||value.contains("dose")||value.contains("nurse")
            ||value.contains("bandage")||value.contains("poultice")||value.contains("salve")||value.contains("dress the")||value.contains("bind the"))
           &&namesABeast(value)) return Intent.TEND_ANIMAL;
        // A BED IS THREE THINGS (#37): somewhere to sleep, ground for a crop, and litter for an animal. Two of
        // the three had rules; the animal's had none, so "bed down the stock" fell all the way through to
        // classifyLegacy's SLEEP:
        //
        //   bed down the stock    ->  SLEEP
        //   bed down the animals  ->  SLEEP
        //
        // The keeper who settled their animals for the night went to sleep THEMSELVES — hours of game time gone
        // and the stock still unbedded. "bed down" on its own IS sleeping ("I'll bed down here") and stays so;
        // the noun is the whole of the difference, exactly as it is for `bandage the goat` above.
        //
        // The stock-house words are held as WORDS and not substrings, because "pen" sits inside OPEN and HAPPEN
        // and "fold" inside FOLDABLE — the same lesson that had `build a stable` asking for a desk.
        boolean beddingWork = value.contains("bed down")||value.contains("bed the")||value.contains("bedding");
        boolean somewhereStockAreKept = word(value,"stall")||word(value,"stalls")||word(value,"byre")
            ||word(value,"sty")||word(value,"coop")||word(value,"fold")||word(value,"stable")
            ||word(value,"stables")||word(value,"pen")||word(value,"pens");
        if(beddingWork&&(namesABeast(value)||somewhereStockAreKept)) return Intent.TEND_ANIMAL;
        // Combing out a coat (#106). Kept apart from TEND_ANIMAL by the verb: tending is for what ails a beast,
        // grooming is for the coat itself, and the two want different things in your hands. The coat, the mane and
        // the fleece are its own — a part of the animal rather than another name for it — so they are here.
        if((value.contains("groom")||value.contains("curry")||word(value,"brush")||word(value,"comb")||value.contains("brushing")||value.contains("combing"))
           &&(namesABeast(value)||value.contains("coat")||value.contains("mane")||value.contains("fleece"))) return Intent.GROOM_ANIMAL;
        // "give the goat some hay" and "put hay in the trough" are feeding (#106), and reached nothing: the rule
        // knew the verb "feed" and not the act of handing fodder over. The fodder chain was whole all along —
        // grass grows, drying it yields the bundle, and THIS is the rule that consumes it — so the words for its
        // last step belong here. Placed after the asking rule, so "give the goat water" still answers about
        // thirst rather than shaking out a bundle of dry grass at it.
        if((value.contains("feed")||value.contains("forage")||value.contains("graze")||value.contains("water the")
            ||((value.contains("give")||value.contains("put out")||value.contains("put ")||value.contains("set out")
                ||value.contains("fill"))&&(word(value,"hay")||value.contains("fodder")||value.contains("dry grass")
                ||value.contains("dried grass"))))
           &&namesABeast(value)) return Intent.FEED_ANIMAL;
        // ...and the same with no animal named, because a trough and a hay rack are only ever for stock: "put
        // hay in the trough" and "put out fodder" name the vessel instead of the beast, which is how a keeper
        // talks. Nothing else in this world holds fodder.
        if((word(value,"hay")||value.contains("fodder"))
           &&(value.contains("give")||value.contains("put out")||value.contains("set out")||value.contains("fill")
              ||value.contains("in the trough")||value.contains("the rack")||value.contains("the manger"))
           &&!value.contains("make ")&&!value.contains("cut ")&&!value.contains("dry ")&&!value.contains("cure ")
           &&!value.contains("build")&&!value.contains("store")) return Intent.FEED_ANIMAL;
        if(value.contains("clear")&&(value.contains("land")||value.contains("forest")||value.contains("brush")||value.contains("woods")||value.contains("woodland")||value.contains("trees")||value.contains("arable")||value.contains("for a field")||value.contains("for planting")||value.contains("ground for"))) return Intent.CLEAR_LAND;
        // Carry water to a growing stand (#37/#165). FEED_ANIMAL above already claims "water the" — but only
        // together with an animal noun, so a plot, a row or a seedling cannot be mistaken for a thirsty ox. Gated on
        // a crop noun for the same reason in the other direction.
        if((word(value,"water")||value.contains("irrigate")||value.contains("douse")||value.contains("damp down"))
           &&(value.contains("crop")||value.contains("field")||value.contains("seedling")||value.contains("seedbed")||value.contains("the plot")||value.contains("my plot")||value.contains("the rows")||value.contains("the row")||value.contains("the grain")||value.contains("my grain")||value.contains("barley")||value.contains("emmer")||value.contains("wheat")||value.contains("the stand"))
           &&!value.contains("animal")&&!value.contains("beast")&&!value.contains("stock")&&!value.contains("the herd")
           &&!items.namesAKeptAnimal(value)) return Intent.WATER_CROP;
        // Drive the birds off a standing crop (#37/#165). The harvest prose has always blamed them for a late
        // stand; this is the answer to it. "scare"/"chase"/"drive off" plus the birds, on a crop.
        if((value.contains("scare")||value.contains("chase")||value.contains("drive off")||value.contains("drive away")
            ||value.contains("shoo")||value.contains("frighten")||(value.contains("keep")&&value.contains(" off")))
           &&(value.contains("bird")||value.contains("crow")||value.contains("rook")||value.contains("sparrow")||value.contains("starling")||value.contains("pigeon"))
           &&((value.contains("crop")||value.contains("field")||value.contains("seedling")||value.contains("seedbed")||value.contains("the plot")||value.contains("my plot")||value.contains("the rows")||value.contains("the row")||value.contains("the grain")||value.contains("my grain")||value.contains("barley")||value.contains("emmer")||value.contains("wheat")||value.contains("the stand"))||value.contains("harvest")||value.contains("the heads"))) return Intent.SCARE_BIRDS;
        if(value.contains("pull the weeds")||value.contains("pull up the weeds")||value.contains("hoe between")
           ||value.contains("thin the seedling")||value.contains("thin out the")||value.contains("mulch the")) return Intent.WEED_CROP;
        if((word(value,"weed")||value.contains("tend")||value.contains("hoe the row")||value.contains("hoe the crop"))&&(value.contains("crop")||value.contains("field")||value.contains("stand")||value.contains("grain")||value.contains("seedbed")||value.contains("row")||value.contains("plot"))) return Intent.WEED_CROP;
        // TILLAGE, in pieces (#37). The condition had grown to one line of five nested groups, and threading a new
        // clause into it displaced the `earth sheltered` exclusion so that "work on the earth sheltered hut" became
        // breaking ground — which the routing regression caught at once, and which no reader would have. The same
        // lesson the repair rule taught an hour earlier: a condition this long is got right in pieces.
        boolean breakingGround = value.contains("break")||value.contains("turn")||value.contains("work")
            ||value.contains("prepare")||value.contains("hoe");
        boolean someGroundToBreak = value.contains("ground")||value.contains("soil")||value.contains("seedbed")
            ||value.contains("seed bed")||word(value,"earth")||value.contains("field")
            // The plot and the bed are what a person calls the ground they are breaking: "hoe the plot" and
            // "dig the bed over" reached nothing while "hoe the ground" worked.
            ||value.contains("the plot")||value.contains("the bed");
        // "dig the bed over" and "make a seedbed". "dig" is kept out of the GATHERING verbs because "dig a root
        // cellar" names a real root — but beside a bed or a plot it is plainly tillage, and so is making one.
        boolean diggingABed = (value.contains("dig")||value.contains("make"))
            &&(value.contains("seedbed")||value.contains("seed bed")||value.contains("the bed over")
               ||value.contains("over the bed")||value.contains("the plot over")
               // ...or a bed the sentence SAYS is for something growing. "dig a bed for the crop" reached
               // nothing: the phrasings above are all about turning an existing bed over, and none of them
               // covers digging a new one for a named purpose (#37).
               ||(word(value,"bed")&&(value.contains("crop")||value.contains("grain")||value.contains("vegetable")
                                      ||value.contains("seed")||value.contains("sow")||value.contains("plant"))))
            &&!namesAnAssembly(value);
        boolean notAnEarthHouse = !value.contains("earth sheltered")&&!value.contains("earth-sheltered");
        // AND NOT A BUILD THAT HAPPENS TO NAME EARTH (#37). The exclusion above names ONE such build, and
        // the catalogue holds others: `work on the earth oven` was answered "breaking ground wants a tool —
        // a digging stick or a shovel", tillage, while an earth oven stood half-built on that very ground
        // with its next stage waiting. Measured live while building V442's reading, which had just said
        // what the oven wanted. A named assembly settles it the way it settles the seedbed clause below:
        // if the sentence names a thing being built, the words are about that thing.
        boolean notABuildOfItsOwn = !namesAnAssembly(value);
        // Insects, grubs and worms are a grub hunt, not a seedbed — the ground and the verb are tillage's, the
        // object is not (#37, V401).
        boolean notAGrubHunt = !value.contains("insect")&&!value.contains("grub")&&!value.contains("worm")&&!value.contains("bait");
        if((word(value,"till")||value.contains("plough")||value.contains("plow")
            ||(breakingGround&&someGroundToBreak&&notABuildOfItsOwn)||diggingABed)
           &&notAnEarthHouse&&notAGrubHunt) return Intent.TILL_GROUND;
        // Sow a grain crop (#162 agriculture) — before PLANT_TREE, which also claims "sow"+"seed": a crop needs
        // grain/cereal/field context, so tree-planting ("sow an acorn", "plant a sapling") still falls through to it.
        if((word(value,"sow")||value.contains("broadcast")||value.contains("plant"))&&(value.contains("grain")||value.contains("crop")||value.contains("cereal")||value.contains("wheat")||value.contains("barley")||value.contains("emmer")||value.contains("the field"))) return Intent.SOW;
        // Reap a ripe crop (#162) — "reap" stands alone; "harvest"/"bring in" need crop/field context so butchery
        // ("harvest the carcass") is untouched.
        // "harvest the grain" (#37). Reaping answered to "reap", to "the crop" and to "the field", and to nothing
        // a person would call the thing actually standing in the field. There is one crop in the world and it is
        // grain, so a Chronicle who sowed it and came back for it was told nothing at all.
        //
        // Scoped to "the grain" and "my grain", with the article doing real work: "harvest the wild grain" does
        // NOT contain "the grain" and still reaches GATHER_PLANT, which is right -- foraging wild grain off the
        // ground is not reaping a stand you sowed, and taking that phrase would have broken foraging to fix
        // farming. When a second crop exists this wants reading the ground rather than a literal, the way #79
        // replaced the kept-animal list with the catalogue.
        if(word(value,"reap")||((value.contains("harvest")||value.contains("bring in")||value.contains("cut ")||value.contains("get in"))
           // ...and by the NAME of what is standing there (#37). "harvest the barley" reached nothing while
           // "reap the grain" worked, because the rule knew "the grain" and not the grain's own name.
           &&(value.contains("crop")||value.contains("the field")||value.contains("the grain")||value.contains("my grain")||value.contains("the harvest")
              ||value.contains("barley")||value.contains("emmer")||value.contains("wheat")||value.contains("the ears")||value.contains("the stand")))
           ||value.contains("gather the ears")||value.contains("bring in the harvest")) return Intent.HARVEST_CROP;
        // The verbs a gather is actually asked for with (#37). Each family had grown its own three or four, so
        // "gather reeds" worked and "cut reeds" — the verb you hold a blade to do — reached nothing, and "pick
        // stones" reached nothing while "pick mushrooms" worked. One clause for all of them, or they drift again.
        //
        // Held out deliberately: "take" and "get", which mean a dozen other things and already reach a take of
        // what lies here; "grab", which reaches PICK_UP and should; and "crop", which is the noun for a sown
        // stand and would turn "crop the watercress" into watering a field. Felling and coppicing claim "cut
        // down" and "cut rods" above, so those stay theirs.
        // AND NOT WHEN THE SENTENCE IS ABOUT EATING WHAT WAS ALREADY GATHERED (#1003). One guard here rather
        // than on each of the gather rules, because they all read this boolean.
        boolean gatherVerb = !consumptionGovernsOverGathering(value) && (value.contains("gather")||value.contains("collect")||value.contains("forage")
            ||value.contains("harvest")||value.contains("take all")||value.contains("gather up")
            ||value.contains("dig up")
            // "get dry grass" reached nothing while "gather dry grass" worked — and "get" is the commonest verb
            // in English for fetching a thing. Safe here because gatherVerb only decides anything once a plant,
            // stone or mineral is NAMED beside it: "get water" and "get a fire going" name neither and keep
            // their own rules, which the replay holds.
            ||value.contains("get ")||value.contains("pick up some")||value.contains("fetch ")
            // "crop" as the VERB — to cut something back — which "crop the watercress" means and the crop-as-a-
            // FIELD rules above do not. Held to the transitive form so "the crop is dry" and "harvest the crop"
            // are untouched: those are the field, and they are answered before this.
            ||value.contains("crop the ")||value.contains("crop some ")
            ||cutsPicksOrPulls(value));
        // A tree named in the singular (#37). The nouns had "a tree" and "trees" but nothing for "an apple
        // tree", which contains neither. plantTree grows oak from an acorn and pine from a pine nut and nothing
        // else, and its refusal says so -- which is a far better answer to a Chronicle asking for an apple tree
        // than prose about failing to make something, because it names what CAN be put in the ground.
        // HOW THE CROP STANDS (#37/#164/#165/#166). Seven things decide what a harvest gives — a tilled seedbed,
        // the soil's fertility, whether animals grazed it, whether it was weeded, whether dry ground was watered,
        // what is working the flowers, and how long past ripe it stood — and harvestCrop weighs every one of them
        // while a player could learn NONE of them until the grain was in. The information arrived exactly one
        // moment after it could have been used, which is the "world knew and would not say" defect at its most
        // expensive. `how is the crop`, `is the barley ready`, `when can I harvest`, `is the soil any good`,
        // `is the plot worn out` and `is anything growing` all reached nothing.
        //
        // It also takes the fallow questions, because the ground mending itself IS the answer to them: fertility
        // climbs with every day nothing is taken off, faster on a floodplain, faster again beside a manure pit.
        // And "how long until harvest" off MEASURE, which answered "you pace it out and reckon by eye" and gave
        // no figure, while crop_stand holds the sowing date and the maturity in days.
        // AND IN THE PLURAL, which was the only form that failed (#37). "how is the crop" was matched as a
        // literal string, so the singular worked and `how are the crops` — which is how a person with a field
        // says it — reached nothing at all. Same shape as the gear reading's own plural defect, one table over.
        if(value.contains("how are the crop")||value.contains("how are my crop")||value.contains("how do the crop")
           ||value.contains("how are things in the field")||value.contains("how is the crop coming")
           ||value.contains("how is the crop")||value.contains("how is the field")||value.contains("how is the plot")

           ||value.contains("how is the ground")||value.contains("how does the crop")
           ||value.contains("is anything growing")||value.contains("what did i sow")||value.contains("what is sown")
           ||value.contains("is the soil")||value.contains("how is the soil")||value.contains("plot worn")
           ||value.contains("soil worn")||value.contains("ground worn")||value.contains("grow anything")
           ||value.contains("until harvest")||value.contains("when can i harvest")||value.contains("when is it ripe")
           ||((value.contains("ready")||value.contains("ripe"))&&(value.contains("crop")||value.contains("barley")
              ||value.contains("emmer")||value.contains("grain")||value.contains("wheat")||value.contains("the stand")))
           ||value.contains("let the ground rest")||value.contains("let it rest")||value.contains("leave it fallow")
           ||value.contains("lie fallow")||value.contains("leave the ground")||value.contains("manure the")
           ||value.contains("spread muck")||value.contains("dung the")) return Intent.CHECK_CROP;
        // A seed is a crop seed or a tree seed and the word is the same (#37). PLANT_TREE claims the bare "seed"
        // and answered "gather acorns under an oak, or pine nuts from the cones" to a keeper holding a handful of
        // grain. No wording settles it; what they are CARRYING does — the same move the taming gate makes.
        if((value.contains("plant")||value.contains("sow")||value.contains("put in")||value.contains("put the seed")||value.contains("put some seed"))&&value.contains("seed")
           &&!value.contains("acorn")&&!value.contains("pine")&&!value.contains("sapling")&&!word(value,"tree")
           &&!value.contains("oak")&&!value.contains("birch")&&!value.contains("willow")
           &&items.carriesFieldSeed()) return Intent.SOW;
        if((value.contains("plant")||value.contains("sow")||value.contains("replant"))&&(value.contains("acorn")||value.contains("pine nut")||value.contains("pine_nut")||value.contains("seed")||value.contains("sapling")||value.contains("seedling")||value.contains("a tree")||word(value,"tree")||value.contains("an oak")||value.contains("a pine")||value.contains("some trees")||value.contains("trees"))) return Intent.PLANT_TREE;
        if((gatherVerb||value.contains("reap"))&&(value.contains("mushroom")||value.contains("fungi")||value.contains("herb")||value.contains("plant")||value.contains("berries")||value.contains("flower")||value.contains("leaf")||value.contains("root")||value.contains("nettle")||value.contains("yarrow")||value.contains("comfrey")||value.contains("mint")||value.contains("dandelion")||value.contains("garlic")||value.contains("burdock")||value.contains("watercress")||value.contains("cattail")||value.contains("reed")||value.contains("bulrush")||items.namesSomethingThatGrows(value)||value.contains("chanterelle")||value.contains("porcini")||value.contains("oyster")||value.contains("polypore")||value.contains("lion")||value.contains("hazel rod")||value.contains("hazel")&&value.contains("rod")||value.contains("pine resin")||value.contains("maple sap")||value.contains("rose hip")||value.contains("elderberry")||value.contains("hawthorn")||value.contains("juniper berry")||value.contains("vine")||value.contains("sapling")||value.contains("straw")||value.contains("young tree")||value.contains("meadow grass")||value.contains("milkweed")||value.contains("flax")||value.contains("hemp")||value.contains("acorn")||value.contains("hazelnut")||(word(value,"shed")&&value.contains("bark"))||value.contains("walnut")||value.contains("chestnut")||value.contains("pine nut")||value.contains("wild onion")||value.contains("wild grain")||value.contains("grain head")||value.contains("rhizome")||value.contains("chamomile")||value.contains("pine needle")||value.contains("wild rice")||value.contains("morel")||value.contains("crab apple")||value.contains("sloe")||value.contains("bilberry")||value.contains("bramble")||value.contains("fatwood")||value.contains("big leaf")||value.contains("broad leaf")||value.contains("dry grass")||value.contains("flexible root")||value.contains("bast"))&&!value.contains("fiber")&&!value.contains("plant fibre")&&(!value.contains("bark")||word(value,"shed"))
           // AND NOT WHEN FRESH WOOD IS WHAT WAS ASKED FOR (#1064). `cut a green branch from a sapling` and
           // `cut the straight sapling into short green branches` both name the sapling, so this claimed
           // them and answered by gathering a WHOLE SAPLING — the source instead of the part, and an
           // acquisition instead of the work. cut_green_branches (V499) is the act, and it reads the
           // sapling out of the pack rather than off the ground.
           &&!namesFreshWoodRatherThanDeadWood(value)) return Intent.GATHER_PLANT;
        // A CLAY POT IS A VESSEL AND NOT A CLAY BANK (#1010). "collect water in the clay pot" named its
        // container and was answered by digging: "collect" is a gathering verb and "clay" was enough. The
        // water is what is being collected, and a sentence that says so is about the water.
        if(value.contains("clay")&&!(value.contains("water")&&(value.contains("collect")||value.contains("fill")||value.contains("fetch")||value.contains("draw")||value.contains("scoop up")))
           &&(gatherVerb||value.contains("dig")||value.contains("find")||value.contains("get")||value.contains("scoop"))) return Intent.GATHER_CLAY;
        if(value.contains("slab")&&(gatherVerb||value.contains("split")||value.contains("pry")||value.contains("make")||value.contains("get")||value.contains("quarry")||value.contains("shape")||value.contains("break"))) return Intent.GATHER_STONE_SLAB;
        // Everyday hand-gathered stock (#68 gather aliases): the specific gathers used to accept only gather/
        // collect; forage/harvest/take-all/gather-up now reach them too. A named material takes precedence over
        // a generic "gather".
        // THE VERB MUST GOVERN THE MATERIAL, not merely share a sentence with it (#897, #889).
        //
        // These asked two questions at once — is there a gathering word anywhere, and is the material named
        // anywhere — and a long, well-written command answers yes to both by accident. "I lash three short
        // pieces CUT from a single dry branch with one bundle of plant FIBER into a low triangular cup
        // stand" was read as a request to gather fibre and went off and gathered some, because "cut" is a
        // gathering verb and "fiber" is a material. The player was describing what they were building out of
        // the fibre they already had.
        //
        // So the verb has to stand before the material with nothing between them but the words that decorate
        // a noun. "gather plant fiber", "cut long dry grass" and "pick a few more berries" all pass; a verb
        // that belongs to some other noun nine words away does not.
        // AND THE PLAIN REQUEST, EITHER SPELLING (#1005). gatheringGoverns wants the noun close behind the
        // verb, so "gather plant fibres FOR TYING A SHELTER TOGETHER" fell past it — and past the plant rule,
        // which now excludes both spellings — and reached nothing at all. Naming plant fibre is enough.
        if(gatherVerb&&(gatheringGoverns(value,"fiber","fibre")
                        ||((value.startsWith("gather")||value.startsWith("collect")||value.startsWith("forage"))
                           &&(value.contains("plant fiber")||value.contains("plant fibre"))))) return Intent.GATHER_FIBER;
        if(gatherVerb&&gatheringGoverns(value,"branch","branches","stick","sticks","deadwood","firewood","kindling")
           &&!namesFreshWoodRatherThanDeadWood(value)) return Intent.GATHER_BRANCHES;   // #1064
        // AND TAKING DEAD WOOD IS TAKING FIREWOOD, whatever tree it is named after (#1018). "cut small dead
        // willow branches with the stone knife" reached COPPICE — which is cutting LIVE stems so they grow
        // back, and nothing regrows from a dead limb — and once that was corrected it reached nothing at
        // all, because the tree's name sits between the verb and the noun. The wood being dead is the whole
        // point of the sentence, so that is what it is read by rather than by a list of tree names.
        //
        // THE CUTTING VERBS READ HERE TOO (#1018, reopened) — as defence, NOT as the cause. I first assumed
        // the reopened sentence was missing this rule because gatherVerb holds gather/collect/forage/harvest/
        // get and not "cut". Measured: it reached GATHER_BRANCHES either way, so the routing was never the
        // defect and the refusal was (see the handler). Kept all the same, because `chop`, `saw`, `snap` and
        // `lop` are plain ways to ask for firewood and none of them was read.
        //
        // Local to this rule: gatherVerb is read by a dozen others and widening it there would move the defect.
        boolean takesDeadWood = gatherVerb || word(value,"cut")||word(value,"chop")||word(value,"saw")
            ||word(value,"snap")||word(value,"break")||word(value,"trim")||word(value,"prune")||word(value,"lop");
        if(takesDeadWood&&(value.contains("deadwood")
            ||((word(value,"dead")||word(value,"dry")||word(value,"fallen")||value.contains("wind-broken"))
               &&(value.contains("branch")||value.contains("branches")||word(value,"wood")
                  ||word(value,"limb")||word(value,"limbs")||word(value,"stick")||word(value,"sticks"))))) return Intent.GATHER_BRANCHES;
        if(gatherVerb&&gatheringGoverns(value,"berry","berries")) return Intent.GATHER_BERRIES;
        if(gatherVerb&&gatheringGoverns(value,"stone","stones","rock","rocks","pebble","pebbles")&&!value.contains("slab")&&!items.actionMatchesProcess(action)) return Intent.GATHER_STONE;
        // WASH is BODY washing (#32) — scoped to the self so "wash the sediment / rinse the fleece / pan the
        // gravel" (#68 material prep) falls through to the process catalogue instead of being heard as bathing.
        if(value.contains("wash the blood")||value.contains("wash blood")||value.contains("rinse the blood")
           ||value.contains("bathe")||value.contains("take a bath")||value.contains("have a bath")||value.contains("clean myself")||value.contains("wash myself")||value.contains("wash up")||value.contains("wash my ")||value.contains("wash off")||((value.contains("wash")||value.contains("rinse"))&&(value.contains("hands")||value.contains("face")||value.contains("body")||value.contains("skin")||value.contains("in the stream")||value.contains("in the river")||value.contains("in the water")))) return Intent.WASH;
        // Body-care against the environment (#66): warm/dry/cool/shelter/stretch. Scoped so they read as body
        // acts, not material processing ("dry the herbs" is a PROCESS; "dry off" is warming the body).
        // Stretching a HIDE is leatherwork, not a body loosening its limbs (#37): "stretch the hide" was a
        // process keyword that this took first.
        if((value.contains("stretch")&&!value.contains("hide")&&!value.contains("skin")&&!value.contains("pelt"))||value.contains("loosen my")||value.contains("loosen up")||value.contains("work the stiffness")||value.contains("limber up")) return Intent.STRETCH;
        // Camp upkeep (#71): laying a bed off the ground, and tending the whole site. make_bed is gated on
        // bedding nouns (not "bed down", which is sleeping) and excludes the raised-platform assembly phrase.
        //
        // HELD AS THE WORD "bed" rather than the literals "a bed"/"the bed" (#37). Those two caught the plainest
        // phrasings and nothing else, so an adjective broke it outright:
        //
        //   make a comfortable bed  ->  nothing     (there is no "a bed" in "a comfortable bed")
        //   soften the bed          ->  nothing     (no verb of ours)
        //   freshen the bedding     ->  nothing     (likewise)
        //   put down a bed of bracken -> DROP       (the noun matched; "put down" is not a making verb, so the
        //                                            drop rule took it and the bed was never made)
        //
        // Safe to widen because the OTHER two senses of the word are both settled before this line: the animal's
        // litter by the bedding rule above, and the crop's ground by TILL_GROUND, whose own "the bed" clause runs
        // earlier. So "prepare the bed" is still tillage and "make a seedbed" is still tillage; by the time a
        // sentence reaches here, a bed is a thing you sleep on.
        if((value.contains("make")||value.contains("prepare")||value.contains("lay")||value.contains("build")||value.contains("gather")||value.contains("arrange")
            ||value.contains("soften")||value.contains("freshen")||value.contains("put down")||value.contains("spread")||value.contains("strew"))
           &&(value.contains("bedding")||word(value,"bed")||word(value,"beds")||value.contains("sleeping mat")||value.contains("bed of")||value.contains("pallet"))&&!value.contains("platform")
           // ...and a sentence that is an assembly's OWN keyword belongs to the assembly matcher. Widening this
           // rule to the bare word immediately swallowed `build a sand filter bed` — a staged water structure —
           // which the standing routing test caught at once. Asked of the matcher rather than excluded by name,
           // so every assembly added after this one is protected too; the same guard CHECK_STOCK and the tillage
           // rule already use (#513).
           //
           // THE CATALOGUE ALSO CALLS THINGS BEDS, and the guard above is null-safe and therefore INERT in the
           // DB-free unit test — a guard that only works in production is not a guard. So the collisions are
           // audited and named as well. Every keyword in assembly_definition and material_process holding the
           // whole word bed/beds/bedding:
           //
           //   raised_bed_platform  "bed platform", "raised bed platform"   already excluded by "platform"
           //   sand_filter_bed      "build a sand filter bed", "dig a ..."  a staged water structure
           //   lay_mortared_course  "bed the stone"                         carries no making verb, so safe
           //   mix_mortar           "bedding mortar"                        but "prepare bedding mortar" would
           //                                                                have come here
           //
           // The first was already safe and the third needs nothing; the other two are named. The standing
           // routing test caught the filter bed the moment the widening landed, which is the system working.
           &&!value.contains("filter bed")&&!value.contains("mortar")) return Intent.MAKE_BED;
        // A perimeter trip-line alarm (#126/#127): a line strung low with anything that clatters, so nothing
        // crosses into the camp unheard. Distinctive nouns ('alarm', 'trip-line', a 'warning'/'noise' line) own
        // the intent; placed before MAINTAIN_CAMP so "protect the camp with a trip-line alarm" rigs one.
        if(value.contains("alarm")||value.contains("trip-line")||value.contains("trip line")||value.contains("tripline")||((value.contains("warning")||value.contains("noise"))&&value.contains("line"))) return Intent.BUILD_ALARM;
        // A perimeter fence (#127) — a barrier a predator must breach, not merely a warning. word("fence") avoids
        // the "defence"/"offence" substring trap; a build verb or a perimeter phrase confirms the intent. Placed
        // before MAINTAIN_CAMP so "fence the camp" rigs a barrier rather than tidying the site.
        // A PEN IS A PEN — EXCEPT WHEN THE PLAYER NAMES A JOB THE CATALOGUE HAS A STRUCTURE FOR (#108).
        //
        // BUILD_PEN raises a real ring of posts and rails, and for `build a pig pen`, `build a paddock` or
        // `build an exercise paddock` that is the right answer: a generic enclosure is genuinely what those are,
        // and `build a calving pen` is deliberately left here too.
        //
        // But a QUARANTINE pen that does not isolate and a BOAR pen that does not separate are failures, not
        // approximations — the player named the job and got a plain ring of rails. The catalogue already holds
        // both: sick_animal_shelter carries isolates_sick and answers to "quarantine shelter";
        // bull_isolation_yard carries separates_dangerous and answers to "boar yard". So those three words step
        // aside and let the matcher reach them.
        //
        // Narrow on purpose. A bare "isolation" is NOT in this list: no assembly holds "isolation pen" as a
        // keyword, so deferring on it would turn a working generic pen into UNKNOWN — a worse answer than the
        // approximate one. Every word here was checked to have a structure that actually matches.
        // AND "pen the" IS NOT A BUILD VERB (#37/#99). It sat in the list below beside build, raise and erect,
        // so the plainest thing a keeper says about a pen they already have was read as raising another one:
        //
        //   pen the goats in  ->  BUILD_PEN, "A pen wants a ring of stout posts — eight sound branches…"
        //
        // To pen an animal is to put it IN the pen. Nobody says "pen the goats" meaning "construct a pen"; they
        // say "build a pen". Every BUILD_PEN phrase the suite holds carries a real build verb — build a pen, a
        // pig pen, a paddock, an exercise paddock, a calving pen, make a goat pen — and not one of them needs
        // this, so it goes and the sentence falls through to BRING_IN_STOCK, which since #840 can hear a keeper
        // name their own animals.
        //
        // It was also unsafe on its own terms: "pen the" is a substring of "o-pen the" and "shar-pen the", so
        // `open the pen` — the gate, not a construction — carried both halves of this rule and answered with a
        // ring of posts. The whole-word `pen` test saved every sentence except the ones that genuinely name a
        // pen, which is exactly where it did the damage.
        boolean namesAPenningJobOfItsOwn = value.contains("quarantine")||word(value,"boar")||word(value,"bull");
        if((word(value,"pen")||word(value,"pens")||word(value,"paddock")||word(value,"corral")||value.contains("animal enclosure")||value.contains("livestock enclosure"))&&!namesAPenningJobOfItsOwn&&(value.contains("build")||value.contains("raise")||value.contains("set up")||value.contains("put up")||value.contains("make")||value.contains("construct")||value.contains("erect"))) return Intent.BUILD_PEN;
        if(!value.contains("rail fence")&&(word(value,"fence")||word(value,"fences")||value.contains("palisade")||value.contains("stockade"))&&(value.contains("build")||value.contains("raise")||value.contains("set up")||value.contains("put up")||value.contains("weave")||value.contains("erect")||value.contains("make")||value.contains("construct")||value.contains("throw up")||value.contains("fence off")||value.contains("fence the")||value.contains("fence around")||value.contains("around the camp")||value.contains("around the perimeter"))) return Intent.BUILD_FENCE;
        // A raised lookout (#127) — a lashed pole stand a Chronicle climbs to see past the near treeline, extending
        // the boundary scout a chunk further. The lookout noun plus a build verb; placed before MAINTAIN_CAMP and
        // before the SCOUT rule's bare "look" never catches it (it needs "for danger"/"for a way out").
        if((value.contains("lookout")||value.contains("look-out")||value.contains("watch post")||value.contains("watchtower")||value.contains("watch tower")||value.contains("watch platform")||value.contains("watch stand")||value.contains("vantage point")||value.contains("observation post"))&&(value.contains("build")||value.contains("raise")||value.contains("set up")||value.contains("put up")||value.contains("make")||value.contains("construct")||value.contains("erect")||value.contains("lash"))) return Intent.BUILD_LOOKOUT;
        // A covered fuel rack (#127) — a roofed stand that keeps kindling and firewood dry so a fire will light
        // even in the rain. A rack noun with a build verb, or the plain intent to keep the fuel/wood dry.
        if(((value.contains("fuel rack")||value.contains("wood rack")||value.contains("firewood rack")||value.contains("log rack")||value.contains("kindling rack")||value.contains("woodshed")||value.contains("wood shelter"))&&(value.contains("build")||value.contains("raise")||value.contains("make")||value.contains("set up")||value.contains("put up")||value.contains("construct")||value.contains("erect")))
           ||((value.contains("keep")||value.contains("store")||value.contains("stack")||value.contains("shelter"))&&(value.contains("firewood")||value.contains("kindling")||value.contains("the fuel")||value.contains("the wood"))&&(value.contains("dry")||value.contains("out of the rain")||value.contains("out of the wet")||value.contains("off the ground")))) return Intent.BUILD_FUEL_RACK;
        // A camp latrine / refuse pit (#127/#218) — a screened pit dug well away from the living space that keeps
        // filth off the ground you live on. Distinctive sanitation nouns with a dig/build verb.
        if((value.contains("latrine")||value.contains("privy")||value.contains("cesspit")||value.contains("cess pit")||value.contains("refuse pit")||value.contains("waste pit")||value.contains("rubbish pit")||value.contains("toilet pit")||value.contains("midden"))&&(value.contains("dig")||value.contains("build")||value.contains("make")||value.contains("raise")||value.contains("set up")||value.contains("put up")||value.contains("construct")||value.contains("screen"))) return Intent.BUILD_LATRINE;
        // A camp tool shed (#207 heritage) — a walled, roofed store where tools and made stock are kept to hand and
        // out of the weather, so fabrication and repair no longer begin with hunting for them. Distinctive shed
        // nouns with a build verb; placed before MAINTAIN_CAMP so "build a tool shed" raises one rather than tidying
        // the site, and it needs no "store the wood dry" phrase (that stays with the fuel rack).
        if((value.contains("tool shed")||value.contains("tool-shed")||value.contains("tool store")||value.contains("tool hut")||value.contains("toolshed")||value.contains("storage shed")||value.contains("store shed")||value.contains("storage hut"))&&(value.contains("build")||value.contains("raise")||value.contains("make")||value.contains("set up")||value.contains("put up")||value.contains("construct")||value.contains("erect")||value.contains("re-roof")||value.contains("re-lay"))) return Intent.BUILD_TOOL_SHED;
        // A roof smoke-vent (#219): a hole cut through a shelter's roof to let the hearth-smoke out. Placed before the
        // material-process fallback so "cut a smoke hole" is a build, not stolen by the bare-"smoke" food-smoking
        // processes. A concrete build intent dispatches ahead of the process match, so no actionMatchesProcess gate
        // is needed here.
        if(((value.contains("smoke")&&(value.contains("vent")||value.contains("hole")||value.contains("louvre")||value.contains("louver")))||value.contains("smokehole")||value.contains("roof vent"))
           &&(value.contains("cut")||value.contains("build")||value.contains("make")||value.contains("open")||value.contains("raise")||value.contains("set")||value.contains("put")||value.contains("construct")||value.contains("re-daub")||value.contains("redaub"))) return Intent.BUILD_SMOKE_VENT;
        // A camp resource store (#207 heritage STORAGE_AREA) — a covered stockpile pen where a Chronicle sets down
        // what they bring in, so a fresh kill goes to the larder instead of riding on the body through predator
        // ground. Distinctive store nouns with a build verb; the bare "cache"/"stockpile" of the STORE intent is
        // deliberately NOT used here (those stow an item into a container), so no collision — placed before
        // MAINTAIN_CAMP so "build a storage area" raises one rather than tidying the site.
        if((value.contains("storage area")||value.contains("store area")||value.contains("storage pen")||value.contains("storehouse")||value.contains("store house")||value.contains("resource store")||value.contains("supply store")||value.contains("storage platform"))&&(value.contains("build")||value.contains("raise")||value.contains("make")||value.contains("set up")||value.contains("put up")||value.contains("construct")||value.contains("erect")||value.contains("re-roof")||value.contains("re-lay"))) return Intent.BUILD_STORAGE_AREA;
        // Restore disturbed ground (#207/#213) — the counter-play to the disturbance a Chronicle causes: clear the
        // churned earth and replant so the land grows quiet, and the wildlife return, sooner. A restore/replant
        // verb tied to the land, or a distinctive heal-the-land phrase.
        if(((value.contains("restore")||value.contains("replant")||value.contains("rehabilitat")||value.contains("make good"))&&(value.contains("land")||value.contains("ground")||value.contains("habitat")||value.contains("wild")||value.contains("forest")||value.contains("range")||value.contains("earth")||value.contains("here")||value.contains("this place")))||value.contains("let the land heal")||value.contains("let the ground recover")||value.contains("heal the land")||value.contains("mend the ground")||value.contains("mend the land")) return Intent.RESTORE_HABITAT;
        // Asking what food you have and how long it will keep (#37). Every one of these reached nothing while
        // the spoilage subsystem underneath had five tiers, a clock per object and an illness for getting it
        // wrong. Anchored on the QUESTION words, so that "smoke the meat" and "salt the fish" — which are how
        // you act on the answer — keep their own processes.
        if (value.contains("food store")||value.contains("food stock")||value.contains("check my food")
            ||value.contains("check the food")||value.contains("look at my food")||value.contains("what food")
            ||value.contains("how much food")||value.contains("check my supplies")||value.contains("check my stores")
            ||value.contains("take stock of the food")||value.contains("take stock of my food")
            ||value.contains("how long will the food")||value.contains("how long the food")
            ||value.contains("is anything going off")||value.contains("anything gone off")
            ||value.contains("will the meat keep")||value.contains("will it keep")
            ||value.contains("is the meat still good")||value.contains("still good to eat")
            ||value.contains("what have i got to eat")||value.contains("have i anything to eat")
            ||value.contains("go through the food")
            // THE KEEPING QUESTION, FOR THE WORDS A PERSON USES (#37). foodStocktake already answers all of this
            // exactly — per lot it reports the tier it keeps on and the span left in it ("(cooked) with two days
            // left in it"), says "gone over and not safe" for what is past, and warns "they will sicken you if
            // you try". The whole preservation subsystem is wired, RAW through SALTED, and the phrasings above
            // reached it only for "the food", "the meat" and "it":
            //
            //   will it keep           -> answered          will this keep        -> nothing
            //   is the meat still good -> answered          is this still good    -> nothing
            //   anything gone off      -> answered          has this gone off     -> nothing
            //                                               is the meat spoiled   -> nothing ("spoil" was
            //                                                                       nowhere in the rule at all)
            //   how long will the food -> answered          how long will this keep -> MEASURE, which answered
            //                                                 about the DARK: "it is too dark to see the fine
            //                                                 of it" — a wrong answer, not a missing one
            //
            // SPOILING WORDS NEED NO SUBJECT: nothing else in this world goes off, spoils or turns rancid. The
            // keeping and "still good" forms carry their demonstrative in full — "will this keep", never a bare
            // "still good" — because the camp reading owns "is the shelter still good" and the gear reading owns
            // "is my knife still good", and this rule runs before both of them.
            ||value.contains("gone off")||value.contains("spoil")||value.contains("rotten")
            ||value.contains("rancid")||value.contains("past eating")||value.contains("turned bad")
            ||value.contains("will this keep")||value.contains("will these keep")||value.contains("does this keep")
            ||value.contains("is this still good")||value.contains("are these still good")
            ||value.contains("how many days of food")||value.contains("run out of food")) return Intent.TAKE_STOCK_OF_FOOD;
        // Which way a kind of ground lies (#37). The movement axis swept at 26 of 42 sentences reaching nothing,
        // and this was among them though every piece of the answer sits in world_chunk: the neighbouring biomes,
        // their elevations, and the grid offsets that say which way each one lies. planTravel only knows places
        // the Chronicle has NAMED, so a KIND of ground could be asked for and never found.
        //
        // Gated on the sentence naming one of those kinds, which is what keeps it clear of READ_THE_SKY's "which
        // way is north" below — a bearing on the sun is not a bearing on the country. It also takes "how far is
        // the river" from MEASURE, which answered "you pace it out and reckon by eye" and then gave no figure at
        // all: a reckoning announced and not delivered.
        // "NEARBY" IS NOT A QUESTION (#988). Every other trigger in this rule is an interrogative — "which
        // way", "what direction", "where is the", "how far is" — and two were plain adjectives sitting in the
        // same list. So an eight-paragraph plan whose FIRST line was
        //
        //   "Remain still briefly and listen carefully to the surrounding environment for animal movement,
        //    running water, unusual sounds, or signs of nearby threats."
        //
        // was answered with a bearing on the country, because "nearby" met "water" and that was enough. Every
        // shorter form of the same request reached LISTEN correctly; it was the describing tail that stole it.
        //
        // The same shape as the nine sentences in #990-#1011: a word in a descriptive clause claimed the
        // sentence before the verb the player actually used was read. The verb here was LISTEN, and listening
        // wants no light, which is also why the step was then refused for darkness.
        //
        // So the weak locators must be ASKED. Both forms the suite already holds carry an asking word — "is
        // there open ground near here", "any marsh nearby" — so this narrows the rule to what it meant.
        boolean askedTheWay = value.contains("which way")||value.contains("what direction")||value.contains("which direction")
            ||value.contains("where is the")||value.contains("where are the")||value.contains("how far is")
            ||value.contains("how far to");
        boolean askedWhatIsNear = (value.contains("near here")||value.contains("nearby"))
            &&(value.contains("is there")||value.contains("are there")||word(value,"any")
               ||word(value,"what")||word(value,"where")||word(value,"which")||word(value,"how"));
        if((askedTheWay||askedWhatIsNear)&&namesGroundAsked(value)) return Intent.WHICH_WAY;
        // What the sky is doing (#37, act fifteen). The hour, the month, the felt wind, the frost and whether
        // rain is in it are all simulated, and 22 of 35 phrasings about them reached nothing while "what is the
        // weather doing" answered well. world_weather.wind_speed_kph is the sharpest: a column the simulation
        // maintains, carried into BiomeClimate.Local as a wind FELT at this elevation, and unreachable by words.
        // FEEL already owns the season and the temperature, and IntentClassificationRegressionTest holds it to
        // them — "what time OF YEAR is it" is a season question and my "what time" took it. The hour and the
        // year are different questions and the guard was right to say so.
        // THE HOURS TO DARK, BY WHATEVER NAME (#37). This rule held the exact words "until dark" and nothing
        // else, and the length rule further down takes any other "how long" — so eight ways of asking the one
        // question were answered "you pace it out and reckon by eye", a question about the light answered by
        // pacing out the ground. Measured live, all eight: until nightfall, until dusk, until sundown, until
        // sunset, until dawn, until first light, until daylight, until it gets dark.
        //
        // The sky reading answers every one of them already — "the light has gone and the dark is full in,
        // first light is some 10 hours off" — so this is the one place the words were missing. The comment on
        // the length rule says it is safe because the time questions run earlier; that was true of "dark" alone.
        if((value.contains("what time")&&!value.contains("time of year"))||value.contains("how long until dark")||value.contains("until dark")
           ||value.contains("until nightfall")||value.contains("until dusk")||value.contains("until sundown")
           ||value.contains("until sunset")||value.contains("until dawn")||value.contains("until first light")
           ||value.contains("until daylight")||value.contains("until it gets dark")||value.contains("until light goes")
           ||value.contains("is it getting dark")
           // ...but NOT about the place you are standing in (#37). "is it dark in here", asked inside a cave
           // mouth at noon, was answered "The sun stands at its highest. You have about 8 hours of light left"
           // — a report on a sky the Chronicle cannot see from where they are, while the rock they are in is
           // dark at any hour. The sky keeps every form about the SKY; the light reading takes the ones about
           // HERE, and tooDarkForFineWork is what knows the difference.
           ||(value.contains("is it dark")&&!value.contains("in here")&&!value.contains("inside")&&!value.contains("in this"))
           ||value.contains("how high is the sun")
           ||value.contains("where is the sun")||value.contains("how much light")||value.contains("light is left")
           ||value.contains("what month")||value.contains("is it near winter")||value.contains("how near winter")
           ||value.contains("what is the wind")||value.contains("is the wind")||value.contains("how hard is the wind")
           ||value.contains("is it going to rain")||value.contains("will it rain")||value.contains("is there frost")
           // THE PLAINEST FORMS OF ALL, which reached NOTHING (#37). The rule knew "is it going to rain" and
           // "will it rain" — the forecast — and not one way of asking what the weather is DOING. Measured on a
           // booted world: six of eight plain weather questions answered "your hands find no purchase on it"
           // while weather_kind, wind_speed_kph and ambient_temperature_c sat on the row behind them.
           //
           // "out" and "outside" carry their weight here: `is it cold out` is the sky, and `I am cold` is the
           // body's own statement and must stay WARM_BODY — which is why no bare "cold" or "freezing" goes in
           // this list. This rule runs long before the body block, so a bare word would have taken it.
           ||value.contains("is it raining")||value.contains("is it snowing")||value.contains("is it hailing")
           ||value.contains("still raining")||value.contains("stopped raining")||value.contains("is it windy")
           ||value.contains("is it wet out")||value.contains("is it cold out")||value.contains("is it warm out")
           ||value.contains("doing outside")||value.contains("doing out there")||value.contains("weather turning")
           ||value.contains("will it freeze")||value.contains("read the sky")||value.contains("look at the sky")
           ||value.contains("what is the sky")||value.contains("which way is north")||value.contains("which way is south")||value.contains("take a bearing")) return Intent.READ_THE_SKY;
        // WHAT YOU HAVE BEGUN AND NOT FINISHED (#37). assembly_instance keeps every piece a Chronicle has
        // started, assembly_stage_completion keeps which stages are in it, assembly_stage keeps what the next
        // one wants — tool, fire, the span it must cure, the weather it cannot be worked in — and
        // construction_project keeps a raising at its percentage. None of it could be asked. Swept live:
        //
        //     what am I working on / what is unfinished / what jobs are half done -> nothing at all
        //     is the shelter finished / what is left to do on the shelter         -> nothing at all
        //     how far along is the lean-to  -> TAKE_STOCK_OF_CAMP, a list of what is already raised
        //     how far along is the hide     -> MEASURE, "you pace it out and reckon by eye"
        //     how is my shelter holding up  -> TAKE_STOCK_OF_GEAR, the clothes on your back
        //
        // The last three are the worse half: a question about a work in progress answered in the same even
        // voice with something else entirely.
        //
        // PLACED HERE ON PURPOSE. Below CHECK_FIRE, CHECK_CROP and CHECK_STOCK, so `is the fire ready` and the
        // ripeness questions keep the readings that already answer them; above the gear reading, which holds
        // the bare "how is my" and answered a question about a shelter with a list of clothes, and above the
        // camp reading, which holds "how far along" and answers it with what already stands.
        // WHAT YOU HAVE WORKED OUT FOR YOURSELF (#37/#99). chronicle_discovery was written in two places out of
        // five hundred processes, so the question had nothing to answer from and reached nothing either way:
        // `what have I discovered`, `what do I know how to make` and `what can I make` were all misses on a
        // booted world. Both halves are fixed together — the recording and the reading — because a reading of an
        // empty table would have been a true answer that is always "nothing".
        if (value.contains("what have i learned")||value.contains("what have i discovered")
            ||value.contains("what do i know how to make")||value.contains("what can i make")
            ||value.contains("what do i know how to do")||value.contains("what have i worked out")
            ||value.contains("what can i make now")||value.contains("what have i figured out"))
            return Intent.JUDGE_LEARNING;
        // WHAT COULD BE RAISED HERE (#37/#99). assembly_definition holds 110 verified builds, 8 of them gated
        // to particular ground, and each one's first stage declares exactly what it wants. All of it is read
        // when a keeper names a thing to build — and nothing could ask the question the other way round:
        // `what can I build here`, `what could I build here` and `what can be built here` were all misses on a
        // booted world, so the only way to find out what this ground would take was to guess a name and be
        // refused. Gated to the QUESTION forms, so every building verb still builds.
        if (value.contains("what can i build")||value.contains("what could i build")
            ||value.contains("what can be built")||value.contains("what could be built")
            ||value.contains("what can i raise here")||value.contains("what could i raise")
            ||value.contains("what is there to build")||value.contains("what could i put up"))
            return Intent.JUDGE_RAISING;
        // WHAT GROWS ON THIS GROUND (#37/#99). chunk_flora carries 1,440 rows — what grows where, how much of
        // it, and how much the patch can hold — and flora_definition says for each whether it wants a tool,
        // whether it is poisonous and how many days it takes to come back. The gathering acts read all of it.
        // The QUESTION reached nothing: `what grows here`, `what plants are here` and `what plants grow here`
        // were all misses on a booted world, while `forage around here` combed the ground and came back with
        // three dry twigs. A keeper could harvest a patch and never be told what was in it.
        if (value.contains("what grows here")||value.contains("what grows on this")
            ||value.contains("what plants are here")||value.contains("what plants grow")
            ||value.contains("what is growing here")||value.contains("whats growing here")
            ||value.contains("anything growing here")||value.contains("what is growing on this")
            ||value.contains("what can i pick here")||value.contains("what is there to pick"))
            return Intent.JUDGE_FLORA;
        if (asksWhatRemainsOfTheWork(value)) return Intent.JUDGE_WORK_IN_HAND;
        // IS THIS GROUND WORTH CAMPING ON (#37/#99). Everything the question wants is recorded: water on the
        // ground or a catchment standing on it, a tree stand to burn, a roof that encloses, the biome you would
        // be lying on, and the carnivores whose range this is. Every one of those is read by some act already
        // — and the question reached nothing. Measured live: `is this a good place to camp`, `is this a good
        // camp` and `good place to camp` were all misses, so a keeper could only learn it by spending the night.
        //
        // The reading REPORTS and does not advise: it says what is here and what is not, and the player decides.
        if (value.contains("good place to camp")||value.contains("good camp")||value.contains("good ground to camp")
            ||value.contains("camp here")&&(value.startsWith("should")||value.startsWith("can")||value.startsWith("is"))
            ||value.contains("good place to sleep")||value.contains("good place for a camp")
            ||value.contains("is this ground good")||value.contains("worth camping"))
            return Intent.JUDGE_CAMP_GROUND;
        // WHAT TOOLS YOU STILL WANT (#37/#99). Three tool classes gate two hundred works — CUTTING on 157
        // material processes, STRIKING on 34, AXE on 9, and more again on the assembly stages — and
        // tool_profile says exactly which items satisfy each. The gear reading answers what you HAVE; nothing
        // answered what you LACK, and `what tools do I need` reached nothing at all on a booted world. A keeper
        // could only find out one refusal at a time, each costing the walk to the work.
        //
        // Gated on a WANTING word, so `what tools do I have` and `check my tools` stay with the gear reading
        // they have always had.
        if ((value.contains("tool")||value.contains("tools"))
            &&(value.contains("do i need")||value.contains("do i want")||value.contains("am i missing")
               ||value.contains("do i lack")||value.contains("should i make")||value.contains("are missing")
               ||value.contains("would i need")))
            return Intent.JUDGE_TOOLS;
        // HOW UNSEEN YOU ARE (#37/#93). The ambush odds read a camouflage cloak, a set hide screen and a
        // scent-mask bundle, and a hidden trail keeps its own hours in chronicle.trail_hidden_at — and a keeper
        // could not ask any of it. `how close can I get`, `am I hidden` and `will they see me` all reached
        // nothing, so gear made expressly for not being seen was invisible in both senses.
        if (value.contains("how close can i get")||value.contains("am i hidden")||value.contains("will they see me")
            ||value.contains("will it see me")||value.contains("can they see me")||value.contains("am i out of sight")
            ||value.contains("how well am i hidden")||value.contains("am i well hidden")
            ||value.contains("can i get close")||value.contains("how near can i get"))
            return Intent.JUDGE_UNSEEN;
        // TURNING STOCK OUT, AND SHUTTING THEM IN (#37/V450). Everything about keeping stock read ONE thing —
        // whether a pen stood on the keeper's ground — so the trade-off a stock-keeper makes twice a day was
        // not the player's to make: a keeper who raised a byre had their beasts in it always, and one on open
        // grassland had them out always. `let the animals out` reached nothing at all.
        //
        // PLACED BELOW THE DRIVE, which already owns a destination. "take the stock to water", "turn the sheep
        // out to pasture" and "put the animals out to graze" are a DRIVE — the keeper walking them somewhere —
        // and takingTheStockToWaterOrGrass has held them to MOVE since #106. Hoisting these two rules above it
        // took `drive the herd out to grass` off the drive, which is a worse answer than the gap was: the herd
        // never went anywhere. What is left for these rules is the sentence with no destination in it, which is
        // exactly the state change: out on this ground, or in behind the wall on it.
        if (slaughteringStock(value)) return Intent.SLAUGHTER_STOCK;
        if (turningStockOut(value)) return Intent.TURN_OUT_STOCK;
        if (shuttingStockIn(value)) return Intent.BRING_IN_STOCK;
        // WHERE THERE IS TO GO (#37/#99). The last miss on the release-gate sweep: `where should I go` reached
        // nothing at all. The world knows the answer in three records it already keeps — chronicle_chunk_visit
        // (which ground you have stood on), chronicle_named_location (what you named and where it lies) and
        // world_chunk's own grid (what kind of country each way is) — and every one of them is read by some
        // other act: the travel, the bearing reading, the place reading.
        //
        // It REPORTS, and does not advise. "You should go north" is a judgement the game has no business
        // making; "to the north you have not been, and the marsh you named Fenwatch lies two days east" is the
        // same information with the choice left where it belongs.
        if (value.contains("where should i go")||value.contains("where do i go")
            ||value.contains("where to go")||value.contains("where could i go")
            ||value.contains("where can i go")||value.contains("which way should i go")
            ||value.contains("where have i not been")||value.contains("what is around here"))
            return Intent.JUDGE_WHERE_TO_GO;
        // ASKING WHETHER YOU NEED TO IS NOT DOING IT (#37/#99). This file already names the family further
        // down — "the most expensive member of this project's asking-is-not-doing family by a wide margin" —
        // but it had only the PAST tense: `did i sleep`, `i slept`, `am i rested`. The forward-looking half went
        // straight to the act, and for sleep that is a night of simulated time spent on a question:
        //
        //   do i need to sleep / should i sleep / is it time to sleep / can i sleep here  -> SLEEP, and it slept
        //   do i need to rest / should i rest                                             -> REST, an hour gone
        //   should i eat                                                                  -> EAT
        //   should i drink                                                                -> DRINK
        //   do i need to warm up                                                          -> WARM_BODY
        //
        // AND THE CODEBASE ALREADY DISAGREED WITH ITSELF ABOUT IT, which is what settles it: `do i need to eat`
        // and `do i need a drink` both answer with the body reading, while `should i eat` and `should i drink`
        // act. The intent was decided; only the coverage was partial.
        //
        // Whole sentence with a short tail, because `should i eat the death cap` is a question about a MUSHROOM
        // and belongs to the food reading. Placed above the comfort acts, the gear questions and
        // classifyLegacy's bare `sleep`, so none of them can see these forms.
        if (asksIfTheBodyNeeds(value)) return Intent.SENSE_BODY;
        // A QUESTION ABOUT A PART OF YOUR OWN BODY IS NOW ANSWERED (#37/#99).
        //
        // `asksAboutABodyPart` has existed since the gear rule was caught answering "how is my leg" with a list
        // of clothes — and it was used in exactly ONE place, as a negative guard, so the words were recognised,
        // the question was kept away from the wrong reading, and then nothing answered it. Its own comment says
        // why, and says it plainly: "IT STANDS ASIDE RATHER THAN ROUTING TO THE BODY READING… the body model
        // keeps no foot state, so there is no honest answer to route it to and inventing one would be the
        // opposite of this ticket's whole point."
        //
        // That reason is now gone. Every injury records WHERE it landed, read from the catalogue's own size
        // tier for an animal or from the prose the branch itself writes for a thrown stone, so the body reading
        // has something true to say about a leg. The decision it records was right while it held; it does not
        // hold any more.
        //
        // GATED AGAINST A BEAST'S LEG, because `asksAboutABodyPart` accepts a bare "how is the" prefix — so
        // "how is the goat's leg" matches it word for word. The keeper's reading sits a few hundred lines above
        // and claims that sentence first, but a rule that is only safe where it happens to stand is one edit
        // away from not being safe, so the guard is written here as well.
        if (asksAboutABodyPart(value) && !namesABeast(value)) return Intent.SENSE_BODY;
        // THE PLAINEST INVENTORY QUESTION THERE IS reached nothing (#37/#99). `what do i have`, `what have i
        // got`, `what's in my bag`, `check my inventory` — all UNKNOWN, while `what is in my pack` worked word
        // for word, and `look in my pack` fell through to OBSERVE and described the landscape. See
        // asksWhatYouHave for why these are whole sentences rather than more `contains`.
        if (asksWhatYouHave(value)) return Intent.TAKE_STOCK_OF_GEAR;
        // AND IN THE PLAINEST WORD FOR WHAT YOU HAVE ABOUT YOU (#988). See the frame for why this is not
        // six more literal sentences: the garment word reached NOTHING in any phrasing while `check my
        // belongings` worked, including #988's own reported step.
        if (asksForAStocktakeOfWhatYouHaveAboutYou(value)) return Intent.TAKE_STOCK_OF_GEAR;
        // What you are carrying and what state it is in (#37, act fifteen). condition_state, use_count and
        // quality_grade have been on every item since the table existed, and the LOAD is computed on every
        // action — and "how heavy is my pack" was answered "you have nothing by that name in hand to weigh".
        //
        // Gated away from the acts: mending is REPAIR_ITEM's, equipping is EQUIP's. These are the questions.
        if((value.contains("what am i carrying")||value.contains("what do i carry")||value.contains("check my tools")
            ||value.contains("check my gear")||value.contains("look over my gear")||value.contains("what tools do i have")
            ||value.contains("what gear do i have")||value.contains("is anything broken")||value.contains("anything need mending")
            ||value.contains("what needs mending")||value.contains("how worn")||value.contains("how is my")
            // WHAT YOU CAN STILL CARRY (#37/#99). The reading reports the load on every answer — "you are
            // travelling light" — and `how heavy is my pack` reached it while `how much can I carry` and
            // `can I carry all this` reached nothing. Same reading, the words people actually use.
            ||value.contains("how much can i carry")||value.contains("can i carry all")
            ||value.contains("how much more can i carry")||value.contains("am i overloaded")
            ||value.contains("is my pack too heavy")||value.contains("carrying too much")
            // THE GRAMMATICAL PLURAL, which was the only form that failed. "how is my" was matched as a literal
            // string, so `how is my boots` — which nobody says — was answered, and `how are my boots` was not.
            // Worse than a miss: `how are my mittens` reached the process matcher, which took the noun and
            // offered TO SEW A NEW MITTEN. A question about the state of gear you are wearing answered by making
            // another one, which is the fifth place this project has found that shape. Most worn gear is paired,
            // so the plural is the form a player naturally uses for exactly the items most likely to be worn out.
            //
            // GATED ON THE CATALOGUE, unlike its singular neighbour above, and the reason is a guard written
            // earlier in this ticket that this broke: `how are my feet` must stay UNKNOWN, because the player's
            // own feet have no state in the body model and answering about a shirt and two boots would be a
            // confident falsehood about the body. An unqualified plural catches every body part there is, so
            // these forms only fire when the sentence names something the Chronicle is actually carrying.
            ||((value.contains("how are my")||value.contains("how are the")
                ||value.contains("what state is my")||value.contains("what state are my")
                ||value.contains("what condition is my")||value.contains("what condition are my"))
               &&items.namesSomethingYouCarry(value))
            // The other ways of asking how a tool is standing up (#37). use_count and condition_state are on
            // every item and "how worn is the knife" reached them; "is the knife blunt", "how sharp is the axe",
            // "is the axe worn", "will this hold" and "how much use is left in it" all reached nothing.
            ||value.contains("blunt")||value.contains("how sharp")||value.contains("still sharp")
            // "how sharp" and "still sharp" were in, and the plainest form of the question was not: `is my
            // knife sharp` reached nothing. And `how long will my boots last` reached MEASURE, which answered
            // "You pace it out and reckon by eye" — a DISTANCE reckoning in answer to a question about wear,
            // while condition_state and use_count sit on every item and are what this reading reports.
            ||value.contains("is my knife sharp")||value.contains("is my axe sharp")||value.contains("is it sharp")
            ||value.contains("how long will my")||value.contains("how long will it last")
            ||value.contains("how much life")||value.contains("how much wear")||value.contains("much is left in")
            ||value.contains("will it hold")||value.contains("will this hold")||value.contains("how much use")
            ||value.contains("much use left")||value.contains("how is the knife")||value.contains("how is the axe")
            // ...and for ANYTHING THE CHRONICLE IS CARRYING, not four nouns (#37). condition_state and use_count
            // are on every item, and this clause asked for "worn" beside exactly `the axe`, `the knife`,
            // `the blade` or `my tool`. So "my shoe is worn" and "check my boots" reached nothing, though a shoe
            // is a tracked item with a condition like any other. Four nouns is a sample, not a vocabulary.
            // The catalogue is asked instead — the same fix minerals and stock already had.
            ||((value.contains("worn")||value.contains("check my")||value.contains("look at my")
                ||value.contains("in good order")||value.contains("any good left"))
               &&items.namesSomethingYouCarry(value))
            ||value.contains("am i carrying too much")||value.contains("how heavy is my")||value.contains("how much am i carrying")
            // ASKING ABOUT A WATERSKIN IS NOT MAKING ONE — the fourth time this project has found that shape,
            // after the lean-to question that built a hut, the trap question that set a trap, and the snare
            // question that worked a snare. "is my waterskin full" answered "Make a waterskin turns on a cutting
            // edge, and there is none within reach": the process matcher took the noun and offered to make the
            // thing being asked after.
            //
            // It goes here because this is the reading that walks what the Chronicle carries, and a waterskin is
            // carried. BE CLEAR WHAT THIS DOES AND DOES NOT ANSWER: there is no carried-water model anywhere in
            // the schema — hours_without_water on the body is the only water state there is — so this reports
            // the skin and its condition and CANNOT report how full it is. That is a true answer to a near
            // question rather than a false answer to the exact one, and the gap is recorded on #37. Inventing a
            // fill level here would have been the worse of the two by far.
            ||value.contains("waterskin full")||value.contains("water skin full")||value.contains("skin full")
            ||value.contains("how much water do i")||value.contains("how much water have i")
            ||value.contains("take stock of my gear")||value.contains("what is in my pack")||value.contains("still good")&&value.contains("my ")||value.contains("still sound"))
           // YOUR LEG IS NOT YOUR GEAR (#37/#99). This rule reads a bare `how is my`, so a question about the
           // Chronicle's own body was answered with a list of their clothes:
           //
           //   how is my leg / arm / foot / hand  ->  "Sound and to hand: everyday shirt, everyday trousers…"
           //
           // `my leg hurts` already reached TREAT_WOUND, so the statement worked and the question did not — the
           // same shape as #845's `what is in my pouch`, where a thing named but NOT the subject of the question
           // was read as the subject.
           //
           // IT STANDS ASIDE, and that is still right — but it is no longer the end of the sentence's journey.
           //
           // This note used to read: "there is no honest answer to route it to and inventing one would be the
           // opposite of this ticket's whole point", and that was true for as long as nothing recorded WHERE a
           // wound was. The body reading now has one: every injury records its part in the condition history,
           // read from the catalogue's own size tier for an animal or from the prose the branch itself writes
           // for a thrown stone, so `how is my leg` is answered by the body a few hundred lines above this.
           //
           // The guard stays exactly as it was. Standing aside is what stops a question about a leg being
           // answered with a list of clothes, and that is this rule's business whatever the body can now say.
           &&!asksAboutABodyPart(value)
           &&!value.contains("food")&&!value.contains("supplies")) return Intent.TAKE_STOCK_OF_GEAR;
        // Go round the camp and account for it (#37). Perception, not work. Placed before MAINTAIN_CAMP, which
        // claims the camp with a tidying verb — taking stock is not tidying, and must not be answered by sweeping.
        // "stock" is also the word for animals, so this needs the stocktaking PHRASE rather than the bare noun:
        // "water the stock" and "feed the stock" are somebody else's rule and stay that way.
        // IN PIECES, AND THE REASON IS A BUG THIS RULE WAS CARRYING (#37). It was written as
        //
        //     if( GROUP_A || GROUP_B && !animal && !beast && !herd && !flock && !namesAKeptAnimal )
        //
        // and in Java `&&` binds tighter than `||`, so every one of those exclusions applied to GROUP_B ALONE.
        // They were written for the whole rule. The half they never reached is the stocktaking half, so:
        //
        //   take stock of the animals  ->  TAKE_STOCK_OF_CAMP, an account of your lean-to
        //   take stock of the herd     ->  the same
        //   take stock of the goats    ->  the same
        //   is the animal sound        ->  correctly declined, which is what proved the split
        //
        // A keeper asking after their animals was told about their shelter, by a guard that was already there and
        // silently governed only one branch. This is the third precedence-or-paren fault found in this method, so
        // it goes the way the other two did: named locals, one claim each, and the exclusions applied once to the
        // whole of it where they cannot be read two ways.
        boolean takingStockOfTheCamp = value.contains("take stock")||value.contains("taking stock")||value.contains("stocktake")
            ||value.contains("what have i built")||value.contains("what have i made here")
            ||value.contains("what stands here")||value.contains("what is standing here")
            ||((value.contains("look over")||value.contains("go round")||value.contains("account for")||value.contains("survey"))
               &&(value.contains("camp")||value.contains("what i have built")||value.contains("my work")));
        // ...and asking whether what you built is still sound (#37), which is the same walk round the same
        // ground reading the same integrity_percent. "is the shelter sound" and "how is the shelter" reached
        // nothing, and "is the lean-to still good" was answered by STARTING TO BUILD ANOTHER ONE.
        boolean askingIfABuiltThingHolds =
            (value.contains("sound")||value.contains("still good")||value.contains("still standing")
             ||value.contains("still hold")||value.contains("in good repair")||value.contains("how is"))
            &&(value.contains("shelter")||value.contains("lean-to")||value.contains("lean to")
               ||value.contains("the hut")||value.contains("the roof")||value.contains("what i built")
               ||value.contains("the pen")||value.contains("the fence")||value.contains("the rack"));
        // Neither an animal nor the Chronicle themselves is the camp. The stock have their own reading and so
        // does the body; being told about a lean-to answers neither question.
        boolean notAboutAnAnimal = !value.contains("animal")&&!value.contains("beast")&&!value.contains("the herd")
            &&!value.contains("the flock")&&!items.namesAKeptAnimal(value);
        boolean notAboutMyself = !value.contains("myself")&&!value.contains("of me")&&!value.contains("with me");
        // MAKING CAMP IS NOT ONE ACT, so the honest answer is what the ground still wants (#37). `make camp`,
        // `set up camp` and `settle in for the night` all reached nothing, while `bed down for the night` slept.
        // There is no single camp-making work in this game — a camp is a fire, a shelter, a bed and a store, each
        // built separately — so rather than guess which one was meant, this walks the ground and names what is
        // and is not there: "there is nothing of yours on it — no shelter, no pit, no pen, nothing begun." That
        // is precisely the list somebody making camp needs, and it changes nothing while saying it.
        boolean settlingIn = value.contains("make camp")||value.contains("making camp")||value.contains("set up camp")
            ||value.contains("set up a camp")||value.contains("pitch camp")||value.contains("settle in for the night")
            ||value.contains("settle down for the night")||value.contains("what is in my camp")||value.contains("whats in my camp");
        if(((takingStockOfTheCamp||askingIfABuiltThingHolds||settlingIn))&&notAboutAnAnimal&&notAboutMyself)
            return Intent.TAKE_STOCK_OF_CAMP;
        // Asking WHETHER the water will let you over is a question, not a wade (#37). Placed before the
        // terrain-crossing rule, which turns "wade north" into movement: a question with a direction in it must
        // still be a question. Gated on a question shape AND water, so "wade north" itself is untouched.
        if((value.contains("can i cross")||value.contains("could i cross")||value.contains("is it safe to cross")
            ||value.contains("can i get across")||value.contains("can i wade")||value.contains("can i swim")
            ||value.contains("will it carry")||value.contains("is there a ford")||value.contains("crossable")
            ||((value.startsWith("can i")||value.startsWith("could i")||value.startsWith("is "))
               &&(value.contains("cross")||value.contains("wade")||value.contains("swim")||value.contains("ford"))))
           ) return Intent.JUDGE_CROSSING;
        // WHAT A THING TAKES, AND WHAT A MATERIAL IS FOR (#37). Every bill in this game is data — two tables
        // of it — and a Chronicle could not ask. Measured on a booted world:
        //
        //     what do I need for a basket  -> SENSE_BODY, "There is a hard pressure low in you…"
        //     what does a basket take      -> nothing
        //     what is clay good for        -> nothing
        //     what can I do with the clay  -> nothing
        //
        // The first is the worst wrong answer in this sweep: a question about materials answered with the state
        // of the player's bowels, in the same even voice as every true answer. It comes of "what do i need"
        // sitting inside the body block's frame, so this rule is deliberately ABOVE it.
        //
        // Not "what can I make here", which would be a menu of the catalogue: both forms here are about a thing
        // the player NAMED. The reading itself refuses honestly when it cannot find that thing.
        boolean askingWhatItTakes =
            value.contains("what do i need for")||value.contains("what do i need to make")
            ||value.contains("what does it take")||value.contains("what would it take")
            ||value.contains("what goes into")||value.contains("what is needed for")
            ||((value.contains("what does")||value.contains("what do"))&&value.contains(" take"))
            ||((value.contains("what is")||value.contains("what are"))&&value.contains("good for"))
            ||value.contains("what can i do with")||value.contains("what use is")
            ||value.contains("what is it for")||value.contains("what are they for");
        if (askingWhatItTakes) return Intent.JUDGE_MAKING;
        // WHETHER WHAT YOU ARE WEARING SUITS THE SKY (#37). The warmth model is finished and careful:
        // insulation_value per garment plus whatever THIS one has been lined with, summed and capped at 80% of
        // the cold kept out; water_resistance summed and capped at 60% of the rain shed; wind cut to a quarter
        // under cover and to a half behind a windbreak; and wet clothing insulating 1.6x worse, which is how
        // people actually die of cold in weather that is not itself lethal. Measured on a booted world, a
        // Chronicle could not ask any of it:
        //
        //     will these clothes keep me warm   -> nothing at all
        //     is my cloak keeping the rain off  -> nothing at all
        //     am I dressed for this weather     -> EQUIP: "You have nothing unequipped that can be worn"
        //
        // That last is a question answered by an act that found nothing to do, which is the shape this ticket
        // keeps turning up. Held to the WEARING vocabulary, and placed above the light reading so neither takes
        // the other's "warm": a question about a fire's warmth is the fire's, and `warm my hands` is the body's.
        // HELD TO THE CLOTHES, not to how the body feels — a boundary the suite already drew twice and my first
        // cut of this walked through. `will I be warm enough tonight` is SENSE_BODY because whether the night is
        // survivable is the body's own question, and `are my clothes wet` is SENSE_BODY because a soaked cloak
        // is how a body gets wet and wetness is what decides how fast it loses heat. Both are reasoned and both
        // are asserted, so this rule wants a sentence about the DRESSING or the KEEPING OFF, and yields every
        // form about warmth-as-felt and about wetness.
        boolean askingAboutWhatTheyWear =
            (value.contains("dressed for")||value.contains("dressed warm")||value.contains("dressed right")
             ||value.contains("keep me warm")||value.contains("keeps me warm")
             ||value.contains("keep the rain off")||value.contains("keeping the rain off")
             ||value.contains("enough clothes")||value.contains("clothes keep")||value.contains("clothing keep")
             ||value.contains("what should i wear"))
            && !value.contains("wet")
            && !value.contains("warm the")&&!value.contains("warm my")&&!value.contains("warm up the");
        if (askingAboutWhatTheyWear) return Intent.JUDGE_CLOTHING;
        // WHETHER YOU CAN SEE TO WORK (#37). consumePortableLight is a finished, careful rule — a firebrand,
        // then a resin torch, then a rushlight, then a candle, then a lamp burning fish oil or rendered tallow,
        // and a bare flame gutted by weather unless a stone lantern cover hoods it — and tooDarkForFineWork
        // knows that inside the rock is dark at noon. A Chronicle could not ask about any of it. Measured on a
        // booted world: `is there enough light to work`, `it is too dark to see`, `what have I got to burn` and
        // `put out the torch` all reached nothing or spent an act on nothing.
        //
        // Held to LIGHT and SEEING words. "light the fire" and "light a torch" are acts and keep their rules,
        // which is why the lighting VERB is excluded here rather than the noun: the question is whether there is
        // light, not a request to strike one.
        boolean askingAboutTheLight =
            (value.contains("enough light")||value.contains("enough to see")||value.contains("too dark")
             ||value.contains("can i see")||value.contains("can i work")||value.contains("is it dark")
             ||value.contains("how dark")||value.contains("any light")||value.contains("have i a light")
             ||value.contains("dark in here")||value.contains("dark inside")||value.contains("dark in this")
             ||value.contains("have i got a light")||value.contains("what light")||value.contains("got to burn")
             ||value.contains("will my light")||value.contains("how long will the light"))
            && !value.contains("light the fire")&&!value.contains("light a fire");
        // ASKED WHAT IS VISIBLE, TOLD HOW BRIGHT IT IS (#37). `what can i see` reached JUDGE_LIGHT and was
        // answered "There is light enough here for close work" - a report on the illumination, to a question
        // about the view. The rule above was written for "can i see TO WORK", which is why "can i work" sits
        // beside it in the same list; the bare `can i see` was never meant to carry the whole question. OBSERVE
        // already answers it, and `look around` proves so on the same ground: "A river runs past a bank of
        // smoothed stone and packed earth."
        //
        // Whole sentence, because `can i see to work` and `is there enough light to work` are the light question
        // still and were measured staying with it.
        if (value.startsWith("what can i see")) return Intent.OBSERVE;
        if (askingAboutTheLight) return Intent.JUDGE_LIGHT;
        // What the team can pull (#37). The draft subsystem is finished and almost entirely invisible: gear is
        // sized to the body, four vehicles have four beds, rough ground tires a team half again as hard, and
        // fatigue, hunger, thirst and conditioning all scale the draw. All of it is computed inside an UPDATE
        // that runs only when you WALK, so a keeper standing in their own camp could not ask any of it.
        //
        // And every sentence that asked was answered by a recipe for a cart:
        //
        //   pull the cart           -> "You have not got enough cart wheel within reach"
        //   load the cart           -> the same
        //   hitch the ox to the cart-> the same
        //   harness the ox          -> nothing at all
        //   yoke the oxen           -> nothing at all
        //
        // Gated on the draught rather than on the vehicle noun alone, so that making one is still making one.
        //
        // FITTING GEAR TO A BEAST IS A QUESTION ABOUT GEAR YOU OWN, NOT A RECIPE (#106). Measured across 14
        // phrasings, 9 reached nothing or something wrong, and the two worst were answered by the recipe to
        // MAKE a pack-saddle:
        //
        //   fit the pack saddle            -> PROCESS_MATERIAL, offering to make one
        //   fit the pack saddle to the goat-> the same
        //   put the pack saddle on the ox  -> nothing
        //   put the panniers on            -> nothing
        //   does the harness fit           -> nothing
        //   is the harness the right size  -> nothing
        //   how much can the ox carry      -> nothing
        //
        // That is the seventh "asking is not doing/making" on this project, and the answer already existed:
        // judgeHaulage reports, per beast and by BODY SIZE, whether the gear you keep fits it — "the collar
        // harness you keep fits them", "goes on none of them, nothing you have will fit an animal that size".
        // The ticket called this a missing fitted-to-this-beast STATE; it is not, it is a missing word.
        //
        // The fitting verbs are held to a GEAR noun rather than to the beast, because "is the ox fit" is a
        // welfare question and CHECK_STOCK owns it. "fit" beside an animal would have taken it.
        //
        // word(), not contains(), for "fit": it sits inside PROFIT, OUTFIT and BENEFIT. Applied here before it
        // bit rather than after, because this is the fifth time this cycle a bare contains() on a three- or
        // four-letter word has been the defect.
        boolean fittingVerb = word(value,"fit")||word(value,"fits")||value.contains("fitting")
            ||value.contains("put the")||value.contains("putting")||value.contains("try the")
            ||value.contains("right size")||value.contains("big enough")||value.contains("too small")
            ||value.contains("too big")||value.contains("how much can");
        // ...and PUTTING GEAR AWAY is storing it, not fitting it. "put the" is broad and the gear noun alone
        // would have taken "put the harness in the basket" off the container rules, which own it.
        boolean puttingItAway = value.contains(" in the")||value.contains(" into")||value.contains("away")
            ||value.contains(" on the rack")||value.contains(" on the shelf")||value.contains(" in my");
        if(fittingVerb && namesDraughtGear(value) && !puttingItAway && !MAKING_SOMETHING.matcher(value).find())
            return Intent.JUDGE_HAULAGE;

        if((value.contains("harness")||value.contains("yoke")||value.contains("hitch")||value.contains("unhitch")
            ||value.contains("pull the")||value.contains("draw the")||value.contains("load the")||value.contains("unload the")
            ||value.contains("what can the")||value.contains("how is the team")||value.contains("how are the team")
            ||value.contains("can they pull")||value.contains("what will they pull")||value.contains("how much can they pull")
            // ...and what a beast can CARRY, which is the other half of the same question and reached nothing.
            // The honest answer is the gear report: this game models REACHABILITY and not carried load
            // (docs/systems/06.3-Decision-Log.md:796), so there is no load figure for a pack animal to relieve
            // and inventing one would reverse a standing decision. What the keeper can be told is what gear
            // they own and whether it fits the animal — which is what they were really asking.
            ||value.contains("can carry")||value.contains("can the ox carry")||value.contains("carry for me"))
           &&(value.contains("cart")||value.contains("travois")||value.contains("sledge")||value.contains("sled")
              ||value.contains("pack-saddle")||value.contains("pack saddle")||value.contains("pannier")
              ||value.contains("team")||value.contains("beast")
              ||value.contains("ox")||value.contains("oxen")||value.contains("horse")||value.contains("donkey")||value.contains("yak"))
           &&!MAKING_SOMETHING.matcher(value).find()) return Intent.JUDGE_HAULAGE;

        // ASKING WHETHER A THING IS POISON IS A QUESTION, NOT A MEAL (#37) — the other half of the rule below,
        // and the same defect on the other thing that goes in a mouth. Measured live: "is this poisonous", "is
        // that plant poisonous", "are these mushrooms safe", "is this toadstool safe" and "will this make me
        // sick" all reached nothing, while FIVE phrasings were answered by EATING it — "is this safe to eat",
        // "can I eat this", "which of these mushrooms can I eat", "what can I eat here", "is the fish safe to
        // eat" — because the late fallback matches the bare word "eat". The Chronicle asked WHETHER, and the
        // world ate the death cap on their behalf.
        //
        // The poison model is finished: is_poisonous sickens whoever eats it, toxic flesh is left on the carcass
        // and in the snare, and the eating rule's own comment says "the player had to know which mushroom before
        // they ate it". That is the right design; the game simply never offered the knowing.
        //
        // NAMED LOCALS, because this is three clauses deep and the last four precedence faults in this file were
        // all one-line conditions. The gate is deliberately NARROW on the loose words: "turned" and "rotten"
        // need a food noun beside them, since turning soil and rotten punk wood are both real work here.
        boolean poisonWord = value.contains("poisonous")||value.contains("poison")||value.contains("toxic")
            ||value.contains("toadstool");
        boolean spoilWord = value.contains("gone off")||value.contains("spoiled")||value.contains("spoilt")
            ||value.contains("still good")||value.contains("still fresh");
        // "will this make me sick" is NOT making a thing, and it went UNKNOWN because MAKING_SOMETHING matches
        // the bare word "make". Held apart so it can skip that guard rather than widening the guard for
        // everything — the fifth paren-or-precedence fault in this file and the fifth fixed by naming it.
        boolean sickenQuestion = value.contains("make me sick")||value.contains("make me ill")
            ||value.contains("making me sick")||value.contains("make me unwell");
        boolean foodNoun = value.contains("food")||value.contains("meat")||value.contains("fish")
            ||value.contains("berry")||value.contains("berries")||value.contains("mushroom")
            ||value.contains("toadstool")||value.contains("plant")||value.contains("forage")
            ||value.contains("flesh")||value.contains("fruit")||value.contains("nut")||value.contains("root");
        boolean looseWord = (value.contains("rotten")||value.contains("turned")) && foodNoun;
        // word(), not contains(): "weather" contains EAT, and a bare contains here routed "what is the weather"
        // to JUDGE_FOOD and broke a standing FEEL assertion. That is the ca-BIN / l-EGG-ings collision again,
        // and the suite caught it in two seconds where a sweep would not have thought to try the sky.
        boolean safeToEat = (value.contains("safe")||value.contains("edible")||value.contains("fit to eat"))
            &&(word(value,"eat")||value.contains("edible")||foodNoun);
        boolean askingWhether = value.startsWith("is ")||value.startsWith("are ")||value.startsWith("can i")
            ||value.startsWith("could i")||value.startsWith("will ")||value.startsWith("would ")
            ||value.startsWith("which")||value.startsWith("what")||value.contains("has this")
            ||value.contains("has the");
        // ...and by the VERB the intent is named for, which is the trap JUDGE_WATER fell into: "judge the water"
        // reached nothing while "is this water safe" worked.
        // JUDGING only, not IDENTIFYING. "identify the mushroom" is a deliberate EXAMINE assertion with its own
        // comment — "folds into the subject-scoped EXAMINE" — and a perception verb that already has an intent is
        // not available to borrow. That is the same lesson JUDGE_WATER learned from sniff and test. (EXAMINE
        // turns out to answer about the GROUND rather than the named mushroom, which is a real defect and a
        // different one; it is recorded on the ticket rather than fixed by quietly taking the verb.)
        boolean judgingIt = value.contains("judge")&&foodNoun;
        // "CAN I EAT THIS" IS THE QUESTION, and it was answered by eating. Three of these survived the first cut
        // because none of them contains a word for safety or for spoiling — the whole question is carried by the
        // question SHAPE around the word "eat". "which of these mushrooms can I eat" and "what can I eat here"
        // are the same sentence with the doubt moved to the front.
        boolean eatQuestion = value.startsWith("can i eat")||value.startsWith("could i eat")
            ||value.startsWith("may i eat")||value.startsWith("should i eat")
            ||((value.startsWith("which")||value.startsWith("what"))&&word(value,"eat"));
        // POISONING A WEAPON IS A CRAFT, not a question — V98 gives this game poisoned arrows, and "poison" is
        // the word for both. MAKING_SOMETHING is the guard for that, and it is the ONLY one this rule defers to.
        //
        // IT DELIBERATELY DOES NOT DEFER TO actionMatchesProcess, which every neighbouring rule does, because
        // that deferral was answering "is the death cap poisonous" with "sew a fur cap, weave a grass cap, or
        // sew a leather cap". That is V411's own doing — the family word "cap" I added for head garments sits
        // inside DEATH CAP, and the migration's guard reasoned that "death cap" outranks "cap" on length and
        // proved it with `gather a death cap`, which is a Java gather intent and never reaches the material
        // matcher at all. In a sentence where the matcher gets first refusal, the three caps win. A question
        // about poison is never a craft, so this rule answers it rather than handing it to a recipe.
        if ((poisonWord||spoilWord||looseWord||safeToEat||judgingIt||eatQuestion)
            && (askingWhether||judgingIt)
            && !value.contains("the water")&&!value.contains("this water")&&!value.contains("to drink")
            && !MAKING_SOMETHING.matcher(value).find())
            return Intent.JUDGE_FOOD;
        // And the sickness question, outside that guard for the reason named above.
        if (sickenQuestion && askingWhether && !value.contains("the water")&&!value.contains("to drink"))
            return Intent.JUDGE_FOOD;

        // Asking WHETHER the water is safe is a question, not a drink (#37). It reached DRINK and was answered
        // by drinking the marsh water, which is the one outcome the asker was trying to avoid. Gated on a
        // question shape AND water, and placed before anything that drinks.
        if((value.contains("safe to drink")||value.contains("safe water")||value.contains("clean enough")
            ||((value.startsWith("is ")||value.startsWith("can i")||value.startsWith("will ")||value.contains("should i drink")
                ||value.contains("how is the")||value.contains("what is the"))
               &&(value.contains("water")||value.contains("stream")||value.contains("pool")||value.contains("spring"))
               &&(value.contains("safe")||value.contains("clean")||value.contains("drink")||value.contains("foul")||value.contains("ill")))
            // ...and by the VERB, which the intent is named for and could not be reached by (#37). "judge the
            // water" reached nothing while "is this water safe" worked.
            //
            // JUDGING AND TASTING ONLY. My first cut added "sniff" and "test" as well, on the reasoning that
            // they are the same act — and broke two standing assertions: `sniff the water` is SMELL and `test the
            // depth of the water` is MEASURE, both by deliberate design. The sweep that found this gap had itself
            // printed `smell the water -> SMELL` two lines earlier, so the answer was already on the screen when
            // I widened past it. A perception verb that already has an intent is not available to borrow.
            ||((value.contains("judge")||value.contains("taste"))
               &&(value.contains("water")||value.contains("the stream")||value.contains("the pool")||value.contains("the spring"))))
           &&!value.contains("boil")) return Intent.JUDGE_WATER;
        // ...and asking WHAT the water is, or whether there is any at all, which judgeWater answers in its own
        // first two lines and could not be reached by (#37). Measured on a river bank: `is there water here`,
        // `is this a river or a lake`, `how is the water` and `what water is near` all reached nothing, while
        // `what kind of water is this` reached EXAMINE and answered "Plain ground, unremarkable at a glance" -
        // asked about the water, told about the ground. That is #845's defect in another place: asked what a
        // thing IS, answered about whatever was underfoot.
        //
        // THE HANDLER ALREADY HOLDS BOTH HALVES OF THE ANSWER. waterNamed() opens every reply with what the
        // water on this ground is called - "You crouch at the river and look at it properly" - and the no-water
        // branch says so outright: "nothing running, nothing standing, and nothing built to hold any". The gate
        // above required a word for SAFETY as well as a word for water, so the plainest phrasings of the
        // question this intent is named for fell straight past it.
        //
        // WHOLE SENTENCES, because this water sits among six other finished readings and every one of them was
        // measured before this was written: `how deep is the water` and `test the depth of the water` are
        // MEASURE, `sniff the water` and `smell the water` are SMELL, `is the river crossable` is JUDGE_CROSSING,
        // `collect water` and `boil the water` are their own acts, and `drink from the river` drinks. A stem
        // would have taken several of them.
        if (value.startsWith("is there water")||value.startsWith("is there any water")
            ||value.startsWith("what kind of water")||value.startsWith("what sort of water")
            ||value.startsWith("how is the water")||value.startsWith("what water is")
            ||value.startsWith("is this a river")||value.startsWith("is this a lake")
            ||value.startsWith("is this a stream")||value.startsWith("is this a pool"))
            return Intent.JUDGE_WATER;
        // Stuff or line a garment already being worn (#37). Gated on a lining VERB plus a garment word, so
        // "gather dry grass" still gathers and "make a fur cloak" still makes one — the difference is that this
        // one is done TO something you have on.
        //
        // THE GARMENT WORD WAS THIRTEEN LITERALS AND THE CHRONICLE WEARS A SHIRT (#901). The catalogue holds a
        // hundred and forty-four insulating wearables; this gate knew boot, shoe, mitten, glove, hood, cap,
        // cloak, coat, jerkin, vest, legging, sock and the word "garment" itself — and not shirt, tunic,
        // trousers, shift, kilt, skirt, shawl, cape, hat, bracer, gaiter or sandal, every one of which a
        // Chronicle starts the game wearing or can make. So "line my shirt with shed fur" fell through to the
        // process catalogue, matched the separate "Line a garment with fur" recipe, and was refused for want
        // of a cutting edge — while "pack the soft tuft into the everyday shirt garment I am wearing" did the
        // very same thing successfully, because it happened to contain the word "garment".
        //
        // lineGarment already answered this question correctly all along: it reads what the Chronicle is
        // ACTUALLY WEARING out of equipment_attachment and matches the word the player used against it. The
        // method knew; the gate never asked it. classify() is a pure static and cannot query, so the gate
        // keeps a vocabulary — but of the words a person uses for clothes, held to the catalogue by
        // ALiningReachesWhatIsWorn, and matched as WHOLE WORDS. That last part is not optional: this
        // classifier uses raw contains(), and contains("hat") matches "what" and "that".
        if((value.contains("stuff")||value.contains("pack")||value.contains("line ")||value.contains("line my")
            ||value.contains("insulate")||value.contains("wad"))
           &&(namesSomethingWorn(value)||value.contains("what i am wearing")||value.contains("my clothes"))
           &&!value.contains("make ")&&!value.contains("sew ")&&!value.contains("craft ")) return Intent.LINE_GARMENT;
        if((value.contains("tidy")||value.contains("arrange")||value.contains("straighten")||value.contains("set in order")||value.contains("order the")||value.contains("clean up")||value.contains("maintain")||value.contains("look after")||value.contains("protect"))&&(value.contains("camp")||value.contains("campsite")||value.contains("supplies")||value.contains("shelter site"))) return Intent.MAINTAIN_CAMP;
        // Mucking out is the SAME WORK on the SAME counter (#106). maintainCamp carries off `chunk_refuse`, which
        // is the very thing V299's stock sickness offers "clean ground" as a way out of — so a keeper clearing a
        // pen is doing exactly what this intent does, and "muck out the pen" reached nothing at all while "tidy
        // the camp" did it. Routed here rather than given a second implementation that would drift from this one.
        if((value.contains("muck out")||value.contains("muck the")||value.contains("shovel out")||value.contains("clear the dung")
            ||value.contains("clear the muck")||value.contains("clear the manure")||value.contains("clean out")
            ||((value.contains("clean")||value.contains("clear"))&&(value.contains("the pen")||value.contains("the coop")||value.contains("the stable")
               ||value.contains("the byre")||value.contains("the stall")||value.contains("the shelter")||value.contains("the fold"))))
           &&!value.contains("build")&&!value.contains("make ")) return Intent.MAINTAIN_CAMP;
        // Bare-hand cover (#195): a windbreak/brush screen leant against the wind — no tool, partial protection.
        if((value.contains("windbreak")||value.contains("wind break")||value.contains("brush screen")||value.contains("wind screen")||value.contains("reed screen against"))&&(value.contains("make")||value.contains("build")||value.contains("raise")||value.contains("set up")||value.contains("put up")||value.contains("weave")||value.contains("lean")||value.contains("erect")
              // The intent is called PLACE_WINDBREAK and "place a windbreak" reached nothing: eight verbs and
              // not the one in its own name, nor "construct", which every other build rule in this file takes.
              // Safe to add outright — the rule already requires a windbreak noun, so there is nothing else
              // these verbs could be asking to do here.
              ||value.contains("place")||value.contains("construct")||value.contains("set a")||value.contains("set the"))) return Intent.PLACE_WINDBREAK;
        // Bare-hand partial covers (#195): sunshade / rain cover / groundsheet / stone ring — a placing verb plus the
        // cover named. Kept after MAKE_BED and before COOL_BODY/SHELTER_BODY so "rest in the shade" (no placing verb)
        // stays a body act, while "rig a sunshade" places one.
        if(coverKindOf(value)!=null&&(value.contains("make")||value.contains("build")||value.contains("raise")||value.contains("set up")||value.contains("put up")||value.contains("rig")||value.contains("lean")||value.contains("prop")||value.contains("lay")||value.contains("spread")||value.contains("pitch")||value.contains("erect")||value.contains("place")||value.contains("set out")||value.contains("arrange"))) return Intent.PLACE_COVER;
        if(value.contains("warm up")||value.contains("warm myself")||value.contains("get warm")||value.contains("warm my hands")||value.contains("warm by the fire")||value.contains("warm at the fire")||(value.contains("warm")&&value.contains("fire"))
           // Sitting or standing by a fire is what a person actually says, and act ten found it reaching nothing
           // while "warm my hands" worked. Gated on the fire so that "sit down" stays the posture question this
           // project has deliberately left alone.
           ||((value.contains("sit")||value.contains("stand")||value.contains("stay")||value.contains("rest"))
              &&(value.contains("by the fire")||value.contains("at the fire")||value.contains("near the fire")))
           // THAWING YOURSELF IS WARMING; THAWING SNOW IS MELTING (#1127). This was a bare `contains("thaw")`,
           // object-blind, and it claimed `thaw snow over the fire` for WARM_BODY -- the same generic-word
           // shape as "melt" belonging to render_pitch. So it now asks WHAT is being thawed, and yields only
           // when the answer is frozen water and no part of the body is named. "Thaw my hands, there is frost
           // on everything" still warms the body, because the hands are in the sentence.
           ||(value.contains("thaw")
              && (!FROZEN_WATER.matcher(value).find() || THAWING_A_BODY.matcher(value).find()))
           ||value.contains("rub my hands")||value.contains("chafe my hands")
           // STATING THE CONDITION, not asking after it (#37). The body reading answers "am I cold"; a player who
           // types "I am cold" is not asking, they are telling — and that reached nothing. Huddling is the same
           // act in another word.
           ||value.contains("i am cold")||value.contains("i'm cold")||value.contains("i am freezing")
           ||value.contains("i'm freezing")||value.contains("huddle")) return Intent.WARM_BODY;
        // Act fourteen: three more ways of saying it, over the drying and warming that already work.
        if(value.contains("wring out")||value.contains("wring my")||value.contains("change into dry")
           ||value.contains("dry clothes")||value.contains("dry things")
           // ...and the ways a person says it about the garment rather than about themselves (#37).
           // "dry my clothes" worked; "dry the cloak by the fire" and "hang my clothes to dry" did not.
           ||value.contains("hang my clothes")||value.contains("hang the clothes")
           // ...BUT NOT WHEN WHAT IS HUNG UP IS A MATERIAL (#37). This clause was a bare `to dry`, added
           // for "hang my clothes to dry" -- which the two clauses in front of it already answer -- and it
           // claimed every sentence containing those two words. Measured live:
           //
           //   dry the herbs          PROCESS_MATERIAL  "You tie the stems in small bunches and hang them heads-down"
           //   hang the herbs to dry  DRY_BODY          "You try to dry off, but with no fire and no cover here"
           //
           // The succeeding process says HANG in its own prose, and the sentence that says hang reached the
           // body act. Same for the hide, the meat and the fish, each of which `dry the X` already works on.
           // Gated on the matcher the nine neighbouring rules defer to, so a sentence naming no material --
           // `hang it to dry`, `leave it to dry` -- is still a person drying off, which is the right answer
           // to it and is unchanged.
           ||(value.contains("to dry")&&!items.actionMatchesProcess(value))
           ||((value.contains("dry")||value.contains("drying"))
              &&(value.contains("the cloak")||value.contains("my cloak")||value.contains("the tunic")
                 ||value.contains("my boots")||value.contains("my shoes")||value.contains("my clothes")))) return Intent.DRY_BODY;
        if(value.contains("rub the feeling")||value.contains("rub some feeling")||value.contains("get the feeling back")) return Intent.WARM_BODY;
        // Getting nearer the fire is warming yourself at it (#37). "sit by the fire" worked and "move closer to
        // the fire" reached nothing — the same act, said as a movement, and the move rule wanted a bearing.
        if((value.contains("closer to the fire")||value.contains("nearer the fire")||value.contains("nearer to the fire")
            ||value.contains("close to the fire")||value.contains("up to the fire"))
           &&!value.contains("too close")) return Intent.WARM_BODY;
        if(value.contains("dry off")||value.contains("dry myself")||value.contains("dry my ")
           ||(value.contains("get dry")&&!value.contains("dry grass")&&!value.contains("dry wood")&&!value.contains("dry tinder")&&!value.contains("dry branch"))
           ||value.contains("warm and dry")||value.contains("dry out by")) return Intent.DRY_BODY;
        if(value.contains("cool off")||value.contains("cool down")||value.contains("cool myself")||value.contains("rest in the shade")||value.contains("rest in shade")||value.contains("get out of the heat")||value.contains("get out of the sun")||value.contains("get into the shade")) return Intent.COOL_BODY;
        // Said plainly (#37). SHELTER_BODY knew "take shelter" and "get out of the rain" but not the shortest
        // way anybody puts it, so "go inside" reached nothing at all.
        if(value.contains("go inside")||value.contains("get inside")||value.contains("go indoors")||value.contains("get indoors")||value.contains("get under a roof")
           ||value.contains("take shelter")||value.contains("take cover")||value.contains("get under cover")||value.contains("get out of the rain")||value.contains("get out of the weather")||value.contains("shelter from")||value.contains("shelter myself")||value.contains("get under the shelter")
           // Act twelve, in a snowstorm on high ground: the two plainest ways to say it both reached nothing.
           ||value.contains("get out of the wind")||value.contains("out of the wind")
           ||value.contains("find shelter")||value.contains("look for shelter")||value.contains("get inside")) return Intent.SHELTER_BODY;
        // Water handling (#71): collect / boil / filter — before the gather and drink rules so "collect water"
        // is filling a vessel, not gathering, and "boil water" reaches its handler rather than a process miss.
        // Boiling is what makes water safe, and the five phrasings here all contained the word BOIL (#37). A
        // person with a pot and a fire says "heat the water" — which reached nothing, while the canonical form
        // already refuses perfectly ("there is no fire burning here to boil water over"). The work and its
        // refusal were both right; only the words were missing.
        // AND THE OBJECT CAN BE QUALIFIED (#1065). The forms above are literal, so an ordinary adjective
        // between the verb and the noun broke all of them: `boil the collected water` resolved UNKNOWN —
        // "You turn it over and try it two or three ways. Each one stops at the same place" — and the drink
        // step behind it was lost, while the plain `boil water` reached the handler and refused honestly for
        // want of a fireproof vessel. The Chronicle had just been told, in the game's own words, that it had
        // filled a bark cup from the river. `boil the raw water in my cup` failed the same way.
        //
        // BOILING_WATER reads the verb and its object with whatever stands between them, so collected, raw,
        // river, stored and in-my-cup water are all the same request. The prerequisite refusals are
        // untouched: this only decides whether the sentence is understood, never whether it can be done.
        // MELTING SNOW IS NOT DRINKING (#1127). `Melt clean snow beside the fire for drinking water` was
        // answered "there is no water here fit to drink -- no stream, no spring, only dry ground that gives
        // nothing back". classifyLegacy returns DRINK for the bare substring "drink", and "drinking water"
        // contains it. The player had named the method (melt), the material (snow) and the heat (the fire);
        // only the PURPOSE mentioned drinking. A purpose clause does not choose the act -- the same lesson
        // #889 learned on "fashion a drinking-vessel cradle" and #1053 on "using my stone knife": ask WHERE
        // the word sits, not whether it is present.
        //
        // Bounded by a frozen material, so melting metal stays the process matcher's work: `melt down the
        // copper` and `melt the bronze` are recipes, and render_pitch answers to a bare `melt`. Heating and
        // boiling count here too, because you cannot boil snow without melting it first, and the melt below
        // carries straight on to a boil when the vessel can take the flame.
        if (FROZEN_WATER.matcher(value).find() && MELTING_IT.matcher(value).find()) return Intent.MELT_SNOW;
        if(BOILING_WATER.matcher(value).find()||BOILING_WHAT_WAS_JUST_COLLECTED.matcher(value).find()
           ||value.contains("boil water")||value.contains("boil the water")||value.contains("boil some water")||value.contains("heat water to a boil")||value.contains("boil it to make it safe")
           ||((value.contains("heat")||value.contains("warm"))
              &&(value.contains("the water")||value.contains("some water")||value.contains("water in the")
                 ||value.contains("water up")))
           // "make the water safe" is what the player is actually after, and it answered with MAKE A WATERSKIN —
           // the process matcher took "water" and offered a vessel. Boiling is what the rule's own existing
           // keyword "boil it to make it safe" already says this means (#37).
           ||value.contains("make the water safe")||value.contains("make this water safe")
           ||value.contains("make it safe to drink")) return Intent.BOIL_WATER;
        // Pour water through a filter to clarify it — but MAKING a filter ("make a bark and charcoal filter")
        // is a craft, so defer to the material process when the text names one rather than filtering here.
        if((value.contains("filter")||value.contains("strain")||value.contains("clarify")||value.contains("purify"))&&value.contains("water")&&!items.actionMatchesProcess(value)) return Intent.FILTER_WATER;
        // Slaking and quenching a thirst are drinking, and neither word contains "drink", which is the whole of
        // what the drink rule looks for (#37). Nothing else in the game is slaked or quenched.
        if(value.contains("slake")||value.contains("quench")) return Intent.DRINK;
        // Breaking a fast is eating, and the word "eat" is the whole of what the eating rule looks for (#37).
        // Placed beside its drinking twin for the same reason that one exists.
        if(value.contains("break my fast")||value.contains("breakfast")||value.contains("breaking my fast"))
            return Intent.EAT;
        // "find water" (#37). Looking for water and drawing it collapse to the same act the moment there is
        // water to draw, and COLLECT_WATER already answers honestly when there is none — "no stream, no spring,
        // only what the sky gives". That is a far better answer than silence. ("look for water" is left to
        // SEARCH, which claims "look for" and answers about what it finds.)
        // CATCHING WHAT THE SKY GIVES (#37). "collect rainwater" missed the rule below for a reason worth
        // writing down: it looks for "collect water", and RAINWATER IS ONE WORD, so the phrase a person reaches
        // for first contained neither "collect water" nor anything else the composer knew. Six phrasings landed
        // on the generic miss while it was raining on them.
        //
        // THE SHADOW THIS RULE HAD TO DODGE. A Java intent runs ahead of both the process and the assembly
        // matchers, so a loose rule here would silently swallow work the catalogue already owns — and the
        // catalogue owns a great deal of rain: the `rainwater_catchment` assembly keys on the BARE phrase
        // "rainwater catchment", the `rain_screen` assembly on "rain screen", and three capes, a hood and a
        // stock sheet are named for the rain they turn. Worse, "catchment" CONTAINS "catch", so pairing a plain
        // contains("catch") with "rain" would have stolen "build a rainwater catchment" from its own assembly.
        // Hence: word-bounded verbs, the two assemblies excluded by name, and the catalogue asked before this
        // rule answers. The 523-keyword replay is what proves it, not this comment.
        // IT DOES NOT DEFER TO actionMatchesProcess, which almost every neighbouring rule does, and the reason is
        // worth the line: "put out a bowl to catch the rain" was refused by that guard, because `carve_wooden_bowl`
        // declares the BARE keyword "bowl" — so naming the vessel you catch rain IN made the sentence look like a
        // craft of the vessel. The guard is the wrong instrument here. What protects the catalogue instead is that
        // the rain must be the OBJECT of the verb: none of the rain-named recipes (three capes, a hood, a stock
        // sheet) can satisfy that, and the two assemblies that could are excluded by name.
        if(CATCHING_RAIN.matcher(value).find()
           &&!value.contains("catchment")&&!value.contains("rain screen")&&!value.contains("cape")&&!value.contains("hood")&&!value.contains("sheet")
           &&!MAKING_SOMETHING.matcher(value).find()) return Intent.COLLECT_WATER;
        // WHERE A THING OF YOURS IS (#37). Gated on the SAME resolver the answer uses, so the classifier can
        // never route a sentence the answer cannot speak to — "where is my courage" names no item and is left
        // alone rather than being handed a list of the pack. Placed here, above the water rules, because
        // "where is my waterskin" is a question about the skin and not about finding a stream.
        if(askingWhereAThingIs(value) && items.itemNamedIn(value) != null) return Intent.TAKE_STOCK_OF_GEAR;
        if(value.contains("find water")||value.contains("find some water")||value.contains("find a stream")
           ||value.contains("collect water")||value.contains("fetch water")||value.contains("draw water")||value.contains("gather water")||value.contains("fill container")||value.contains("scoop water")||((value.contains("fill")||value.contains("refill"))&&(value.contains("waterskin")||value.contains("water skin")||value.contains("bucket")||value.contains("vessel")||value.contains("jar")||value.contains("with water")||value.contains("flask")||value.contains("gourd")
              // "fill the skin" is what somebody holding a waterskin says about it. The list named the thing in
              // full and not the word a person uses while they are doing it (#37).
              ||value.contains("the skin")))
           // Six verbs for drawing water and not the plainest two: "get some water" and "scoop up water" reached
           // nothing while "fetch water" and "scoop water" worked.
           ||((value.contains("get some water")||value.contains("get water")||value.contains("scoop up")
               ||value.contains("dip")||value.contains("take some water"))&&value.contains("water"))) return Intent.COLLECT_WATER;
        // BUILDING A CHARCOAL PIT IS HOW CHARCOAL IS MADE. #77 names `charcoal_pit` as a structure and the
        // catalogue has none — because in this game the pit IS the making, and MAKE_CHARCOAL already carries it.
        // So the verbs were "make", "take", "gather", "get", "collect" and not "build" or "dig", which are what
        // somebody asks for when they picture the pit rather than the product.
        if(value.contains("charcoal")&&(value.contains("make")||value.contains("take")||value.contains("gather")||value.contains("get")||value.contains("collect")
            ||value.contains("build")||value.contains("dig")||value.contains("burn"))&&!items.actionMatchesProcess(value)) return Intent.MAKE_CHARCOAL;
        // Bark too, and for the same reason (#897): "Lash the split shut with the bark fibre bundle so the
        // stone cannot rock, forming a small handheld cutting blade" names bark as the thing already in the
        // hand doing the lashing, and this read it as a request to go and strip some off a tree.
        //
        // The guard here is the MAKING one rather than the governing one the gathers use, because bark is
        // named in more ways than a rule about word order can hold: "gather willow bark" is a compound,
        // "strip the birchbark" is one word, and "take off the bark" and "take the bark off this birch" put
        // the verb and its particle either side of it. A governing test refused a third of those — CI said
        // so, in the two suites that assert them.
        // What all the wrong ones have in common is that they are plainly about MAKING something, so that is
        // what is asked — and a purpose clause ("strip bark to make a container") is not a making.
        // "loose" and "shed" are the bark a hand picks up (#1153): the hazel's lifting strips and the curls at a
        // birch's foot are GATHERED, and stripping is cutting live bark off the trunk. "gather shed birch bark" came
        // here and stripped a tree, so shed birch bark had no way to be asked for by its own name.
        if(value.contains("bark")&&!value.contains("loose")&&!word(value,"shed")&&(gatherVerb||value.contains("strip")||value.contains("peel")||value.contains("take"))
           &&!aMakingGovernsThisSentence(value)) return Intent.STRIP_BARK;
        // Ambient ground scavenge (#133): search the forest floor / under a log for small survival materials — the
        // bare-hand pickup of the #192 litter (twigs, leaf litter/tinder, loose bark, shed feather/fur, driftwood,
        // reeds). Placed after the specific gathers (branches/strip-bark/tinder) and before the generic SEARCH, so a
        // pointed scavenge yields material while a bare "look around" still just perceives.
        if((value.contains("search")||value.contains("look for")||value.contains("forage")||value.contains("scavenge")||value.contains("comb the")||value.contains("comb under")||value.contains("pick up")||value.contains("collect")||value.contains("gather"))
           &&(value.contains("forest floor")||value.contains("leaf litter")||value.contains("under a log")||value.contains("under the log")||value.contains("under logs")||value.contains("loose bark")||value.contains("shed feather")||value.contains("loose feather")||value.contains("shed fur")||value.contains("loose fur")||value.contains("driftwood")||value.contains("deadwood")||value.contains("windfall")||value.contains("twig")||value.contains("kindling")||value.contains("tinder")||value.contains("dry wood")||value.contains("dry branch")||value.contains("shed antler")||value.contains("antler")||value.contains("gnawed bone")||value.contains("loose bone")||value.contains("bone on the ground")||value.contains("bone off the ground")||value.contains("scavenge bone")||value.contains("scavenge for bone")))
            return Intent.FORAGE_GROUND;
        // ...and THE VERB THE INTENT IS NAMED FOR (#37). The rule above wants a verb AND one of a dozen named
        // objects — leaf litter, under a log, loose bark, driftwood — so a bare "forage", which is the whole act
        // and done where you stand, reached nothing at all. Placed after the specific form, so a pointed
        // scavenge still resolves by its object.
        //
        // Held as a WORD, not a substring: "cook foraged greens" is a real process and "foraged" contains
        // "forage". Yielded to the process matcher as well, which is the belt to that braces.
        // ...AND SAID WITHOUT THE WORD AT ALL (#37/#99). `gather what is useful` is a forage in every
        // respect and holds neither the verb nor one of the named objects, so it reached nothing while
        // `forage around here` combed the ground and came back with three dry twigs.
        if(value.contains("gather what is useful")||value.contains("gather anything useful")
           ||value.contains("pick up what is useful")||value.contains("gather whatever is useful")
           ||value.contains("see what is lying about")||value.contains("gather what i can")) return Intent.FORAGE_GROUND;
        if((word(value,"forage")||word(value,"scavenge")||word(value,"forages")||word(value,"scavenges"))
           &&!items.actionMatchesProcess(value)) return Intent.FORAGE_GROUND;
        // Terrain crossing (#72): wading/fording/swimming/climbing toward a direction is movement to the next ground.
        if(Direction.from(value)!=null && (value.contains("wade")||value.contains("ford")||value.contains("swim")||value.contains("cross")||value.contains("climb")||value.contains("scramble")||value.contains("clamber")||value.contains("traverse"))) return Intent.MOVE;
        // A crossing with no bearing in it (#37). "can I get across here" answered in detail — the load, the
        // ford, a laid way — and "wade across", "swim across" and "cross to the other side" reached nothing: the
        // game could JUDGE a crossing and not make one. The water names the direction, and move() asks the same
        // query the judgement does, so the two can never disagree about what is there.
        //
        // Gated on the sentence being about getting OVER something, so "cross my arms" and "I am cross" are
        // nobody's crossing, and on no bearing being named, since the rule above already has those.
        if(CROSSING_VERB.matcher(value).find()
           &&(value.contains("across")||value.contains(" over")||value.contains("other side")||value.contains("far side")
              ||value.contains("the river")||value.contains("the stream")||value.contains("the water")
              ||value.contains("the fen")||value.contains("the marsh")||value.contains("the bog"))) return Intent.MOVE;
        // Climbing, and following a feature (#37). Both name a piece of GROUND rather than a bearing, which the
        // move rule wanted — so "climb the hill", "follow the stream", "follow the shore" and "go down into the
        // valley" all reached nothing, though which way the hill lies is a thing world_chunk has always known.
        //
        // Gated on a kind of ground being named, or on a bare up/down, so "follow the trail" is still TRACK's
        // hunt and "follow them" is still the people's. The move itself resolves the bearing from the same
        // vocabulary WHICH_WAY answers from, so what the game says lies north is what walking north reaches.
        if(wantsGroundStep(value)) return Intent.MOVE;
        // "head east" reached NOTHING while "go north", "walk south" and "go west" all worked (#37). The move rule
        // knows walk/travel/go/move; "head" was only ever read as part of "head to" and "head for", which are
        // TRAVEL's and want a place rather than a bearing — so one of the commonest ways of saying the commonest
        // thing a player does fell between the two rules. Gated on a direction being named, so "head for the high
        // ground" and "head back to camp" are still journeys, and as words, because "head" sits inside
        // "arrowhead" and "headsperson".
        if(Direction.from(value)!=null && (word(value,"head")||word(value,"heading")||word(value,"headed")
            ||value.contains("set off")||value.contains("set out")||value.contains("strike out")||value.contains("push on"))) return Intent.MOVE;
        // Breaking off from danger (#72): retreat/flee/hide. "hide" scoped ("hide from"/"hide myself") so tanning
        // or working an animal hide is untouched.
        // Keeping away from something is how most encounters should end (#37). DISENGAGE knew retreat, flee and
        // hide, and none of the words for the choice a sensible Chronicle actually makes about a monster's lair.
        if(value.contains("avoid")||value.contains("steer clear")||value.contains("keep away")||value.contains("keep clear")||value.contains("wide berth")
           ||value.contains("retreat")||value.contains("back away")||value.contains("fall back")||value.contains("withdraw")||word(value,"flee")||value.contains("run away")||value.contains("run from")||value.contains("escape from")||value.contains("get away from")||value.contains("hide from")||value.contains("hide myself")||value.contains("conceal myself")||value.contains("go to ground")) return Intent.DISENGAGE;
        // "go to sleep" is not a journey (#37). TRAVEL claims any "go to", and SLEEP declares the exact phrase
        // "go to sleep" — in classifyLegacy, which runs after the whole chain, so it never got a look. A
        // Chronicle asking to sleep was told "you cannot call the way to mind", which is a travel failure in
        // answer to lying down. Bed is the same: you go to bed where you already are.
        if(!value.contains("go to sleep")&&!value.contains("go to bed")
           &&(value.contains("go to")||value.contains("head to")||value.contains("head for")||value.contains("make for")||value.contains("travel to")||value.contains("walk to")||value.contains("return to")||value.contains("go back to")||value.contains("head back to")||value.contains("journey to")||value.contains("set out for")
             // INTO AND TOWARD (#37). The verb list held every form of going TO a thing and none of going INTO
             // one, so `walk into the forest` fell past this rule, past the ground step above it (which wants a
             // climbing or following verb), and all the way down to the REST rule — where "fo-REST" matched and
             // the Chronicle sat down for an hour. Measured on a booted world, not guessed. `set off for` is
             // the same omission in the set-out family, whose "set out for" was already here.
             ||value.contains("walk into")||value.contains("go into")||value.contains("head into")
             ||value.contains("walk toward")||value.contains("go toward")||value.contains("head toward")
             ||value.contains("make my way to")||value.contains("set off for")||value.contains("set off to")
             )&&Direction.from(value)==null) return Intent.TRAVEL;
        // "carve" alone is not marking — it is how half the tools and containers in the
        // world are made. Only treat carving as a trail-mark when it does not resolve to
        // a material process; the deliberate marking words (blaze, cairn, landmark) stand
        // on their own regardless.
        if((value.contains("carve")&&!items.actionMatchesProcess(action))||value.contains("blaze")||value.contains("cairn")||value.contains("landmark")||value.contains("drive a stake")||value.contains("leave a marker")||value.contains("leave a mark")
           // PUTTING A MARKER UP, not leaving one behind (#37). The list held "leave a marker" and nothing for
           // the verbs a person uses when the point is that the marker should STAND: "build a marker", "set up a
           // marker", "raise a marker" all reached nothing, though MARK is exactly the act they name. The one
           // catalogue claim on this word is `make_tracking_marker_bundle`, whose own keyword is "marker bundle"
           // — so the bundle is excluded by name and keeps its recipe.
           ||((value.contains("marker")||value.contains("way marker")||value.contains("waymarker"))
              &&(value.contains("build")||value.contains("place")||value.contains("set up")||value.contains("put up")
                 ||value.contains("raise")||value.contains("erect")||value.contains("stand"))
              &&!value.contains("bundle"))
           ||((value.contains("mark")||value.contains("pile")||value.contains("stack"))&&(value.contains("tree")||value.contains("stone")||value.contains("stake")||value.contains("post")))) return Intent.MARK;
        // Reworking a flawed build, and inspecting quality (M3b), before the generic
        // OBSERVE catch in classifyLegacy — "inspect" alone is an OBSERVE word, so these
        // require a quality/assembly context to claim it.
        if(value.contains("rework")||value.contains("redo")||value.contains("start over")||(value.contains("undo")&&value.contains("work"))) return Intent.REWORK;
        if((value.contains("inspect")||value.contains("examine")||value.contains("check")||value.contains("assess"))&&(value.contains("quality")||value.contains("grade")||value.contains("workmanship")||value.contains("craftsmanship")||value.contains("defect")||value.contains("flaw")||value.contains("material")||value.contains("my work")||value.contains("my gear")||value.contains("the bow")||value.contains("the assembly")||value.contains("how it")||value.contains("how the"))) return Intent.INSPECT;
        // The examination verbs (#25). ANALYZE/INVESTIGATE claim their own words (nothing else means them),
        // and resolve any named subject themselves. EXAMINE claims a FOCUSED "inspect/examine <this/my
        // object>" — a POINTED determiner marks one held/indicated thing. "inspect the clearing" and bare
        // "look around" stay OBSERVE, the whole-surroundings survey; "the …" is too often scenery to claim.
        if(value.contains("analyze")||value.contains("analyse")) return Intent.ANALYZE;
        if(value.contains("investigate")) return Intent.INVESTIGATE;
        // The examination verbs scope to one subject (#25/#33). A pointed determiner (this/that/my...) always
        // marks one, but so does "inspect/examine the <thing>" — the E2E defect (#33) was that "inspect the
        // branch" fell through to the whole-scene OBSERVE. Only genuine SCENERY ("the area/clearing/around")
        // stays OBSERVE; a named subject routes to EXAMINE, which resolves the reachable item the text names
        // (or a specific feature) and falls back to the place gracefully when there is no such subject.
        boolean examineScenery = value.contains("area")||value.contains("clearing")||value.contains("surrounding")||value.contains("around")||value.contains("horizon")||value.contains("distance")||value.contains("landscape")||value.contains("terrain")||value.contains("the view")||value.contains("the scene")||value.contains("whole place")||value.contains("everything");
        // Identifying (#65 identify) is a focused naming — it resolves to the same subject-scoped EXAMINE.
        // ...AND NOT WHEN THE QUESTION IS ABOUT THE GROUND'S NAME (#37). `what is this place called` is listed
        // by the naming question below, which answers with the name the Chronicle gave this chunk — but
        // this identify rule sits above it and "what is this" is a substring of it, so the sentence was
        // answered as though a held object had been held up: EXAMINE. The clause below was dead.
        // A BODY IS NOT A SURROUNDING (#994). "Inspect my body" was answered "you take a slow look at the
        // ground and what stands on it", and listed vegetation and wildlife. The examine rules read " my "
        // and took it as a thing on the ground; the Chronicle's own body is the one thing they stand in.
        // Felt conditions need no light, which is why this is SENSE_BODY and not a sighted examination.
        if((value.contains("inspect")||value.contains("examine")||value.contains("look at")||value.contains("check")
            ||value.contains("assess")||value.contains("take stock of"))
           && (value.contains("my body")||value.contains("myself")||value.contains("my own body")
               ||value.contains("my condition")||value.contains("my state"))) return Intent.SENSE_BODY;
        if(value.contains("identify")||(value.contains("what is this")&&!value.contains("place called"))||value.contains("what kind of")||value.contains("what sort of")||value.contains("tell apart")||value.contains("distinguish")) return Intent.EXAMINE;
        if((value.contains("inspect")||value.contains("examine"))&&(value.contains(" this ")||value.contains(" that ")||value.contains(" my ")||value.contains(" these ")||value.contains(" those "))) return Intent.EXAMINE;
        if((value.contains("inspect")||value.contains("examine"))&&!examineScenery&&(value.contains(" the ")||value.contains(" a ")||value.contains(" an ")||value.contains(" its ")||value.contains(" his ")||value.contains(" her ")||value.contains(" their "))) return Intent.EXAMINE;
        // The non-visual senses (#65). LISTEN/SMELL/FEEL own their verbs; SEARCH is a careful going-over of the
        // ground — placed after the mineral-prospecting (GATHER_MINERAL) and tracking (TRACK) rules above, which
        // claim their specific searches ("search the rocks for flint", "look for tracks") first.
        // Asking after your own body (#37). The Body HUD had every word of this — Injured, Hypothermic, Soaked,
        // Exhausted — and a Chronicle who asked got prose about the reeds ("examine myself" resolved to OBSERVE
        // and described the ground) or "it is too dark to see the fine of it". The thing that kills you was the
        // one thing you could not ask about.
        // ASKING ABOUT THE NIGHT YOU HAD MUST NOT COST YOU ANOTHER ONE (#37). `did I sleep well` and `how did I
        // sleep` both reached SLEEP and SLEPT: "You settle onto the bare ground and drift through 8 HOURS of
        // broken, shallow sleep." A question about the night just gone, answered by consuming eight hours of
        // simulated time and the body's state with it — the most expensive member of this project's
        // asking-is-not-doing family by a wide margin, since every other one of them failed harmlessly or merely
        // answered wrongly.
        //
        // The body reading is the honest answer: sleep_debt_hours is tracked, and SENSE_BODY reports what
        // presses. `I slept badly` is the same thing said as a statement, and goes the same way.
        //
        // Placed above the body block rather than inside it so that the SLEEP rule, which is further down and
        // claims the bare word "sleep", can never see these forms at all.
        if(value.contains("did i sleep")||value.contains("how did i sleep")||value.contains("i slept")
           ||value.contains("did i rest")||value.contains("how did i rest")||value.contains("sleep well last")
           ||value.contains("have i rested")||value.contains("am i rested")||value.contains("i am rested")
           ||value.contains("wake up")||value.contains("woke up")||value.contains("i am awake")) return Intent.SENSE_BODY;
        if(value.contains("how am i")||value.contains("how do i feel")||value.contains("how is my health")
           ||value.contains("check my injur")||value.contains("check my wound")||value.contains("check my body")||value.contains("check myself")
           ||value.contains("examine my body")||value.contains("inspect my body")||value.contains("examine myself")||value.contains("look at myself")
           ||value.contains("take stock of myself")||value.contains("assess myself")||value.contains("assess my condition")
           // `assess my condition` was here and `what is my condition` was not, which is the plainer way to ask
           // it (#37/#99). Measured UNKNOWN while `how do i feel` and `take stock of myself` both answered.
           ||value.contains("what is my condition")||value.contains("what condition am i in")
           ||value.contains("am i hurt")||value.contains("am i injured")||value.contains("am i sick")||value.contains("am i ill")
           // A LAME LEG ASKED AFTER (#37). `is my leg lame` reached this through the body-part question, while
           // `am i lame` and `am i limping`, the same question without naming the leg, reached nothing.
           ||value.contains("am i lame")||value.contains("am i limping")
           ||value.contains("what shape am i")
           // Act ten and act twelve: each of these is a person asking the body a question it can answer, and each
           // reached nothing. The body knows every one of its own pressures.
           ||value.contains("what do i need")||value.contains("am i freezing")||value.contains("am i starving")
           ||value.contains("am i too cold")||value.contains("how am i holding")||value.contains("how bad is it")&&value.contains("wound")
           // Act fourteen swept the one domain the earlier acts never did — what a person says ABOUT THEMSELVES
           // — and 28 of 41 reached nothing while "am I ill" answered well. Every one of these asks after
           // something the body tracks by name (injury_severity, blood_loss_ml, pain_level, illness_severity,
           // core_temperature_c, wetness_level, sleep_debt_hours, energy_level) and that bodyReading already
           // says out loud, down to "the wet has got through your clothes" and "your legs are going out from
           // under you". Nothing here is new. It was the asking that failed.
           ||value.contains("how bad is the cut")||value.contains("how bad is the wound")
           ||value.contains("am i bleeding")||value.contains("still bleeding")||value.contains("stopped bleeding")
           ||value.contains("is the bleeding")||value.contains("is it swelling")||value.contains("can i walk on")
           ||value.contains("how sick")||value.contains("do i have a fever")||value.contains("have i got a fever")
           ||value.contains("am i feverish")||value.contains("am i getting cold")||value.contains("am i cold")
           ||value.contains("are my feet wet")||value.contains("am i wet")||value.contains("going numb")
           // Whether what you are WEARING is wet, which is the same reading (#37): the body's wetness is what
           // decides how fast it loses heat, and a soaked cloak is how a body gets wet. "am I wet" and "are my
           // feet wet" reached this; "is my cloak wet" and "are my clothes wet" reached nothing.
           ||((value.contains("wet")||value.contains("soaked")||value.contains("damp"))
              &&(value.contains("my cloak")||value.contains("my clothes")||value.contains("my tunic")
                 ||value.contains("my boots")||value.contains("my shoes")||value.contains("what i am wearing")))
           ||value.contains("how tired")||value.contains("can i keep going")||value.contains("what state am i")
           ||value.contains("how do i feel")||value.contains("how am i bearing")
           // Whether the night will be survivable (#37). ChroniclePhysiologyService already weighs the weather,
           // the fire's fuel_minutes, a lean-to and what is worn when it decides how fast a body loses heat —
           // and "will I be warm enough tonight" and "am I dry" reached nothing.
           ||value.contains("warm enough")||value.contains("cold enough to")||value.contains("am i dry")
           ||value.contains("freeze tonight")||value.contains("see the night out myself")
           ||value.contains("survive the night")||value.contains("get through the night")
           // THIRST, which the body has tracked all along (#37). chronicle_physiology.hours_without_water is the
           // only water state in the whole schema — it drives the thirst that kills a Chronicle — and "am I
           // thirsty" reached nothing while "am I dry" reached this. First person only: watering the stock is
           // husbandry's question, not the body's.
           ||value.contains("am i thirsty")||value.contains("how thirsty")||value.contains("i am thirsty")
           ||value.contains("do i need water")||value.contains("need a drink")
           // AND HUNGER, the exact twin of it (#37). hours_without_food drives starvation the way
           // hours_without_water drives thirst, and "am I hungry" reached nothing while "am I cold" reached
           // this. Fixing one and not the other would have been the same defect with a different column.
           ||value.contains("am i hungry")||value.contains("how hungry")||value.contains("i am hungry")
           ||value.contains("do i need to eat")||value.contains("need food")
           // Tiredness (sleep_debt_hours), shivering, sickness and what the body makes of itself in general.
           // "how tired" was in and "am I tired" was not, which is the literal-phrasing trap again.
           ||value.contains("am i tired")||value.contains("i am tired")||value.contains("am i worn out")
           ||value.contains("i am shivering")||value.contains("am i shivering")
           ||value.contains("i feel sick")||value.contains("i feel ill")||value.contains("going to be sick")
           ||value.contains("what is wrong with me")||value.contains("whats wrong with me")
           // ...and the self-stocktake the camp reading used to take.
           ||value.contains("take stock of myself")||value.contains("take stock of me")
           ||value.contains("look myself over")
           // The WOUND as a question rather than as work. injury_severity, blood_loss_ml and the healing clock
           // are all tracked, and "check the wound", "is the wound healing" and "has it gone bad" reached
           // nothing while "how bad is the wound" reached this. Asking is not dressing — the same shape as the
           // lean-to and the waterskin, caught here before it could become a wrong answer.
           ||((value.contains("check")||value.contains("healing")||value.contains("gone bad")||value.contains("mending"))
              &&(value.contains("wound")||value.contains("the cut")||value.contains("the injury")
                 ||value.contains("the break")||value.contains("it gone bad")))) return Intent.SENSE_BODY;
        // SAYING WHAT YOUR OWN BODY IS DOING (#37). The block above is a list of literal phrases, and it knew
        // "I am tired", "I am hungry", "I am thirsty" and "I feel ill" while SIXTEEN of twenty such statements
        // reached nothing at all: "I am bleeding", "I am hurt", "I am injured", "I am cut", "my arm hurts",
        // "it hurts", "I am in pain", "my hands are cold", "my feet are cold", "I am wet", "I am soaked",
        // "I am exhausted", "I am sick", "I am dizzy", "I am weak". In a survival game, a player reporting their
        // own body is close to the most natural sentence there is, and the Chronicle has ten Body HUD fields and
        // a tracked injury behind it.
        //
        // Each family goes where the game ALREADY sends its nearest synonym, so nothing here invents a routing
        // decision: `stop the bleeding` is TREAT_WOUND, `I am freezing` is WARM_BODY, `dry my clothes` is
        // DRY_BODY. Those acts all answer a bare statement honestly when there is nothing to be done — "you go
        // over yourself and find nothing open and nothing bleeding" — so a statement is REPORTED on when it is
        // only a statement, and acted on when there is something to act on. Where no act exists at all
        // (exhausted, dizzy, weak), the body reading is the honest answer and is all this claims.
        // A FEVER IS NOT A WOUND (#1171). "treat my fever using any suitable medicinal supplies" reached nothing
        // here, and the AI reader, offered no act for a sickness, named the nearest one it had: TREAT_WOUND bound
        // a strain and answered SUCCEEDED for a body at illness 96. Nursing a sickness is its own act now, claimed
        // before the reader is ever asked, so the answer is the same with AI on or off.
        if (nursingASickness(value)) return Intent.TREAT_ILLNESS;
        if(saysOfSelf(value,"bleeding|bleed|bleeds|hurt|injured|cut|wounded|in pain|sore|gashed|bruised|grazed|hurts"))
            return Intent.TREAT_WOUND;
        // ...AND A LAME LEG STATED (#37). `my leg hurts` reached the dressing, while `my leg is lame`, `i am
        // limping` and `my ankle is sprained` reached nothing; #864 recorded this as the statement half still
        // open. A leg that will not carry you is a hurt, and treating a hurt is what this already answers,
        // honestly ("nothing open and nothing bleeding") when no wound stands behind the statement. The
        // husbandry rule's aboutTheirOwnBody guard keeps these off the herd, and the end-anchor in saysOfSelf
        // keeps `i am limping back to camp` from being read as a dressing.
        if(saysOfSelf(value,"lame|limping|sprained|twisted|wrenched|strained|swollen"))
            return Intent.TREAT_WOUND;
        if(saysOfSelf(value,"cold|freezing|frozen|numb|chilled|chilly|perished"))
            return Intent.WARM_BODY;
        // `soaked through` was the missing sibling of `wet through` beside it (#37/#99): `i am soaked` and
        // `i am wet through` both reached this and `i am soaked through` reached nothing.
        if(saysOfSelf(value,"wet|soaked|drenched|damp|dripping|sodden|wet through|soaked through"))
            return Intent.DRY_BODY;
        if(saysOfSelf(value,"exhausted|dizzy|weak|faint|giddy|sick|ill|unwell|shaky|spent|aching|worn out|done in|light headed|lightheaded"))
            return Intent.SENSE_BODY;
        // Whether the stock will get in calf (#37). Not an act — breeding is simulated and happens on its own
        // when the conditions are right — but a question with five real answers behind it, none of which the
        // keeper could see. Before this, "breed the goats" was caught by the bestiality filter and answered as
        // an assault on the animal, which is the worst kind of wrong answer there is.
        if((value.contains("breed")||value.contains("in calf")||value.contains("in kid")||value.contains("in lamb")||value.contains("put to the"))
           &&!value.contains("breed with")) return Intent.BREEDING_PROSPECTS;
        if(value.contains("listen")) return Intent.LISTEN;
        if(value.contains("smell")||value.contains("sniff")) return Intent.SMELL;
        if(value.contains("feel the")||value.contains("feel around")||value.contains("feel it")||value.contains("touch the")||value.contains("touch it")||value.contains("run my hand")||value.contains("test the surface")||value.contains("by touch")) return Intent.FEEL;
        // Asking after the weather IS an act of the body — you read the air by standing in it (#37). None of
        // these reached anything at all before: "what season is it" and "how cold is it" both fell through to
        // UNKNOWN and came back with a crafting miss, which is prose about failing to make something in answer
        // to a question about the sky. FEEL answers them because FEEL is the sense that takes the reading.
        if(value.contains("how cold")||value.contains("how warm")||value.contains("how hot")||value.contains("what season")||value.contains("which season")||value.contains("season is it")||value.contains("time of year")||value.contains("the temperature")||value.contains("how is the air")||value.contains("what is the weather")||value.contains("what's the weather")||value.contains("how is the weather")||value.contains("what is the sky")
           ||value.contains("check the weather")||value.contains("check the sky")||value.contains("look at the weather")) return Intent.FEEL;
        // ASKING WHAT IS OUT THERE (#37). The capability is already excellent and was reachable by one phrasing
        // only. `look for game` goes to SEARCH and answers "A horse grazes the open ground. A wood pigeon grazes
        // the open ground" — it names the wildlife actually standing on this chunk. Meanwhile:
        //
        //   is there game nearby   -> nothing at all        |  look for game     -> works
        //   what animals are around -> nothing at all       |  listen for animals -> works
        //   where are the deer     -> nothing at all        |  look for tracks   -> works
        //   what lives here        -> nothing at all
        //   go hunting             -> nothing at all        |  hunt a deer       -> works
        //
        // `go hunting` is the one worth dwelling on. Naming a quarry works, and the bare intent reached nothing
        // — while CONFRONT_WILDLIFE, had it taken the sentence, would have answered about RED DEER specifically,
        // because that is what a bare "deer" resolves to. An invented quarry is a worse answer than the true
        // one, which is what is actually on this ground; and a player given that list can then name it.
        //
        // Placed before SEARCH's own rule so these forms reach it rather than falling past, and deliberately NOT
        // claiming "where is the ..." — that belongs to the country and WHICH_WAY answers it.
        if(value.contains("is there game")||value.contains("any game")||value.contains("is there anything to hunt")
           ||value.contains("what animals")||value.contains("which animals")||value.contains("what game")
           ||value.contains("where are the deer")||value.contains("what lives here")||value.contains("what lives around")
           ||value.contains("what is on this ground")||value.contains("whats on this ground")
           ||value.contains("go hunting")||value.contains("going hunting")||value.contains("do some hunting")
           ||value.contains("find something to hunt")||value.contains("look for something to hunt")) return Intent.SEARCH;
        // ASKING WHAT LIVES HERE IS THE SAME QUESTION `look for birds` ASKS (#37). That imperative has answered
        // about its named kind since the nine-wordings work, through ExaminationService.lifeOfKind, and the
        // reading covers all five kingdoms kindNamed knows - birds, insects, fish, reptiles and amphibians. The
        // QUESTION form reached nothing at all. Sixteen of them, measured on a river bank:
        //
        //   are there fish here / what fish are here / what fish live here        -> nothing
        //   are there birds here / what birds are here / what birds are around    -> nothing
        //   are there insects here / what insects are here                        -> nothing
        //   are there snakes here / are there frogs here                          -> nothing
        //   what wildlife is around / are there animals nearby                    -> nothing
        //
        // while on that same ground `look for birds` answered "Looking for birds, you make out stork and grey
        // heron" and `look for insects` "you make out dragonfly and damselfly". The block above covers ONE
        // kingdom's phrasings and the general word for game, and that is the whole of the question shape this
        // reading had.
        if (asksWhatLivesHere(value)) return Intent.SEARCH;
        if(value.contains("search")||value.contains("look for")||value.contains("hunt for")||value.contains("check beneath")||value.contains("check under")||value.contains("look under")||value.contains("turn over")||value.contains("comb through")||value.contains("rummage")||value.contains("forage through")||value.contains("sift through the")) return Intent.SEARCH;
        // Reading a written document (#65 read/review_record). Word-boundary "read" so "bread" doesn't match;
        // "read the ground/tracks" already resolved to TRACK above.
        // LOOKING AT A THING YOU WROTE IS READING IT (#37). `read my map` and `read my journal` both worked,
        // and `look at my map` reached OBSERVE — which answered about the trees overhead. A player who asks to
        // look at their own map and is told about the leaf litter has been answered confidently about the wrong
        // thing. `hand_drawn_map` is a real item and READ already handles it, refusing honestly when there is
        // none ("you have nothing written within reach to read"), so this only needed the other verb.
        //
        // And "what have I written" is the question whose whole subject is the writing.
        if(((value.contains("look at")||value.contains("looking at")||value.contains("check")||value.contains("study"))
            &&(value.contains("my map")||value.contains("the map")||value.contains("my journal")||value.contains("the journal")
               ||value.contains("my notes")||value.contains("my record")||value.contains("the record")))
           ||value.contains("what have i written")||value.contains("what did i write")
           ||value.contains("what have i set down")) return Intent.READ;
        if(word(value,"read")||word(value,"reread")||word(value,"peruse")||word(value,"consult")||value.contains("study the writing")||value.contains("study the tablet")||value.contains("study the page")||value.contains("study the journal")||value.contains("unfold and read")||value.contains("check the contents")||((value.contains("review")||value.contains("study"))&&(value.contains("tablet")||value.contains("journal")||value.contains("page")||value.contains("record")||value.contains("writing")||value.contains("document")||value.contains("note")||value.contains("inscription")))) return Intent.READ;
        // Estimation (#65 measure): weigh/count/pace-out/depth. Word-boundary the short verbs so "account"⊅count.
        // "how long have I been here" is the plainest way to ask it and reached nothing at all: the rule below
        // wants a measuring word, and that sentence has none (#37). Gated on the same elapsed-time shape the
        // answer itself reads, so it takes nothing that was not already about time.
        if(reckonsElapsedTime(value)) return Intent.MEASURE;
        // "how long", "how wide", "how thick" and "how tall" joined them (#37). The rule knew how far, how deep,
        // how heavy and how many, and not the commonest measurement there is: "how long is this plank" reached
        // nothing at all. Found by a test written for something else, which is the usual way.
        //
        // Safe here because the two rules that own a "how long" about TIME both run earlier — the sky reading
        // takes "how long until dark", and reckonsElapsedTime takes "how long have I been here" on the line
        // above. A length question is what is left.
        if(value.contains("measure")||value.contains("pace out")||value.contains("pace off")||word(value,"weigh")||value.contains("how heavy")||word(value,"heft")||value.contains("how many")||word(value,"count")||word(value,"tally")||value.contains("how far")||value.contains("how deep")
           ||(value.contains("how long")
              // ...except where there is nothing behind the number. Healing time, infection and a broken bone
              // are deliberately unmodelled, and TheQuestionsABodyCanAnswerIntegrationTest holds that they
              // stay honest misses — "you pace it out and reckon by eye" over a wound is a near-miss dressed
              // as an answer, which is worse than nothing.
              &&!value.contains("heal")&&!value.contains("mend itself")&&!value.contains("to knit"))
           ||value.contains("how wide")||value.contains("how thick")||value.contains("how tall")||value.contains("how big")
           ||value.contains("test the depth")||value.contains("estimate the distance")||value.contains("gauge")) return Intent.MEASURE;
        if(value.contains("refine")||value.contains("improve")||value.contains("upgrade")||value.contains("revise")||value.contains("enhance")||(value.contains("add")&&value.contains("holder"))) return Intent.REFINE;
        // ASKING WHAT YOU CALLED A PLACE IS NOT NAMING IT (#37). `what did I name this place` reached DESIGNATE
        // and answered "You mean to give this place a name, but no clear name forms" — it tried to RENAME the
        // ground in reply to a question about the name it already has. The seventh member of this project's
        // asking-is-not-doing family, after the lean-to that built a hut, the trap that set a trap, the snare
        // that worked a snare, the waterskin that offered to make one, the mitten that offered to sew one, and
        // the trap count that built another trap.
        //
        // The survey already reports it — "This is Camp Site, a place you named and made your own" — and
        // `where am I` has always gone there, so the question goes where its own answer already lives.
        // WHETHER YOU COULD FIND THIS PLACE AGAIN (#37). planTravel already decides it, carefully and
        // invisibly: a place is locatable if it is on a map you carry, or marked AND memorised, or walked
        // often enough to be routine (five visits), or memorised and visited recently. chronicle_chunk_visit
        // has counted every arrival since the table existed and chronicle_named_location knows which names
        // were committed to memory — and a Chronicle could not ask any of it. Measured on a booted world:
        // `what do I know about this place` reached nothing at all, so the only way to learn that a name had
        // faded was to try to travel to it and be told "you cannot call the way to mind".
        //
        // Placed above the naming question, which owns "what did I call this place": that one answers with the
        // NAME, and this one with whether the place is still findable, which is the half nothing could reach.
        boolean askingWhatTheyKnowOfHere =
            value.contains("what do i know about")||value.contains("do i know this place")
            ||value.contains("have i been here")||value.contains("was i here")||value.contains("been here before")
            ||value.contains("find my way back")||value.contains("find this place again")
            ||value.contains("will i find my way")||value.contains("can i find my way")
            ||value.contains("is this place on my map")||value.contains("do i remember this place");
        if (askingWhatTheyKnowOfHere) return Intent.JUDGE_PLACE;
        if (asksWhatThisPlaceIsCalled(value)) return Intent.OBSERVE;
        // AND NOT WHEN THE QUESTION IS PUT TO SOMEBODY ELSE. `ask what they call this place` reached DESIGNATE
        // and answered "You mean to give this place a name, but no clear name forms" — the same renaming of the
        // ground in answer to a question, one pronoun over from the form already guarded above. On an isle the
        // people vocabulary now takes it as a question asked of them; this keeps it from the naming either way.
        if(value.contains("designate")||value.contains("christen")||((value.contains("name")||value.contains("call")||value.contains("establish")||value.contains("found")||value.contains("mark"))&&(value.contains("this place")||value.contains("this area")||value.contains("this spot")||value.contains("this location")||value.contains("here as")||value.contains("this as")||value.contains("this the"))&&!askingAboutSomething(value)&&!value.contains("what they call")&&!value.contains("what they name")
             // NAMING A PLACE IS NOT MAPPING IT (#37). This rule wants a naming verb and "this place", and
             // `mark this place on my map` has both — so it took the sentence and read the words after it as
             // the NAME: "You fix a name to this place: on my map." Nobody calls a place "on my map". The map
             // sentences belong to SKETCH_MAP, which is what a person means by marking a place on one.
             &&!value.contains("map")&&!value.contains("chart")
             )) return Intent.DESIGNATE;
        // DROP / place (#67): set an object down on the ground here. STORE (into a container) and the trap/
        // marker verbs are already claimed above, so a bare place/lay/set-down here is a plain drop.
        // SAID WITH THE THING IN THE MIDDLE (#37). This rule wants the verb and the particle together —
        // "put down", "set down", "lay down" — and nobody holding a basket says it that way: `put the basket
        // down` reached NOTHING at all, while `put down the basket` worked. Found by asserting it as a
        // boundary for something else, which is how most of these turn up.
        if(SETS_A_THING_DOWN.matcher(value).find()) return Intent.DROP;
                if(value.contains("drop")||value.contains("leave behind")||value.contains("set down")||value.contains("put down")||value.contains("discard")||value.contains("lay down")||value.contains("lay it down")||value.contains("lay them down")||((value.contains("place")||value.contains("set")||value.contains("put")||value.contains("lay")||value.contains("leave"))&&(value.contains("on the ground")||value.contains("down here")||value.contains(" aside")))) return Intent.DROP;
        // AND "REMOVE THE" IS NOT ALWAYS GEAR (#993). "Remove the shell fragments and eat the sound kernels"
        // was answered "you are not wearing or holding anything by that name", and the eating never ran.
        // Shell fragments are food-processing waste; a sentence that goes on to eat is about the food.
        if((value.contains("unequip")||value.contains("take off")||value.contains("remove my")||value.contains("remove the")||value.contains("doff"))
           && !(value.contains("remove the") && (word(value,"eat")||word(value,"drink")||value.contains("shell")||value.contains("husk")||value.contains("rind")||value.contains("peel")))) return Intent.UNEQUIP;
        // Treating a hurt where the sentence names the PART rather than the hurt (#37, act fourteen). The
        // treatment rule knew bind, bandage, dress, clean, tend, treat, see to and wash — against wound, injury,
        // bleeding, cut and gash. So "splint my leg" and "cauterise it" reached nothing over a mechanism that
        // works perfectly from "bind the wound", because nothing in them is a word for a wound.
        //
        // Above EQUIP, which otherwise answers "splint my leg" with "you have nothing unequipped that can be
        // worn or wielded" — a wrong answer in the even voice of a true one.
        // "bandage" joins them (#106). Found while giving the animal rules their dressing verbs: `bandage my arm`
        // reached NOTHING, because the legacy rule pairs bandage only with a word for a wound and this one did
        // not know the verb at all — so the body part was useless to it. Only "bandage", deliberately: the noun
        // group below ends in a bare `" it"`, and bind, wash, clean and dress would each steal a sentence from
        // somebody — `bind the planks` is lashing, `wash it` is washing. Nothing else in this world is bandaged.
        if((value.contains("splint")||value.contains("stitch")||value.contains("cauteris")||value.contains("cauteriz")||value.contains("sling")
            ||value.contains("bandage")
            ||value.contains("staunch")||value.contains("change the dressing")||value.contains("press on")
            // "staunch" was in and the plain way of saying it was not (#37): `stop the bleeding` reached nothing
            // over a mechanism that tracks blood_loss_ml to the millilitre. And a poultice is what you put on
            // your own wound as readily as on a goat's — TEND_ANIMAL claims the beast case earlier, so this
            // catches the one left over. Both are safe beside the bare " it" the noun group ends in, because
            // nothing else in this world is poulticed and nothing else bleeds to be stopped.
            ||value.contains("stop the bleed")||value.contains("stem the bleed")||value.contains("poultice"))
           &&(value.contains("wound")||value.contains("cut")||value.contains("bleeding")||value.contains("gash")
              ||value.contains("my leg")||value.contains("my arm")||value.contains("my ankle")||value.contains("my wrist")
              ||value.contains("my ribs")||value.contains("my hand")||value.contains("my foot")||value.contains("my shoulder")
              ||value.contains("my knee")||value.contains("my side")||value.contains("dressing")||value.contains(" it"))) return Intent.TREAT_WOUND;
        // ASKING WHAT YOU WEAR IS NOT GETTING DRESSED (#37) — and "wearing" contains "wear", so this rule claimed
        // the question by substring and EQUIP puts on the FIRST wearable it finds. With everything already on, it
        // answered "you have nothing unequipped that can be worn"; with a spare garment to hand it would have put
        // it on. The fifth time this project has found a question answered by doing the thing, and the third
        // where doing it changes the world.
        //
        // It goes to the gear reading, which already walks what the Chronicle carries and reports its condition —
        // "what is in my pack" is the same question about the other half of the same kit.
        if(value.contains("what am i wearing")||value.contains("what have i got on")
           ||value.contains("what i am wearing")||value.contains("am i wearing")
           ||value.contains("what am i dressed in")) return Intent.TAKE_STOCK_OF_GEAR;
        // IN PIECES, because the one-line form earned a paren fault on the first try — the fourth in this method,
        // and the remedy is the one the other three settled on: named locals, one claim each.
        boolean theEquipVerbs = value.contains("equip")||value.contains("wear")||value.contains("put on")
            ||value.contains("wield")||value.contains("hold my")||value.contains("hold the")
            ||value.contains("carry on my back");
        // Both dressing readings now live beside the act that carries them out — see
        // dressingWithoutNamingAThing. The process guard belongs to the BARE verb only: "dress" is also what a
        // tanner does to a hide, so `dress hides` must stay a process. The six covering-up phrases are a closed
        // list nobody says to mean making a thing, and the guard was quietly eating two of them — measured,
        // `wrap myself` and `hood up` answered "those words fit more than one piece of work" and named bark
        // wraps and fur hoods to a player who only wanted to cover up with what they had.
        if(theEquipVerbs||coveringUpWithWhatIsOnHand(value)
           ||(gettingDressedGenerally(value)&&!items.actionMatchesProcess(value))) return Intent.EQUIP;
        // "sling" also means equip (sling it over a shoulder) — but not when 'sling' is part of a thing being made,
        // i.e. a sling stone or a sling pouch ("shape a sling stone", "sew a sling stone pouch"). Those route to their
        // craft recipes; every other use of 'sling' is the equip verb.
        // ...and not when the sling is being USED. `sling a stone` answered EQUIP, SUCCEEDED, "You settle the
        // Sling stone into place." — a request to cast a stone at something, answered by putting the stone in
        // the hand and calling it done. Casting is what a sling is for; see anAttackWithAWeaponInHand.
        // ...and not when one is being MADE. The catalogue holds five sling recipes — a leather one, a grass
        // carrying sling, an arm sling, a stone pouch, the stone itself — and this rule claimed the word for
        // EQUIP before any of them could be asked for, so `make a sling` and `knot an arm sling` reached a
        // dressing act instead of their own recipes. Two words wide and three meanings deep: a sling you cast
        // a stone with, an arm sling you bind a wound with, a carrying sling you put a pack on.
        // ...and it must be asked PRECISELY. Standing aside for actionMatchesProcess was too broad: that
        // matcher says yes to any sentence naming something a recipe can produce, so `I sling the burden frame
        // on my back` stopped being an equip and answered about dry branches for a frame just finished. CI
        // caught it; the local suite could not, because that test is DB-backed and those skip here.
        if(value.contains("sling") && !value.contains("sling stone") && !value.contains("sling pouch")
           && !items.anAttackWithAWeaponInHand(value) && !items.asksForOneToBeMade(value,"sling")) return Intent.EQUIP;
        if(!action.contains(":")&&(value.contains("map")||value.contains("chart")||value.contains("cartograph"))&&(value.contains("sketch")||value.contains("draw")||value.contains("make")||value.contains("chart")||value.contains("create")||value.contains("update")||value.contains("plot")||value.contains("survey")||value.contains("map out")
           // ...and the words a person actually uses for putting a place ON the map (#37). Measured: `add this
           // place to my map` and `note this place on the map` reached nothing at all, while `mark this place on
           // my map` was taken by the naming rule above. Safe to widen because the map noun is already required
           // by this condition, so `mark the trail` is still MARK's and `add water to the pot` is nobody's.
           ||value.contains("mark")||value.contains("note")||value.contains("add")||value.contains("put")
           )) return Intent.SKETCH_MAP;
        if(action.contains(":")&&(value.contains("write")||value.contains("draw")||value.contains("sketch")||value.contains("record")||value.contains("inscribe")||value.contains("mark ")||value.contains("note"))) return Intent.WRITE;
        // USING A WEAPON IS NOT MAKING ONE. The hunt gate one method down needs an attack verb AND a named
        // animal, and #827 taught the animal side the whole 215-species catalogue while the weapon side read
        // nothing at all — so `shoot the bow` was answered with an offer to assemble a bow, `loose an arrow`
        // with "you have not got enough fletched shaft", `hurl the javelin` with "this work needs heat", and
        // `throw the spear` with nothing, every one of them with the weapon in hand. See
        // anAttackWithAWeaponInHand for the measurement and for why the verb is stripped before the thing is
        // read. LAST IN THIS CHAIN ON PURPOSE: every rule above keeps the sentences it already claims, and this
        // one only takes what was falling through to the legacy chain and the material matcher behind it.
        if(items.anAttackWithAWeaponInHand(value)) return Intent.CONFRONT_WILDLIFE;
        return classifyLegacy(action);
    }
    /**
     * IS THE SENTENCE PUTTING A THING DOWN (#1002/#1011)?
     *
     * <p>An inventory operation is governed by its VERB, not by what the object happens to be called, and
     * three rules had it the other way round. Measured against the shipped classifier:
     *
     * <pre>
     *   drop woven fishing net          -> FISH         (the word "fish" is in the net's name)
     *   set the woven fishing net down  -> FISH
     *   set the fire bow down           -> LIGHT_FIRE   (the word "fire" is in the tool's name)
     * </pre>
     *
     * <p>A player who says "drop" has said what they want done with the thing. Putting something INTO
     * something is deliberately excluded: that is STORE's business and it is asked first.
     */
    static boolean isPuttingSomethingDown(String value) {
        if (value.contains(" in ") || value.contains(" into ") || value.contains(" inside ")) return false;
        return word(value, "drop") || word(value, "discard") || value.contains("leave behind")
            || SETS_A_THING_DOWN.matcher(value).find()
            || ((value.contains("place") || value.contains("set") || value.contains("put")
                 || value.contains("lay") || value.contains("leave"))
                && (value.contains("on the ground") || value.contains("down here") || value.contains(" aside")));
    }

    /**
     * IS THIS WORD BEING REFUSED RATHER THAN ASKED FOR (#990)?
     *
     * <p>"Quietly withdraw from the brown bear WITHOUT APPROACHING it" was resolved as TAME and the bear let
     * the Chronicle come nearer — a request to back away turned into a request to walk up to a brown bear.
     * The taming rule matched "approach" and "quiet" and had no notion of a negative.
     */
    /** Where the first of these words begins, or -1. */
    private static int earliestOf(String value, String... words) {
        int best = -1;
        for (String w : words) {
            int at = value.indexOf(w);
            if (at >= 0 && (best < 0 || at < best)) best = at;
        }
        return best;
    }

    /**
     * IS THIS SENTENCE ABOUT EATING, WITH THE GATHERING ONLY MENTIONED (#1003)?
     *
     * <p>"Eat the blackberries I just gathered" was resolved as GATHER_PLANT and picked ten more berries.
     * The relative clause refers to an action already taken; it is not a second request. Position settles
     * it, as it does for milk: whichever operative verb the player put FIRST is the one they are asking for.
     */
    static boolean consumptionGovernsOverGathering(String value) {
        int eating = earliestOf(value, "eat ", "eating", "drink", "consume", "taste", "swallow");
        if (eating < 0) return false;
        int gathering = earliestOf(value, "gather", "collect", "forage", "harvest", "pick");
        return gathering < 0 || eating < gathering;
    }

    static boolean refused(String value, String verb) {
        for (String no : new String[]{"without ", "avoid ", "not ", "never ", "rather than ", "instead of "}) {
            int at = value.indexOf(no);
            while (at >= 0) {
                String after = value.substring(at + no.length());
                if (after.startsWith(verb)) return true;
                at = value.indexOf(no, at + 1);
            }
        }
        return false;
    }

    /** Whole-word containment, delegating to the one definition of it — see {@link com.devosphere.draugr.narration.Words}. */
    private static boolean word(String haystack, String w) { return com.devosphere.draugr.narration.Words.word(haystack, w); }

    /**
     * Does a consumption verb come BEFORE the word "milk" (#962)? Then the sentence is about drinking it,
     * not about taking it off an animal, and the milk is a noun. Position, not presence: a rule that only
     * asked whether "drink" appeared anywhere would take `milk the goat and drink it` away from milking.
     */
    private static boolean saidBeforeMilking(String value) {
        int at = -1;
        for (int i = value.indexOf("milk"); i >= 0; i = value.indexOf("milk", i + 1)) {
            boolean leftIsEdge  = i == 0 || !Character.isLetterOrDigit(value.charAt(i - 1));
            boolean rightIsEdge = i + 4 >= value.length() || !Character.isLetterOrDigit(value.charAt(i + 4));
            if (leftIsEdge && rightIsEdge) { at = i; break; }
        }
        if (at < 0) return false;
        String before = value.substring(0, at);
        return word(before, "drink") || word(before, "eat") || word(before, "sip")
            || word(before, "swallow") || word(before, "taste");
    }

    /** The words that may stand between a verb and the noun it governs without breaking the grip. */
    /**
     * One clause saying where a thing you have just made actually went (#904).
     *
     * <p>A making never fails for want of carrying room — the thing is set on the ground in front instead
     * (#19) — and until now nothing said so. A player who wove a basket with a full pack was told only that
     * "a rough basket holds its shape", and then that they were carrying nothing by that name when they
     * tried to put it down. The act was right and the sentence was silent about it.
     *
     * <p>Empty when the thing is in hand, which is the ordinary case and wants no words.
     */
    private static String whereItEndedUp(PhysicalItemService.ItemView made) {
        return made == null || made.ownerId() != null ? ""
            : " It is more than you can carry as you stand, so it rests on the ground where you made it.";
    }

    /**
     * "cutting" used as an adjective for a tool: a cutting blade, edge or flake. That describes a thing and
     * gathers nothing (#897).
     */
    private static final java.util.regex.Pattern A_CUTTING_THING = java.util.regex.Pattern.compile(
        "(?<!\\w)cutting (blade|blades|edge|edges|tool|tools|flake|flakes|stone|stones|implement|implements|knife|board)(?!\\w)");

    /**
     * Whether a cut/pick/pull gathering verb is said, leaving out "cutting" used as an adjective (#897). In
     * "lash the split shut with the bark fibre bundle ... forming a small handheld cutting blade", "cutting" named
     * the blade being made. The gather rules then read it as cutting the fibre and the branch the sentence already
     * held.
     */
    static boolean cutsPicksOrPulls(String value) {
        return GATHERING_VERB.matcher(A_CUTTING_THING.matcher(value).replaceAll(" ")).find();
    }

    /** The mineral words the GATHER_MINERAL rule keeps in code. The catalogue supplies the rest. */
    static boolean namesAMineralLiterally(String value) {
        return value.contains("flint")||value.contains("chert")||value.contains("obsidian")||value.contains("pyrite")||value.contains("quartz")||value.contains("crystal")||value.contains("mineral")||value.contains("salt")||value.contains("ochre")||value.contains("soapstone")||value.contains("sandstone")||value.contains("pumice")||value.contains("granite")||value.contains("basalt")||value.contains("slate")||value.contains("hammerstone")||value.contains("cobble")||value.contains("gravel")||value.contains("river sand")||value.contains("sand bar")||value.matches("(?s).*\\bore\\b.*")||value.contains("tool stone");
    }

    /** Words allowed between "split"/"break" and the mineral: those that decorate a noun or name the piece taken. */
    private static final java.util.Set<String> A_PIECE_OF = java.util.Set.of(
        "off", "away", "loose", "free", "piece", "pieces", "chunk", "chunks", "lump", "lumps", "flake", "flakes",
        "nodule", "nodules", "shard", "shards", "slab", "slabs", "block", "blocks", "spall", "spalls");

    /**
     * Whether "split" or "break" GOVERNS a mineral here, rather than just sharing a sentence with one (#897).
     *
     * <p>This asks the same question as {@link #makingGoverns} (#902), with extra words allowed in between for
     * the piece being taken ({@code break off a flake of flint}). The mineral must be named within the three
     * words where the walk stops, so a mineral named later, after some other noun, does not count. The catalogue
     * is checked as well, so a mineral missing from the literal list is governed the same way.
     */
    private boolean breaksOutAMineral(String value) {
        String[] said = value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim().split(" ");
        for (int at = 0; at < said.length; at++) {
            if (!said[at].startsWith("split") && !said[at].startsWith("break") && !said[at].startsWith("broke")) continue;
            int next = at + 1;
            while (next < said.length && next - at <= 5
                   && (DECORATES_A_NOUN.contains(said[next]) || A_PIECE_OF.contains(said[next]))) next++;
            if (next >= said.length) continue;
            // The three words where the walk stops: enough for "precision tool stone", where the hand-kept list
            // knows only its last two words. Not enough to reach past another noun to a mineral beyond it.
            String head = String.join(" ", java.util.Arrays.copyOfRange(said, next, Math.min(said.length, next + 3)));
            if (namesAMineralLiterally(head) || items.namesADugMineral(head)) return true;
        }
        return false;
    }

    private static final java.util.Set<String> DECORATES_A_NOUN = java.util.Set.of(
        "a", "an", "the", "some", "my", "more", "another", "one", "two", "three", "up", "out", "into", "of",
        "dry", "fine", "loose", "new", "fresh", "good", "proper", "small", "little", "bit", "handful", "wad", "bundle",
        // THE WORDS THAT DECORATE A MATERIAL, added when this test was put in front of the gather rules
        // (#897). "gather plant fiber", "cut long dry grass" and "pull up flexible roots" are the sentences
        // that must keep working, and in every one of them the verb reaches its noun across words like
        // these. Each is a word that can only qualify the thing named after it — never a thing in itself,
        // which is what would let a verb govern across a noun it was not talking about.
        "plant", "green", "wild", "soft", "long", "short", "thin", "flat", "flexible", "inner", "outer",
        "raw", "spare", "few", "several", "plenty", "enough", "any", "all", "that", "this", "those", "these",
        // AND THE WORDS A PLAYER REACHES FOR WHEN BEING PRECISE (#989/#1018). "Gather 4 FALLEN DRY branches
        // from the immediate surroundings" missed the branch gatherer and was answered by combing the
        // ground for two, while the blunter "gather dry branches" worked — so describing what you wanted
        // more carefully got you less of it. Each of these can only qualify the thing named after it.
        "fallen", "dead", "deadwood", "broken", "thick", "stout", "straight", "ripe", "standing",
        // "for" is how a taking verb reaches its object — forage FOR plant fibre, dig FOR clay, search FOR
        // flint. It was the single phrase of the 147 already held that this rule moved, which is as precise
        // a signpost as a missing word ever gets. "with" and "from" are deliberately NOT here: they are what
        // a sentence uses to name the material it is building something OUT of, which is the case this whole
        // rule exists to stop claiming.
        "for");

    /**
     * Whether one of these verbs GOVERNS this word, rather than merely sharing a sentence with it.
     *
     * <p>Every collision this classifier has ever produced came from asking two questions at once: is a making
     * word anywhere in the sentence, and is the noun anywhere in the sentence. A long, well-written command
     * answers yes to both by accident. #902 is the clearest case there is — an ignition described in full
     * ("...until a glowing ember FORMS, easing the ember into the dry TINDER nest...") was taken as a request
     * to MAKE tinder, and refused for want of the very nest the sentence was holding.
     *
     * <p>So: the verb must stand before the word with nothing between them but the words that decorate a noun.
     * That accepts "make tinder", "prepare a dry tinder nest", "form a tinder bundle" and "gather more
     * tinder", and rejects a verb that belongs to some other noun nine words away.
     *
     * <p>Pure and static: no database, no state, testable as arithmetic.
     *
     * @param value the normalised action text
     * @param noun  the word the verb must govern
     * @param verbs the verbs that count as governing it
     */
    /** The verbs that mean a person is taking a material, for {@link #gatheringGoverns}. */
    private static final String[] GATHERING_VERBS = {
        "gather", "gathers", "gathering", "collect", "collects", "collecting", "forage", "forages", "foraging",
        "harvest", "harvests", "harvesting", "pick", "picks", "picking", "pull", "pulls", "pulling",
        "cut", "cuts", "cutting", "snip", "snips", "snipping", "mow", "mows", "mowing", "scythe", "scythes",
        "scything", "reap", "reaps", "reaping", "take", "takes", "taking", "get", "gets", "getting",
        "dig", "digs", "digging", "fetch", "fetches", "fetching", "grab", "grabs", "grabbing" };

    /**
     * Whether a gathering verb governs any of these material words (#897, #889).
     *
     * <p>The same question {@link #makingGoverns} asks, with the taking verbs instead of the making ones.
     * Several nouns because a material is named several ways and any of them will do: a sentence is a
     * gather if a taking verb reaches ANY of the words that name the thing.
     */
    static boolean gatheringGoverns(String value, String... nouns) {
        for (String noun : nouns) if (makingGoverns(value, noun, GATHERING_VERBS)) return true;
        return false;
    }

    /**
     * Whether this sentence is plainly about MAKING a thing — a making verb standing in front of a noun.
     *
     * <p>Used to keep prospecting off a sentence that names a mineral it already has (#897). Deliberately
     * not a bare "contains a making word": `dig for flint to make an axe` carries one in a purpose clause
     * and is still a request to dig.
     */
    static boolean aMakingGovernsThisSentence(String value) {
        if (value == null) return false;
        String[] said = value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim().split(" ");
        for (int at = 0; at < said.length - 1; at++)
            if (MAKING_SOMETHING.matcher(said[at]).matches()) {
                // ...and the word it governs is not the start of a purpose clause ("to make an axe").
                if (at > 0 && said[at - 1].equals("to")) continue;
                return true;
            }
        return false;
    }

    private static final java.util.Set<String> OPENS_A_REQUEST = java.util.Set.of(
        "i", "ll", "will", "please", "now", "then", "so", "let", "me", "carefully", "quickly", "neatly", "slowly");
    private static final java.util.Set<String> WRITING_VERBS = java.util.Set.of(
        "write", "jot", "inscribe", "scribble", "scrawl", "pen", "record");
    /** "log" and "account" are left out on purpose: a log is firewood here, and an account is settled. */
    private static final java.util.Set<String> WRITTEN_THINGS = java.util.Set.of(
        "journal", "journals", "note", "notes", "entry", "entries", "diary", "record", "records", "memo", "list");

    /**
     * Whether the sentence is a request to WRITE something down (#891): after the words that only open a
     * request, its first word is a writing verb, and a writing noun follows within four words of it — "write a
     * field journal", "jot down a note", "write in my journal". Only the words before any colon are read,
     * because everything after it is the entry.
     */
    static boolean aWriteOpensTheSentence(String value) {
        if (value == null) return false;
        int colon = value.indexOf(':');
        String opening = (colon >= 0 ? value.substring(0, colon) : value).toLowerCase(Locale.ROOT);
        String[] said = opening.replaceAll("[^a-z]+", " ").trim().split(" ");
        int at = 0;
        while (at < said.length && OPENS_A_REQUEST.contains(said[at])) at++;
        if (at >= said.length || !WRITING_VERBS.contains(said[at])) return false;
        for (int next = at + 1; next < said.length && next - at <= 4; next++)
            if (WRITTEN_THINGS.contains(said[next])) return true;
        return false;
    }

    /** What may follow "rest" when it is the Chronicle resting, not a thing being rested on something (#1154). */
    private static final java.util.Set<String> RESTING_ON = java.util.Set.of(
        "for", "a", "an", "awhile", "beside", "by", "near", "in", "inside", "under", "until", "till", "here", "there",
        "now", "up", "against", "on", "my", "and", "then", "while", "within", "at", "out", "easy", "quietly", "briefly");

    /**
     * Whether the sentence OPENS with resting or sleeping, after the words that only open a request (#1154).
     * "SLEEP", "REST", or null. Pure.
     *
     * <p>"rest" is held to the intransitive: "rest for two hours beside the banked fire" is the Chronicle resting,
     * "rest the pot on the coals" is setting a pot down, so the word after it must be one of {@link #RESTING_ON}
     * or nothing at all.
     */
    static String aRestOpensTheSentence(String value) {
        if (value == null) return null;
        String[] said = value.toLowerCase(Locale.ROOT).replaceAll("[^a-z]+", " ").trim().split(" ");
        int at = 0;
        while (at < said.length && (OPENS_A_REQUEST.contains(said[at]) || "go".equals(said[at]) || "try".equals(said[at])
                                    || "to".equals(said[at]))) at++;
        if (at >= said.length) return null;
        String verb = said[at], next = at + 1 < said.length ? said[at + 1] : "";
        if (verb.equals("sleep") || verb.equals("nap") || verb.equals("doze")) return "SLEEP";
        // "lie down" and "bed down" only with nothing after, or a resting word: "bed down the stock" is tending the
        // animals, and "lay down the spear" is putting it down, so "lay" is not read at all.
        String after = at + 2 < said.length ? said[at + 2] : "";
        if ((verb.equals("lie") || verb.equals("bed")) && next.equals("down") && (after.isEmpty() || RESTING_ON.contains(after)))
            return "SLEEP";
        if (verb.equals("rest") && (next.isEmpty() || RESTING_ON.contains(next))) return "REST";
        return null;
    }

    /** "bank" said as a VERB: bank, banks, banking. Not "the banked fire", which is where it is, nor "riverbank". */
    private static final Pattern BANKING_IT = Pattern.compile("\\bbank(?:s|ing)?\\b");

    /** The verbs that open a hunt (#1151). Only these two: "kill", "attack" and "spear" are said of kept stock, fish and fights alike. */
    private static final java.util.Set<String> HUNTING_VERBS = java.util.Set.of("hunt", "hunts", "stalk", "stalks");

    /**
     * Whether the sentence's opening verb, after the words that only open a request, is a hunting verb (#1151).
     * Pure. "Hunt an ibex with the spear, approaching quietly" opens with a hunt; "approach the ibex quietly"
     * and "how do I hunt an ibex" do not.
     */
    static boolean aHuntOpensTheSentence(String value) {
        if (value == null) return false;
        String[] said = value.toLowerCase(Locale.ROOT).replaceAll("[^a-z]+", " ").trim().split(" ");
        int at = 0;
        while (at < said.length && (OPENS_A_REQUEST.contains(said[at]) || "go".equals(said[at]) || "try".equals(said[at])
                                    || "to".equals(said[at]))) at++;
        return at < said.length && HUNTING_VERBS.contains(said[at]);
    }

    /**
     * WHETHER AN ANIMAL TO HUNT IS NAMED, the one vocabulary the hunt rules share (#1151). This used to sit
     * inline in classifyLegacy's hunt rule. It is one reader now, so the opening-verb rule in classify and the
     * legacy rule cannot disagree about what counts as quarry.
     */
    private boolean namesQuarryToHunt(String value) {
        return value.contains("animal")||value.contains("wildlife")||value.contains("creature")||value.contains("beast")
            ||word(value,"deer")||word(value,"boar")||word(value,"wolf")||word(value,"hare")||word(value,"rabbit")
            ||word(value,"fox")||word(value,"elk")||word(value,"aurochs")||word(value,"bear")||word(value,"goat")
            ||word(value,"bird")
            // AND EVERY OTHER ANIMAL THE WORLD HOLDS (#99). The eleven literals above are kept because a literal
            // cannot regress and two of them name no species at all; what they could not do is grow. The catalogue
            // holds ~190 species and this gate knew eleven, so `hunt the hedgehog`, `stalk the lynx` and `spear the
            // beaver` reached NOTHING while confront() stood ready to read any of them by name.
            // "something"/"anything" are the generic words, and confrontWhateverIsHere has always existed to answer
            // them. See WildlifeEncounterService.namesWildQuarry for why MONSTRUM is excluded.
            ||word(value,"something")||word(value,"anything")||wildlife.namesWildQuarry(value);
    }

    /** The verbs a piece of work is begun with, for "what do I need to ___". */
    private static final String MAKING_VERBS =
        "make|build|set|craft|construct|raise|dig|weave|lay|put up|sew|carve|knap|lash|rig|string|forge|smelt|tan|brew";
    /**
     * The shapes of a requirement question (#1152). Each needs a requirement word AND something after it that
     * names the work: "for", "to" with a making verb, or a materials/requirements noun. The bare "what do I need"
     * is the body's question and is left to it.
     */
    private static final Pattern A_REQUIREMENT_QUESTION = Pattern.compile(
        "\\bwhat (?:materials?|things|items|supplies|stuff|else|parts|tools?)\\b.{0,40}\\b(?:need|needed|require|required|missing|lack|lacking|short of)\\b.{0,12}\\b(?:for|to)\\b"
        + "|\\bwhat (?:am i|are we|is) (?:missing|lacking|short of|needed|required)\\b.{0,12}\\b(?:for|to)\\b"
        + "|\\bwhat (?:do|would|will|should) (?:i|we|you|one) (?:need|require|want)\\b.{0,6}\\b(?:for|to (?:" + MAKING_VERBS + "))\\b"
        + "|\\bwhat (?:does|would|will) (?:a|an|the|it|my|one)\\b.{0,40}\\b(?:need|require)\\b"
        + "|\\bwhat (?:is|are) (?:the )?(?:requirements?|materials?|bill|ingredients|components) (?:for|of|to)\\b");

    /**
     * HOW-TO, about a thing whose bill can be said (#1152). `how can I set a snare` SET a snare. In this world the
     * work is done by saying it, so what a player asking how needs is what it takes. Held to the traps and camp
     * structures, whose rules would otherwise build: `how can I make my way north` and `how do I dig for water`
     * are not asking for a bill, and a how-to about a catalogue work is left where it was.
     */
    private static final Pattern A_HOW_TO = Pattern.compile(
        "^(?:how (?:can|could|do|would|should|might) (?:i|we|one|you) (?:go about )?(?:" + MAKING_VERBS + ")\\b)");
    private static final Pattern NAMES_A_TRAP = Pattern.compile("\\b(?:traps?|snares?|deadfalls?)\\b");

    /** Whether the sentence asks what a piece of work takes, rather than asking for the work (#1152). Pure. */
    static boolean askingWhatAWorkTakes(String value) {
        if (value == null) return false;
        String v = value.toLowerCase(Locale.ROOT).replace('\u2019', '\'');
        return A_REQUIREMENT_QUESTION.matcher(v).find()
            || (A_HOW_TO.matcher(v).find()
                && (NAMES_A_TRAP.matcher(v).find() || com.devosphere.draugr.construction.ConstructionService.structureNamedIn(v) != null));
    }

    private static final Pattern ENTRY_AFTER_A_WORD = Pattern.compile("(?is)\\b(?:about|that)\\s+(.+)$");

    /**
     * What a write sets down (#891): everything after the colon, or — when the player wrote no colon — after the
     * first "about" or "that", so "write a field journal about the oak stand" records the oak stand rather than
     * nothing. Null when the sentence carries no entry at all.
     */
    static String entryBody(String text) {
        if (text == null) return null;
        Matcher m = WRITE_CONTENT.matcher(text);
        boolean found = m.find();
        if (!found) { m = ENTRY_AFTER_A_WORD.matcher(text); found = m.find(); }
        if (!found) return null;
        String body = m.group(1).trim();
        return body.isEmpty() ? null : body;
    }

    /** Is this word a number the player wrote as a count — "4 branches", "four branches"? */
    static boolean isACount(String word) {
        return word.matches("\\d{1,3}") || SPELLED_OUT.containsKey(word);
    }

    static boolean makingGoverns(String value, String noun, String... verbs) {
        if (value == null) return false;
        String[] said = value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim().split(" ");
        java.util.Set<String> governing = java.util.Set.of(verbs);
        for (int at = 0; at < said.length; at++) {
            if (!said[at].equals(noun)) continue;
            for (int back = at - 1; back >= 0 && at - back <= 4; back--) {
                if (governing.contains(said[back])) return true;
                // A COUNT DECORATES A NOUN EXACTLY AS AN ADJECTIVE DOES (#989/#1018). This walk-back broke
                // on any word not in DECORATES_A_NOUN, and a bare numeral is not in it — so STATING A
                // QUANTITY CHANGED WHICH ACTION RAN. Measured live:
                //
                //   gather dry branches     -> GATHER_BRANCHES, "gather what dry wood it has to give"
                //   gather 4 dry branches   -> FORAGE_GROUND,   "you comb the ground", 2 to hand
                //
                // The player who was precise got the worse answer, which is the opposite of what precision
                // should buy. "four" breaks it the same way, so both forms are let through.
                if (!DECORATES_A_NOUN.contains(said[back]) && !isACount(said[back])) break;
            }
        }
        return false;
    }

    /**
     * Whether the sentence asks WHERE a thing of yours is, rather than what you have (#37).
     *
     * <p>Deliberately NOT "where is the ...". {@code where is the nearest water} and {@code how far to the
     * river} are questions about the country and WHICH_WAY answers them; claiming the bare form would answer a
     * question about the land with a list of what is in the pack. Only the possessive forms, which are
     * unambiguously about a thing of yours.
     */
    /**
     * Whether the sentence ASKS ABOUT a thing rather than doing it (#37).
     *
     * <p>Read by the activity rules that are driven by a noun, so a question plainly addressed to somebody is
     * not carried out as the act the noun belongs to. {@code ask about the fishing} reached FISH and put the
     * Chronicle in the water with open hands; {@code ask what they call this place} reached DESIGNATE and tried
     * to rename the ground.
     *
     * <p>Held in the composer as well as in the people vocabulary, because those phrases only fire within reach
     * of an isle — and the sentence is no more an act of fishing on empty country than it is beside one.
     */
    private static boolean askingAboutSomething(String value) {
        return value.startsWith("ask ")||value.contains("ask about")||value.contains("ask them")
            || value.contains("ask what")||value.contains("ask how")||value.contains("ask after")
            || value.contains("ask whether")||value.contains("ask where")||value.contains("ask the");
    }

    private static boolean askingWhereAThingIs(String value) {
        return value.contains("where is my")||value.contains("where are my")||value.contains("where's my")
            || value.contains("where did i put")||value.contains("where did i leave")||value.contains("where did i set")
            || value.contains("where have i left")||value.contains("where did i last");
    }

    /**
     * Whether the WHOLE sentence asks what the Chronicle has on them (#37/#99).
     *
     * <p>Whole sentences, not substrings, because the stems are the front of other questions: {@code what do i
     * have} begins {@code what do i have to eat} (the food reading's, and claimed earlier) and {@code what do i
     * have to do}, which is no question about a pack at all. And {@code in my pack} is the tail of {@code put the
     * knife in my pack}, which is STORE's. So a container is only heard after a looking or asking verb that
     * opens the sentence.
     */
    private static final java.util.Set<String> WHAT_YOU_HAVE = java.util.Set.of(
        "what do i have", "what have i got", "what have i", "what do i have on me", "what do i have with me",
        "what have i got with me", "what am i holding", "what do i own", "show me what i have",
        "what do i have left", "what have i got left", "what is in my hand", "what is in my hands",
        "what do i have in my hands", "inventory", "my inventory", "check inventory", "check my inventory",
        "show my inventory", "list my things", "list what i have", "check my things", "check my belongings");
    /** The containers a Chronicle carries, named once so two matchers cannot drift apart over them. */
    private static final String A_CONTAINER_OF_YOURS = "pack|bag|backpack|pouch|sack|satchel|basket|kit";
    private static final Pattern IN_MY_CONTAINER = Pattern.compile(
        "(what is|what do i have|what have i got|look|have a look|rummage|go|check what is) (in|inside|through) "
        + "(my|the) (" + A_CONTAINER_OF_YOURS + ")|check my (pack|bag|backpack|satchel|kit)");
    /** Inside something you are carrying, in any phrasing - the guard a question about the GROUND must not pass. */
    private static final Pattern INSIDE_SOMETHING_OF_YOURS = Pattern.compile(
        "(?<!\\w)(in|inside) (my|the) (" + A_CONTAINER_OF_YOURS + ")(?!\\w)");

    /**
     * Whether the sentence ASKS what lives on this ground, rather than telling the Chronicle to go and look (#37).
     *
     * <p>The kingdom is read by {@link ExaminationService#kindNamed}, which is the matcher the reading itself
     * uses to decide what it is answering about. Asking that one means routing and reading can never disagree
     * about which sentences name a kind, and neither can fall behind the other when either grows a word. A
     * second list of kingdom words written here is how this project gets two matchers and one defect, which it
     * has now done five times in a single cycle.
     *
     * <p>The kind must follow "what" or "which" directly, or the sentence must open "is there"/"are there".
     * Every looser shape was measured first and belongs to somebody else: `what can i make from bird bone` is
     * JUDGE_LEARNING, `what should i do with the fish` is JUDGE_WORK_IN_HAND, `which of these fish can i eat` is
     * JUDGE_FOOD and `what birds can i scare off the crop` is SCARE_BIRDS. All four of those rules sit above this
     * one, so placement alone would hold them; the adjacency rule and the making guard hold them a second time,
     * because a rule that is only safe where it happens to stand is one edit away from not being safe.
     *
     * <p>A container of your own is excluded. `are there fish bones in my pack` and `is there a frog in my pack`
     * ask what you are CARRYING, and answering them about the ground would be #845's defect over again - asked
     * what is in a thing, answered about something else entirely.
     */
    private static boolean asksWhatLivesHere(String value) {
        if (INSIDE_SOMETHING_OF_YOURS.matcher(value).find()||MAKING_SOMETHING.matcher(value).find()) return false;
        if (!namesALivingKind(value)) return false;
        if (value.startsWith("is there")||value.startsWith("are there")) return true;
        Matcher asked = ASKS_WHICH_KIND.matcher(value);
        return asked.find()&&namesALivingKind(asked.group(1));
    }
    private static final Pattern ASKS_WHICH_KIND = Pattern.compile("^(?:what|which) (\\w+)");
    /**
     * A kind of living thing, by the reading's own matcher plus the three words for living things in general,
     * which name no kingdom and so are none of kindNamed's business.
     */
    private static boolean namesALivingKind(String said) {
        return ExaminationService.kindNamed(said) != null
            ||word(said,"wildlife")||word(said,"animals")||word(said,"creatures");
    }


    /**
     * Whether the sentence asks whether the body NEEDS something, rather than asking for it to be done (#37/#99).
     *
     * <p>Whole sentence with a short tail. {@code should i eat} is a question about the Chronicle;
     * {@code should i eat the death cap} is a question about a mushroom and belongs to the food reading, so the
     * act word has to end the sentence or be followed only by a word like "here", "now" or "yet".
     *
     * <p>{@code do i need to eat} and {@code do i need a drink} already answered with the body reading before
     * this existed — that is what settled the intent; these are the forms that slipped past it to the act.
     */
    private static final Pattern ASKS_IF_THE_BODY_NEEDS = Pattern.compile(
        "^(do i need to|do i need a|do i have to|should i|ought i to|is it time to|is it time i|can i|may i|"
      + "had i better|would i be better)\s+"
      + "(sleep|rest|eat|drink|wash|bathe|lie down|sit down|warm up|cool off|cool down|dry off|get warm|get dry|"
      + "have a rest|have a drink|have a wash|have something to eat|had a rest|had a drink|had a wash|had something to eat|take a nap|nap)"
      + "(\s+(here|now|yet|again|tonight|soon|first|a while|for a while|already|at all))*$");

    private static boolean asksIfTheBodyNeeds(String value) {
        return ASKS_IF_THE_BODY_NEEDS.matcher(normalisedQuestion(value)).matches();
    }

    /**
     * Whether the sentence asks after a part of the Chronicle's own body (#37/#99).
     *
     * <p>Whole words, because this project has paid for the substring six times: {@code arm} is inside
     * <i>warm</i>, <i>harm</i> and <i>armour</i>, {@code ear} inside <i>bear</i>, <i>spear</i> and <i>year</i>,
     * {@code hip} inside <i>ship</i>, {@code rib} inside <i>ribbon</i>, {@code back} inside <i>backpack</i>.
     *
     * <p>DELIBERATELY NOT HERE: {@code calf}, which is a young cow and belongs to the stock reading; and
     * {@code bone}, {@code skin}, {@code gut}, {@code heart} and {@code nail}, every one of which is a material
     * or a quarry part in this catalogue. A keeper asking after a calf means the animal, and nobody asks after
     * their own lungs — so the ambiguous words are left to the readings that already own them.
     */
    private static final String[] OWN_BODY_PARTS = {
        "leg", "legs", "arm", "arms", "hand", "hands", "foot", "feet", "head", "shoulder", "shoulders",
        "knee", "knees", "ankle", "ankles", "wrist", "wrists", "finger", "fingers", "toe", "toes",
        "chest", "belly", "stomach", "neck", "elbow", "elbows", "back", "hip", "hips", "eye", "eyes",
        "face", "throat", "jaw", "heel", "heels", "shin", "shins", "rib", "ribs", "mouth", "nose",
        "lip", "lips", "tooth", "teeth", "ear", "ears", "thumb", "thumbs", "palm", "palms"};

    private static boolean asksAboutABodyPart(String value) {
        String said = normalisedQuestion(value);
        // Only a QUESTION about it. "bind my hand" is an act and TREAT_WOUND's; "cut the leg off" is butchery.
        boolean asking = said.startsWith("how is my") || said.startsWith("how are my")
            || said.startsWith("how is the") || said.startsWith("how does my")
            || said.startsWith("what is wrong with my") || said.startsWith("is my") || said.startsWith("are my")
            || said.startsWith("check my") || said.startsWith("look at my");
        if (!asking) return false;
        for (String part : OWN_BODY_PARTS) if (word(said, part)) return true;
        return false;
    }

    /** Lower-cased, contractions opened out, punctuation dropped and spaces squeezed — for whole-sentence tests. */
    private static String normalisedQuestion(String value) {
        return value.toLowerCase(Locale.ROOT).replace("what's", "what is").replace("whats", "what is")
            .replace("i'm", "i am").replace("im ", "i am ").replace("don't", "do not")
            .replaceAll("[^a-z ]+", " ").replaceAll("\s+", " ").trim();
    }

    /**
     * Whether a loose STONE is the only thing the sentence names (#916).
     *
     * <p>The one guard that lets a stone be given an edge rather than have one put back. Whole-word through
     * {@link com.devosphere.draugr.item.StoneShaping#namesAStone}, so "whetstone", "cornerstone" and
     * "millstone" are not stones for this purpose -- they are one word each, and a whetstone is emphatically
     * a tool somebody is sharpening something ON.
     *
     * <p>The list is of OTHER THINGS, not of stones, and it is the narrow half of the question on purpose: a
     * sentence naming a tool, a garment or a built thing keeps its mending whatever else it mentions. Only a
     * sentence whose single noun is a stone comes out of this rule.
     *
     * <p><b>WHOLE WORDS, and the first cut of this was not.</b> Written with {@code value.contains}, which is
     * how every substring defect in this file began, the word "pen" in the list matched <i>shar-PEN</i> --
     * so {@code sharpen the stone} was still refused as a mending while {@code put an edge on the stone}
     * worked, and the two differ in nothing a player could see. "line" inside "outline" and "saw" inside
     * "sawdust" were waiting behind it. Measured, not reasoned about.
     */
    private static boolean onlyARawStoneIsNamed(String value) {
        if (!com.devosphere.draugr.item.StoneShaping.namesAStone(value)) return false;
        for (String somethingElse : new String[]{
                // tools and weapons, which really do go blunt and really are mended
                "knife", "blade", "axe", "adze", "chisel", "hatchet", "maul", "spear", "arrow", "awl",
                "scraper", "burin", "sickle", "scythe", "saw", "needle", "hook", "pick", "hoe", "shovel",
                "bow", "sword", "club", "hammer", "pestle", "mortar", "quern", "whetstone", "sling",
                // worn and carried things
                "boot", "shoe", "shirt", "cloak", "coat", "hood", "mitten", "glove", "belt", "pouch",
                "basket", "net", "rope", "cord", "line", "sack", "bag", "pack", "waterskin", "pot", "bowl",
                // hafts and the things stone gets built into
                "haft", "handle", "shaft", "wall", "hearth", "pit", "ring", "fence", "pen", "floor",
                "course", "oven", "kiln", "forge", "chimney", "roof", "door", "path", "step", "bridge"})
            if (com.devosphere.draugr.item.StoneShaping.saidAs(value, somethingElse)
                || com.devosphere.draugr.item.StoneShaping.saidAs(value, somethingElse + "s")) return false;
        return true;
    }

    private static boolean asksWhatYouHave(String value) {
        String said = value.toLowerCase(Locale.ROOT).replace("what's", "what is").replace("whats", "what is")
            .replaceAll("[^a-z ]+", " ").replaceAll("\\s+", " ").trim();
        return WHAT_YOU_HAVE.contains(said) || IN_MY_CONTAINER.matcher(said).matches();
    }


    /**
     * WHAT YOU HAVE ABOUT YOU, ASKED IN THE PLAINEST WORD FOR IT (#988).
     *
     * <p>{@code WHAT_YOU_HAVE} is a closed set of literal sentences, and this file's own comments call that
     * "the literal-phrasing trap" twice. Measured on the shipped classifier: {@code check my belongings} and
     * {@code what am i wearing} both reached the gear stocktake, while <b>every form of the garment word</b>
     * reached nothing at all — {@code check my clothing}, {@code check my clothes}, {@code what clothes do i
     * have}, {@code check my possessions}, {@code check what i am carrying}, and #988's own reported step,
     * {@code Check what clothing and belongings I have}, which the trace records as UNKNOWN/FAILED. So this is
     * the FRAME rather than six more literals, which would be the same defect with a longer list.
     *
     * <p>TWO CONDITIONS, AND THE OPENING WORD IS THE WHOLE GUARD. The sentence must OPEN as a question or an
     * inspection, and it must name the worn-or-carried. Anchoring the asking word at the head is what keeps
     * the acts that do things TO clothes: {@code wash my clothes}, {@code dry my clothing}, {@code mend my
     * clothes}, {@code line my garments} and {@code make clothes} all open with their own verb and none of
     * them can reach this, with nothing held back in a list of exceptions.
     *
     * <p>And a making guard besides, because {@code what clothing should i make} opens with "what" and names
     * the garment word — that question belongs to the making reading, which sits above this. A rule that is
     * only safe where it happens to stand is one edit away from not being safe.
     */
    private static final Pattern WORN_OR_CARRIED_OF_YOURS = Pattern.compile(
        "\\b(clothing|clothes|garments|belongings|possessions|effects|gear|equipment|kit)\\b");
    private static final Pattern ASKS_RATHER_THAN_ACTS = Pattern.compile(
        "^(check|look over|look through|look at|go over|take stock of|review|list|show me|tell me|what|which"
        + "|how many|do i have|have i)\\b");
    /** Doing something TO the cloth, which is never a stocktake OF it. */
    private static final Pattern WORKS_ON_IT_RATHER_THAN_COUNTS_IT = Pattern.compile(
        "\\b(make|making|craft|crafting|sew|sewing|weave|weaving|mend|mending|repair|repairing|fix|fixing"
        + "|wash|washing|dry|drying|patch|patching|line|lining|wear|put on|take off|remove)\\b");

    private static boolean asksForAStocktakeOfWhatYouHaveAboutYou(String value) {
        String said = value.toLowerCase(Locale.ROOT).replace("'", "")
            .replaceAll("[^a-z ]+", " ").replaceAll("\\s+", " ").trim();
        if (!ASKS_RATHER_THAN_ACTS.matcher(said).find()) return false;
        // "check what i am carrying" names no noun for it at all — the carrying IS the noun.
        boolean namesWhatYouHave = WORN_OR_CARRIED_OF_YOURS.matcher(said).find()
            || said.matches(".*\\b(i am|im) carrying\\b.*") || said.matches(".*\\bwhat i carry\\b.*");
        return namesWhatYouHave && !WORKS_ON_IT_RATHER_THAN_COUNTS_IT.matcher(said).find();
    }

    /**
     * Whether the sentence is the player SAYING what their own body is doing (#37).
     *
     * <p>Sixteen of twenty such statements reached nothing, while {@code I am tired}, {@code I am hungry},
     * {@code I am thirsty} and {@code I feel ill} all worked — because the body rule is a list of literal
     * phrases, and its own comments already call that out twice as "the literal-phrasing trap". Adding a few
     * more phrases would be the same defect with a longer list, so this is the FRAME instead: first person, a
     * copula, and the condition word at the END of the sentence.
     *
     * <p><b>The end-anchor is the whole guard.</b> "I am cut" is a wound; "I am cutting the hide" is work, and a
     * rule that merely looked for "cut" somewhere after "I am" would have taken both. Anchoring the condition as
     * the last thing said separates them with nothing held back in a list of exceptions.
     *
     * <p>Each family is routed where the game ALREADY sends its own nearest synonym — bleeding to the dressing
     * that {@code stop the bleeding} reaches, cold to the warming that {@code I am freezing} reaches, wet to the
     * drying that {@code dry my clothes} reaches. Every one of those acts answers a bare statement honestly when
     * there is nothing to do ("you go over yourself and find nothing open and nothing bleeding"), so a statement
     * is reported on when it is only a statement and acted on when there is something to act on.
     */
    /**
     * What a person can call a part of themselves, or the cloth on it — a CLOSED set, and closed on purpose.
     *
     * <p>The first cut of this allowed any {@code my <noun>}, and took <b>"my goat is sick"</b> as a reading of
     * the player's own body. A keeper saying that about an animal, answered with their own chill and hunger, is
     * precisely the confident wrong answer this whole slice exists to remove — and it would have been a new one.
     *
     * <p>Excluding animals instead would mean a list of species that misses whichever one I forgot. A person's
     * parts do not grow, so naming them is honest and cannot take a sentence about a goat, a knife or a boot.
     * The worn things are here beside them because drying is what the body and its cloth share: "dry my clothes"
     * already reaches DRY_BODY.
     */
    private static final String MY_OWN =
            "hand|hands|finger|fingers|thumb|arm|arms|elbow|shoulder|shoulders|foot|feet|toe|toes|ankle|leg|legs"
          + "|knee|knees|head|face|ear|ears|eye|eyes|nose|mouth|lip|lips|neck|throat|back|side|ribs|chest|belly"
          + "|stomach|gut|skin|wrist|hip|hips|scalp|jaw|tooth|teeth|body"
          + "|clothes|clothing|boots|shoes|socks|cloak|coat|shirt|trousers|mittens|gloves|hood|cap|hat";

    /** The acts done where you live: lying up, keeping yourself, eating and tending yourself (#1172). */
    private static final java.util.Set<String> DONE_UNDER_THE_ROOF = java.util.Set.of(
        "SLEEP", "REST", "SHELTER_BODY", "WARM_BODY", "DRY_BODY", "MAKE_BED", "EAT", "DRINK", "TREAT_WOUND", "TREAT_ILLNESS");
    private static final java.util.regex.Pattern IN_THE_OPEN = java.util.regex.Pattern.compile(
        "\\b(outdoors|outside|out of the (hut|shelter|smoke)|in the open( air)?|open air|fresh air|under the (sky|stars)|by the fire outside)\\b");

    /**
     * Whether an act's span is spent under a shelter's roof (#1172). Pure.
     *
     * <p>The game keeps no place for a body within a tile, so this is decided by the act: lying up, keeping yourself
     * warm and dry, eating and tending yourself are done where you live; work, gathering and travel are done in the
     * open. Words that put the act outside ("outdoors", "in the fresh air", "outside") take it out from under
     * the roof whatever the act. Where there is no enclosing shelter, the answer does not matter: there is no roof.
     */
    static boolean underTheRoof(String intent, String lowerText) {
        if (lowerText != null && IN_THE_OPEN.matcher(lowerText).find()) return false;
        return DONE_UNDER_THE_ROOF.contains(intent);
    }

    private static final java.util.regex.Pattern NURSING_VERB = java.util.regex.Pattern.compile(
        "\\b(treat|treating|ease|easing|tend|tending|nurse|nursing|cure|curing|break|soothe|doctor|medicate|dose|fight off|bring down|bring)\\b");
    private static final java.util.regex.Pattern A_SICKNESS_OF_MY_OWN = java.util.regex.Pattern.compile(
        "\\b(my|the|this|this cursed)\\s+(fever|illness|sickness|ague|chills|chill and fever|flux)\\b|\\bmyself through\\b");
    private static final java.util.regex.Pattern A_WOUND_WORD = java.util.regex.Pattern.compile(
        "\\b(wound|wounds|cut|gash|bleeding|bandage|bind|dressing|splint)\\b");

    /**
     * Whether the words ask to nurse the Chronicle's own sickness (#1171): a nursing verb with a fever, an illness
     * or a sickness that is theirs. A sentence that also names a wound is the dressing's, and the beasts' fevers are
     * TEND_ANIMAL's, claimed before this. Pure.
     */
    static boolean nursingASickness(String value) {
        if (value == null) return false;
        return NURSING_VERB.matcher(value).find() && A_SICKNESS_OF_MY_OWN.matcher(value).find()
            && !A_WOUND_WORD.matcher(value).find();
    }

    /**
     * What nursing a sickness can honestly say (#1171), from the body's own figures. Pure.
     *
     * <p>The game has no cure for a fever and pretends none. Illness is thrown off by the physiology tick only while
     * NOTHING is feeding it (filth, sodden cold, an open hurt past sixty, smoke, refuse) and the body is kept warm,
     * dry, clean, fed, watered and rested. So the true answer to "treat my fever" is the remedy in hand, if there
     * is one, and the things this body is doing that keep the sickness fed: those are what a player can change.
     */
    static String whatNursingASicknessFinds(int illness, int trend, int hygiene, int wetness, double core, int injury,
                                            boolean dosed) {
        if (illness <= 10) return "You look for the fever and do not find it: your skin is cool and your head is clear. There is nothing here to nurse.";
        StringBuilder b = new StringBuilder(dosed
            ? "You sip the infusion slowly, letting its warmth and the herb settle you. It soothes; it does not break the fever. "
            : "You have nothing steeped or ready that treats a fever. No binding touches a sickness, and you do not pretend one. ");
        java.util.List<String> feeding = new java.util.ArrayList<>();
        if (hygiene <= 10) feeding.add("the filth on you");
        if (wetness >= 70 && core < 36.0) feeding.add("sodden, chilled clothes");
        if (injury >= 60) feeding.add("the hurt in you that has not closed");
        if (!feeding.isEmpty())
            b.append("What is feeding it is ").append(String.join(" and ", feeding)).append(": while that goes on, no rest will mend you. ");
        else if (trend > 0)
            b.append("Something in how you are living is still feeding it. ");
        b.append(trend < 0
            ? "It is easing, slowly. Keep warm, dry, clean, fed and watered, and rest: that is what throws a sickness off."
            : "A sickness is thrown off by keeping yourself warm, dry, clean, fed and watered, and by rest, with nothing feeding it.");
        return b.toString();
    }

    /**
     * RECLAIMED CLAY IS CLAY (#1173). "reclaim" and "salvage" were matched as substrings, so the ADJECTIVE claimed the
     * sentence: "Build a roof smoke vent in the debris hut, daubing the rim with the reclaimed clay" was a DISMANTLE,
     * and Chronicle 60, Critical in winter, took the whole hut apart for one piece of material. Only the verb asks for
     * a taking-apart; "reclaimed" and "salvaged" describe what the thing is made of.
     */
    static final java.util.regex.Pattern SALVAGE_VERB = java.util.regex.Pattern.compile("\\b(reclaim|reclaims|reclaiming|salvage|salvages|salvaging)\\b");
    /** "tear it down", "take this apart": the split verb, with a pronoun only, so "pull the branch down" is never a demolition. */
    static final java.util.regex.Pattern A_PRONOUN_TAKEN_APART = java.util.regex.Pattern.compile("\\b(take|tear|pull) (it|this|that) (apart|down)\\b");

    private static boolean saysOfSelf(String value, String conditions) {
        String s = value.strip().toLowerCase(Locale.ROOT).replaceAll("[.!?]+$", "").replaceAll("\\s+", " ");
        return s.matches("(?:i am|i'm|im|i feel|i felt|i have gone|i've gone) (?:very |really |so |quite |a bit |getting |all )?(?:" + conditions + ")")
            || s.matches("my (?:" + MY_OWN + ") (?:is|are|feels|feel|has gone|have gone) (?:very |really |so |quite |a bit |all )?(?:" + conditions + ")")
            || s.matches("(?:my (?:" + MY_OWN + ")|it) (?:" + conditions + ")");
    }

    /**
     * Whether the sentence is the player SAYING what a thing in their camp is doing (#37).
     *
     * <p>The same shape as a statement about one's own body, one level out, and two of these were not misses but
     * acts in the wrong direction:
     *
     * <pre>
     *   the trap is sprung     -&gt; SNARE — it tried to BUILD a snare
     *   my waterskin is empty  -&gt; EMPTY_CONTAINER — it offered to EMPTY it
     *   the roof is leaking    -&gt; the timber recipe, offering to rive roof shakes
     *   the wall is crumbling  -&gt; the wattle recipe
     *   the fire is dying / has gone out / is low -&gt; nothing at all
     *   the shelter is leaking / falling apart    -&gt; nothing at all
     *   the fence is broken                       -&gt; nothing at all
     * </pre>
     *
     * <p>Saying a thing is empty, and being offered the chance to empty it, is the plainest inversion of the lot.
     *
     * <p>Matched on the WHOLE sentence, exactly as the body frame is, and for the same reason: the anchor is the
     * guard. "the fire is dying" is a report on the fire; "the fire is dying down so I will gather wood" is a
     * longer sentence this deliberately leaves alone rather than guessing at.
     */
    /** What holds water, and what it is when there is none in it — read by the two rules that must agree. */
    private static final String VESSELS = "waterskin|water skin|waterskins|flask|gourd|bucket|vessel|jar|bottle";
    private static final String VESSEL_EMPTY = "empty|dry|run dry|out of water|run out|finished";

    private static boolean saysOfThing(String value, String things, String conditions) {
        String s = value.strip().toLowerCase(Locale.ROOT).replaceAll("[.!?]+$", "").replaceAll("\\s+", " ");
        return s.matches("(?:the|my|our|that|this) (?:" + things + ")"
                       // "needs" and "wants" beside the copulas, because a report and a request are the same
                       // sentence here: "the crop needs weeding" says a thing about the crop exactly as "the
                       // crop is dry" does, and it was the one form of the family that still reached nothing.
                       + " (?:is|are|was|were|has|have|has gone|have gone|is getting|are getting|has got|have got"
                       + "|needs|need|wants|want)"
                       + " (?:all |nearly |almost |quite |very |getting |a bit |right )?(?:" + conditions + ")");
    }

    /**
     * The kinds of ground a person asks the way to, and the biomes each one means (#37).
     *
     * <p>Spoken word first, longest spoken form first within a kind, so "high ground" is not read as "ground".
     * Every biome the generator makes is reachable through one of these; a kind nobody has a word for would be a
     * place that cannot be asked after, which is the defect this answer exists to end.
     */
    private static final String[][] GROUND_ASKED_FOR = {
        {"open water", "OCEAN"}, {"the sea", "OCEAN"}, {"the ocean", "OCEAN"},
        {"the shore", "COAST"}, {"the coast", "COAST"}, {"the beach", "COAST"},
        {"the river", "RIVER_BANK"}, {"the stream", "RIVER_BANK"}, {"the bank", "RIVER_BANK"},
        {"fresh water", "RIVER_BANK|WETLAND"}, {"freshwater", "RIVER_BANK|WETLAND"},
        {"drinking water", "RIVER_BANK|WETLAND"}, {"water", "RIVER_BANK|WETLAND|COAST|OCEAN"},
        {"the marsh", "WETLAND"}, {"the fen", "WETLAND"}, {"the bog", "WETLAND"},
        {"marshland", "WETLAND"}, {"wetland", "WETLAND"}, {"the reeds", "WETLAND"},
        {"high ground", "HIGHLAND|MOUNTAIN"}, {"higher ground", "HIGHLAND|MOUNTAIN"},
        {"the hills", "HIGHLAND"}, {"the hill", "HIGHLAND"}, {"the uplands", "HIGHLAND"},
        {"the mountain", "MOUNTAIN"}, {"the mountains", "MOUNTAIN"}, {"the ridge", "HIGHLAND|MOUNTAIN"},
        {"the woods", "TEMPERATE_FOREST"}, {"the wood", "TEMPERATE_FOREST"}, {"the forest", "TEMPERATE_FOREST"},
        {"the trees", "TEMPERATE_FOREST"}, {"timber", "TEMPERATE_FOREST"},
        {"open ground", "GRASSLAND"}, {"the grassland", "GRASSLAND"}, {"the meadow", "GRASSLAND"},
        {"grazing", "GRASSLAND"}, {"pasture", "GRASSLAND"}, {"the plain", "GRASSLAND"},
        {"a cave", "CAVE_MOUTH|CAVE_INTERIOR"}, {"the cave", "CAVE_MOUTH|CAVE_INTERIOR"},
        {"shelter from the wind", "TEMPERATE_FOREST|CAVE_MOUTH"},
        {"lower ground", "GRASSLAND|WETLAND|RIVER_BANK|COAST"}, {"the valley", "GRASSLAND|RIVER_BANK"},
    };

    /**
     * The phrases above that ask after FRESH water a body could drink or wash in (#1079).
     *
     * <p>Named as a set of the asked-for phrases rather than inferred from the biome column, because the biome
     * column cannot carry the distinction: "lower ground" lists RIVER_BANK and WETLAND among its biomes and is
     * not a question about water, and "the sea" is a question about water that is no use to drink. Only the
     * phrases a person uses when what they want is water to put in them or on them.
     *
     * <p>The salt phrases are deliberately absent. The sea is already findable by its own biome, and a body CAN
     * wash in it (#911) — but a freshwater site never stands on an ocean chunk, so looking for one there would
     * be a query spent to find nothing.
     */
    private static final java.util.Set<String> ASKED_FOR_FRESH_WATER = java.util.Set.of(
        "the river", "the stream", "the bank", "fresh water", "freshwater", "drinking water", "water");

    /**
     * Which way a kind of ground lies (#37).
     *
     * <p>A player moves more often than they do anything else, and the movement axis swept at <b>26 of 42
     * sentences reaching nothing</b>. "which way is the water" was among them, though every piece of the answer
     * was in {@code world_chunk}: the neighbouring biomes, their elevations, and the grid offsets that say which
     * way each one lies. {@code planTravel} only knows places the Chronicle has NAMED, so a kind of ground could
     * be asked for and never found.
     *
     * <p><b>One ring, and only in the light</b>, which is the same bound {@link #skyReading} and the visual
     * context keep: the shape of the next ground over is plain from where anyone stands, and what lies two
     * chunks off is a thing to be scouted rather than known. Inside a cave, or after dark, nothing beyond this
     * ground can be seen and the answer says so rather than reading the map for them.
     *
     * <p>Bearings come from {@link com.devosphere.draugr.world.Compass}, the one place the convention lives.
     */
    private String whichWay(UUID location, String actionText, Instant at) {
        return whichWay(location, actionText, at, 0, 100);
    }
    /**
     * AND "HOW FAR" IS ANSWERED WITH A DISTANCE (#1042, requirement 6).
     *
     * <p>"how far is the marsh" is one of this rule's own triggers, and the answer was a bearing: "west lies
     * marshland". The comment above it already recorded that this question was taken off MEASURE because
     * MEASURE announced a reckoning and delivered no figure -- and then delivered no figure itself. A
     * reckoning announced and not delivered, twice over.
     *
     * <p>Only where the eye reaches. Ground beyond the next tile stays "a thing to be scouted rather than
     * guessed at", unchanged: the world must not hand over knowledge the Chronicle has no way to have. What
     * it can say is how far the ground it can SEE lies, and what crossing it would cost THIS body under THIS
     * load -- the going of the tile being entered, through the same TravelPace the walk itself is charged by,
     * so the estimate and the journey can never disagree.
     */
    private String whichWay(UUID location, String actionText, Instant at, double ladenness, int strengthLeft) {
        String v = actionText == null ? "" : actionText.toLowerCase(Locale.ROOT);
        String asked = null, biomes = null;
        for (String[] kind : GROUND_ASKED_FOR)
            if (groundNamed(v, kind[0]) && (asked == null || kind[0].length() > asked.length())) { asked = kind[0]; biomes = kind[1]; }
        if (asked == null) return null;
        boolean freshWaterAsked = ASKED_FOR_FRESH_WATER.contains(asked);

        java.util.Map<String,Object> here = jdbc.queryForMap(
            "SELECT world_id, grid_x, grid_y, elevation, biome FROM world_chunk WHERE id=?", location);
        String standingOn = (String) here.get("biome");
        boolean dark = isDark(at);
        boolean underground = "CAVE_INTERIOR".equals(standingOn);

        // Standing on it already is the first thing worth saying, and it is true in the dark and underground.
        for (String b : biomes.split("\\|"))
            if (b.equals(standingOn))
                return "You are standing on it — this ground is " + groundSpoken(standingOn) + ", and what you are "
                    + "looking for is underfoot.";

        // WATER THE GROUND CARRIES RATHER THAN WATER THE GROUND IS (#1079).
        //
        // GROUND_ASKED_FOR answers "water" with a list of BIOMES. waterInReach answers the same question with a
        // wet biome OR a freshwater site standing on the chunk — so a Chronicle at a freshwater spring on
        // grassland could drink from it, wash in it and judge it, while the one question that finds water told
        // them there was none in sight. Two readers of one question, and the one the player asks was the wrong
        // one. Measured in the canonical world: four chunks carry water on dry ground — a grassland spring, two
        // highland springs and a cave-mouth stream — and on every one of them the water was unfindable.
        //
        // True in the dark and underground for the same reason standing on it is: water on the ground you
        // occupy is not something you need daylight to know about.
        if (freshWaterAsked && waterInReach(location))
            return "You are standing at it — " + waterNamed(location) + " is on this ground, close enough to "
                + "drink from and to wash in.";

        if (underground) return "You are inside the rock. There is no telling which way anything lies from in here.";
        if (dark) return "It is too dark to make out the shape of the country beyond this ground. By daylight you "
            + "could see which way it lies; now you would be going on memory and guesswork.";

        // The question asked, as asked. "which way is the marsh" wants a bearing and nothing more; "how far
        // is the marsh" wants the figure its own words ask for.
        boolean askedHowFar = v.contains("how far") || v.contains("how long") || v.contains("how many hours");
        java.util.List<String> seen = new java.util.ArrayList<>();
        for (java.util.Map<String,Object> n : jdbc.queryForList(
                "SELECT n.biome, n.elevation, n.grid_x - ? AS dx, n.grid_y - ? AS dy, " +
                // The same site reading as above, asked of the next ground over. Only when water is what was
                // asked for: every other kind of ground is a biome and nothing else, so the subquery would be
                // four lookups spent to learn nothing.
                (freshWaterAsked
                    ? "(SELECT e.site_kind FROM ecology_site e WHERE e.chunk_id=n.id AND "
                      + com.devosphere.draugr.ecology.FreshWater.sites("e") + " ORDER BY e.site_kind LIMIT 1)"
                    : "NULL") + " AS water_site, g.minutes_per_chunk AS going FROM world_chunk n " +
                " JOIN terrain_going g ON g.biome = n.biome " +
                "WHERE n.world_id=? AND abs(n.grid_x-?)+abs(n.grid_y-?)=1 ORDER BY dy, dx",
                here.get("grid_x"), here.get("grid_y"), here.get("world_id"), here.get("grid_x"), here.get("grid_y"))) {
            String b = (String) n.get("biome");
            String waterSite = (String) n.get("water_site");
            boolean wanted = false;
            for (String k : biomes.split("\\|")) wanted |= k.equals(b);
            if (!wanted && waterSite == null) continue;
            String bearing = com.devosphere.draugr.world.Compass.of(
                ((Number) n.get("dx")).intValue(), ((Number) n.get("dy")).intValue());
            if (bearing == null) continue;
            int rise = ((Number) n.get("elevation")).intValue() - ((Number) here.get("elevation")).intValue();
            // The ground's own name when the ground IS the water, and the water's name when it merely stands
            // there: "west lies marshland" against "west lies a freshwater spring".
            // One tile is one kilometre, so the next ground over is a kilometre off -- and what that
            // kilometre costs is the going of the ground being entered, which is where the effort is spent.
            String howFar = !askedHowFar ? ""
                : ", a kilometre off and " + com.devosphere.draugr.world.TravelPace.longInWords(
                      com.devosphere.draugr.world.TravelPace.minutesFor(
                          ((Number) n.get("going")).intValue(), ladenness, strengthLeft)) + " to cross";
            seen.add(bearing + " lies " + (wanted ? groundSpoken(b) : "a " + waterSite.toLowerCase(Locale.ROOT))
                + howFar
                + (rise > 40 ? ", and the ground rises to it" : rise < -40 ? ", and the ground falls away to it" : ""));
        }

        if (seen.isEmpty())
            return "You look about for " + asked.replace("the ", "").replace("a ", "")
                + " and see nothing of it from here — not on this ground, and not on any ground you can see from "
                + "it. It may lie further off than the eye reaches, which is a thing to be scouted rather than "
                + "guessed at.";
        // Joined with semicolons rather than "and", because each bearing may carry a clause of its own about the
        // rise or the fall of the ground to it, and two kinds of "and" in one sentence read as one list.
        return "From here: " + String.join("; ", seen) + ". That is as far as the eye carries; past the next "
            + "ground over you would be scouting rather than looking.";
    }

    /**
     * Whether the sentence names a kind of ground somebody could ask the way to — with or without its article.
     *
     * <p>"any marsh nearby" is how a person asks, and the table says "the marsh"; rather than keep every kind
     * twice, the article is stripped and the bare noun matched <b>as a word</b>. That boundary is not optional:
     * "sea" sits inside "season" and "research", and this project has shipped the substring defect four times.
     */
    /**
     * Whether the sentence is an assembly's own name (#106/#77).
     *
     * <p>A buildable thing is reached by the assembly matcher, which only runs when no hard intent claims the
     * phrase first. So a question-intent broad enough to swallow an assembly's keyword makes that thing
     * unbuildable by its own name: {@code noJavaIntentShadowsAnAssemblysOwnKeywords} caught CHECK_STOCK doing it
     * to all three of the sick animal shelter's words, on "sick" plus "animal".
     *
     * <p>Asked of the matcher rather than held as a list of building verbs, so that every assembly added after
     * this one is protected too. Null-guarded because the routing regression test builds this service without an
     * AssemblyService: it has no world, and the guard that found this needs one.
     */
    private boolean namesAnAssembly(String value) {
        return assembly != null && assembly.match(value) != null;
    }

    private static boolean namesGroundAsked(String value) {
        for (String[] kind : GROUND_ASKED_FOR) if (groundNamed(value, kind[0])) return true;
        return false;
    }

    /** The kind as written, or its bare noun as a whole word. */
    private static boolean groundNamed(String value, String kind) {
        if (value.contains(kind)) return true;
        String bare = kind.replaceFirst("^(the|a|an) ", "");
        if (bare.equals(kind)) return false;
        return bare.indexOf(' ') >= 0 ? value.contains(bare) : word(value, bare);
    }

    /** What a biome is called by somebody standing on it, rather than by the generator. */
    private static String groundSpoken(String biome) {
        return switch (biome) {
            case "OCEAN" -> "open water";
            case "COAST" -> "the shore";
            case "RIVER_BANK" -> "a river bank";
            case "WETLAND" -> "marsh";
            case "GRASSLAND" -> "open grass";
            case "TEMPERATE_FOREST" -> "woodland";
            case "HIGHLAND" -> "high ground";
            case "MOUNTAIN" -> "mountain";
            case "CAVE_MOUTH" -> "a cave mouth";
            case "CAVE_INTERIOR" -> "cave";
            default -> biome.toLowerCase(Locale.ROOT).replace('_', ' ');
        };
    }

    /** The words a keeper has for an animal that is NOT in the catalogue — the kinds, ranks and ages of stock. */
    private static final String[] KEPT_STOCK_WORDS = {
        "animal", "animals", "beast", "beasts", "stock", "livestock", "cattle", "herd", "flock",
        "cow", "cows", "calf", "calves", "bullock", "heifer", "bull", "hen", "hens", "chick", "chicks",
        "ewe", "ram", "lamb", "kid", "foal", "mare", "colt", "mule", "sick one"};

    /**
     * Whether the sentence is about an animal somebody keeps (#106).
     *
     * <p><b>One list, for all three of them.</b> Tending, grooming and feeding each carried its OWN hand-kept
     * roll of species, and the three had drifted apart until they no longer agreed on what an animal was:
     *
     * <pre>
     *   TEND_ANIMAL    goat, horse, cow, ox, sheep, fowl, reindeer, donkey, buffalo
     *   GROOM_ANIMAL   (no species at all — only animal/beast/stock/herd/flock)
     *   FEED_ANIMAL    ox, aurochs, deer, elk, reindeer, cattle, livestock — no goat, sheep or horse
     * </pre>
     *
     * So the beast you could tend you could not groom, and the one you could groom you could not feed. Measured
     * on a booted world: "groom the goat" reached nothing, and "feed the goat" was answered by TAME — <i>"it lets
     * you come nearer than last time"</i> — which is the approach to a WILD animal offered to a keeper feeding
     * their own. Three lists meant three different animals; this is the one list, and the catalogue is the rest
     * of it. A species added to {@code draft_species} or {@code tamed_yield} becomes tendable, groomable and
     * feedable in the same breath, which is the whole point of asking the table.
     */
    /**
     * The plainest check a keeper makes on what they keep (#37).
     *
     * <p>Kept narrow on purpose: a verb of looking or counting, a word for the animals, and a keeper who
     * actually has some. The beast word is still required by the rule this feeds, so this only ever widens the
     * VERBS — and the `keepsAnyStock()` gate is what leaves "check the stock" to the camp stores for a
     * Chronicle who keeps nothing.
     */
    private boolean checkingOnTheirStock(String value) {
        return (value.contains("check the") || value.contains("count the") || value.contains("look to the"))
            && namesABeast(value)
            && items.keepsAnyStock();
    }

    private boolean namesABeast(String value) {
        for (String w : KEPT_STOCK_WORDS) if (w.indexOf(' ') < 0 ? word(value, w) : value.contains(w)) return true;
        return items.namesAKeptAnimal(value);
    }
    /**
     * The verbs that ask for something to be cooked — as WORDS, and never their past participles.
     *
     * <p>This rule asked {@code contains("cook")}, and "cooked" contains "cook": so "eat the cooked fish"
     * was answered by putting another fish on the fire. <b>A past participle names a FOOD; the verb asks for
     * work.</b> The same held for roasted, grilled, baked and stewed, and the defect was waiting in the rule
     * before V396 widened it — "eat the cooked meat" has always cooked more meat.
     */
    private static final java.util.regex.Pattern COOKING_VERB = java.util.regex.Pattern.compile(
            "(?<!\\w)(cook|cooks|cooking|roast|roasts|roasting|grill|grills|grilling|bake|bakes|baking"
          + "|broil|broils|broiling|simmer|simmers|simmering|stew|stews|stewing|braise|braises|braising)(?!\\w)");

    /**
     * The contested gathering verbs, as WORDS with their inflections.
     *
     * <p>Asked as a regex rather than with {@code contains}, because the first cut of this clause used
     * {@code contains("cut")} and <b>"scutch the flax" contains "cut"</b> — so scutching flax became a plant
     * gather and the linen road broke at its third step. "pick" sits inside "pickaxe" the same way. This is the
     * substring defect #37 exists to find, and it is no better for being in the fix.
     *
     * <p>"dig" is deliberately absent and spelled "dig up" at the call site: "dig a root cellar" names a real
     * root and a real assembly, so no boundary saves it, and "dig up" is how the act is said of a root.
     */
    /** A direction the world chose, or the reason it could not. Exactly one of the two is set. */
    private record Toward(Direction direction, String refusal) { }

    /**
     * Which way the stock should be taken, for water or for grass (#106).
     *
     * <p>Thirst and hunger both fall by <b>where the keeper stands</b> — the ticks read
     * {@code wb.chronicle_id}'s chunk, not the animal's — so a kept herd already goes where its keeper goes, and
     * what was missing was never the following. It was the saying: {@code take the stock to water},
     * {@code drive the herd to the stream} and {@code move the animals to fresh grass} all reached nothing.
     *
     * <p><b>This asks exactly what the ticks ask, which is the whole reason it is a separate query from
     * {@link #toward}.</b> That one matches biomes only, and thirst is relieved by a biome OR a freshwater site OR
     * a watering structure — so a neighbouring stream on grassland would have had the act saying "no water within
     * a step" while standing one pace from the thing that waters them. The crossing rule has the same note for the
     * same reason: if the game SAYS the water lies north, going north had better reach it.
     *
     * <p>{@link com.devosphere.draugr.ecology.FreshWater#sites} is shared with the thirst tick, so the two cannot
     * drift apart; the construction kinds and the biomes are named here against that tick and asserted by test.
     *
     * @param forWater true for water, false for grazing
     */
    private Toward towardStock(UUID location, boolean forWater) {
        String fit = stockGround("next", forWater);
        java.util.List<java.util.Map<String,Object>> fits = jdbc.queryForList(
            "SELECT next.grid_x - here.grid_x AS dx, next.grid_y - here.grid_y AS dy "
            + "FROM world_chunk here JOIN world_chunk next ON next.world_id=here.world_id "
            + "  AND abs(next.grid_x-here.grid_x) + abs(next.grid_y-here.grid_y) = 1 "
            + "WHERE here.id=? AND " + fit + " ORDER BY dy, dx", location);
        if (fits.isEmpty())
            return new Toward(null, forWater
                ? "There is no water within a step of this ground — nothing running, nothing standing, and "
                  + "nothing built to hold it. Water further off than one step is a thing to be scouted first."
                : "There is no open grazing within a step of this ground. Grass further off than one step is a "
                  + "thing to be scouted first.");
        java.util.Map<String,Object> n = fits.get(0);
        return new Toward(Direction.of(((Number) n.get("dx")).intValue(), ((Number) n.get("dy")).intValue()), null);
    }

    /**
     * The ground that relieves a kept herd, as ONE predicate over a chunk alias (#106, #37).
     *
     * <p>Shared by the drive's bearing ({@link #towardStock}) and the check that the keeper already stands on it
     * ({@link #stockGroundUnderfoot}). Two copies would drift, and a drift here sends a keeper off ground that
     * waters or feeds their stock in search of ground that does.
     */
    private static String stockGround(String chunk, boolean forWater) {
        return forWater
            ? "(" + chunk + ".biome IN ('WETLAND','RIVER_BANK') "
              + " OR EXISTS (SELECT 1 FROM ecology_site es WHERE es.chunk_id=" + chunk + ".id AND "
              + com.devosphere.draugr.ecology.FreshWater.sites("es") + ") "
              + " OR EXISTS (SELECT 1 FROM construction_project cp JOIN world_object tw ON tw.id=cp.object_id "
              + "            WHERE cp.project_kind IN ('WATERING_STATION','RAINWATER_CATCHMENT') "
              + "              AND cp.state='COMPLETED' AND cp.integrity_percent>0 "
              + "              AND tw.lifecycle_state='ACTIVE' AND tw.current_location_id=" + chunk + ".id))"
            : chunk + ".biome = 'GRASSLAND'";
    }

    /** Whether the ground the keeper stands on already waters (or feeds) their stock, by the drive's own predicate. */
    private boolean stockGroundUnderfoot(UUID location, boolean forWater) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM world_chunk here WHERE here.id=? AND " + stockGround("here", forWater) + ")",
            Boolean.class, location));
    }

    /**
     * A drive to water whose destination is the ground already underfoot (#37, scenario matrix row 10).
     *
     * <p>{@code towardStock} looks only at the four neighbours, so a keeper standing ON the water who said
     * {@code take the stock to water} walked the herd away from it to the next piece of it — and with none beside
     * them was told "there is no water within a step" while standing in it. The grass face of the same defect is
     * {@code put the oxen out to graze} on pasture, which becomes TURN_OUT_STOCK on this ground (see the MOVE
     * dispatch). For water there is no state to change: the thirst tick reads this chunk, so they drink here.
     */
    private String waterUnderfoot(UUID chronicle) {
        Integer kept = jdbc.queryForObject(
            "SELECT count(*) FROM wildlife_bond WHERE chronicle_id=? AND bond_stage='TAMED' AND released_at IS NULL",
            Integer.class, chronicle);
        if (kept == null || kept == 0)
            return "There is water on this ground already, and you keep no tamed animals to bring to it.";
        return "There is water on this ground already, so there is nowhere to take them: "
            + (kept == 1 ? "the one beast you keep is" : "the " + kept + " beasts you keep are")
            + " standing at it now.";
    }

    /**
     * What is said about the herd after a drive (#106), and it says only what is true.
     *
     * <p>The animals are not moved by this and nothing pretends they were: the thirst and hunger ticks read the
     * KEEPER's chunk, so a kept beast is already wherever its keeper is, and the arrival is what relieves it on
     * the next turn. Writing a position for each animal would invent a state the model does not keep — the same
     * answer the restraint question got, and for the same reason.
     *
     * <p>A keeper with nothing kept is told so rather than left to read a line about stock they do not have.
     */
    private String stockCameToo(UUID chronicle, boolean forWater) {
        Integer kept = jdbc.queryForObject(
            "SELECT count(*) FROM wildlife_bond WHERE chronicle_id=? AND bond_stage='TAMED'", Integer.class, chronicle);
        if (kept == null || kept == 0)
            return " You keep no tamed animals, so there was nothing to bring with you.";
        // SAID IN THE PRESENT AND NOT IN THE PAST, because the relief is the TURN's and not the arrival's. The
        // first measurement of this had the prose claiming the beasts drank on arrival while draft_thirst had
        // just risen from 70 to 74 — the tick had run before the move. Standing on the water it then fell 74 ->
        // 34 -> 0 over the next two turns, which is the model working exactly as written. So the line reports
        // what is true at the moment it is read: they are here, and the water is in front of them.
        String them = kept == 1 ? "The one beast you keep comes" : "The " + kept + " beasts you keep come";
        return forWater
            ? " " + them + " along at your pace, and there is water in front of them now."
            : " " + them + " along at your pace, and there is grazing under them now.";
    }

    /**
     * Whether the sentence names a fish by its own species name (#37, V417).
     *
     * <p>Deliberately NOT the bare word "fish": {@code make a fish hook} names a fish and is a craft, and this
     * predicate exists to let a fishing ACT outrank the material matcher. Including the generic word would put
     * back the defect the FISH rule's {@code MAKING_SOMETHING} guard removes.
     *
     * <p>Word-bounded, because "eel" sits inside STEEL, WHEEL and PEELED — and "perch" inside PERCHED. The FISH
     * rule above already used {@code word()} for "eel" in one of its two clauses and a raw {@code contains()} in
     * the other; only one of those was ever safe.
     */
    /**
     * The forms of the request that can ONLY be the act of fishing (#1012), and so need not defer to the
     * material matcher: the bare verb, the gerund, and fishing at a named place.
     *
     * <p>Deliberately narrow in TWO ways. "net", "hook", "spear" and "catch a …" are left out, because each of
     * those names tackle the catalogue can make, and yielding those to the matcher is what lets `carve a fish
     * hook` reach its recipe. And the word must OPEN A CLAUSE, so `salt the fish for winter` and `weave a
     * fishing net` are not swept in — both contain a form this would otherwise read as the act.
     */
    private static boolean plainlyTheActOfFishing(String value) {
        return value.trim().equals("fish") || FISH_AS_THE_ACT.matcher(value).find();
    }

    private static boolean namesAFishByName(String value) {
        for (String species : new String[]{"trout", "perch", "pike", "carp", "eel", "catfish", "crayfish",
                                           "chub", "dace", "cod", "salmon", "bream", "roach"})
            if (word(value, species) || word(value, species + "s")) return true;
        return false;
    }

    /**
     * Whether the sentence asks for a trap to be TAKEN OUT of the run rather than looked at (#37, V418).
     *
     * <p>Held to the verbs that mean removal and nothing else. "check", "look at" and "is there anything in it"
     * all leave the set standing and keep their own answer; these take it up.
     */
    // THE WEIR IS A SET TOO (#1026, V501). It was absent from all three of these, so `empty the weir` and
    // `collect the catch from the weir` could not reach the emptying at all — the one structure in the world
    // built expressly to hold a catch was the one thing the catch-taking vocabulary did not name.
    private static final String A_SET = "(?:traps?|snares?|deadfalls?|nets?|cages?|weirs?|sets?)";
    /** The verb and its object: "empty the old snare", "clear my traps", "harvest the fish trap". At most two
     *  words between them, and never a conjunction, so `clear the brush and set a snare` is not an emptying. */
    private static final java.util.regex.Pattern EMPTY_THE_SET = java.util.regex.Pattern.compile(
        "\\b(?:empty|empties|emptying|clear|clears|harvest|harvests)(?:\\s+out)?(?:\\s+(?!and\\b|then\\b|to\\b)[\\w'-]+){0,2}?\\s+" + A_SET + "\\b");
    /** Taking the CATCH, with a set named anywhere: "take the catch out of the snare", "collect from the trap". */
    private static final java.util.regex.Pattern TAKE_THE_CATCH = java.util.regex.Pattern.compile(
        "\\b(?:(?:collect|take|get)\\s+(?:the|my|its)\\s+catch|(?:take|get)\\s+what(?:'s|\\s+is|\\s+it)?|collect\\s+from)\\b");
    private static final java.util.regex.Pattern NAMES_A_SET = java.util.regex.Pattern.compile("\\b(?:traps?|snares?|deadfalls?|nets?|cages?|weirs?)\\b");

    /**
     * A LOOKING VERB WITH A WEIR NAMED (#1026, V501) — the inspection the ticket asks not to become fishing.
     *
     * <p>The verb has to come FIRST, and that is the whole of the rule. {@code look for fish in the weir} is a
     * look that happens to contain the word "fish"; {@code fish at the weir} is fishing that happens to contain
     * a preposition. A list of phrases cannot tell them apart, and position can.
     *
     * <p>"Whole word" is not optional here either: this project has shipped the substring defect repeatedly, and
     * "weir" sits inside nothing, but "see" sits inside "seen" and "check" inside "checked" — which is wanted —
     * while a bare {@code contains} on the verbs would also claim {@code I have checked the weirs already, fish
     * it}. The verb is anchored to a word boundary and the weir is required by name.
     */
    /** A trap spoken of as one that could be set, not one that stands (#1160): "where a fish trap could be set". */
    private static final java.util.regex.Pattern A_TRAP_NOT_YET_SET = java.util.regex.Pattern.compile(
        "\\b(?:a|an|any)\\s+(?:[a-z]+\\s+){0,2}?(?:trap|snare|deadfall|weir)s?\\s+(?:could|might|would|can|should|will)\\b"
      + "|\\b(?:place|spot|site|somewhere|ground|channel|stretch|run|reach|pool|shallows)\\s+(?:for|to\\s+(?:set|lay|put|build|place|sink))"
      + "\\s+(?:a|an)\\s+(?:[a-z]+\\s+){0,2}?(?:trap|snare|deadfall|weir)\\b"
      + "|\\b(?:trap|snare|weir)\\s+sites?\\b"
      + "|\\bwhere\\s+(?:to|i\\s+(?:could|might|can))\\s+(?:set|lay|put|build|place)\\s+(?:a|an)\\s+(?:[a-z]+\\s+){0,2}?(?:trap|snare|deadfall|weir)\\b");
    /** A sentence that LOOKS or ASKS, rather than acts, by its opening word (#1160). */
    private static final java.util.regex.Pattern OPENS_BY_LOOKING = java.util.regex.Pattern.compile(
        "^(?:(?:please|now|then|first|carefully|i\\s+(?:want|need)\\s+to|let\\s+me|i'?ll|i\\s+will)\\s+)*"
      + "(?:inspect|examine|look|search|survey|study|check|scout|watch|read|assess|judge|find|seek|explore|is|are|would|could|can|does|do)\\b");
    /** An inspecting verb proper, which never means "go fishing" whatever follows it (#1160). */
    private static final java.util.regex.Pattern OPENS_BY_INSPECTING = java.util.regex.Pattern.compile(
        "^(?:(?:please|now|then|first|carefully|let\\s+me|i'?ll)\\s+)*(?:inspect|examine|study|survey|assess|scout)\\b");
    private static final java.util.regex.Pattern WATER_WORD = java.util.regex.Pattern.compile(
        "\\b(?:water|stream|spring|outflow|channel|river|creek|brook|burn|pool|shallows|current|pond|lake|riffle|eddy|ford|headwater)s?\\b");
    private static final java.util.regex.Pattern FISH_WORD = java.util.regex.Pattern.compile(
        "\\b(?:fish|fishes|fishing|crayfish|eels?|trout|salmon)\\b");

    /**
     * WHETHER A SENTENCE IS CHOOSING A SITE RATHER THAN WORKING A TRAP (#1160). Pure.
     *
     * <p>A sentence that opens by looking or asking, and speaks of a trap only as one that COULD be set, is a
     * reading of the ground: of the water, when water or fish are what it is about ({@code JUDGE_FISHING_WATER}),
     * otherwise of the place ({@code OBSERVE}). And an inspecting verb aimed at water for fish is the water
     * reading too, trap or none: "inspect the stream for fish" is not a request to fish it.
     *
     * <p>Left alone on purpose: "check my fish trap" and "inspect the snare" (a trap that stands), "where should I
     * set a snare" (#37 answers it with what of yours is standing), the weir looks (#1026), and the bare "look
     * for fish", which is the owner's documented decision (IntentClassificationRegressionTest).
     */
    static Intent askingWhereATrapWouldGo(String value) {
        if (value == null) return null;
        boolean aboutWater = WATER_WORD.matcher(value).find() || FISH_WORD.matcher(value).find();
        if (OPENS_BY_LOOKING.matcher(value).find() && A_TRAP_NOT_YET_SET.matcher(value).find())
            return aboutWater ? Intent.JUDGE_FISHING_WATER : Intent.OBSERVE;
        if (OPENS_BY_INSPECTING.matcher(value).find() && WATER_WORD.matcher(value).find()
            && FISH_WORD.matcher(value).find() && !value.contains("weir"))
            return Intent.JUDGE_FISHING_WATER;
        return null;
    }

    private static final java.util.regex.Pattern LOOKING_INTO_A_WEIR = java.util.regex.Pattern.compile(
        "\\b(?:check|checks|checking|inspect|inspects|inspecting|look|looks|looking|see|peer|peers|peering)\\b"
      + "(?:\\s+(?!and\\b|then\\b)[\\w'-]+){0,4}?\\s+\\bweirs?\\b");

    /**
     * RE-ARMING OR REBAITING A SET THAT IS ALREADY THERE (#1026 item 5, V502).
     *
     * <p>Three shapes, because a person says it three ways and only one of them uses the word "reset":
     *
     * <pre>
     *   reset / re-arm / rebait the snare       an explicit prefix, hyphenated or not
     *   set the snare again, bait the pit again  the plain verb with "again" after the object
     *   bait the trap                            a baiting verb with a set named
     * </pre>
     *
     * <p>Each requires a set to be NAMED, which is what keeps it clear of everything else: "reset" claims
     * nothing that is not a trap, and a bare "set the snare" with no "again" is still the building act.
     *
     * <p>Not {@code contains}. "Set" sits inside reset, "arm" inside warm and alarm, "bait" inside baited —
     * and the gap between verb and object is bounded and refuses a conjunction, so {@code bait the hook and
     * set the snare} is not a reset of anything.
     */
    /**
     * A SET INCLUDING THE PIT, which {@link #A_SET} deliberately leaves out.
     *
     * <p>A_SET is read by the EMPTYING rule as well, and this world has refuse pits, manure pits and
     * latrines in it — so `clear the pit` must not become the emptying of a trap. Nobody rebaits a latrine,
     * which is why the pit is safe to name here and not there.
     */
    private static final String A_SET_OR_A_PIT = "(?:traps?|snares?|deadfalls?|nets?|cages?|weirs?|pit traps?|pits?|sets?)";

    private static final java.util.regex.Pattern RESETTING_A_SET = java.util.regex.Pattern.compile(
        "\\b(?:re-?set|re-?sets|re-?setting|re-?bait|re-?baits|re-?baiting|re-?arm|re-?arms|re-?arming)\\b"
      + "(?:\\s+(?!and\\b|then\\b)[\\w'-]+){0,3}?\\s+" + A_SET_OR_A_PIT + "\\b"
      + "|\\b(?:set|sets|setting|bait|baits|baiting|arm|arms|arming)\\b"
      + "(?:\\s+(?!and\\b|then\\b)[\\w'-]+){0,3}?\\s+" + A_SET_OR_A_PIT + "\\b\\s+again\\b"
      + "|\\b(?:bait|baits|baiting)\\b(?:\\s+(?!and\\b|then\\b)[\\w'-]+){0,3}?\\s+" + A_SET_OR_A_PIT + "\\b");

    /**
     * Whether no set of the Chronicle's own stands on this ground (#1026, V501).
     *
     * <p>Which of the two things CHECK_TRAP and EMPTY_TRAP are addressing: a placed snare or funnel takes
     * precedence over the weir standing in the same water, because a Chronicle who set a snare this morning
     * and says "check the trap" means the snare. The weir answers only when nothing else is set.
     */
    private boolean nothingOfYoursIsSetHere(UUID location) {
        return !Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM placed_trap WHERE chunk_id=? AND NOT sprung)", Boolean.class, location));
    }

    private static final java.util.regex.Pattern DIGGING = java.util.regex.Pattern.compile(
        "\\b(?:dig|digs|digging|dug|excavate|excavates|excavating|sink|sinking)\\b");
    private static final java.util.regex.Pattern A_PIT_FOR_CATCHING = java.util.regex.Pattern.compile(
        "\\bpit\\s*traps?\\b|\\btrap(?:ping)?\\s+pits?\\b|\\bpitfalls?\\b|\\bgame\\s+pits?\\b"
      + "|\\bpits?\\b[^.;]*\\b(?:to|for|and)\\s+(?:a\\s+)?(?:trap|catch|take)\\b");

    /** Whether a sentence digs a pit to catch with (#1165). Pure. */
    static boolean diggingAPitTrap(String value) {
        return value != null && DIGGING.matcher(value).find() && A_PIT_FOR_CATCHING.matcher(value).find();
    }

    private static final java.util.regex.Pattern A_TRAP_NOUN = java.util.regex.Pattern.compile(
        "\\b(?:snares?|traps?|deadfalls?|pits?|cages?|nets?|sets?|mesh|withies)\\b");
    private static final java.util.regex.Pattern LETTING_GO = java.util.regex.Pattern.compile(
        "\\b(?:release|free|untangle|unsnare|let\\s+(?:it|them|him|her|the\\s+[a-z' -]+?)\\s+(?:go|out|loose)"
      + "|set\\s+(?:it|them|him|her|the\\s+[a-z' -]+?)\\s+(?:free|loose)|turn\\s+(?:it|them|the\\s+[a-z' -]+?)\\s+loose)\\b");
    private static final java.util.regex.Pattern RELEASING_THE_SET_ITSELF = java.util.regex.Pattern.compile(
        "^(?:please\\s+)?(?:release|free)\\s+(?:the|my|that|this)\\s+(?:snare|trap|deadfall|cage|net|set)s?\\s*$");

    /**
     * WHETHER A SENTENCE ASKS TO LET A CATCH GO (#1163). Pure. A releasing verb ("release", "free", "let it go",
     * "set it free", "untangle") with a trap in view. A trap in view is what keeps this away from turning a TAMED
     * animal loose, which is its own act. "Release the snare" with nothing named as caught is the set itself,
     * which is lifting or springing it and not this.
     */
    static boolean lettingACatchGo(String value) {
        if (value == null) return false;
        if (!LETTING_GO.matcher(value).find() || !A_TRAP_NOUN.matcher(value).find()) return false;
        return !RELEASING_THE_SET_ITSELF.matcher(value.trim()).matches();
    }

    /** EMPTYING A SET (#1026): taking the held catch out, as distinct from looking at it or lifting it. */
    private static final java.util.regex.Pattern A_SLEEPING_PLACE = java.util.regex.Pattern.compile(
        "\\bsleeping\\s+(?:place|spot|area|corner|nook|hollow|pallet|mat|quarters)s?\\b|\\bbedrolls?\\b"
      + "|\\bmy\\s+(?:own\\s+)?(?:bed|beds|bedding)\\b");
    private static final java.util.regex.Pattern WORK_ON_A_BED = java.util.regex.Pattern.compile(
        "\\b(?:line|lines|lining|insulate|insulates|insulating|pad|pads|padding|prepare|prepares|preparing|ready|"
      + "repair|mend|fix|freshen|refresh|make|lay|spread|strew|stuff|soften|improve|rebuild|arrange|layer)\\b");

    /** Whether a sentence is work ON a sleeping place, as against sleeping in one (#1169). Pure. */
    static boolean workingOnASleepingPlace(String value) {
        return value != null && A_SLEEPING_PLACE.matcher(value).find() && WORK_ON_A_BED.matcher(value).find();
    }

    static boolean emptyingASet(String value) {
        return EMPTY_THE_SET.matcher(value).find()
            || (TAKE_THE_CATCH.matcher(value).find() && NAMES_A_SET.matcher(value).find());
    }

    private static boolean liftingTheSet(String value) {
        return value.contains("take up")||value.contains("takes up")||value.contains("taking up")
            ||value.contains("lift the")||value.contains("lift my")||value.contains("pull up")
            ||value.contains("pick up the snare")||value.contains("pick up the trap")
            ||value.contains("remove the snare")||value.contains("remove the trap")
            ||value.contains("retrieve the snare")||value.contains("retrieve the trap")
            ||value.contains("dismantle the snare")||value.contains("dismantle the trap");
    }

    /**
     * Whether the sentence asks after the trap LINE — the whole of it — rather than working this ground (#37).
     *
     * <p>Counting, tallying what has been taken, and asking how the line is doing are all questions about ground
     * the asker is not standing on, so the per-chunk check could never answer any of them. It is deliberately
     * NOT a list of question openers: the guard already in {@code classify} was built that way, from the
     * phrasings in front of me at the time, and it covered "is", "where", "has" and "are" while missing "how",
     * "what" and "did" — which is how {@code how many traps have I set} came to be answered by SETTING ONE.
     * This asks what the sentence is FOR instead: a quantity, a tally, or the state of the line as a whole.
     */
    private static boolean askingAfterTheLine(String value) {
        // Not a question about the LINE but about what is in the pack to build one with. "do I have enough fibre
        // for a trap" would otherwise be answered with a tally of sets standing in the valley, which is true and
        // beside the point. Checked first, because it disqualifies the sentence however it is phrased.
        if (value.contains("to make")||value.contains("to build")||value.contains("to set")||value.contains("need")
            ||value.contains("enough")||value.contains("material")) return false;
        // `word`, not `contains`: a bare contains("count") is inside ACCOUNT, and this project's own audit
        // queries have been caught by ca-BIN and l-EGG-ings before.
        boolean quantity = value.contains("how many")||value.contains("how much")||word(value,"count")
                        || value.contains("do i have")||value.contains("have i set")||value.contains("did i set");
        boolean tally = value.contains("what did i catch")||value.contains("what have i caught")
                     || value.contains("did i catch")||value.contains("what did i take")
                     || value.contains("anything come to")||value.contains("come to my")
                     || value.contains("what is in my")||value.contains("what's in my")||value.contains("anything in my");
        boolean theLineItself = value.contains("trap line")||value.contains("trapline")
                             || value.contains("my traps")||value.contains("my snares");
        boolean stateOfIt = value.startsWith("how ")||value.contains("how is")||value.contains("how are");
        return quantity || tally || (theLineItself && stateOfIt);
    }

    /** Whether the question is about what the line has TAKEN, rather than what of it is standing (#37). */
    private static boolean askingWhatWasTaken(String value) {
        return value.contains("what did i catch")||value.contains("what have i caught")||value.contains("did i catch")
            || value.contains("what did i take")||value.contains("anything come to")||value.contains("come to my")
            || value.contains("what is in my")||value.contains("what's in my")||value.contains("anything in my");
    }

    /**
     * The gear a beast is put into, as ONE vocabulary (#106).
     *
     * <p>Shared by the two rules that must never disagree about it: the welfare reading, which has to let a
     * gear question past, and the haulage reading, which has to catch it. Two lists would drift — which is
     * exactly how tending knew nine species, grooming knew none and feeding knew seven and not the goat.
     */
    private static boolean namesDraughtGear(String value) {
        return value.contains("pack-saddle")||value.contains("pack saddle")
            ||value.contains("pannier")||value.contains("harness")||value.contains("yoke")
            ||value.contains("collar")||value.contains("draught gear")||value.contains("draft gear");
    }

    /** Whether the sentence is a keeper taking their stock somewhere, and to water rather than to grass (#106). */
    private static boolean drivingStock(String value) {
        boolean takingThem = value.contains("take the")||value.contains("drive the")||value.contains("move the")
            ||value.contains("lead the")||value.contains("bring the")||value.contains("walk the")
            ||value.contains("turn the")||value.contains("put the");
        boolean theStock = value.contains("stock")||value.contains("herd")||value.contains("flock")
            ||value.contains("animal")||value.contains("beast")||value.contains("cattle")
            ||value.contains("the goats")||value.contains("the sheep")||value.contains("the oxen");
        return takingThem && theStock && (stockWantsWater(value) || stockWantsGrass(value));
    }

    /** The two places stock are taken. Water first, because thirst kills faster than hunger. */
    private static boolean stockWantsWater(String value) {
        return value.contains("to water")||value.contains("to the water")||value.contains("to drink")
            ||value.contains("to the stream")||value.contains("to the river")||value.contains("to the pool")
            ||value.contains("to the spring")||value.contains("to the trough");
    }

    private static boolean stockWantsGrass(String value) {
        return value.contains("to grass")||value.contains("to the grass")||value.contains("to graze")
            ||value.contains("to pasture")||value.contains("to the pasture")||value.contains("fresh grass")
            ||value.contains("out to graze");
    }

    /**
     * Which way the next piece of a KIND of ground lies, for the acts whose object is the ground (#37).
     *
     * <p>One implementation for crossing, climbing and following, because all three ask the same question and
     * three copies of it would drift — and because the answer must agree with what {@link #whichWay} tells the
     * player. If the game says the marsh lies north, wading across had better go north.
     *
     * @param biomes pipe-separated biome keys, or null to go by height alone
     * @param upward with a null {@code biomes}: TRUE for the highest neighbour, FALSE for the lowest
     */
    private Toward toward(UUID location, String biomes, Boolean upward) {
        java.util.List<java.util.Map<String,Object>> around = jdbc.queryForList(
            "SELECT next.grid_x - here.grid_x AS dx, next.grid_y - here.grid_y AS dy, next.biome, " +
            "  next.elevation - here.elevation AS rise " +
            "FROM world_chunk here JOIN world_chunk next ON next.world_id=here.world_id " +
            "  AND abs(next.grid_x-here.grid_x) + abs(next.grid_y-here.grid_y) = 1 " +
            // North first and round, so a list of sides reads like a compass rather than like a table.
            "WHERE here.id=? ORDER BY dy, dx", location);

        java.util.List<java.util.Map<String,Object>> fit = new java.util.ArrayList<>();
        if (biomes != null) {
            for (java.util.Map<String,Object> n : around)
                for (String k : biomes.split("\\|")) if (k.equals(n.get("biome"))) { fit.add(n); break; }
            if (fit.isEmpty())
                return new Toward(null, "There is none of that within a step of this ground — not on any side of "
                    + "it. What you are after lies further off than one step, which is a thing to be scouted.");
        } else {
            // By height. A step that barely rises is not a climb: the same 40-unit threshold the aspect model and
            // the visual context's relief are built on, so "climb" means the same thing everywhere it is used.
            java.util.Map<String,Object> best = null;
            for (java.util.Map<String,Object> n : around) {
                int rise = ((Number) n.get("rise")).intValue();
                if (upward ? rise <= 40 : rise >= -40) continue;
                if (best == null || (upward ? rise > ((Number) best.get("rise")).intValue()
                                            : rise < ((Number) best.get("rise")).intValue())) best = n;
            }
            if (best == null)
                return new Toward(null, upward
                    ? "There is nothing to climb from here — the ground about you lies as level as this does."
                    : "There is nothing to climb down to — the ground about you lies as level as this does.");
            fit.add(best);
        }

        if (fit.size() > 1) {
            java.util.List<String> sides = new java.util.ArrayList<>();
            for (java.util.Map<String,Object> n : fit) {
                String bearing = com.devosphere.draugr.world.Compass.of(
                    ((Number) n.get("dx")).intValue(), ((Number) n.get("dy")).intValue());
                if (bearing != null) sides.add(bearing);
            }
            return new Toward(null, "That lies on more than one side of this ground — " + joinAnd(sides)
                + ". Say which way you mean to go.");
        }
        Direction chosen = Direction.of(((Number) fit.get(0).get("dx")).intValue(),
                                        ((Number) fit.get(0).get("dy")).intValue());
        return chosen == null ? new Toward(null, "You cannot work out which way that lies from here.")
                              : new Toward(chosen, null);
    }

    /**
     * The verbs whose object is a piece of ground rather than a bearing (#37).
     *
     * <p>As words: "follow" is harmless but "up" and "down" are not — "down" sits inside "downstream" and
     * "sundown", and a bare {@code contains} would make every sentence with a sundown in it a descent.
     */
    /**
     * Whether this sentence is about taking a rest (#37).
     *
     * <p>It used to be {@code value.contains("rest")}, and that is this project's signature defect in its
     * purest form. Measured on a booted world, EIGHT sentences about something else each cost the Chronicle an
     * hour of simulated time:
     *
     * <pre>
     *   walk into the forest            -> "You remain still for an hour"   (fo-REST)
     *   the forest floor is damp        -> an hour
     *   restore the fence               -> an hour, and never reached the repair
     *   wrestle the boar                -> an hour
     *   arrest the thief                -> an hour
     *   make restitution                -> an hour
     *   restring my bow                 -> an hour
     *   the rest of the herd is fine    -> an hour
     * </pre>
     *
     * <p>The worst of them is {@code walk into the forest}: a plain instruction to go somewhere, answered by
     * sitting down, because the name of the ground contains the word. The same family as w-EAT-her, ca-BIN and
     * o-PEN ground, and the remedy is the same one — word boundaries.
     *
     * <p>"the rest of" is excluded by name rather than by boundary, because there it IS the whole word and
     * still is not a rest: it is a quantity. {@code put the rest of the wood on the fire} was an hour's sitting
     * too.
     */
    private static boolean restingHere(String value) {
        if (value.contains("the rest of")) return false;
        return word(value, "rest") || word(value, "rests") || word(value, "resting");
    }

    private static final java.util.regex.Pattern CLIMB_OR_FOLLOW = java.util.regex.Pattern.compile(
            "(?<!\\w)(climb|climbs|climbing|scramble|scrambles|scrambling|clamber|clambers|clambering"
            + "|follow|follows|following|ascend|ascends|descend|descends)(?!\\w)");

    /**
     * The climbing verbs alone, which need no object: a bare "climb" means UP in anybody's English, and so do
     * "scramble" and "ascend". "follow" is deliberately not among them — following with no object named is a
     * sentence with a hole in it, and the honest answer is to say so rather than pick a direction.
     */
    private static final java.util.regex.Pattern CLIMBING_VERB = java.util.regex.Pattern.compile(
            "(?<!\\w)(climb|climbs|climbing|scramble|scrambles|scrambling|clamber|clambers|clambering|ascend|ascends)(?!\\w)");

    /**
     * Whether the sentence asks for a step whose object is a piece of GROUND rather than a bearing (#37).
     *
     * <p>One condition, read by the classifier and by {@link #move} both, because the two must agree exactly:
     * a sentence the classifier sends to MOVE and the move cannot resolve is answered "you shift through the wet
     * ground, but do not commit to a direction", which is a true sentence about the wrong thing.
     *
     * <p>"go up the hill" and "go down into the valley" carry no climbing verb at all — just a preposition — and
     * are the commonest way of saying it, so they are here beside the climbing words.
     */
    private static boolean wantsGroundStep(String value) {
        // CLIMBING A TREE IS NOT WALKING UPHILL. A tree is a thing on the ground rather than a piece of it,
        // and the act of going up one has its own answer — which witnesses the ground it refuses on
        // ("nothing here that will take your weight"). This rule walked north instead, and found higher
        // ground to do it on, so a Chronicle on open grass climbed a tree that was not there.
        if (value.contains("tree") || value.contains("trunk") || value.contains("branches")) return false;
        // AND A ROPE IS A THING TOO, by the very same reasoning as the tree above. `make_climbing_rope` is a real
        // recipe declaring "climbing rope", "make a climbing rope" and "lay up a climbing rope" — and the
        // climbing VERB inside the word "climbing" took all three for a step, so `climbing rope` answered
        // "You travel north" and `make a climbing rope` answered "There is nothing to climb from here". A Java
        // intent eating a recipe's own three keywords, and the player sent walking for asking to make cordage
        // into a rope. Gating on MAKING_SOMETHING would not do it: two of the three carry no making verb, and
        // "make my way up" — listed in this method as a legitimate step — carries one.
        if (value.contains("rope") || value.contains("ladder")) return false;
        boolean verb = CLIMB_OR_FOLLOW.matcher(value).find()
            || value.contains("go up") || value.contains("go down")
            || value.contains("head up") || value.contains("head down")
            || value.contains("up into") || value.contains("down into")
            || value.contains("make my way up") || value.contains("make my way down");
        if (!verb) return false;
        // A climbing verb needs no object — a bare "climb" means up — so it is enough on its own.
        if (CLIMBING_VERB.matcher(value).find()) return true;
        return namesGroundAsked(value) || value.contains("up the") || value.contains("down the")
            || value.contains("up into") || value.contains("down into")
            || value.contains("descend")
            || value.strip().endsWith(" up") || value.strip().endsWith(" down");
    }

    /**
     * How a person says they are going back the way they came (#37).
     *
     * <p>"my own tracks" is the deciding phrase against TRACK, which hunts animal sign: the tracks are the
     * player's and the act is retracing, not hunting. "back to camp" is deliberately absent — that is a journey
     * to a named place and TRAVEL's, and it works.
     */
    private static final java.util.regex.Pattern BACKTRACKING = java.util.regex.Pattern.compile(
            "retrace|back the way|way i came|way we came|my own tracks|my tracks|my own footprints|back on my tracks");

    /**
     * The verbs for getting over water (#37). As words, because "ford" is a name a person might give a place and
     * "cross" sits inside "crossbar", "crossing" and "crosswise" — and a sentence about a crossbar is not a
     * sentence about wading a fen.
     */
    private static final java.util.regex.Pattern CROSSING_VERB = java.util.regex.Pattern.compile(
            "(?<!\\w)(wade|wades|wading|ford|fords|fording|swim|swims|swimming|cross|crosses|traverse|traverses)(?!\\w)");

    private static final java.util.regex.Pattern GATHERING_VERB = java.util.regex.Pattern.compile(
            "(?<!\\w)(cut|cuts|cutting|pick|picks|picking|pull|pulls|pulling|snip|snips|snipping"
            // "mow" and "scythe" are what cutting grass is called (#106), and both reached nothing while "cut
            // the grass" worked. Bounded like everything else here: "mow" sits inside "mower" and "mown", and
            // a mown field is one that has already been cut rather than a request to cut it.
            + "|mow|mows|mowing|scythe|scythes|scything|reap|reaps|reaping)(?!\\w)");
    /**
     * The verbs that mean MAKING the thing, as words — so that asking a team to pull a cart is read as hauling
     * while asking for a cart is still read as building one. Held as words rather than substrings, because
     * "make" sits inside nothing useful but "carve" sits inside "carved" and a past participle names a thing
     * that already exists rather than asking for another.
     */
    /** Making a new thing by hand, for the mend rule (#897): see where {@code buildingOne} reads it. */
    private static final java.util.regex.Pattern SHAPING_A_NEW_THING = java.util.regex.Pattern.compile(
            "(?<!\\w)(?:fashion|fashions|fashioning|whittle|whittles|whittling)(?!\\w)"
          + "|(?<!\\w)(?:shape|shapes|shaping)\\s+(?:a|an)\\s+(?!(?:new\\s+|fresh\\s+|keen\\s+|sharp\\s+)?(?:edge|point|bevel)(?!\\w))");
    /** Water the world is holding as a solid (#1127). Word-bounded, so "slice", "spice" and "frostbite" are not ice and frost. */
    private static final java.util.regex.Pattern FROZEN_WATER = java.util.regex.Pattern.compile(
            "(?<!\\w)(snow|snowfall|snowdrift|snowdrifts|snowbank|snowbanks|snowpack|ice|icicle|icicles|sleet|hail|rime|frost)(?!\\w)");
    /** A part of the body, so that thawing one is warming it rather than melting it for water (#1127). */
    private static final java.util.regex.Pattern THAWING_A_BODY = java.util.regex.Pattern.compile(
            "(?<!\\w)(hand|hands|feet|foot|finger|fingers|toe|toes|face|ear|ears|limb|limbs|bone|bones)(?!\\w)");
    /** Putting heat to it. Melting and thawing plainly; boiling and heating because snow must melt on the way. */
    private static final java.util.regex.Pattern MELTING_IT = java.util.regex.Pattern.compile(
            "(?<!\\w)(melt|melts|melting|melted|thaw|thaws|thawing|thawed|boil|boils|boiling|boiled|heat|heats|heating|heated|warm|warms|warming|warmed)(?!\\w)");
    private static final java.util.regex.Pattern MAKING_SOMETHING = java.util.regex.Pattern.compile(
            "(?<!\\w)(make|makes|making|build|builds|building|craft|crafts|crafting|carve|carves|carving"
          + "|assemble|assembles|assembling|weave|weaves|weaving|lash|lashes|lashing|haft|hafts|hafting"
          // THE WORDS PEOPLE ACTUALLY USE FOR MAKING A THING (#889). "Fashion a triangular drinking-vessel
          // cradle from three forked twigs" was read as a request to DRINK and answered "there is no water
          // here fit to drink" — because the only word in it this pattern knew was none of them. Fashion,
          // whittle, shape and fasten are as plainly about making as craft is, and a player describing their
          // own work reaches for them. Each is bounded by \\w the same way, so "fashioned" and "shapes" come
          // with it while "shaped stone" as a noun phrase does not carry a verb of its own.
          + "|fashion|fashions|fashioning|fashioned|whittle|whittles|whittling|whittled"
          + "|shape|shapes|shaping|fasten|fastens|fastening|fastened"
          + "|repair|repairs|repairing|mend|mends|mending|dismantle|dismantles|dismantling)(?!\\w)");
    /**
     * Asking for the water the sky is giving (#37).
     *
     * <p>The rain has to be the OBJECT of the verb, which is why this is a pattern and not the usual chain of
     * {@code contains}. Pairing a bare "gather" with a bare "rain" reads <i>"gather firewood before the rain"</i>
     * as an attempt to fill a waterskin — a sentence a person in this game says often, and one that belongs to
     * GATHER_BRANCHES. So the noun must follow the verb across nothing but determiners.
     *
     * <p>The second alternative is the roundabout way people actually say it — "set out a vessel for the rain",
     * "put a bowl out to catch the rain" — where the vessel stands between the verb and the water. It is bounded
     * to a short run of words so it cannot reach across a whole sentence and claim an unrelated clause.
     */
    private static final java.util.regex.Pattern CATCHING_RAIN = java.util.regex.Pattern.compile(
            "(?<!\\w)(?:catch|catches|catching|collect|collects|collecting|gather|gathers|gathering|take)"
          + "(?:\\s+(?:the|some|a|my|up|more))*\\s+(?:rainwater|rain\\s+water|rain)(?!\\w)"
          + "|(?<!\\w)(?:set|sets|setting|put|puts|putting|leave|leaves|leaving|stand|stands|standing)\\s+"
          + "(?:\\w+\\s+){0,4}?(?:out|up)\\s+(?:\\w+\\s+){0,4}?(?:for|in|under|to\\s+catch)\\s+(?:the\\s+)?(?:rainwater|rain)(?!\\w)"
          + "|(?<!\\w)(?:set|sets|setting|put|puts|putting)\\s+(?:out|up)\\s+(?:\\w+\\s+){0,4}?(?:for|in|under|to\\s+catch)\\s+(?:the\\s+)?(?:rainwater|rain)(?!\\w)");
    /**
     * Whether a phrase asks for a carcass's yield by naming the yield and nothing else — "take the hide",
     * "keep the antlers", "save the sinew", "take the pelt off".
     *
     * <p>The yield noun must END the phrase or be followed by {@code off} or {@code from}, so that the same
     * word standing as the MATERIAL of a made thing is left alone: "take my hide boots" is a take of boots,
     * "keep the skin bag" a keep of a bag. That is the whole guard — no held-back list of made nouns to drift
     * out of step with the catalogue.</p>
     */
    private static boolean namesTheYieldItself(String value) {
        return YIELD_ASKED_FOR_BY_NAME.matcher(value).find();
    }
    private static final java.util.regex.Pattern YIELD_ASKED_FOR_BY_NAME = java.util.regex.Pattern.compile(
            "\\b(take|keep|save)\\b[^.]*?\\b(hide|pelt|skin|antler|antlers|sinew)\\b(\\s+(off|from)\\b|\\s*[.!?]?\\s*$)");
    private Intent classifyLeanTo(String value) {
        // HOW FAR ALONG IT IS, which the camp stocktake below cannot say (V442). It reports what stands here
        // with its integrity; a lean-to still going up wants its stages and its percentage instead.
        if (asksWhatRemainsOfTheWork(value)) return Intent.JUDGE_WORK_IN_HAND;
        // ASKING ABOUT A LEAN-TO IS NOT BUILDING ONE (#37). "is the lean-to still good" fell to the last branch
        // below and answered "You mark out a low shelter frame against the weather" — it STARTED BUILDING ONE.
        // A wrong answer that changes the world is the worst kind this project has found: a missing answer costs
        // a turn, and this cost a turn and left a frame standing that nobody asked for.
        //
        // The camp stocktake already reports every structure here with its integrity, which is exactly what the
        // question wants, so the question goes there.
        if(value.startsWith("is ")||value.startsWith("how ")||value.startsWith("does ")||value.startsWith("will ")
           ||value.startsWith("what ")||value.contains("still good")||value.contains("still sound")
           ||value.contains("still standing")||value.contains("still hold")||value.contains("any good")
           ||value.contains("sound enough")||value.contains("in good repair")
           // ...AND THE PERCEPTION VERBS, which the first fix missed (#37). It covered question SHAPES and left
           // the imperative forms to fall through, so `examine the lean-to` STILL BUILT ONE — "You mark out a
           // low shelter frame against the weather" — a year's worth of the same defect, one verb family along.
           // Measured, not assumed: that was the live answer before this line.
           //
           // They go to the camp stocktake for the same reason the questions do: it reports every structure
           // standing here with its integrity, which is what someone looking a lean-to over wants to know.
           ||value.contains("examine")||value.contains("inspect")||value.contains("look at")
           ||value.contains("look over")||value.contains("study")||value.contains("check the")
           ||value.contains("have a look")) return Intent.TAKE_STOCK_OF_CAMP;
        if(value.contains("repair")) return Intent.REPAIR_LEAN_TO;
        if(value.contains("abandon")||value.contains("leave")) return Intent.ABANDON_LEAN_TO;
        if(value.contains("resume")||value.contains("return to")) return Intent.RESUME_LEAN_TO;
        return (value.contains("work") || value.contains("continue") || value.contains("build") || value.contains("weave") || value.contains("bind")) ? Intent.WORK_LEAN_TO : Intent.START_LEAN_TO;
    }
    private Intent classifyLegacy(String action) { String value = action.toLowerCase(Locale.ROOT); if ((COOKING_VERB.matcher(value).find()
            // ONTO THE FIRE IS A COOKING VERB, said the way a person standing over one says it (#37). The rule
            // wanted a verb from the COOKING_VERB list, and "put the meat on the fire" has none — the fire is
            // where the verb went. It reached nothing at all while "cook the meat" worked.
            //
            // Only with the food NAMED. "put it on the fire" is left alone deliberately: the composer has no
            // pronoun resolution, so "it" could as easily be the fuel, and guessing would mean burning wood in
            // answer to a request to cook — a wrong ACT rather than a near answer. Recorded on #37 as such.
            || value.contains("on the fire") || value.contains("over the fire") || value.contains("on the coals")
            || value.contains("in the embers") || value.contains("over the flame") || value.contains("on the spit"))
            && (value.contains("meat") || value.contains("game") || value.contains("flesh") || value.contains("carcass")
            // V396 gave the fire a table of what it turns into what, so the other raw foods it can now cook are
            // reachable by the sentence a person would use. A fish was the sharpest case: every preservation
            // process would take it and nothing would simply cook it.
            || value.contains("fish") || value.contains("fowl") || word(value, "bird"))) return Intent.COOK_MEAT;
        // AND COOKING WHAT YOU HAPPEN TO HAVE (#37/#99). The rule wants a cooking verb AND a named food, and
        // `cook what I have` names none — it is the sentence of somebody sitting down at a fire with a pack.
        // The handler already picks from what is carried, so the words were the only thing missing.
        if (value.contains("cook what i have")||value.contains("cook what i am carrying")
            ||value.contains("cook something")||value.contains("make something to eat")
            ||value.contains("cook whatever i have")||value.contains("cook up what i have")) return Intent.COOK_MEAT; if ((value.contains("harvest") || value.contains("butcher") || value.contains("skin") || value.contains("gut") || value.contains("quarter") || value.contains("dress")
) && (value.contains("carcass") || value.contains("remains") || value.contains("animal") || value.contains("the kill") || value.contains("the game") || word(value, "deer") || word(value, "boar") || word(value, "elk") || word(value, "aurochs") || word(value, "hare") || word(value, "rabbit") || word(value, "goat") || word(value, "wolf") || word(value, "bear") || word(value, "fox")
            /* AND EVERY OTHER BODY A KNIFE WOULD OPEN (#37/#99). The ten literals above are kept because a
               literal cannot regress and five of them name no species at all; what they could not do is grow.
               `butcher the ox` and `quarter the ox` reached NOTHING while `skin the ox` and `gut the ox`
               worked, because the phrase-matching butchering rule in classify() needs no species and this one
               needed a name it had never heard. `butcher the hedgehog`, `butcher the lynx` and `butcher the
               beaver` reached nothing over bodies this rule would have skinned. The hunt stopped guessing in
               #827; the knife kept at it one gate away. See namesButcherableQuarry for why a fish is not in. */
            || wildlife.namesButcherableQuarry(value))
            // Act eleven: "take the hide" reached nothing standing over a deer this same rule would have skinned,
            // because every phrasing it knew named the animal. Naming the yield is naming the act; when nothing
            // here is dead, the harvest says so, which is a better answer than no answer.
            || namesTheYieldItself(value)) return Intent.HARVEST_CARCASS; if ((value.contains("bind") || value.contains("bandage") || value.contains("dress") || value.contains("clean") || value.contains("tend") || value.contains("treat") || value.contains("see to") || value.contains("wash")) && !value.contains("woundwort") && (value.contains("wound") || value.contains("injury") || value.contains("bleeding") || value.contains("the cut") || value.contains("my cut") || value.contains("gash"))) return Intent.TREAT_WOUND; if ((value.contains("feed") || value.contains("stoke") || value.contains("add wood")) && value.contains("fire")) return Intent.FEED_FIRE; if ((value.contains("light")||value.contains("ignite")) && value.contains("fire")) return Intent.LIGHT_FIRE; if (value.contains("fire pit") || value.contains("firepit")) return Intent.BUILD_FIRE_PIT; if ((value.contains("fight")||value.contains("attack")||value.contains("strike")||value.contains("spear ")||value.contains("shoot")||value.contains("hurl")||value.contains("throw the")||value.contains("throw my")||word(value,"kill")||word(value,"hunt")||word(value,"stalk")) && namesQuarryToHunt(value)) return Intent.CONFRONT_WILDLIFE; if ((value.contains("weave") || value.contains("craft") || value.contains("make")) && value.contains("basket") && !value.contains("burden") && !value.contains("pack") && !value.contains("large") && !value.contains("big") && !value.contains("pannier") && !value.contains("carrying") && !value.contains("back basket") && !value.contains("shoulder") && !value.contains("lidded") && !value.contains("covered") && !value.contains("with a lid")) return Intent.CRAFT_BASKET; if (!consumptionGovernsOverGathering(value) && (value.contains("gather")||value.contains("collect")) && (value.contains("fiber")||value.contains("plant fibre"))) return Intent.GATHER_FIBER; if (!namesFreshWoodRatherThanDeadWood(value) && (((value.contains("gather")||value.contains("collect")) && (value.contains("branch")||value.contains("stick")))
            // Act twelve, before a storm: "lay in more wood" is the same act as gathering it, and reached nothing.
            || ((value.contains("lay in")||value.contains("stock up")||value.contains("bring in")) && (value.contains("wood")||value.contains("fuel")||value.contains("firewood"))))) return Intent.GATHER_BRANCHES; if (!consumptionGovernsOverGathering(value) && (value.contains("gather")||value.contains("collect")) && (value.contains("berry")||value.contains("berries"))) return Intent.GATHER_BERRIES; if (!consumptionGovernsOverGathering(value) && (value.contains("gather")||value.contains("collect")) && (value.contains("stone")||value.contains("rock"))) return Intent.GATHER_STONE; if (word(value,"eat")||value.contains("consume")) return Intent.EAT; if (value.contains("drink") && !MAKING_SOMETHING.matcher(value).find()) return Intent.DRINK; if (Direction.from(value) != null && (value.contains("walk") || value.contains("travel") || value.contains("go ") || value.contains("move"))) return Intent.MOVE; if (value.contains("observe") || value.contains("look") || value.contains("inspect") || value.contains("survey") || value.contains("scout") || value.contains("scan") || value.contains("explore") || value.contains("examine") || value.contains("study the") || value.contains("take in")) return Intent.OBSERVE; if ((value.contains("sleep") && (!(value.contains("platform") || value.contains("sleeping bench") || value.contains("sleeping mat") || value.contains("sleeping pad")) || value.contains("sleep on") || value.contains("sleep in") || value.contains("sleep upon") || value.contains("sleep atop"))) || word(value,"nap") || value.contains("lie down to sleep") || value.contains("lie down") || value.contains("lay down to") || value.contains("bed down") || value.contains("go to sleep") || value.contains("go to bed")) return Intent.SLEEP; if (restingHere(value) || value.contains("wait") || value.contains("sit down") || value.contains("sit for a") || value.contains("take the weight off")) return Intent.REST; if (value.contains("where am i") || value.contains("what is this place") || value.contains("what place is this") || value.contains("where do i stand")) return Intent.OBSERVE; if ((value.contains("write") || value.contains("inscribe") || value.contains("jot")
            // A NOTE IS A WRITING (#37). Measured: `make a note of this place` and `note down what I found`
            // reached nothing at all, while `write this down` worked — the rule knew three verbs for it and not
            // the plainest one a person uses. Held to the noting PHRASES rather than the bare word "note",
            // because "note" alone is also how a person says they have observed something ("note the tracks"),
            // and OBSERVE owns that. The map forms are already excluded below and are taken by SKETCH_MAP
            // further up, so `note this place on the map` is still mapping.
            || value.contains("make a note") || value.contains("note down") || value.contains("keep a record")
            || value.contains("set it down") || value.contains("put it in writing"))
           && !value.contains("map")) return Intent.WRITE; if (value.contains("urinate") || word(value, "pee")) return Intent.URINATE; if (value.contains("defecate") || value.contains("poop")) return Intent.DEFECATE;
        // "take off my boots" was an unequip and "take my boots off" reached nothing — the same sentence in the
        // word order English actually prefers for a separable particle. Deliberately the LAST rule in the chain,
        // so that everything with a better claim on a trailing "off" has already taken it: the lid comes off a
        // container, the bark off a tree, the hide off a carcass. Whatever is left is a person undressing, and
        // if they name something they are not wearing, the unequip says so by name.
        if (PARTICLE_AFTER_THE_GARMENT.matcher(value).find()) return Intent.UNEQUIP;
        return Intent.UNKNOWN; }
    private static final java.util.regex.Pattern PARTICLE_AFTER_THE_GARMENT = java.util.regex.Pattern.compile(
            "\\b(take|pull|get|slip|shrug|strip)\\b\\s+(my|the|them|it)\\b[^.]*?\\boff\\b\\s*[.!?]?\\s*$");
    /**
     * Eat whatever food is to hand. A food the player explicitly names wins ("eat the oyster
     * mushroom"); otherwise cooked meat, then raw meat — both spoilage-tracked through the food
     * service — then any other food the chronicle carries: foraged mushrooms, plants, berries, dried
     * stores. Only truly having nothing edible in reach fails. (GitHub #24: EAT previously knew only
     * cooked/raw meat and wild berries, so a foraged mushroom could never be eaten.)
     */
    private String[] eat(UUID chronicle, String text, UUID actionId, Instant at) {
        String named = items.namedFoodInReach(chronicle, text.toLowerCase(Locale.ROOT));
        // A named non-meat food is eaten directly; meat always routes through the spoilage-tracked service below.
        if (named != null && !named.contains("meat")) return eatItem(chronicle, named, actionId, at);

        // NAMING A FOOD YOU DO NOT HAVE MUST NOT FEED YOU A DIFFERENT ONE (#37). `namedFoodInReach` returns null
        // for two different situations — nothing was named, and the named thing is not in reach — and this rule
        // could not tell them apart. Measured: `eat the fish` and `eat the trout`, with no fish in the pack, both
        // answered "The mushroom is earthy and dense on the tongue, and you chew it down slowly." The Chronicle
        // asked for a fish and the world fed them a mushroom, in the same even voice as every true line.
        //
        // PLACED HERE, ahead of the two meat attempts, and that position is the whole correctness of it: my first
        // cut sat below them, so a keeper carrying cooked meat who asked for a trout would have been fed the meat
        // instead — the same defect one food along, and invisible unless you happen to be carrying meat.
        //
        // A bare "eat" still takes whatever is to hand: that is right, and is why the fallback below exists. A
        // sentence that NAMES a food is answered about that food.
        if (named == null) {
            String lower = text.toLowerCase(Locale.ROOT);
            String asked = items.foodTheSentenceAsksFor(lower);
            if (asked != null)
                return new String[]{"FAILED", "You go looking for " + asked.toLowerCase(Locale.ROOT)
                    + " and there is none within reach — not in the pack, not put by here. Eating something else "
                    + "is a choice, and not one to be made for you."};
            // AND A THING THAT IS NOT FOOD AT ALL IS NOT A REASON TO EAT SOMETHING ELSE (#37). The guard above
            // only fires for a word the FOOD catalogue knows, so a sentence naming anything else fell past it to
            // the fallback at the bottom and ate whatever was to hand. Measured, and it is the worst thing found
            // on this ticket: with a wild onion bulb and a death cap in the pack, `eat the onion` ATE THE DEATH
            // CAP and left the onion where it was. The onion went unrecognised because the bulb's head noun is
            // "bulb"; that half is fixed in namedFoodInReach, and this half is why the miss was dangerous rather
            // than merely wrong.
            //
            // TWO QUESTIONS, because they want different answers from the player: find some, or stop trying to
            // eat your rope. A bare `eat` names nothing and still takes whatever is to hand, which is right and
            // is why the fallback below exists at all.
            String held = items.aReachableThingTheSentenceNames(chronicle, lower);
            if (held != null)
                return new String[]{"FAILED", "You have " + held.toLowerCase(Locale.ROOT) + " to hand, and it is "
                    + "not food. Eating something else instead is a choice, and not one to be made for you."};
            String[] known = items.aCataloguedThingTheSentenceNames(lower);
            if (known != null) {
                String name = known[0].toLowerCase(Locale.ROOT);
                // A FOOD reaches this question only when its head noun is a PART of it -- "bulb", "leaf" -- so
                // the food question above could not see it. It is still food, and saying otherwise would be the
                // same near-miss this guard exists to prevent.
                return new String[]{"FAILED", "FOOD".equals(known[1])
                    ? "You go looking for " + name + " and there is none within reach — not in the pack, not "
                      + "put by here. Eating something else is a choice, and not one to be made for you."
                    : "You go looking for " + name + " and there is none here, and it would not have been a "
                      + "meal in any case. Eating something else instead is a choice, and not one to be made "
                      + "for you."};
            }
        }
        FoodPreservationService.Consumption cooked = food.consume(chronicle, "cooked_game_meat", at);
        if (cooked.consumed()) { physiology.eatOneOf(chronicle, "cooked_game_meat", cooked.grade()); if (cooked.spoiled()) physiology.applyFoodborneIllness(chronicle, actionId, at); return new String[]{"SUCCEEDED", "The cooked meat is warm and dense, and the meal settles heavily but well."}; }
        FoodPreservationService.Consumption raw = food.consume(chronicle, "raw_game_meat", at);
        if (raw.consumed()) { physiology.eatOneOf(chronicle, "raw_game_meat", raw.grade()); if (raw.spoiled()) physiology.applyFoodborneIllness(chronicle, actionId, at); return new String[]{"SUCCEEDED", "The raw meat is cold and difficult to swallow, but it settles the immediate emptiness."}; }
        String any = named != null ? named : items.anyFoodInReach(chronicle);
        if (any != null) return eatItem(chronicle, any, actionId, at);
        // AND IF THE ONLY THING LEFT TO EAT IS POISON, SAY SO (#37). The fallback above now steps over a food
        // the catalogue knows will poison you, which it did not before: measured on a booted stack, a bare
        // `eat` with nothing but death caps in the pack ATE ONE, and `death_cap` sorts near the front of the
        // item keys, so it also won that race against ordinary food.
        //
        // Reporting "no food here" instead would be false, and would leave a starving player to find the
        // difference out the hard way. Whether to eat it is still theirs to decide -- `eat the death cap` names
        // it and still eats it, through namedFoodInReach, which is deliberately untouched.
        String poison = items.aPoisonousFoodInReach(chronicle);
        if (poison != null)
            return new String[]{"FAILED", "The only thing within reach that could be called food is "
                + poison.toLowerCase(Locale.ROOT) + ", and it is poison. It would not be a meal, it would be "
                + "the end of you. If you mean to eat it, say so and it is your own doing."};
        return new String[]{"FAILED", "You search through everything you can reach and come up with nothing to eat — no cooked meat, no raw, no forage. There is simply no food here to hand."};
    }
    private String[] eatItem(UUID chronicle, String itemKey, UUID actionId, Instant at) {
        // A forage marked poisonous (death cap, fly agaric) nourishes nothing — it sickens. The world
        // applies physics, not a warning: the player had to know which mushroom before they ate it.
        if (items.isPoisonousForage(itemKey)) {
            items.consumeOne(chronicle, itemKey, at);
            // WHICH POISON, NOT JUST THAT IT IS ONE (#952). This was one flat twelve points of illness for
            // everything in the catalogue that could poison you — a death cap and a fly agaric were the same
            // event. Now the substance decides the dose, whether a body that has met it before takes it any
            // better, and what it keeps for good. The fallback is the old behaviour, for a poisonous thing
            // that somehow names no substance; V508's CHECK does not allow one, so it should never run.
            String toxin = items.toxinOfForage(itemKey);
            com.devosphere.draugr.chronicle.ToxinService.Meeting met =
                toxin == null ? null : toxins.met(chronicle, toxin, actionId, at);
            if (met == null) {
                physiology.applyFoodborneIllness(chronicle, actionId, at);
                return new String[]{"SUCCEEDED", "You eat it. The taste turns sharp, then bitter, and a cold unease is spreading through your gut before you have finished."};
            }
            return new String[]{"SUCCEEDED", "You eat it. The taste turns sharp, then bitter, and a cold unease is spreading through your gut before you have finished." + met.howItFelt()};
        }
        // Consume the food: a food that carries a spoilage state — a made dish, a preserved or dried food — goes
        // through the tracked consume so a spoiled one is caught (the same rule meat already follows); stateless
        // forage (berries, mushrooms, honey) is eaten directly, its grade read for nourishment (#271). Eating rotten
        // food is a real way to fall ill — before, only spoiled meat was caught, and a spoiled stew or dried fish ate
        // as clean as fresh.
        com.devosphere.draugr.quality.QualityGrade grade;
        boolean spoiled;
        FoodPreservationService.Consumption tracked = food.consume(chronicle, itemKey, at);
        if (tracked.consumed()) {
            grade = tracked.grade();
            spoiled = tracked.spoiled();
        } else {
            grade = items.gradeOfNextConsumed(chronicle, itemKey);
            items.consumeOne(chronicle, itemKey, at);
            spoiled = false;
        }
        // WHAT WAS EATEN, NOT A FLAT PORTION (#962). This one line fed a bilberry and a roast haunch
        // alike, and it is why `eat` on a skin of boiled water nourished a body: the catalogue knew the
        // difference all along and nothing asked it. Bulk, nourishment, water, how fast it digests and
        // whether it is a comfort all come from the food now -- not from which branch of code took it.
        physiology.eatOneOf(chronicle, itemKey, grade);
        // A hot herbal infusion is barely a meal — its worth is the warmth it carries and the calm the steeped herb
        // brings; this applies however it was made, tracked or not.
        boolean infusion = itemKey.equals("herbal_infusion");
        if (infusion) physiology.drinkWarmInfusion(chronicle);
        if (spoiled) {
            physiology.applyFoodborneIllness(chronicle, actionId, at);
            return new String[]{"SUCCEEDED", infusion
                ? "You drink the infusion, but it has turned — sour and off, and it sits ill in you before the warmth ever comes."
                : "You eat it, but it has gone off — a sour, spoiled taste, and a cold unease follows it down."};
        }
        if (infusion)
            return new String[]{"SUCCEEDED", "You drink the hot infusion slowly; the warmth spreads through you and the herb's scent settles the edges of your mind."};
        return new String[]{"SUCCEEDED", eatProse(itemKey)};
    }
    /** Witness-stance prose for eating a foraged food, keyed loosely by what it is. Must name no Body-HUD state (NarrationPolicy / DR-0010). */
    private String eatProse(String itemKey) {
        if (itemKey.contains("berr")) return "The berries break softly between your teeth, leaving a faint sweetness behind.";
        if (itemKey.contains("mushroom") || itemKey.contains("porcini") || itemKey.contains("chanterelle")) return "The mushroom is earthy and dense on the tongue, and you chew it down slowly.";
        if (itemKey.contains("honey")) return "The honey is thick and over-sweet, and a brief warmth follows it down.";
        if (itemKey.contains("meat") || itemKey.contains("pemmican")) return "You work the food down slowly, and the immediate emptiness eases.";
        if (itemKey.contains("fish")) return "The fish is soft and faintly sweet, and it goes down easily.";
        // A DRINK IS NOT CHEWED (#962), AND HOW IT IS GOT DOWN IS DECLARED RATHER THAN INFERRED FROM HOW WET
        // IT IS (#1059). This read `water_percent >= 85`, and moisture is not form: a dandelion leaf is 86%
        // water and a sow thistle leaf 88%, so eating either was answered "You drink it down steadily" —
        // reported live, twice, for raw gathered leaves. Fermented vegetables are 90% water and a bilberry
        // 85%; seventeen GREENS and seventeen BERRY rows sit in that band, and the only reason the rest were
        // not affected is that the keys tested above happen to catch berries and mushrooms first. V496 gives
        // every food its form, and PhysicalItemService.aNamedDrinkInReach — which asked the same question at
        // a different threshold — now reads the same column.
        String form = jdbc.query("SELECT physical_form FROM food_nourishment WHERE item_key=?",
            rs -> rs.next() ? rs.getString(1) : null, itemKey);
        if ("LIQUID".equals(form))
            return "You drink it down steadily; it is thin going but it sits easy and takes the edge off.";
        if ("SPOONED".equals(form))
            return "You sup it down while the warmth is still in it, and the worst of the emptiness goes out of you.";
        return "You eat what you foraged. It is plain, but there is something in it worth the chewing.";
    }
    private String[] writeOrDraw(ActiveChronicle chronicle, String text, UUID actionId, Instant at) {
        String content = entryBody(text);
        if (content == null) return new String[]{"FAILED", "You hold the charcoal a moment, then set nothing down."};
        String value = text.toLowerCase(Locale.ROOT);
        String kind = value.contains("map") ? "MAP" : "LITERATURE";
        if (!items.hasAtLeast(chronicle.id(), "charcoal", 1)) return new String[]{"FAILED", "Without anything that leaves a mark, the surface stays blank."};
        UUID existing = referencesExisting(value) ? literature.reachableDocumentOfKind(chronicle.id(), kind) : null;
        if (existing != null) {
            literature.revise(existing, chronicle.id(), actionId, at, LiteratureService.Edit.APPEND, "\n" + content, null);
            return new String[]{"SUCCEEDED", kind.equals("MAP") ? "You add another mark to the map you carry." : "You add a few more lines to the record you carry."};
        }
        boolean wantsStone = value.contains("stone") || value.contains("slab");
        UUID surface = null; boolean onStone = false;
        if (wantsStone) { surface = items.findReachable(chronicle.id(), "stone_slab"); onStone = surface != null; }
        if (surface == null) surface = items.findReachable(chronicle.id(), "bark_sheet");
        if (surface == null) surface = items.findReachable(chronicle.id(), "animal_hide");
        if (surface == null) { surface = items.findReachable(chronicle.id(), "stone_slab"); onStone = surface != null; }
        if (surface == null) return new String[]{"FAILED", "You have nothing suitable to write on, and the charcoal marks only your fingers."};
        literature.createFromSurface(surface, chronicle.id(), actionId, at, kind, kind.equals("MAP") ? "Hand-drawn map" : "Written record", content);
        if (onStone) return new String[]{"SUCCEEDED", kind.equals("MAP") ? "You grind the map into the face of the stone slab, slow and deliberate, a mark that will outlast you." : "You grind your words into the stone slab, slow and deliberate — a record cut to endure."};
        return new String[]{"SUCCEEDED", kind.equals("MAP") ? "You scratch a rough map onto the surface, marking what you know of the land." : "You press charcoal to the surface and set down your first written words."};
    }
    private boolean referencesExisting(String value) { return value.matches("(?s).*\\b(my|the)\\b.*\\b(journal|record|map|note|book|writing|log|diary|chronicle)\\b.*"); }
    /**
     * Draw a map from the chronicle's own geographic knowledge, rather than from a
     * layout the player supplied. Fidelity follows real cartography: a well-travelled
     * hand who has memorized and marked places, and revised the map before, produces
     * something close to true; a newcomer working from vague memory produces a rough,
     * error-prone sketch. A player who instead types their own map layout after a
     * colon takes the WRITE path and it is recorded verbatim — their own survey work.
     */
    private String[] sketchMap(ActiveChronicle chronicle, String text, UUID actionId, Instant at) {
        if (!items.hasAtLeast(chronicle.id(), "charcoal", 1)) return new String[]{"FAILED", "Without anything to draw with, the map stays only in your mind."};
        String value = text.toLowerCase(Locale.ROOT);
        UUID existing = literature.reachableDocumentOfKind(chronicle.id(), "MAP");
        boolean update = existing != null && (value.contains("update") || value.contains("revise") || value.contains("improve") || referencesExisting(value));
        int priorRevisions = 0;
        if (update) { Integer rc = jdbc.queryForObject("SELECT COALESCE(r.revision_number,0) FROM literature_document d LEFT JOIN literature_revision r ON r.id=d.current_revision_id WHERE d.object_id=?", Integer.class, existing); priorRevisions = rc == null ? 0 : rc; }
        String content = generateMapSketch(chronicle, actionId, Math.min(0.4, priorRevisions * 0.08));
        if (update) { literature.revise(existing, chronicle.id(), actionId, at, LiteratureService.Edit.REPLACE, content, null); return new String[]{"SUCCEEDED", "You work over your map again, correcting a line here, placing a name there. Each pass makes it a little truer."}; }
        UUID surface = items.findReachable(chronicle.id(), "bark_sheet");
        if (surface == null) surface = items.findReachable(chronicle.id(), "animal_hide");
        if (surface == null) surface = items.findReachable(chronicle.id(), "stone_slab");
        if (surface == null) return new String[]{"FAILED", "You have nothing suitable to draw a map on, and the charcoal marks only your fingers."};
        literature.createFromSurface(surface, chronicle.id(), actionId, at, "MAP", "Hand-drawn map", content);
        return new String[]{"SUCCEEDED", "You set down a map of the country you have walked, drawn as clearly as memory allows."};
    }
    private String generateMapSketch(ActiveChronicle chronicle, UUID actionId, double revisionBonus) {
        java.util.List<java.util.Map<String,Object>> places = jdbc.queryForList("SELECT nl.name, nl.memorized, c.grid_x, c.grid_y, (SELECT COUNT(*) FROM location_marker m WHERE m.chunk_id=nl.chunk_id) AS markers, COALESCE((SELECT visit_count FROM chronicle_chunk_visit v WHERE v.chronicle_id=nl.chronicle_id AND v.chunk_id=nl.chunk_id),0) AS visits FROM chronicle_named_location nl JOIN world_chunk c ON c.id=nl.chunk_id WHERE nl.chronicle_id=?", chronicle.id());
        if (places.isEmpty()) return "A few uncertain strokes cross the surface, but you have named and fixed too few places to draw a map worth the name.";
        double drawing = capability.familiarity(chronicle.id(), "FINE_MOTOR");
        long solid = places.stream().filter(p -> Boolean.TRUE.equals(p.get("memorized")) || ((Number)p.get("markers")).intValue() > 0).count();
        double dataQuality = (double) solid / places.size();
        double breadth = Math.min(1.0, places.size() / 8.0);
        double accuracy = Math.max(0.15, Math.min(0.95, 0.20 + dataQuality * 0.40 + breadth * 0.15 + drawing * 3.0 + revisionBonus));
        java.util.Map<String,Object> anchor = places.stream().max(java.util.Comparator.comparingInt(p -> ((Number)p.get("visits")).intValue())).orElse(places.get(0));
        int ax = (int) anchor.get("grid_x"), ay = (int) anchor.get("grid_y"); String anchorName = (String) anchor.get("name");
        StringBuilder b = new StringBuilder("Map sketch, centred on ").append(anchorName).append(".\n");
        java.util.Random rnd = new java.util.Random(actionId.getMostSignificantBits() ^ actionId.getLeastSignificantBits());
        for (java.util.Map<String,Object> p : places) {
            String name = (String) p.get("name");
            if (name.equals(anchorName)) { b.append("- ").append(name).append(" (centre)\n"); continue; }
            int dx = (int) p.get("grid_x") - ax, dy = (int) p.get("grid_y") - ay;
            int dist = Math.max(Math.abs(dx), Math.abs(dy));
            String dir = compass(dx, dy);
            if (rnd.nextDouble() > accuracy) { // the chronicle's memory of this place is imperfect
                double e = rnd.nextDouble();
                if (e < 0.30) continue; // forgotten off the map entirely
                else if (e < 0.65) b.append("- ").append(name).append(": roughly ").append(rotateCompass(dir, rnd.nextBoolean())).append(", perhaps ").append(Math.max(1, dist + rnd.nextInt(3) - 1)).append(" off (unsure)\n");
                else b.append("- ").append(name).append(": somewhere ").append(dir).append(" (position uncertain)\n");
            } else {
                b.append("- ").append(name).append(": ").append(dir).append(", about ").append(dist).append(" off\n");
            }
        }
        b.append(accuracy >= 0.75 ? "The proportions feel true; this is a map you could set your course by." : accuracy >= 0.45 ? "Some of it is guesswork, but the shape of the land is here." : "Much of this is uncertain — a rough impression more than a faithful record.");
        return b.toString();
    }
    /** Eight-point compass from a grid offset; grid y increases southward. */
    // The convention — north is grid_y-1 — now lives in Compass (#224), because the visual context had to say
    // which way the next ground lies and a second copy of it would have let a place look one way and feel
    // another. CompassAgreesWithDirectionTest holds the enum below to the same convention.
    private String compass(int dx, int dy) { String c = com.devosphere.draugr.world.Compass.of(dx, dy); return c == null ? "at the centre" : c; }
    private String rotateCompass(String dir, boolean clockwise) { return com.devosphere.draugr.world.Compass.rotate(dir, clockwise); }
    /**
     * The belongings a sentence names, read the one way (#37).
     *
     * <p>Equip, unequip, drop and refine each had their own copy of {@code lower.contains(displayName)}, so all
     * four refused what the player was holding — see
     * {@link com.devosphere.draugr.item.PhysicalItemService#howWellNamed} for the measurements and the three
     * readings. One reader now, because four readings of "which of my things did I just name" are four readings
     * that can disagree about the same pack.
     *
     * <p>Only the BEST reading survives: "drop the stone knife" names the stone knife and not every knife, and
     * among equal readings the longest name wins, the way the larder matcher settles it. Rows sharing the chosen
     * name all come back, because one item can be worn in more than one place.
     */
    private java.util.List<java.util.Map<String,Object>> rowsNamedIn(java.util.List<java.util.Map<String,Object>> rows, String text) {
        // AND THE PLANT IT WAS GATHERED FROM (#1004). #1032 taught the EATING reader that a bramble berry
        // yields blackberries; this is the reader for storing, dropping, equipping and refining, and it knew
        // nothing of it — so `eat the bramble berries` worked while `drop the bramble berries` did not.
        //
        // One question with two readers again, and only one of them had been told. Fetched once for the whole
        // candidate list rather than per row, and scored at the WEAKEST reading, so an item named outright is
        // never answered about a plant instead.
        //
        // AND WHAT THE THING IS MADE OF (#1128/V520): a Primitive spear has a stone point, and `my stone spear`
        // was refused by the #37 qualifier guard because nothing told this reader so. alsoCalledFor is the
        // plants plus the catalogue's item_spoken_name rows, at the same weakest score.
        java.util.Map<String, java.util.List<String>> plants = items.alsoCalledFor(
            rows.stream().map(r -> (String) r.get("item_key")).filter(java.util.Objects::nonNull).toList());
        int best = 0; String bestName = null;
        for (java.util.Map<String,Object> r : rows) {
            String nm = (String) r.get("display_name");
            int s = com.devosphere.draugr.item.PhysicalItemService.howWellNamed(text, nm, (String) r.get("item_key"),
                plants.getOrDefault((String) r.get("item_key"), java.util.List.of()));
            if (s > best || (s == best && s > 0 && nm != null && bestName != null && nm.length() > bestName.length())) { best = s; bestName = nm; }
        }
        if (best == 0) return java.util.List.of();
        final String chosen = bestName;
        return rows.stream().filter(r -> chosen.equals(r.get("display_name"))).collect(java.util.stream.Collectors.toList());
    }

    /**
     * WHAT A HUNTER ASKED TO FIGHT WITH (#1128).
     *
     * <p>{@code Hunt a weasel with my stone spear} succeeded twice with a Primitive spear in the pack and a Stone
     * knife in the right hand, and both hunts recorded KNIFE_COMBAT. The attribution was not the fault. The
     * encounter counts EQUIPPED hand weapons and nothing else, so the fight really was fought with the knife,
     * and the odds, the wear, the practice and the prose all agreed about it. What nothing did was read the
     * weapon the player named. The spear never left the pack.
     *
     * <p>So the sentence's instrument is read first. A weapon the Chronicle has within reach is taken into the
     * hand before anything measures the fight ({@link #takeUpTheWeaponNamed}). A weapon of a kind the catalogue
     * knows that they do not have refuses the hunt, says so, and says what they do carry, before the hunt's time
     * is spent. A refusal can be read; a wrong weapon cannot (#37).
     *
     * <p>Only an explicit instrument is read: "with my spear", "using the axe", "wielding a club". A bare
     * {@code spear the beaver} is a verb, not a request for a particular thing, and is left exactly as it was.
     * "with care" and "with the wind behind me" name no weapon the catalogue knows, so they change nothing.
     *
     * @param take the weapon to have in hand for this fight, or null when nothing needs taking up: none was
     *        named, or it is a bow, sling, javelin, arrow or thrown stone, which the encounter already uses
     *        from the pack.
     */
    record WeaponAsked(boolean refused, String said, UUID take, String name, String slot, String layer,
                       int hands, boolean inHand) {
        static final WeaponAsked NOTHING_NAMED = new WeaponAsked(false, null, null, null, null, null, 0, false);
        static WeaponAsked refusal(String said) { return new WeaponAsked(true, said, null, null, null, null, 0, false); }
    }

    /**
     * The part of the sentence after its first "with", "using" or "wielding", which is the only part that names
     * an instrument; null when there is none. Pure, for the no-database lane.
     */
    static String theInstrumentalClause(String text) {
        if (text == null) return null;
        String lower = " " + text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9'-]+", " ").trim() + " ";
        int first = -1; String marker = null;
        for (String m : new String[] {" with ", " using ", " wielding "}) {
            int at = lower.indexOf(m);
            if (at >= 0 && (first < 0 || at < first)) { first = at; marker = m; }
        }
        if (first < 0) return null;
        String clause = lower.substring(first + marker.length()).trim();
        return clause.isEmpty() ? null : clause;
    }

    /**
     * The weapon KIND the clause names, from the catalogue's own head nouns, or null. The LAST such word wins,
     * because English puts the head noun last: in "my stone spear" the thing is a spear, and "stone" is only
     * what it is made of, even though "stone" is itself a weapon kind (a thrown stone). Pure.
     */
    static String aWeaponKindIn(String clause, java.util.Collection<String> kinds) {
        if (clause == null || kinds == null) return null;
        String[] said = clause.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim().split(" ");
        for (int i = said.length - 1; i >= 0; i--)
            for (String kind : kinds)
                if (kind != null && !kind.isBlank()
                    && (said[i].equals(kind) || said[i].equals(PhysicalItemService.pluralOf(kind)))) return kind;
        return null;
    }

    /** "my bronze spear before it bolts" asked for a "bronze spear": the words up to the kind, less the request words. Pure. */
    static String whatWasAskedFor(String clause, String kind) {
        String[] said = clause.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim().split(" ");
        int end = -1;
        for (int i = said.length - 1; i >= 0 && end < 0; i--)
            if (said[i].equals(kind) || said[i].equals(PhysicalItemService.pluralOf(kind))) end = i;
        if (end < 0) return kind;
        int start = end;
        while (start > 0 && !ASKING_WORDS.contains(said[start - 1])) start--;
        return String.join(" ", java.util.Arrays.copyOfRange(said, start, end + 1));
    }

    private static final java.util.Set<String> ASKING_WORDS = java.util.Set.of(
        "the", "a", "an", "my", "mine", "our", "your", "their", "his", "her", "its", "this", "that", "these",
        "those", "some", "any", "one", "just", "only", "and", "or", "then", "with", "using", "wielding",
        "equipped", "held", "carried", "wielded", "readied");

    /** "a Primitive spear", "an Obsidian knife". */
    static String withArticle(String name) {
        if (name == null || name.isEmpty()) return name;
        return ("aeiou".indexOf(Character.toLowerCase(name.charAt(0))) >= 0 ? "an " : "a ") + name;
    }

    /** "a Primitive spear", "a Stone knife and a Bronze knife", "a, b and c". */
    static String aListOf(java.util.List<String> names) {
        java.util.List<String> each = names.stream().map(ChronicleActionService::withArticle).toList();
        if (each.size() <= 1) return each.isEmpty() ? "" : each.get(0);
        return String.join(", ", each.subList(0, each.size() - 1)) + " and " + each.get(each.size() - 1);
    }

    /**
     * What a hunter who named a weapon they have not got is told. It says what was felt for and not found, and
     * what is actually in the pack, without telling them what to do about it. Pure.
     *
     * @param ofThatKind display names of weapons of the named kind that they DO carry (named otherwise)
     * @param carried    display names of every weapon they carry
     */
    static String noSuchWeapon(String asked, String kind, java.util.List<String> ofThatKind, java.util.List<String> carried) {
        String many = PhysicalItemService.pluralOf(kind);
        boolean plural = !many.equals(kind) && (asked.equals(many) || asked.endsWith(" " + many));
        String sought = plural ? asked : withArticle(asked);
        String first = "You feel through your pack for " + sought + ", and there is " + (plural ? "none" : "no such thing") + ".";
        if (!ofThatKind.isEmpty())
            return first + (ofThatKind.size() == 1
                ? " The only " + kind + " you carry is " + withArticle(ofThatKind.get(0)) + "."
                : " The " + PhysicalItemService.pluralOf(kind) + " you carry are " + aListOf(ofThatKind) + ".");
        return first + (carried.isEmpty() ? " You carry nothing to fight with."
                                          : " What you carry to fight with is " + aListOf(carried) + ".");
    }

    /** What taking the weapon up looked like, or null when nothing in the hands changed. Pure. */
    static String takingUpSaid(String name, java.util.List<String> putAway, boolean alreadyInHand, boolean bothHands) {
        if (alreadyInHand && putAway.isEmpty()) return null;
        String grip = bothHands ? " in both hands" : "";
        String away = putAway.isEmpty() ? "You " : "You put away the " + String.join(" and the ", putAway) + " and ";
        String take = alreadyInHand ? "keep the " + name + " in hand" : "take up the " + name + grip;
        return away + take + ".";
    }

    private WeaponAsked theWeaponTheHunterNamed(ActiveChronicle chronicle, String text) {
        String clause = theInstrumentalClause(text);
        if (clause == null) return WeaponAsked.NOTHING_NAMED;
        // EVERY WEAPON WITHIN REACH OF THE HANDS: carried, worn, or inside something carried, which is the
        // same reach equipByName uses. Arrows included, so "with an arrow" is never refused while a quiver of
        // them hangs off the pack.
        java.util.List<java.util.Map<String,Object>> mine = jdbc.queryForList(
            "WITH RECURSIVE reachable(id) AS (SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE' " +
            "  UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reachable r ON r.id=ic.container_id " +
            "  JOIN world_object nested ON nested.id=ic.item_id WHERE nested.lifecycle_state='ACTIVE') " +
            "SELECT DISTINCT w.id, w.display_name, i.item_key, p.combat_role, p.hands_required, " +
            "       (SELECT e.body_position FROM equipment_attachment e WHERE e.item_id=w.id " +
            "         AND e.body_position IN ('HAND_LEFT','HAND_RIGHT') LIMIT 1) AS held_at " +
            "  FROM reachable r JOIN world_object w ON w.id=r.id JOIN item_instance i ON i.object_id=w.id " +
            "  JOIN weapon_profile p ON p.item_key=i.item_key ORDER BY w.display_name",
            chronicle.id());
        java.util.List<java.util.Map<String,Object>> named = rowsNamedIn(mine, clause);
        if (!named.isEmpty()) {
            java.util.Map<String,Object> it = named.stream().filter(w -> w.get("held_at") != null).findFirst().orElse(named.get(0));
            String role = (String) it.get("combat_role");
            // Thrown and loosed weapons fight from the pack: the encounter counts them as owned, not held.
            if (!"HAND".equals(role) && !"BLUNT".equals(role)) return WeaponAsked.NOTHING_NAMED;
            UUID id = (UUID) it.get("id");
            String name = (String) it.get("display_name");
            int hands = it.get("hands_required") == null ? 1 : ((Number) it.get("hands_required")).intValue();
            String heldAt = (String) it.get("held_at");
            if (heldAt != null) return new WeaponAsked(false, null, id, name, heldAt, null, hands, true);
            java.util.Map<String,Object> slot = jdbc.query(
                "SELECT c.body_position, c.layer FROM item_equipment_compatibility c WHERE c.item_key=? " +
                "   AND c.body_position IN ('HAND_LEFT','HAND_RIGHT') " +
                " ORDER BY CASE c.body_position WHEN 'HAND_RIGHT' THEN 0 ELSE 1 END, c.layer LIMIT 1",
                rs -> rs.next() ? java.util.Map.<String,Object>of("pos", rs.getString(1), "layer", rs.getString(2)) : null,
                it.get("item_key"));
            if (slot == null)
                // A hand weapon the catalogue gives no place in the hand. Said plainly rather than fought with
                // something else; V520's validation found none, so this is a guard for a future row.
                return WeaponAsked.refusal("You take hold of the " + name + ", and cannot find a grip on it to fight with.");
            return new WeaponAsked(false, null, id, name, (String) slot.get("pos"), (String) slot.get("layer"), hands, false);
        }
        // NOTHING OF THEIRS ANSWERS TO IT. A refusal only when a weapon kind was actually named.
        java.util.List<String> kinds = jdbc.queryForList(
            "SELECT DISTINCT lower(regexp_replace(trim(d.display_name), '^.*[ _-]', '')) " +
            "  FROM weapon_profile p JOIN item_definition d ON d.item_key = p.item_key", String.class);
        String kind = aWeaponKindIn(clause, kinds);
        if (kind == null) return WeaponAsked.NOTHING_NAMED;
        java.util.List<String> carried = mine.stream().map(w -> (String) w.get("display_name")).distinct().toList();
        java.util.List<String> ofThatKind = carried.stream()
            .filter(n -> n != null && aWeaponKindIn(n, java.util.List.of(kind)) != null).toList();
        return WeaponAsked.refusal(noSuchWeapon(whatWasAskedFor(clause, kind), kind, ofThatKind, carried));
    }

    /**
     * PUT THE NAMED WEAPON IN THE HAND, AND ONLY IT (#1128). Returns what that looked like, or null.
     *
     * <p>A hand holds one thing, whatever layer the catalogue files it under: the stone knife sits in the hand
     * as ATTACHED and the bronze one as CARRIED, and {@code equip} displaces only the same slot AND layer, so
     * without this a knife and a spear could share a right hand. Any other WEAPON in either hand is put away
     * too, because a hunter who named a spear fights with the spear, and leaving a second weapon held would let
     * the practice and the wear each pick a different one. A weapon that wants both hands (V480's
     * {@code hands_required}) empties the other hand of anything at all.
     */
    private String takeUpTheWeaponNamed(ActiveChronicle chronicle, WeaponAsked asked, Instant at) {
        if (asked.take() == null) return null;
        java.util.List<java.util.Map<String,Object>> held = jdbc.queryForList(
            "SELECT e.item_id, w.display_name, e.body_position, " +
            "       (p.item_key IS NOT NULL AND p.combat_role IN ('HAND','BLUNT')) AS a_weapon " +
            "  FROM equipment_attachment e JOIN world_object w ON w.id=e.item_id " +
            "  JOIN item_instance i ON i.object_id=w.id LEFT JOIN weapon_profile p ON p.item_key=i.item_key " +
            " WHERE e.chronicle_id=? AND e.body_position IN ('HAND_LEFT','HAND_RIGHT') AND e.item_id<>? " +
            " ORDER BY w.display_name",
            chronicle.id(), asked.take());
        boolean bothHands = asked.hands() >= 2;
        java.util.List<String> putAway = new java.util.ArrayList<>();
        for (java.util.Map<String,Object> h : held) {
            boolean inTheSameHand = asked.slot().equals(h.get("body_position"));
            if (inTheSameHand || bothHands || Boolean.TRUE.equals(h.get("a_weapon"))) {
                if (items.unequip((UUID) h.get("item_id"), at)) putAway.add((String) h.get("display_name"));
            }
        }
        if (!asked.inHand()) items.equip(asked.take(), asked.slot(), asked.layer());
        return takingUpSaid(asked.name(), putAway, asked.inHand(), bothHands);
    }

    /**
     * "Put on what I have" — the dressing phrases that name no particular thing (#37).
     *
     * <p>One matcher, two readers: the classifier uses it to route these to EQUIP, and {@code equipByName} uses
     * it to decide whether a sentence that named nothing in reach was a request for a thing the player has not
     * got, or a request to simply be dressed. Kept apart, the gate and the act drifted — and the act's fallback
     * answered "wear the cloak" by settling a stone knife into the hand.
     */
    private static boolean dressingWithoutNamingAThing(String value) {
        return gettingDressedGenerally(value) || coveringUpWithWhatIsOnHand(value);
    }

    /**
     * "DRESS" IS THREE THINGS, exactly as the bed was: getting dressed, dressing a WOUND, and dressing a
     * CARCASS. My first cut took all three and the routing test caught it at once — {@code dress the boar}
     * became EQUIP, when dressing a boar is butchering it. The clothing sense is the one with NO OBJECT: a
     * person says "get dressed", never "dress the boar" when they mean their own clothes. So the bare verb is
     * claimed and "dress the …" / "dress a …" are left to the wound and the carcass, which own them.
     */
    private static boolean gettingDressedGenerally(String value) {
        return (word(value,"dress")||word(value,"dressed"))
            &&!value.contains("dress the")&&!value.contains("dress a");
    }

    /** The other ways of saying "put on what I have" (#37) — a closed list, and none of them makes anything. */
    /**
     * PUTTING SOMETHING ON IS NOT MAKING IT (#1054).
     *
     * <p>This was a closed list of six phrases — "wrap up warm", "wrap myself", "hood up" and three more —
     * so `wrap the fibre blanket around my body`, said of a blanket the Chronicle had just finished knotting,
     * matched none of them and fell to the process matcher, which owns the word "wrap" for bark wraps. The
     * answer was "You lay out what you have — 1 plant fiber bundle — and it is not enough: this takes 4",
     * asking for raw fibre to make a thing that was already in the pack, and the sleep step behind it was
     * lost with it. The Chronicle was hypothermic and exhausted. `Equip the fibre blanket` worked, which is
     * the whole of the difference.
     *
     * <p>The general case is not another phrase: it is a COVERING VERB AIMED AT THE SPEAKER'S OWN BODY. Six
     * phrases could never cover "wrap the blanket round me", "pull the cloak over my shoulders" or "drape the
     * hide across my back", and listing those would hold only until the seventh wording.
     *
     * <p><b>Clause-initial, which is what keeps it honest.</b> The covering verb has to be the act the clause
     * opens with, so `craft a bark wrap to go around my shoulders` is still a making — "wrap" there is part
     * of the thing named, not the work being done. Same positional reading as the fishing fix in #1012: a
     * word that is both a verb and a noun needs its POSITION read, not a longer list of phrases.
     *
     * <p>What is named is left to {@code equipByName}, which already knows how well a sentence names a thing
     * in reach (#1004) and says so when it names nothing.
     */
    private static final Pattern COVERING_MY_OWN_BODY = Pattern.compile(
        "(?:^|[;,.]\\s*|\\b(?:then|now|and|next|first)\\s+)"
      + "(?:wrap|wraps|wrapped|wrapping|drape|drapes|draped|draping|throw|throws|throwing|pull|pulls|pulling"
      + "|bundle|bundles|bundling|tuck|tucks|tucking|swaddle|swaddles|swaddling|cover|covers|covering"
      + "|settle|settles|settling)\\b[^;.]*?"
      + "\\b(?:around|round|about|over|across|on|onto|up\\s+in)\\s+(?:me|myself|my\\s+\\w+)\\b");

    /**
     * BOILING WATER, HOWEVER THE WATER IS QUALIFIED (#1065).
     *
     * <p>Bounded to a single clause and to a short run of words between the verb and its object, so this
     * reads `boil the collected water` and `boil the raw water in my cup` and does not reach across a
     * semicolon into a sentence about something else.
     */
    private static final Pattern BOILING_WATER = Pattern.compile(
        "\\b(?:boil|boils|boiled|boiling)\\b[a-z\\s]{0,30}?\\bwater\\b");

    /**
     * ...and the water just collected, named as "it" (#1065). Only where the clause itself says what the it
     * was — collected, in a cup, in a vessel — because a bare "boil it" could be anything.
     */
    private static final Pattern BOILING_WHAT_WAS_JUST_COLLECTED = Pattern.compile(
        "\\b(?:boil|boils|boiled|boiling)\\s+(?:it|this|that)\\b[a-z\\s]{0,40}?"
      + "\\b(?:collect\\w*|cup|vessel|waterskin|skin|gourd|flask|bladder|pot)\\b");

    /**
     * FIRE USED AS A QUALIFIER IS NOT A REQUEST FOR FIRE (#1063).
     *
     * <p>`make a fire-heated stone by placing a field stone among the hot coals` resolved LIGHT_FIRE, and
     * was answered with an ember fading for want of dry fuel — to a Chronicle standing at a fire that was
     * already lit, asking for a stone to be heated in it. The ignition rules read `make` plus the word
     * "fire" anywhere in the sentence, and in "fire-heated" the word is not the object of the verb: it is
     * describing the stone.
     *
     * <p>A hyphenated fire- compound is always attributive — fire-heated, fire-hardened, fire-dried,
     * fire-cured — so where the sentence uses one and names no fire of its own, the ignition reading is not
     * what was asked for. Position again rather than a list of compounds: the hyphen is the grammar.
     */
    private static final Pattern FIRE_AS_A_QUALIFIER = Pattern.compile("\\bfire-[a-z]+");

    private static boolean askedToLightAFireAtAll(String value) {
        if (!FIRE_AS_A_QUALIFIER.matcher(value).find()) return true;
        // Unless the sentence ALSO names a fire in its own right — `light a fire and make a fire-hardened
        // point` is both acts, and the ignition half is real.
        String withoutTheCompound = FIRE_AS_A_QUALIFIER.matcher(value).replaceAll(" ");
        return word(withoutTheCompound, "fire") || withoutTheCompound.contains("flame")
            || withoutTheCompound.contains("blaze") || withoutTheCompound.contains("tinder");
    }

    /**
     * GREEN WOOD IS NOT DEAD WOOD (#1064).
     *
     * <p>`Gather a green branch from the low growth` was answered "You gather dry branches from beneath the
     * trees. 2 branches in all." — dead wood handed over for fresh, reported as a success, and the hot-stone
     * recipe behind it still refused because a dry branch is not a green one. The gather rules read the word
     * "branch" and the word "wood" and had nothing to say about the STATE of the wood, which is the whole of
     * what the request was about: a green branch bends and a dry one burns, and they are not substitutes in
     * either direction.
     *
     * <p>A sentence that names fresh wood is left for {@code cut_green_branches} (V499), which is the act
     * that produces it — cut from a standing sapling with a blade. It refuses honestly when there is no
     * sapling to cut, which is a true answer where an armful of kindling was not.
     *
     * <p>Deliberately NOT a claim that these words mean the green-branch process: this only declines to let
     * the DRY-wood gather answer them. Where the catalogue has a better reading it takes it, and where it
     * has none the Chronicle is told so.
     */
    private static final Pattern FRESH_WOOD = Pattern.compile(
        "\\b(?:green|fresh|living|live|sappy|supple|unseasoned|springy|pliable)\\s+"
      + "(?:\\w+\\s+){0,2}?(?:branch|branches|wood|stick|sticks|withy|withies|rod|rods|shoot|shoots|stave|staves)\\b");

    private static boolean namesFreshWoodRatherThanDeadWood(String value) {
        return FRESH_WOOD.matcher(value).find();
    }

    private static boolean coveringUpWithWhatIsOnHand(String value) {
        return value.contains("layer up")||value.contains("wrap up warm")
            ||value.contains("wrap myself")||value.contains("cover my head")
            ||value.contains("cover my hands")||value.contains("hood up")
            ||COVERING_MY_OWN_BODY.matcher(value).find();
    }

    /**
     * "Everything I have" — a request for the whole kit rather than one named thing (#37).
     *
     * <p>Separate from {@link #dressingWithoutNamingAThing} on purpose: the classifier must NOT read the word
     * "everything" as a reason to route to EQUIP (burn everything, eat everything, carry everything), so this
     * reading belongs only to the act, after an equip verb has already been heard.
     */
    private static boolean asksForTheWholeKit(String value) {
        return value.contains("everything")||value.contains("what i have")
            ||value.contains("my clothes")||value.contains("all my")||value.contains("all of it");
    }

    /**
     * Does the sentence name THIS place on the body (#37)?
     *
     * <p>Read off {@code item_equipment_compatibility.body_position} itself rather than listed: the position is
     * already English under its underscores, so HAND_LEFT answers to <i>hand</i> and LOWER_LEG_RIGHT to
     * <i>leg</i>. The plural comes from the one plural reader, so <i>cover my hands</i> finds a HAND_LEFT.
     */
    private static boolean bodyPartNamedIn(String lower, String position) {
        if (position == null) return false;
        String said = " " + lower.replaceAll("[^a-z0-9]+", " ").trim() + " ";
        for (String part : position.toLowerCase(Locale.ROOT).split("_")) {
            if (part.equals("left") || part.equals("right") || part.equals("lower")) continue;
            if (said.contains(" " + part + " ")
                || said.contains(" " + com.devosphere.draugr.item.PhysicalItemService.pluralOf(part) + " ")) return true;
        }
        return false;
    }

    private String[] equipByName(ActiveChronicle chronicle, String text, Instant at) {
        java.util.List<java.util.Map<String,Object>> candidates = jdbc.queryForList("WITH RECURSIVE reachable(id) AS (SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE' UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reachable r ON r.id=ic.container_id JOIN world_object nested ON nested.id=ic.item_id WHERE nested.lifecycle_state='ACTIVE') SELECT w.id,w.display_name,i.item_key,c.body_position,c.layer FROM reachable r JOIN world_object w ON w.id=r.id JOIN item_instance i ON i.object_id=w.id JOIN item_equipment_compatibility c ON c.item_key=i.item_key LEFT JOIN equipment_attachment e ON e.item_id=w.id WHERE e.item_id IS NULL ORDER BY w.display_name", chronicle.id());
        if (candidates.isEmpty()) return new String[]{"FAILED","You have nothing unequipped that can be worn or wielded."};
        String lower = text.toLowerCase(Locale.ROOT);
        // Candidate rows for the item the text actually names (one row per compatible slot).
        var named = rowsNamedIn(candidates, lower);
        // A NAMED THING YOU HAVE NOT GOT IS NOT A SUCCESS. The old fallback took the first candidate whenever the
        // name missed, so `wear the cloak`, `wear the hide boots`, `put on my shirt` and `wear the fur hat` all
        // answered SUCCEEDED and settled the same stone knife into the hand — four different requests, one wrong
        // answer, in the same even voice as a true one. Unequip, drop and refine all say so plainly; this is the
        // sibling that did not, and one act should not have two rules.
        if (named.isEmpty() && !dressingWithoutNamingAThing(lower) && !asksForTheWholeKit(lower)) {
            // ALREADY ON IS NOT THE SAME AS HAVEN'T GOT. The candidate list is only what is NOT yet worn, so
            // `put on my shirt` while wearing it fell through to "you have nothing by that name" — a true
            // refusal that says something false about the pack.
            var already = rowsNamedIn(jdbc.queryForList("SELECT w.id,w.display_name,i.item_key FROM equipment_attachment e JOIN world_object w ON w.id=e.item_id JOIN item_instance i ON i.object_id=w.id WHERE e.chronicle_id=? AND w.lifecycle_state='ACTIVE'", chronicle.id()), lower);
            // AND BEING ALREADY DRESSED IS NOT A FAILURE (#1017). This answered FAILED, and a failed step
            // STOPS THE PLAN — so "Equip the fibre blanket" on a Chronicle already wearing it threw away
            // every later step of the same submission: the fuel gathering, the feeding, the banking and the
            // checking, all of them independent of the blanket and all of them lost. The player was left
            // without a fire because they were already warm enough.
            //
            // Asking for a thing to be worn is satisfied when it is worn. Nothing is put on twice, nothing
            // is consumed, and the sentence says plainly that there was nothing to do — which is a true
            // account of a step that needed doing and did not.
            if (!already.isEmpty()) return new String[]{"SUCCEEDED",
                "The "+already.get(0).get("display_name")+" is already on you, and stays where it is."};
            return new String[]{"FAILED","You have nothing by that name to put on or take up."};
        }
        var pool = named.isEmpty() ? candidates : named;
        // Being dressed is not the same as being armed. Asked to simply cover up, the old reading took whatever
        // sorted first, so `cover my head` and `wrap up warm` put a knife in the hand; a garment comes first now.
        if (named.isEmpty()) {
            var worn = pool.stream().filter(c->!"CARRIED".equals(c.get("layer")) && !"ATTACHED".equals(c.get("layer"))).collect(java.util.stream.Collectors.toList());
            if (!worn.isEmpty()) pool = worn;
            // Nothing left to cover up WITH is not the same as nothing left to pick up. "Put on everything I
            // have" may fairly take up a knife; "cover my head" never may, and with every garment already on,
            // the old reading answered it by settling one into the hand.
            else if (!asksForTheWholeKit(lower)) return new String[]{"FAILED","You have nothing more you can put on."};
        }
        // A PLACE ON THE BODY IS ALSO SOMETHING THE PLAYER NAMED. `cover my hands` put a shoe on, because the
        // only part of the sentence being read was the thing, and these phrases name no thing at all. The
        // vocabulary is the column's own values, so there is no second list of body parts to drift from it.
        var atThePartNamed = pool.stream().filter(c->bodyPartNamedIn(lower, (String) c.get("body_position"))).collect(java.util.stream.Collectors.toList());
        if (!atThePartNamed.isEmpty()) pool = atThePartNamed;
        else if (named.isEmpty() && jdbc.queryForList("SELECT DISTINCT body_position FROM item_equipment_compatibility", String.class)
                 .stream().anyMatch(p -> bodyPartNamedIn(lower, p)))
            // They named a part and have nothing for it. A shoe is not an answer to "cover my hands".
            return new String[]{"FAILED","You have nothing here to cover that with."};
        // Honour a hand the player names ("on my left hand"); otherwise take the first slot.
        String preferredPos = lower.contains("left") ? "HAND_LEFT" : (lower.contains("right") ? "HAND_RIGHT" : null);
        var match = pool.stream().filter(c->preferredPos!=null && preferredPos.equals(c.get("body_position"))).findFirst().orElse(pool.get(0));
        UUID item = (UUID) match.get("id"); String pos = (String) match.get("body_position"); String layer = (String) match.get("layer");
        try { items.equip(item, pos, layer); return new String[]{"SUCCEEDED","You settle the "+match.get("display_name")+" into place."}; }
        catch (Exception e) { return new String[]{"FAILED","The "+match.get("display_name")+" cannot be fitted there — something else is already in the way."}; }
    }
    private String[] unequipByName(ActiveChronicle chronicle, String text, Instant at) {
        java.util.List<java.util.Map<String,Object>> equipped = jdbc.queryForList("SELECT w.id,w.display_name,i.item_key FROM equipment_attachment e JOIN world_object w ON w.id=e.item_id JOIN item_instance i ON i.object_id=w.id WHERE e.chronicle_id=? AND w.lifecycle_state='ACTIVE'", chronicle.id());
        if (equipped.isEmpty()) return new String[]{"FAILED","You have nothing equipped to remove."};
        String lower = text.toLowerCase(Locale.ROOT);
        var match = rowsNamedIn(equipped, lower).stream().findFirst().orElse(null);
        if (match == null) return new String[]{"FAILED","You are not wearing or holding anything by that name."};
        boolean done = items.unequip((UUID)match.get("id"), at);
        return done ? new String[]{"SUCCEEDED","You remove the "+match.get("display_name")+" and hold it."} : new String[]{"FAILED","The "+match.get("display_name")+" cannot be removed right now."};
    }
    private String[] dropByName(ActiveChronicle chronicle, String text, Instant at) {
        java.util.List<java.util.Map<String,Object>> carried = jdbc.queryForList("WITH RECURSIVE reachable(id) AS (SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE' UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reachable r ON r.id=ic.container_id JOIN world_object nested ON nested.id=ic.item_id WHERE nested.lifecycle_state='ACTIVE') SELECT w.id,w.display_name,i.item_key FROM reachable r JOIN world_object w ON w.id=r.id JOIN item_instance i ON i.object_id=w.id ORDER BY w.display_name", chronicle.id());
        if (carried.isEmpty()) return new String[]{"FAILED","You are not carrying anything to leave behind."};
        String lower = text.toLowerCase(Locale.ROOT);
        // HOW MANY THE PLAYER SAID (#1038). rowsNamedIn already returns EVERY row sharing the chosen name —
        // it has to, because one thing can be worn in two places — and this took findFirst() and threw the
        // rest away. So `Drop 3 fish bones` set down one of eleven and reported it in the singular, and the
        // stocktake afterwards read ten. A player who states a number and is silently given one has been
        // overruled without being told; #989 and #992 were the same defect in gathering and in feeding a fire.
        //
        // The cap is what is actually there, so asking for more than you carry is answered by the shortfall
        // rather than by a refusal.
        java.util.List<java.util.Map<String,Object>> named = rowsNamedIn(carried, lower);
        if (named.isEmpty()) return new String[]{"FAILED","You are not carrying anything by that name."};
        int asked = howManyAsked(text, named.size());
        for (int i = 0; i < asked; i++) items.drop((UUID) named.get(i).get("id"), chronicle.location(), at);
        String what = (String) named.get(0).get("display_name");
        if (asked == 1) return new String[]{"SUCCEEDED","You set the "+what+" down and leave it where it lies."};
        String many = "You set " + asked + " " + com.devosphere.draugr.item.PhysicalItemService.pluralOf(what)
            + " down and leave them where they lie.";
        // SAY SO WHEN THERE WERE FEWER THAN ASKED FOR, because the alternative is a silent partial again: the
        // number in the sentence must be the number on the ground.
        int wanted = howManyAsked(text, Integer.MAX_VALUE);
        if (wanted > asked) many += " You meant to leave " + wanted + ", and that is all of them you had.";
        return new String[]{"SUCCEEDED", many};
    }
    /** Improve an existing carried item in place — the organic "Revision II, III" evolution, not a new object. Its identity is kept; only the workmanship and name advance. */
    private String[] refineByName(ActiveChronicle chronicle, String text, Instant at) {
        java.util.List<java.util.Map<String,Object>> carried = jdbc.queryForList("WITH RECURSIVE reachable(id) AS (SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE' UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reachable r ON r.id=ic.container_id JOIN world_object nested ON nested.id=ic.item_id WHERE nested.lifecycle_state='ACTIVE') SELECT w.id,w.display_name,i.item_key FROM reachable r JOIN world_object w ON w.id=r.id JOIN item_instance i ON i.object_id=w.id ORDER BY length(w.display_name) DESC", chronicle.id());
        if (carried.isEmpty()) return new String[]{"FAILED","You have nothing on you to work on and improve."};
        String lower = text.toLowerCase(Locale.ROOT);
        var match = rowsNamedIn(carried, lower).stream().findFirst().orElse(null);
        if (match == null) return new String[]{"FAILED","You have nothing by that name to improve."};
        UUID id = (UUID) match.get("id"); String base = baseName((String) match.get("display_name"));
        Integer priorRefines = jdbc.queryForObject("SELECT COUNT(*) FROM object_transition WHERE object_id=? AND transition_type='REFINED'", Integer.class, id);
        int revision = (priorRefines == null ? 0 : priorRefines) + 2; // the original is implicitly Revision I; the first improvement makes Revision II
        String newName = base + " Revision " + toRoman(revision);
        jdbc.update("UPDATE world_object SET display_name=? WHERE id=?", newName, id);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'REFINED',jsonb_build_object('revision',?))", id, java.sql.Timestamp.from(at), revision);
        // Record WHAT changed as a thick-object modification (V68), so the improvement is a readable part of the
        // object's history — "added a stone hammer holder" — not just an anonymous revision bump (#25 / Phase-0
        // Utility Belt Revision III). The chronicle reads this back when it investigates the thing.
        jdbc.update("INSERT INTO object_modification (object_id,occurred_at,note) VALUES (?,?,?)", id, java.sql.Timestamp.from(at), refinementNote(text, revision));
        return new String[]{"SUCCEEDED","You work over the "+base+", reinforcing and improving it. It is now the "+newName+"."};
    }
    /** A readable note of what a REFINE actually changed — the added feature if the player named one, else a generic improvement. */
    private String refinementNote(String text, int revision) {
        int i = text.toLowerCase(Locale.ROOT).indexOf("add ");
        if (i >= 0) {
            String what = text.substring(i + 4).trim();
            if (!what.isEmpty()) { String s = "Added " + what; return s.length() > 190 ? s.substring(0, 190) : s; }
        }
        return "Reinforced and improved to Revision " + toRoman(revision);
    }
    private String baseName(String displayName) { return displayName.replaceAll("(?i)\\s+Revision\\s+[IVXLC0-9]+$", "").trim(); }
    private String toRoman(int n) { if(n<=0) return String.valueOf(n); int[] v={100,90,50,40,10,9,5,4,1}; String[] s={"C","XC","L","XL","X","IX","V","IV","I"}; StringBuilder b=new StringBuilder(); for(int i=0;i<v.length;i++) while(n>=v[i]){b.append(s[i]);n-=v[i];} return b.toString(); }
    /**
     * Read a reachable written document (#65 read/review_record): the one the text names by title or kind, else
     * the only one in reach. A map is redirected to the Chronicle Map (maps are not read as pages); a blank
     * surface says so; an unreachable or unnamed one fails specifically. Read-only.
     */
    private String[] readDocument(ActiveChronicle chronicle, String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        java.util.List<LiteratureService.DocumentView> docs = literature.reachable(chronicle.id());
        if (docs.isEmpty()) return new String[]{"FAILED", "You have nothing written within reach to read."};
        LiteratureService.DocumentView doc = docs.stream().filter(d -> d.title() != null && lower.contains(d.title().toLowerCase(Locale.ROOT))).findFirst()
            .orElseGet(() -> docs.stream().filter(d -> d.kind() != null && lower.contains(d.kind().toLowerCase(Locale.ROOT))).findFirst()
            .orElse(docs.size() == 1 ? docs.get(0) : null));
        if (doc == null) return new String[]{"FAILED", "You cannot tell which writing you mean — name the one to read."};
        if ("MAP".equalsIgnoreCase(doc.kind())) return new String[]{"SUCCEEDED", "That is a map — you unfold and study it in your Chronicle Map, not as a page of text."};
        if (doc.revisionId() == null || doc.revisionNumber() == 0) return new String[]{"SUCCEEDED", "You turn " + (doc.title() == null ? "the surface" : "the " + doc.title()) + " over, but nothing has been set down on it yet."};
        LiteratureService.RevisionView rev = literature.current(doc.id(), chronicle.id());
        String content = rev == null ? null : rev.content();
        if (content == null || content.isBlank()) return new String[]{"SUCCEEDED", "The page is blank."};
        String told = "You read " + (doc.title() == null ? "the writing" : doc.title()) + ":\n\n" + content;
        // STUDYING IS A ROUTE TO UNDERSTANDING (#954 item 4, V514). A Chronicle has always been able to
        // study -- 'study the journal', 'read the tablet', 'consult the record' have routed here since the
        // literature system shipped, and the act worked -- and it taught nothing whatever. The only way to
        // any skill in this game was to succeed at it, which is the wall #965 found for the sword, in the
        // one place where a person's real answer is to go and read about it first.
        //
        // What is prepared for is decided by what the writing SAYS, read out of study_subject rather than
        // from the document's title: a page called "notes" about the anvil is about forging, and one
        // called "Forging" with a shopping list on it is not. The content is the claim.
        //
        // Preparation, not proficiency: this cannot move a skill, only what the next real act of it
        // teaches. A Chronicle who reads all winter and never lifts a hammer is no kind of smith.
        String subject = skills.subjectOf(content);
        if (subject != null) {
            com.devosphere.draugr.skill.SkillProgressionService.Studied sat = skills.studied(chronicle.id(), subject, "STUDY", ticks.current().simulatedAt());
            if (sat != null) {
                String understood = StudyPreparation.whatWasUnderstood(
                    skills.displayNameOf(subject), sat.before(), sat.after());
                if (understood != null) told = told + "\n" + understood.trim();
            }
        }
        return new String[]{"SUCCEEDED", told};
    }
    private void reviseDocument(UUID chronicleId, UUID actionId, Instant resolvedAt, String text) { Matcher match=DOCUMENT_EDIT.matcher(text); if(!match.matches()) throw new IllegalArgumentException("Unrecognized document edit."); UUID documentId=UUID.fromString(match.group(2)); LiteratureService.Edit edit="append".equalsIgnoreCase(match.group(1))?LiteratureService.Edit.APPEND:LiteratureService.Edit.REPLACE; if(!literature.documentReachable(documentId,chronicleId)) throw new IllegalArgumentException("The document is not physically reachable."); literature.revise(documentId,chronicleId,actionId,resolvedAt,edit,match.group(3),null); }
    /** Which bare-hand cover (#195) an action text names, or null if none. Shared by classify and dispatch so the
     *  two never disagree on which cover is meant. Checked most-specific first. */
    private static String coverKindOf(String value) {
        if(value.contains("stone ring")||value.contains("fire ring")||value.contains("ring of stones")||value.contains("hearth ring")||value.contains("stone circle")) return "STONE_RING";
        if(value.contains("rain cover")||value.contains("rain fly")||value.contains("rain tarp")||value.contains("cover from the rain")||value.contains("cover against the rain")||value.contains("rain shelter")) return "RAIN_COVER";
        if(value.contains("groundsheet")||value.contains("ground sheet")||value.contains("ground cloth")||value.contains("ground mat")) return "GROUNDSHEET";
        if(value.contains("sunshade")||value.contains("sun shade")||value.contains("shade from the sun")||value.contains("sun awning")||value.contains("awning")||value.contains("shade overhead")) return "SUNSHADE";
        if(value.contains("alarm")||value.contains("trip line")||value.contains("trip-line")||value.contains("tripwire")||value.contains("trip wire")||value.contains("warning line")||value.contains("warning rattle")||value.contains("noise line")||value.contains("perimeter line")) return "CAMP_ALARM";
        return null;
    }
    /** Minutes per chunk crossed on horseback — better than twice walking pace, which is 18. */
    private static final int RIDDEN_MINUTES_PER_DISTANCE = 8;
    /** What a chunk cost to cross before the ground was asked (#77, V335): the fallback for country with no going. */
    private static final int FLAT_MINUTES_PER_DISTANCE = 18;

    /** A companion (#113) goes where the Chronicle goes, and the telling says so. */
    private String withCompanion(UUID chronicle, String perception, Instant at) {
        if (companions == null) return perception;
        UUID now = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle);
        String line = companions.follow(chronicle, now, at);
        return line == null ? perception : perception + " " + line;
    }

    /** Whether this ground has taken enough refuse to be noticed standing on it (#218). Half the level at which
     *  a foul camp starts drawing hungry animals in — so it is said before it bites, not after. */
    private boolean campIsGettingFoul(UUID location) {
        Integer refuse = jdbc.queryForObject("SELECT COALESCE((SELECT refuse_level FROM chunk_refuse WHERE chunk_id=?),0)", Integer.class, location);
        return refuse != null && refuse >= 25;
    }

    /**
     * Does this sentence name a standing structure <em>and</em> carry a repair verb that is not simply part of
     * that structure's own name? (#77/#108)
     *
     * <p>{@code wheel_repair_stand} has the word "repair" in its name, so once the repair gate began reading the
     * catalogue, {@code build a wheel repair stand} satisfied both halves of it and came back REPAIR_STRUCTURE —
     * a request to build answered as a request to mend, and caused by the fix that widened the gate. Taking the
     * matched name out and re-testing the verb settles it: a build leaves nothing behind but "build a".
     *
     * <p>Null-guarded because IntentClassificationRegressionTest builds this service with null collaborators so
     * routing can be asserted purely over text, with no world and no Docker.
     */
    private boolean namesAStructureAndTheVerbIsNotPartOfItsName(String value) {
        if (construction == null) return false;
        String name = construction.longestStructureNameIn(value);
        return name != null && mendingVerb(value.replace(name, " "));
    }

    /** The words for setting a standing thing right. One list, so the gate and the guard above cannot drift. */
    private static boolean mendingVerb(String v) {
        return v.contains("repair") || v.contains("mend") || v.contains("patch") || v.contains("shore up")
            || v.contains("reinforce") || v.contains("weatherproof") || v.contains("maintain")
            || (word(v, "fix") && !v.contains("memory") && !v.contains("mind"));
    }

    private record ActiveChronicle(UUID id, UUID location) { } private record TravelPlan(UUID destination, int distance, String reason, int minutesPerChunk) { } private enum Intent { OBSERVE, MOVE, TRAVEL, MARK, REST, SLEEP, GATHER_FIBER, GATHER_STONE, GATHER_BERRIES, GATHER_BRANCHES, GATHER_CLAY, GATHER_STONE_SLAB, GATHER_PLANT, FELL_TREE, PLANT_TREE, COPPICE, TILL_GROUND, SOW, HARVEST_CROP, WEED_CROP, JUDGE_CROSSING, HIDE_TRAIL, TAKE_STOCK_OF_CAMP, READ_THE_SKY, WHICH_WAY, CHECK_FIRE, CHECK_STANDING, CHECK_CROP, TAKE_STOCK_OF_GEAR, TAKE_STOCK_OF_FOOD, JUDGE_WATER, WATER_CROP, SCARE_BIRDS, LINE_GARMENT, CLEAR_LAND, FEED_ANIMAL, RAID_HIVE, RAID_NEST, COLLECT_INSECTS, FISH, SNARE, TRACK, SCOUT, TAME, LURE, SET_TRAP, CHECK_TRAP, EMPTY_TRAP, RELEASE_CATCH, RESET_TRAP, CRAFT_GARMENT, GATHER_MINERAL, CRAFT_FIRE_TOOL, PROCESS_MATERIAL, SKETCH_MAP, EAT, DRINK, COLLECT_WATER, BOIL_WATER, MELT_SNOW, FILTER_WATER, WASH, WARM_BODY, DRY_BODY, COOL_BODY, SHELTER_BODY, STRETCH, TREAT_WOUND, TREAT_ILLNESS, EDIT_DOCUMENT, WRITE, STRIP_BARK, MAKE_CHARCOAL, LIGHT_FIRE, FEED_FIRE, EXTINGUISH_FIRE, BANK_FIRE, UNBANK_FIRE, COOK_MEAT, CONFRONT_WILDLIFE, HARVEST_CARCASS, DISENGAGE, CRAFT_BASKET, CRAFT_SPEAR, CRAFT_KNIFE, CRAFT_HAMMER, CRAFT_PICKAXE, CRAFT_HATCHET, CRAFT_FIRE_KIT, CRAFT_TINDER, CRAFT_DESK, CRAFT_CHAIR, CRAFT_SHELF, CRAFT_WORKSTATION, CRAFT_NET, CRAFT_BELT, BUILD_FIRE_PIT, BUILD_ALARM, BUILD_FENCE, BUILD_PEN, BUILD_LOOKOUT, BUILD_FUEL_RACK, BUILD_LATRINE, BUILD_TOOL_SHED, BUILD_SMOKE_VENT, BUILD_STORAGE_AREA, RESTORE_HABITAT, START_LEAN_TO, WORK_LEAN_TO, ABANDON_LEAN_TO, RESUME_LEAN_TO, REPAIR_LEAN_TO, REPAIR_ITEM, REPAIR_STRUCTURE, DISMANTLE, EQUIP, UNEQUIP, DROP, PICK_UP, STORE, OPEN_CONTAINER, CLOSE_CONTAINER, DESIGNATE, REFINE, ADVANCE_ASSEMBLY, INSPECT, EXAMINE, ANALYZE, INVESTIGATE, SEARCH, LISTEN, SMELL, FEEL, READ, MEASURE, REWORK, URINATE, DEFECATE, PERSONAL_ACT, AGGRESSION_WILDLIFE, AGGRESSION_INANIMATE, MAKE_BED, MAINTAIN_CAMP, PLACE_WINDBREAK, PLACE_COVER, FORAGE_GROUND, TAKE_ANIMAL_YIELD, TEND_ANIMAL, GROOM_ANIMAL, CHECK_STOCK, SENSE_BODY, BREEDING_PROSPECTS, CONTACT_PEOPLE, TRADE_WITH_PEOPLE, CONDUCT_TOWARD_PEOPLE, AGREE_WITH_PEOPLE, WORK_FOR_PEOPLE, COMPANION_PEOPLE, ADDRESS_PEOPLE, JOIN_PEOPLE, SETTLE_CLAIM, EMPTY_CONTAINER, JUDGE_HAULAGE, JUDGE_FOOD, JUDGE_LIGHT, JUDGE_MAKING, JUDGE_CLOTHING, JUDGE_PLACE, JUDGE_WORK_IN_HAND, JUDGE_LEARNING, JUDGE_FLORA, JUDGE_RAISING, JUDGE_CAMP_GROUND, JUDGE_FISHING_WATER, JUDGE_TOOLS, JUDGE_UNSEEN, TURN_OUT_STOCK, BRING_IN_STOCK, SLAUGHTER_STOCK, JUDGE_WHERE_TO_GO, PARE_HOOVES, TAKE_UP_AGAIN, PRACTISE_WEAPON, UNKNOWN }
    /**
     * THE ACTS A READING MAY NAME (#988) — everything the game owns, minus the ones that are not a player's
     * plain sentence about what to do next. Built from the act vocabulary itself, so a new act is readable the
     * day it exists and nobody has to remember to add it to a list.
     *
     * <p>Each exclusion is a REASON, not a trim:
     * <ul>
     *   <li>{@code UNKNOWN} — the absence of an act. Naming it would be the reader agreeing it has nothing.</li>
     *   <li>{@code PERSONAL_ACT}, {@code AGGRESSION_WILDLIFE}, {@code AGGRESSION_INANIMATE} — decided by the
     *       pre-pass filter (DR-0019) before classification, from the input class rather than from keywords.
     *       The reader is never consulted for these, so offering them could only let it move a request INTO
     *       one, which is the pre-pass's judgment to make and not a model's.</li>
     *   <li>{@code PROCESS_MATERIAL} and {@code ADVANCE_ASSEMBLY} — the making paths, and already interpreted:
     *       {@link com.devosphere.draugr.ai.ProcedureInterpreter} composes a chain of real process keys for
     *       them under the physics gate. A reading that said "make something" would say less than that does,
     *       and would reach the generic matcher rather than a named recipe.</li>
     *   <li>The people acts — recognised ONLY within sight of a community that is really there (#112/#114), by
     *       gates that run above this one and set the act themselves. A reading cannot know whether anyone is
     *       in reach, and words put to nobody have their own answer, which this seam deliberately leaves
     *       standing ({@code meantForPeople}).</li>
     *   <li>{@code TAKE_UP_AGAIN} — resumes what was set aside, which is a fact about the plan rather than
     *       about the words (#876/#892). A bare "carry on" is never a making, and never a reading either.</li>
     * </ul>
     */
    private static final java.util.Set<Intent> NOT_A_PLAYERS_SENTENCE = java.util.EnumSet.of(
        Intent.UNKNOWN, Intent.PERSONAL_ACT, Intent.AGGRESSION_WILDLIFE, Intent.AGGRESSION_INANIMATE,
        Intent.PROCESS_MATERIAL, Intent.ADVANCE_ASSEMBLY, Intent.TAKE_UP_AGAIN,
        Intent.CONTACT_PEOPLE, Intent.TRADE_WITH_PEOPLE, Intent.CONDUCT_TOWARD_PEOPLE, Intent.AGREE_WITH_PEOPLE,
        Intent.WORK_FOR_PEOPLE, Intent.COMPANION_PEOPLE, Intent.ADDRESS_PEOPLE, Intent.JOIN_PEOPLE,
        Intent.SETTLE_CLAIM);

    /** The offered vocabulary, in enum order, as names. Package-visible so the suite can hold it to account. */
    /**
     * What each MAKER act's handler can make, in the words a person names it by (#1125). Read off the handlers
     * themselves: craftGarment's five patterns, craftFireTool's six kits, the woven basket, the knotted net.
     */
    private static final Pattern A_THING_MADE_FOR_THE_FIRE = Pattern.compile(
        "\\b(make|makes|making|carve|carving|cut|cutting|craft|crafting|shape|shaping|fashion|fashioning)\\s+(?:a|an|the|some|my)\\s+"
        + "(?!fire\\b|fires\\b|blaze\\b|flame\\b)[a-z-]+(?:\\s+[a-z-]+)?\\s+(?:for|to tend|to stir|to poke)\\s+the\\s+fire\\b");

    private static final java.util.Map<String, Pattern> WHAT_A_MAKER_MAKES = java.util.Map.of(
        "CRAFT_GARMENT", Pattern.compile("\\b(coats?|cloaks?|leggings?|trousers?|tunics?|boots?|shoes?|garments?|clothes|clothing|jackets?)\\b"),
        "CRAFT_FIRE_TOOL", Pattern.compile("\\b(fire ?bows?|bow ?drills?|bows?|bearing blocks?|sockets?|handholds?|plough boards?|plow boards?|fire ploughs?|fire plows?|fire saws?|char(red)? tinder|char cloth|ember bundles?|tinder bundles?)\\b"),
        "CRAFT_BASKET", Pattern.compile("\\b(baskets?|creels?|panniers?|hampers?)\\b"),
        "CRAFT_NET", Pattern.compile("\\b(nets?|netting|seines?)\\b"));

    /** Words for meat in general, which the fire's own table (fire_cooking) leaves to its rows. */
    private static final Pattern MEAT_IN_GENERAL = Pattern.compile(
        "\\b(meat|meats|flesh|carcass|carcasses|game|kill|catch|what i have|what i am carrying|something)\\b");

    /**
     * Whether a reader's act makes what the words name (#1125). Acts that are not makers are not second-guessed: the
     * dispatch chain's own gates answer those. A maker act fits only where the words name its product; COOK_MEAT
     * fits only where they name something the fire cooks -- a fire_cooking row's own words, or meat in general.
     * Pure, so the suite holds it to account without a model.
     */
    static boolean aReadingMakesWhatWasNamed(String act, String lower, java.util.List<String> whatTheFireCooks) {
        if (act == null || lower == null) return true;
        Pattern makes = WHAT_A_MAKER_MAKES.get(act);
        if (makes != null) return makes.matcher(lower).find();
        if (!"COOK_MEAT".equals(act)) return true;
        if (MEAT_IN_GENERAL.matcher(lower).find()) return true;
        for (String word : whatTheFireCooks == null ? java.util.List.<String>of() : whatTheFireCooks)
            if (!word.isBlank() && Pattern.compile("\\b" + Pattern.quote(word.trim()) + "(e?s)?\\b").matcher(lower).find()) return true;
        return false;
    }

    /** Every word the fire's cooking table answers to, lower-cased. */
    private java.util.List<String> whatTheFireCooksByName() {
        return jdbc.queryForList("SELECT DISTINCT lower(trim(k)) FROM fire_cooking, unnest(string_to_array(keywords, ',')) k", String.class);
    }

    static final java.util.List<String> ACTS_A_READER_MAY_NAME = java.util.Arrays.stream(Intent.values())
        .filter(i -> !NOT_A_PLAYERS_SENTENCE.contains(i)).map(Enum::name).toList();

    /**
     * A TOOL YOU WORK WITH IS NOT THE THING YOU ARE MAKING (#1053).
     *
     * <p>`craft a fire kit from dry wood using my stone knife` was answered with a second stone knife. The
     * tool-craft rules test `(craft|make) AND <tool noun>` anywhere in the sentence, and CRAFT_KNIFE sits
     * above CRAFT_FIRE_KIT, so naming the knife you intend to work WITH asked for another one. Live: the
     * Chronicle already had a knife, the duplicate ate the stone and the binding, and the stone fire pit in
     * the next step then failed with one stone against the four it needed — which blocked the rest of the
     * plan, in winter, hypothermic.
     *
     * <p>This asks WHERE the noun sits rather than whether it is present. A noun that appears only inside an
     * instrumental clause — "using my stone knife", "with the hammer stone" — names the instrument, and the
     * product is elsewhere in the sentence. The clause runs to the next clause boundary, so
     * `craft a knife, then split wood with the hatchet` keeps both halves honest.
     *
     * <p>Applied to the tool nouns only, which is what makes it safe in both word orders: in
     * `using my knife craft a fire kit` the knife is inside the clause and skipped, while "fire kit" carries
     * no such guard and claims the sentence as it should. A product named after "using" is still a product.
     *
     * <p>Position, not a phrase list — the same lesson as #1012. Enumerating "using my stone knife" and its
     * variants would hold until the next phrasing.
     */
    private static final Pattern WORKED_WITH = Pattern.compile(
        "\\b(?:using|used|use|with|wielding|by means of|by way of|by use of|via)\\b[^;,.]*");

    private static boolean namedOnlyAsTheToolUsed(String value, String noun) {
        Matcher where = Pattern.compile("\\b" + Pattern.quote(noun) + "\\b").matcher(value);
        boolean found = false;
        while (where.find()) {
            found = true;
            Matcher clause = WORKED_WITH.matcher(value);
            boolean inside = false;
            while (clause.find())
                if (clause.start() <= where.start() && where.end() <= clause.end()) { inside = true; break; }
            if (!inside) return false;          // named somewhere it is the product: the sentence means it
        }
        return found;
    }

    /**
     * THE EIGHT WAYS OFF A TILE (#1055).
     *
     * <p>There were four. {@code from} matches each name as a whole word, and {@code \bnorth\b} cannot match
     * inside "northwest" — so `travel northwest` matched nothing at all, resolved UNKNOWN, cost five minutes
     * and blocked the step after it. Live, during an urgent return to heat, with the Chronicle hypothermic
     * and gravely ill. The spaced form was worse than useless: "north west" matched {@code \bnorth\b} and
     * would have walked the Chronicle due north, which is a different tile from the one they asked for, and
     * nothing in the answer said so.
     *
     * <p>Every tile already has eight neighbours — the destination is read as {@code grid_x+dx, grid_y+dy},
     * the world-edge refusal and the MOVED record are written from the same offsets, and the prose is the
     * direction's own description — so the four that were missing were missing from the parser and from
     * nowhere else. {@code Compass.of} has composed the eight-point names all along, which means the world
     * could NAME a diagonal while the move could not take one, and {@code of(dx,dy)} returned null for every
     * diagonal offset a neighbour query produced.
     *
     * <p><b>A diagonal step is longer ground.</b> It crosses the diagonal of a tile, √2 of its side, so it
     * costs that much more time and effort than a cardinal one; {@code goingOfTheStep} applies it to the
     * terrain's own minutes. One tile is one kilometre, so a diagonal is 1.41 km. There is no corner-blocking
     * rule because nothing in this world blocks a corner: passage is decided by the DESTINATION's own ground
     * — rock, water, a crossing — exactly as it is for a cardinal step, and those checks run unchanged.
     */
    private enum Direction {
        NORTH(0,-1,"north",null), SOUTH(0,1,"south",null), EAST(1,0,"east",null), WEST(-1,0,"west",null),
        NORTHEAST(1,-1,"northeast","ne"), NORTHWEST(-1,-1,"northwest","nw"),
        SOUTHEAST(1,1,"southeast","se"), SOUTHWEST(-1,1,"southwest","sw");
        final int dx; final int dy; final String description; final String abbreviation;
        Direction(int dx,int dy,String description,String abbreviation){
            this.dx=dx; this.dy=dy; this.description=description; this.abbreviation=abbreviation; }

        /** Two tiles' worth of edge in one step, so √2 of a cardinal's ground. */
        boolean diagonal() { return dx != 0 && dy != 0; }

        /** Longest name first, so no cardinal can claim a sentence a diagonal has already answered. */
        private static final java.util.List<Direction> BY_LONGEST_NAME = java.util.Arrays.stream(values())
            .sorted(java.util.Comparator.comparingInt((Direction d) -> -d.description.length())).toList();

        /**
         * Joined, spaced, hyphenated and the standard two-letter abbreviations are one direction said four
         * ways. Only the diagonals carry abbreviations: a bare "n" or "e" is not something a player types,
         * and this predicate GATES several intents, so a stray single letter claiming a sentence would cost
         * more than it bought.
         */
        static Direction from(String action){
            String value=action.toLowerCase(Locale.ROOT)
                .replaceAll("\\b(north|south)[\\s-]+(east|west)\\b","$1$2");
            for(Direction direction:BY_LONGEST_NAME){
                if(value.matches(".*\\b"+direction.description+"\\b.*")) return direction;
                if(direction.abbreviation!=null && value.matches(".*\\b"+direction.abbreviation+"\\b.*"))
                    return direction;
            }
            return null;
        }
        /** The direction for a grid offset, for when the WORLD names it rather than the player (#37). */
        static Direction of(int dx,int dy){ for(Direction d:values()) if(d.dx==dx&&d.dy==dy) return d; return null; } }    /**     * The structured perception frame — the seam every future Simulation Agent reads
     * from. Where {@code perception} is the finished player-facing prose, this frame
     * is the machine-legible truth behind it: the raw intent and outcome, where the
     * chronicle stood, the hour and weather in unembellished terms, what physically
     * shared that ground, and which items the act touched. An AI narrator receives
     * this and only this, and must witness it without advising. Physiology is carried
     * as the same Body HUD snapshot the player sees, alongside {@code sinceLastFrame} —
     * the qualitative transitions the tick and this action wrought since the previous
     * frame, so the passage of time is surfaced rather than silently swallowed.
     */
    /**
     * Ground a deterministic core in a clause of setting (the world's weather and, on deliberate
     * attention, the look of the land) via the {@link com.devosphere.draugr.narration.NarrationEngine}.
     * One light read of the chunk's biome and the world's weather; the engine holds the punctuation rule.
     */
    private String groundPerception(String core, UUID location, String attention, String beforeWeather, Instant at) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        // The prose reports the weather as FELT here (#28), derived from the chunk's own geography: altitude
        // cools it, latitude shifts it, humidity biases rain↔snow — so the same front that rains below falls
        // as snow on the peak. The same reading every gate is charged against, so the prose cannot disagree.
        com.devosphere.draugr.simulation.BiomeClimate.Local local = localClimate(location);
        // Both sides of this comparison are now the LOCAL sky. They have to be: beforeWeather became the local
        // kind so that nothing gated on the weather could disagree with the prose, and comparing a local reading
        // against the global front would then have reported the sky "changing" on every single turn at any chunk
        // whose geography shifts the fall — which is most of the map above the lowland line.
        boolean weatherChanged = beforeWeather != null && !beforeWeather.equals(local.kind());
        return narrationEngine.ground(core, biome, timeOfDayLabel(at), local.kind(), attention, weatherChanged);
    }
    /**
     * The body, said in words (#37). Built from the SAME snapshot the Body HUD is built from, so the two cannot
     * disagree about whether a Chronicle is freezing.
     *
     * <p>It reports what PRESSES — the aspects that are not in their contented state — in the order a body
     * would force them on you, because a body does not announce that it is hydrated. When nothing presses it says
     * so, which is itself an answer and not a failure.
     */
    /**
     * Which part of the body the sentence asked after, in the world's own vocabulary (#37).
     *
     * <p>The player's words are not the recorded parts: a Chronicle says heel, toe, shin or wrist, and what the
     * history holds is FOOT, LEG or HAND. This is the one place the two vocabularies meet, so a question and a
     * wound cannot drift apart — the defect this project keeps finding is two readers of one question.
     *
     * <p>Whole words throughout, for the reason {@code OWN_BODY_PARTS} already records: "arm" is inside warm,
     * harm and armour, "hip" inside ship, "rib" inside ribbon, "ear" inside bear and spear.
     */
    private static String bodyPartAsked(String text) {
        String said = normalisedQuestion(text);
        for (String[] pair : new String[][]{
                {"ankle", "ANKLE"}, {"ankles", "ANKLE"},
                {"foot", "FOOT"}, {"feet", "FOOT"}, {"heel", "FOOT"}, {"heels", "FOOT"},
                {"toe", "FOOT"}, {"toes", "FOOT"},
                {"knee", "KNEE"}, {"knees", "KNEE"},
                {"shin", "LEG"}, {"shins", "LEG"}, {"leg", "LEG"}, {"legs", "LEG"},
                {"hip", "HIP"}, {"hips", "HIP"},
                {"hand", "HAND"}, {"hands", "HAND"}, {"wrist", "HAND"}, {"wrists", "HAND"},
                {"finger", "HAND"}, {"fingers", "HAND"}, {"thumb", "HAND"}, {"thumbs", "HAND"},
                {"palm", "HAND"}, {"palms", "HAND"},
                {"elbow", "ARM"}, {"elbows", "ARM"}, {"arm", "ARM"}, {"arms", "ARM"},
                {"shoulder", "SHOULDER"}, {"shoulders", "SHOULDER"},
                {"back", "BACK"},
                {"chest", "TORSO"}, {"belly", "TORSO"}, {"stomach", "TORSO"}, {"rib", "TORSO"}, {"ribs", "TORSO"},
                {"face", "FACE"}, {"eye", "FACE"}, {"eyes", "FACE"}, {"jaw", "FACE"}, {"mouth", "FACE"},
                {"nose", "FACE"}, {"lip", "FACE"}, {"lips", "FACE"}, {"tooth", "FACE"}, {"teeth", "FACE"},
                {"ear", "FACE"}, {"ears", "FACE"},
                {"head", "HEAD"}, {"neck", "HEAD"}, {"throat", "HEAD"}})
            if (word(said, pair[0])) return pair[1];
        return null;
    }

    /** The world's word for a part, said the way a person says it. */
    private static String spokenPart(String part) {
        return switch (part) {
            case "TORSO" -> "chest";
            case "BACK" -> "back";
            case "FACE" -> "face";
            default -> part.toLowerCase(Locale.ROOT);
        };
    }

    /**
     * ANSWERED IN THE NUMBER IT WAS ASKED IN (#37). A Chronicle asks after their feet, not their foot, and the
     * first cut of this reading answered "Your foot is sound" to "how are my feet" — a true statement in the
     * wrong number, which in a world written this carefully reads as a seam.
     *
     * <p>The paired parts are the ones a person has two of and names in the plural. The recorded part stays
     * singular, because the history knows a FOOT and not which foot — see {@code BODY_PARTS} on why sides are
     * deliberately absent.
     */
    private static final java.util.Map<String, String> SAID_OF_BOTH = java.util.Map.of(
        "FOOT", "feet", "LEG", "legs", "HAND", "hands", "ARM", "arms",
        "KNEE", "knees", "ANKLE", "ankles", "SHOULDER", "shoulders", "HIP", "hips");

    private static final java.util.Set<String> PLURAL_WORDS = java.util.Set.of(
        "feet", "legs", "hands", "arms", "knees", "ankles", "shoulders", "hips", "ribs", "eyes", "ears",
        "toes", "wrists", "fingers", "thumbs", "palms", "elbows", "heels", "shins", "lips", "teeth");

    private static boolean askedOfBoth(String text) {
        String said = normalisedQuestion(text);
        for (String w : PLURAL_WORDS) if (word(said, w)) return true;
        return false;
    }

    /** "your leg is" / "your feet are", so the answer agrees with the question. */
    private static String thePartAsSaid(String part, boolean both) {
        return both && SAID_OF_BOTH.containsKey(part)
            ? "Your " + SAID_OF_BOTH.get(part) + " are"
            : "Your " + spokenPart(part) + " is";
    }

    /**
     * The body reading, and WHERE THE HURT SITS when the history knows (#37).
     *
     * <p>Three answers, and the third is the one worth defending: a body that carries an injury with no part
     * recorded says so, instead of naming a limb to sound certain. That happens for an injury older than the
     * record, or from a source the catalogue cannot place — and "you cannot say where it sits" is true, where a
     * guessed leg would not be.
     */
    private String theBodySaid(ActiveChronicle chronicle, String text, ChroniclePhysiologyService.BodyHudSnapshot b, Instant at) {
        UUID me = chronicle.id();
        String asked = bodyPartAsked(text);
        List<java.util.Map<String, Object>> hurts = physiology.whereItHurts(me, at);
        // ASKED OF THE SCALAR, NOT THE LABEL DERIVED FROM IT. The first cut read the Body HUD's health
        // label, which is refreshed from the scalars and can be a step behind them — so a body whose
        // injury severity was plainly above zero was told nothing was wrong with it. One authority for
        // one fact; this project's recurring defect is two readers of the same question.
        boolean carryingAHurt = physiology.carriesAnInjury(me);
        ChroniclePhysiologyService.Ailments ails = physiology.ailments(me);
        // ASKED ABOUT THE WOUNDS THEMSELVES (#921). `check my wounds` named no part, so it fell to the
        // whole-body reading and came back word for word identical to `check myself` — both answering a
        // Chronicle with ten unplaceable strains and a fever with the same generic line. A player asking
        // after their wounds wants every place that hurts, in one answer, and the truth when there is no
        // place to name.
        if (asked == null && asksAboutTheWounds(text)) return theWoundsSaid(hurts, ails);
        if (asked == null) {
            String where = "";
            if (!hurts.isEmpty()) {
                List<String> parts = hurts.stream().map(h -> "your " + spokenPart((String) h.get("part"))).distinct().toList();
                where = " The hurt sits in " + joinAnd(parts) + ".";
            } else if (ails.injury() > 0) {
                // UNPLACEABLE, AND SAID SO. Ten overexertion strains carry no body part — the condition
                // history records none — so a reading that only ever says "the hurt sits in..." says nothing
                // at all here, and a guessed limb would be worse than silence.
                where = " It is spread through you rather than sitting anywhere: strain, not a wound you could dress.";
            }
            return bodyReading(b, ails) + where + theFilthsAnswer(chronicle, b, at);
        }
        java.util.Map<String, Object> here = hurts.stream()
            .filter(h -> asked.equals(h.get("part"))).findFirst().orElse(null);
        boolean both = askedOfBoth(text);
        String subject = thePartAsSaid(asked, both);
        if (here != null) {
            int severity = ((Number) here.get("severity")).intValue();
            String how = severity >= 40 ? "It is a bad one and nowhere near closed"
                       : severity >= 20 ? "It is open still and tender to the touch"
                       : "It is a small hurt and already closing";
            return "The hurt sits in your " + spokenPart(asked) + ". " + how + ".";
        }
        if (!hurts.isEmpty()) {
            List<String> parts = hurts.stream().map(h -> "your " + spokenPart((String) h.get("part"))).distinct().toList();
            return subject + " sound. The hurt sits in " + joinAnd(parts) + ".";
        }
        if (carryingAHurt)
            return subject + " no worse than the rest of you. There is a hurt in you that has not closed, and "
                 + "you could not say where it sits.";
        return subject + " sound. Nothing is wrong with it.";
    }

    /**
     * What the body tells you, read from WHAT IS WRONG rather than from the word the HUD puts on it
     * (#886, #914, #921).
     *
     * <p>This opened with a switch on {@code health()}, which is one word derived from three numbers — so an
     * illness-only Chronicle (illness 64, injury 0, nothing bleeding) was described as carrying "a hurt in you
     * that has not closed", and the bandaging action, which reads the scalars, then correctly answered that
     * nothing was open. Two readers of one question, disagreeing in the same breath.
     *
     * <p>Worse at the top of the range: "something in you is badly wrong and will not wait" told a Chronicle
     * at illness 93 with ten unplaceable strains nothing they could act on at all. A player deciding what to
     * treat needs to know WHICH of the things that can kill them is doing it.
     *
     * <p>Sensation, never the HUD's vocabulary — {@link com.devosphere.draugr.narration.NarrationPolicy}
     * rejects "your injury is high", and rightly.
     */
    /** Whether the question is about wounds rather than about the whole body (#921). */
    private static boolean asksAboutTheWounds(String text) {
        String said = normalisedQuestion(text);
        return word(said, "wound") || word(said, "wounds") || word(said, "injury") || word(said, "injuries")
            || word(said, "cut") || word(said, "cuts") || word(said, "gash") || word(said, "gashes")
            || word(said, "bleeding") || (word(said, "hurt") && !word(said, "hurts"));
    }

    /**
     * Every place that hurts, in one answer, and the truth when there is no place to name (#921).
     *
     * <p>The three cases are the whole of it: wounds the history can place, a body carrying damage it cannot
     * place — ten overexertion strains, none with a recorded part — and a body with nothing open at all, which
     * must say so plainly rather than leave the player hunting limb by limb. Bleeding is stated either way,
     * because "nothing is bleeding" is an answer a player acts on.
     */
    private String theWoundsSaid(List<java.util.Map<String, Object>> hurts, ChroniclePhysiologyService.Ailments a) {
        StringBuilder b = new StringBuilder("You go over yourself for what is open. ");
        if (!hurts.isEmpty()) {
            List<String> each = hurts.stream().map(h -> {
                int severity = ((Number) h.get("severity")).intValue();
                String how = severity >= 40 ? "a bad one, nowhere near closed"
                           : severity >= 20 ? "open still and tender"
                           : "small, and already closing";
                return "your " + spokenPart((String) h.get("part")) + " (" + how + ")";
            }).distinct().toList();
            b.append(each.size() == 1 ? "There is one: " : "There are " + each.size() + ": ")
             .append(joinAnd(each)).append(". ");
        } else if (a.injury() > 0) {
            b.append("Nothing is open. What you carry is strain — the whole of you worked past what it had, ")
             .append("spread through you with no one place to dress. Rest is what it wants, not a binding. ");
        } else {
            b.append("Nothing is open and nothing is torn. ");
        }
        b.append(a.bloodLoss() > 400 ? "You are still losing blood."
               : a.bloodLoss() > 0 ? "There has been blood, but it has stopped."
               : "Nothing is bleeding.");
        // A SICKNESS IS NOT A WOUND, and a player who asked after wounds while burning with fever should be
        // told where to look instead of being left to conclude they are well (#914).
        if (a.illness() > 35)
            b.append(" What ails you is not a wound: a sickness is working in you, and no binding touches it.");
        return b.toString();
    }

    private String bodyReading(ChroniclePhysiologyService.BodyHudSnapshot b, ChroniclePhysiologyService.Ailments a) {
        if (b == null) return "You take stock of yourself, and find nothing you can put a name to.";
        List<String> said = new java.util.ArrayList<>();
        if (a == null) a = new ChroniclePhysiologyService.Ailments(0, 0, 0, 0);
        // BLEEDING FIRST: it is the fastest of the three and the one with an answer in hand.
        if (a.bloodLoss() > 1500) said.add("you have bled more than a body can spare and it has not stopped");
        else if (a.bloodLoss() > 400) said.add("you are losing blood, and it is still coming");
        // THE HURT, by how bad it is rather than by a threshold label.
        if (a.injury() > 80) said.add("your body is broken past what it can carry, and every movement costs");
        else if (a.injury() > 35) said.add("there is a hurt in you that has not closed");
        else if (a.injury() > 0) said.add("your body aches with work it was driven too far through");
        // AND THE SICKNESS, which is a different thing and was never once said.
        if (a.illness() > 80) said.add("a sickness has hold of you and is winning — you are hot, wrung out, and it is getting worse");
        else if (a.illness() > 35) said.add("a sickness is working in you: your skin is hot and your strength is going out of you");
        else if (a.illness() > 10) said.add("something is not right in you, not enough to name yet");
        // WHICH WAY IT IS GOING. "How sick am I" and "am I getting better" are two questions, and a player
        // who has just washed, dried off and dressed the wound needs the second one answered or they cannot
        // tell whether any of it worked. Repeated from what the physiology tick measured, never worked out
        // again here — the tick is the only code that sees the smoke, the refuse and the sodden clothes.
        if (a.illness() > 10)
            said.add(a.illnessTrend() > 0 ? "and it is getting worse, not better — something in how you are living is feeding it"
                   : a.illnessTrend() < 0 ? "and it is easing, slowly, now that you are keeping yourself"
                   : "and it is holding where it is");
        // The derived label only speaks where the scalars cannot explain it — so "badly wrong" never again
        // stands in for an answer the world was holding all along.
        if ("Critical".equals(b.health()) && said.isEmpty())
            said.add("something in you is badly wrong and will not wait");
        switch (b.temperature()) {
            case "Hypothermic" -> said.add("the cold has got past shivering and into the middle of you");
            case "Cold" -> said.add("the chill has worked in under your skin");
            case "Warm" -> said.add("the heat sits on you and will not lift");
            case "Hot" -> said.add("the heat has you sweating even at rest");
            case "Hyperthermic" -> said.add("you are burning, and the sweat has stopped coming");
            default -> { }
        }
        switch (b.thirst()) {
            case "Critical Dehydration" -> said.add("your mouth is past dry and your head is splitting with it");
            case "Dehydrated" -> said.add("your tongue is thick and your lips have cracked");
            case "Thirsty" -> said.add("your mouth has gone dry");
            default -> { }
        }
        switch (b.hunger()) {
            case "Critical Starvation" -> said.add("there is nothing left on you and the body has started on itself");
            case "Starving" -> said.add("the hollow in you has stopped aching and gone quiet, which is worse");
            case "Very Hungry" -> said.add("hunger has settled into a steady ache");
            case "Hungry" -> said.add("your stomach is hollow");
            default -> { }
        }
        switch (b.energy()) {
            case "Collapsing" -> said.add("your legs are going out from under you");
            case "Exhausted" -> said.add("your limbs are heavy and slow to answer");
            case "Fatigued" -> said.add("the work costs more than it did this morning");
            default -> { }
        }
        switch (b.condition()) {
            case "In pain" -> said.add("the pain of it is hard to think past");
            case "Distressed" -> said.add("your nerves are drawn thin and will not settle");
            case "Sleep deprived" -> said.add("the want of sleep is behind your eyes");
            default -> { }
        }
        switch (b.wetness()) {
            case "Soaked" -> said.add("you are wet to the skin and the wind finds every inch of it");
            case "Wet" -> said.add("the wet has got through your clothes");
            default -> { }
        }
        switch (b.bladder()) {
            case "Critical" -> said.add("there is a hard pressure low in you that has become pain");
            case "Urgent" -> said.add("there is a pressure low in you");
            default -> { }
        }
        switch (b.bowel()) {
            case "Critical" -> said.add("your gut is cramping and will not hold much longer");
            case "Urgent" -> said.add("your gut is pressing to be emptied");
            default -> { }
        }
        switch (b.hygiene()) {
            case "Hazardous" -> said.add("you are filthy enough that the filth is itself a danger");
            case "Filthy" -> said.add("you are filthy enough to smell yourself");
            default -> { }
        }
        if (said.isEmpty())
            return "You take stock of yourself. Nothing presses: fed, watered, warm enough, dry enough, and whole. "
                 + "It will not stay so on its own, but it is so now.";
        StringBuilder sb = new StringBuilder("You take stock of yourself. ");
        for (int i = 0; i < said.size(); i++) {
            String part = said.get(i);
            // "AND AND". The join puts ", and " before the last clause, and some clauses carry their own
            // leading "and" because they read as a continuation of the one above — the illness trend is one.
            // Live, in a self-check: "...your strength is going out of you, and and it is getting worse".
            // A clause that already conjoins does not need the join to do it again.
            boolean conjoined = sb.length() > 0 && sb.toString().endsWith(", and ");
            if (conjoined && part.startsWith("and ")) part = part.substring(4);
            sb.append(i == 0 ? Character.toUpperCase(part.charAt(0)) + part.substring(1) : part);
            sb.append(i == said.size() - 1 ? "." : i == said.size() - 2 ? ", and " : ", ");
        }
        return sb.toString();
    }
    /**
     * What the hearth on this ground is doing, in one plain phrase, or null when there is no hearth (#903).
     *
     * <p>Given to the narrator as a FACT, not as an inference from a count of objects. The frame used to carry
     * "construction:1" and no more, so a stone ring built in the snow and never lit was described as giving
     * off warmth from burning wood — the narrator had nothing to contradict, so it filled the silence.
     *
     * <p>Not gated by attention: a Chronicle standing at their own hearth knows whether it is alight.
     */
    private String hearthHere(UUID loc) {
        return jdbc.query(
            "SELECT lower(w.display_name), fs.active, fs.fuel_minutes, fs.banked " +
            "FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "LEFT JOIN fire_state fs ON fs.construction_id=cp.object_id " +
            "WHERE w.current_location_id=? AND w.lifecycle_state='ACTIVE' AND cp.state='COMPLETED' " +
            "  AND cp.project_kind IN (SELECT project_kind FROM construction_kind WHERE holds_fire) " +
            "ORDER BY fs.active DESC NULLS LAST, fs.fuel_minutes DESC NULLS LAST LIMIT 1",
            rs -> {
                if (!rs.next()) return null;
                String what = rs.getString(1);
                boolean alight = rs.getBoolean(2) && !rs.wasNull();
                if (!alight) return what + ", UNLIT AND COLD — no flame, no embers, no smoke, no warmth from it";
                if (rs.getBoolean(4)) return what + ", banked: coals under ash, holding low, no open flame";
                int fuel = rs.getInt(3);
                return what + ", alight with about " + Math.max(1, fuel / 60) + " hour(s) of fuel in it";
            }, loc);
    }

    private PerceptionFrame buildFrame(ActiveChronicle chronicle, Intent intent, String outcome, String perception, Instant at, ChroniclePhysiologyService.BodyHudSnapshot before, ChroniclePhysiologyService.BodyHudSnapshot after, String beforeWeather, String attention) {
        UUID loc = chronicle.location();
        java.util.Map<String,Object> here = jdbc.queryForMap("SELECT world_id, grid_x, grid_y, biome FROM world_chunk WHERE id=?", loc);
        UUID world = (UUID) here.get("world_id");
        // THE NAME YOU GAVE IT LAST (#37). A chunk can carry several names on purpose — naming inserts, so an
        // old name stays an alias and `travel to Stonefield` still works after a renaming — but this query had
        // no ORDER BY, so which of them the HUD showed was whatever the database handed back first, and it could
        // differ from the name the prose and the place reading use. Both of those take the latest; so does this.
        String named = jdbc.query("SELECT name FROM chronicle_named_location WHERE chunk_id=? AND chronicle_id=? " +
                                  "ORDER BY designated_at DESC LIMIT 1",
                                  rs -> rs.next() ? rs.getString(1) : null, loc, chronicle.id());

        LocationView location = new LocationView(loc, named, (String) here.get("biome"), (int) here.get("grid_x"), (int) here.get("grid_y"));
        // The HUD's sky is the sky here, for the same reason the prose's is (#28/#37): the client showed the
        // front while the narration described the local fall, so the panel and the paragraph disagreed.
        Integer frontIntensity = jdbc.query("SELECT (local_sky(?)).intensity", rs -> rs.next() ? rs.getInt(1) : null, loc);
        WeatherView weather = frontIntensity == null ? null : new WeatherView(localClimate(loc).kind(), frontIntensity);
        // ATTENTION scales what the frame reveals. A chronicle heads-down on a task
        // (LOW) witnesses only what the act touches, not the carcass in the treeline
        // they never looked at — the ignorance the design intends. Moving takes the
        // surroundings in passing (MODERATE); deliberate looking reveals all (HIGH).
        List<String> nearby = "LOW".equals(attention) ? List.of() : jdbc.query(
            "SELECT object_type, COUNT(*) FROM world_object WHERE current_location_id=? AND lifecycle_state='ACTIVE' AND id<>? GROUP BY object_type ORDER BY object_type",
            (rs, row) -> rs.getString(1).toLowerCase(Locale.ROOT) + ":" + rs.getInt(2), loc, chronicle.id());
        List<StateChange> sinceLast = physiologyDelta(before, after);
        if (beforeWeather != null && weather != null && !beforeWeather.equals(weather.kind())) sinceLast.add(new StateChange("weather", beforeWeather, weather.kind()));
        return new PerceptionFrame(intent.name(), outcome, location, timeOfDayLabel(at), weather, attention, List.copyOf(nearby), after, List.copyOf(sinceLast), perception, hearthHere(loc));
    }
    /**
     * How much of the world the chronicle was actually attending to, read from the
     * action text. Deliberate perception — looking, scanning, searching, doing a task
     * "carefully" or "warily" — is HIGH. Moving through the country takes it in
     * passing (MODERATE). A single heads-down task with no such cue is LOW: the
     * narrator witnesses the act and little else. This is the seam that lets a player
     * who does not look remain, dangerously, uninformed.
     */
    /**
     * The capability family an action exercises, from its impact card (#216/#26).
     *
     * <p>LOAD = strength and carrying, AIM = precision at a target, ATTENTION = perception, LOCOMOTION = travel,
     * RECOVERY = rest, KNOWLEDGE and INSIGHT = what reading and reasoning build, FINE_MOTOR = skilled hand-work.
     * One family per intent; the growth itself is slow, hidden and lifelong (CapabilityAdaptationService).
     *
     * <p>Was a switch over the enum, moved onto the card with the labour and the footprint so that all three can
     * be read as one statement about an act instead of three lists that could disagree. The families are exactly
     * the ones the switch gave — V309's guard asserts the count in each against what the switch produced, so a
     * slip in moving them could not have passed quietly.
     *
     * <p>FINE_MOTOR when a card is missing, which is what the switch's own default gave, so a catalogue gap
     * behaves as it always did rather than faulting mid-action.
     */
    private String capabilityDomainOf(Intent intent) {
        String domain = jdbc.query("SELECT capability_domain FROM activity_impact WHERE intent_key = ?",
            rs -> rs.next() ? rs.getString(1) : null, intent.name());
        return domain == null ? "FINE_MOTOR" : domain;
    }
    /**
     * Record what a successful act did to the ground it was done on, as its impact card says (#215/#216).
     *
     * <p>This is the whole of the footprint rule and the only implementation of it. Before the card table there
     * were four: a switch over five intents, and three recordings written inline into the dispatch lines for
     * felling, coppicing and clearing. Nothing anywhere could answer what the other hundred and twenty-one
     * intents did to the land, because their answer was "nothing" by omission — nobody had ever decided it.
     *
     * <p>A missing card is a failure, not a silence. The Intent enum and {@code activity_impact} are asserted to
     * be the same set by ActivityImpactCardIntegrationTest, so a new intent added without a card fails the suite
     * rather than quietly joining the hundred and twenty-one; and a card that marks nothing still has to carry
     * the sentence saying why, which the table's own CHECK enforces. That is #216's acceptance criterion — no
     * procedure activated without a complete card — expressed where it can actually be enforced.
     */
    private void markTheGround(Intent intent, String text, UUID location, Instant at) {
        Map<String, Object> card = jdbc.query(
            "SELECT footprint_kind, footprint_amount, drifts, only_with_fire FROM activity_impact WHERE intent_key = ?",
            rs -> rs.next() ? Map.of("kind", rs.getString(1) == null ? "" : rs.getString(1),
                                     "amount", rs.getInt(2), "drifts", rs.getBoolean(3), "fire", rs.getBoolean(4))
                            : null,
            intent.name());
        if (card == null) return;                                   // The test is the gate; play does not fault.
        String kind = (String) card.get("kind");
        int amount = (Integer) card.get("amount");
        if (kind.isEmpty() || amount <= 0) return;                  // A card that says the land is left as found.
        // PROCESS_MATERIAL is every material process there is, and only the ones that burn lay a plume.
        if ((Boolean) card.get("fire") && !items.actionIsFireProcess(text)) return;
        if ((Boolean) card.get("drifts")) wildlife.recordEmissionDrift(location, kind, amount, at);
        else wildlife.recordDisturbance(location, kind, amount, at);
    }

    /** The physical cost of an action beyond the passive tick (GitHub #27): energy spent, hygiene lost. */
    /**
     * What the act costs the body per hour of it — the TIER only, never how long it took.
     *
     * <p>#987 made the tier decide an hourly rate, and this record briefly carried the card's own
     * {@code duration_minutes} alongside it so the charge could be rate x hours. That was the wrong source and
     * #1042 measured what it cost: a card's duration is a guess about a typical instance, while {@code minutes}
     * at the call site is what the act actually took. Two readers of "how long was this?", and the charge was
     * asking the one that could not know.
     */
    private record Labor(int energy, int hygiene) { }

    /**
     * What the act costs the body, from its impact card (#216).
     *
     * <p>This was a switch over the Intent enum, beside two others: one for the mark the act leaves on the land
     * and one for the mastery it builds. Three lists over the same 128 values, in the same file, each ending in
     * a {@code default} — so an intent added to one and forgotten by the others was silent, and an act that
     * costs nothing, builds nothing and marks nothing read exactly like an act somebody had decided was free.
     *
     * <p>Putting them on one row made a question askable that had never been asked: does anything mark the land
     * while costing the body nothing? Two did. One was {@code AGGRESSION_WILDLIFE}, which is right — a fight
     * runs its own physiology and charging it here would charge the body twice. The other was {@code COPPICE},
     * which was in none of the three labour tiers at all: cutting a stool back with an axe took the canopy down
     * and tired nobody. That is fixed in V309 rather than preserved.
     *
     * <p>Falls back to costing nothing when a card is missing, because play must not fault on a catalogue gap —
     * ActivityImpactCardIntegrationTest is the gate that makes a missing card impossible to ship.
     */
    private Labor laborOf(Intent intent) {
        Labor card = jdbc.query(
            "SELECT labor_energy, labor_hygiene FROM activity_impact WHERE intent_key = ?",
            rs -> rs.next() ? new Labor(rs.getInt(1), rs.getInt(2)) : null, intent.name());
        return card == null ? new Labor(0, 0) : card;
    }
    /**
     * Fresh water the Chronicle can reach here — a wetland, a river bank, or a freshwater spring/stream site
     * at this chunk (#32: bathing/drinking used to succeed only in WETLAND, so a stream or river bank failed).
     * The ocean is salt and does not count.
     */
    private boolean waterInReach(UUID location) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        if ("WETLAND".equals(biome) || "RIVER_BANK".equals(biome)) return true;
        Integer sites = jdbc.queryForObject(
            "SELECT COUNT(*) FROM ecology_site WHERE chunk_id=? AND (" + com.devosphere.draugr.ecology.FreshWater.sites() + ")",
            Integer.class, location);
        if (sites != null && sites > 0) return true;
        // A completed rainwater catchment (#77) is itself a source to fill from — the rain it has caught — so a camp
        // on dry ground with no stream can still draw water once one stands. It is not a safeWaterSource: caught
        // rainwater is raw and better boiled, exactly what COLLECT_WATER yields.
        return catchmentInReach(location);
    }
    /** Whether this ground has water of its OWN — a wet biome or a freshwater site — as against water that only
     *  stands here because something was built to hold it. The prose turns on the difference: a structure is what
     *  a stream is drawn THROUGH, but on dry ground the structure is the source itself. */
    private boolean naturalWaterHere(UUID location) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        if ("WETLAND".equals(biome) || "RIVER_BANK".equals(biome)) return true;
        Integer sites = jdbc.queryForObject(
            "SELECT COUNT(*) FROM ecology_site WHERE chunk_id=? AND (" + com.devosphere.draugr.ecology.FreshWater.sites() + ")",
            Integer.class, location);
        return sites != null && sites > 0;
    }
    /** Sea water the Chronicle can reach (#911): a shore or open water. It is salt, so it never counts in
     *  {@link #waterInReach} (which drinking also reads), but a body can wash in it. A separate question so drinking
     *  keeps its freshwater rule while washing stops reporting "dry ground" to someone standing in the sea. */
    private boolean seaInReach(UUID location) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        return "OCEAN".equals(biome) || "COAST".equals(biome);
    }

    /** A completed rainwater catchment OR well standing here, to fill a vessel from (#77). A well is the same
     *  thought as the catchment pointed downward: ground with no stream has its own water once one is sunk. Both
     *  give RAW water — a well is not a safeWaterSource either, and what it yields is better boiled. */
    private boolean catchmentInReach(UUID location) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind IN ('RAINWATER_CATCHMENT','WELL') AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE')", Boolean.class, location));
    }
    /**
     * What stands on this ground, by name, with a word for anything that is failing (#37).
     *
     * <p>Sound work is named and left at that. Work that is coming apart is named with its state, because that is
     * the thing a person standing in their own camp actually notices — and because the integrity that decides
     * whether a shelter still shelters, a pen still holds and a latrine still takes anything was invisible from
     * inside the game. A ruin (integrity 0) does not stand at all and is not listed; {@code campStocktake} names
     * those, since going round the camp deliberately is when you would find them.
     *
     * <p>AND IT ASKS WHOSE WORK IT IS (#1013). This said "Your own work stands here" of everything standing,
     * having never asked who built any of it — so a Chronicle who walked into a dead predecessor's camp on its
     * first day was congratulated on a debris hut and a stone-walled fire pit it had never touched. The world
     * persisting past a death is the design; being told you built it is not.
     *
     * <p>The builder is recoverable and always was: {@code created_from_action_id} leads to the action, and the
     * action to the Chronicle who took it. Where that trail is missing the work is NOT claimed — an unprovable
     * builder is not you, which is the safe way round for a sentence whose whole job is attribution.
     */
    private String standingHere(UUID location, UUID chronicleId) {
        // THREE GROUPS, NOT TWO (#1013, reopened). My first pass sorted everything into "yours" and "not
        // yours", and "not yours" was wrong for most of it: the maker was read through
        // created_from_action_id, which the assembly route never set and thirteen of fifteen construction
        // paths never set either. Sixty-two of the ninety-five structures standing in the live world had no
        // provenance at all, and all sixty-two were being asserted to be somebody else's work.
        //
        // The ticket is exact about this: "an unknown maker should be described as unknown or simply as
        // something standing here, never asserted to be someone else's work." So UNKNOWN is its own group and
        // claims nothing. V491 records built_by directly and backfills the 33 that had a trail; the rest stay
        // honestly blank rather than being guessed at.
        //
        // And no Chronicle is NAMED. Accurate provenance in the database is not knowledge in the character's
        // head — the ticket asks for that line to be kept, so a predecessor's work is "left by an earlier
        // Chronicle" and never "Chronicle 55's".
        java.util.List<String> mine = new java.util.ArrayList<>(),
                               predecessor = new java.util.ArrayList<>(),
                               unknown = new java.util.ArrayList<>();
        jdbc.query(
            "SELECT lower(ck.display_name), cp.integrity_percent, cp.built_by " +
            "FROM construction_project cp " +
            "JOIN world_object w ON w.id=cp.object_id JOIN construction_kind ck ON ck.project_kind=cp.project_kind " +
            "WHERE w.current_location_id=? AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE' " +
            "ORDER BY cp.integrity_percent, ck.display_name LIMIT 8",
            rs -> {
                int integrity = rs.getInt(2);
                String name = rs.getString(1);
                String said = integrity < com.devosphere.draugr.construction.ConstructionService.COMING_APART_BELOW ? "a " + name + " that is coming apart"
                            : integrity < 70 ? "a weathered " + name
                            : "a " + name;
                // Asked of WhoseWork rather than decided here (#1013). The stocktake below asked the same
                // question of the same ground and answered it with two groups instead of three -- so one
                // camp read "with nothing to say who raised them" when looked at and "none of it your
                // doing" when walked round. One question, one answer.
                switch (com.devosphere.draugr.chronicle.WhoseWork.of(rs.getObject("built_by", UUID.class), chronicleId)) {
                    case MINE -> mine.add(said);
                    case ANOTHERS -> predecessor.add(said);
                    default -> unknown.add(said);
                }
            }, location);
        if (mine.isEmpty() && predecessor.isEmpty() && unknown.isEmpty()) return "";
        java.util.List<String> said = new java.util.ArrayList<>();
        if (!mine.isEmpty()) said.add("Your own work stands here: " + joinAnd(mine) + ".");
        if (!predecessor.isEmpty()) said.add(com.devosphere.draugr.ecology.FreshWater.capitalised(joinAnd(predecessor))
            + (predecessor.size() == 1 ? " was" : " were") + " left by an earlier Chronicle.");
        if (!unknown.isEmpty()) said.add(com.devosphere.draugr.ecology.FreshWater.capitalised(joinAnd(unknown))
            + (unknown.size() == 1 ? " stands" : " stand") + " here, with nothing to say who raised "
            + (unknown.size() == 1 ? "it" : "them") + ".");
        return String.join(" ", said);
    }

    /**
     * Go round the camp and account for it (#37). "take stock of the camp" reached nothing at all, and the survey
     * would say only that structures stood here — so a Chronicle could not find out what they had built, what state
     * it was in, or what they had left half-finished, without reading the database.
     *
     * <p>Read-only, and deliberately fuller than the survey: it carries the state of each standing thing and the
     * work still under way with how far along it is. Nothing here is new information the world did not have; it
     * is the world's own record, said out loud.
     *
     * <p>It does NOT list ruins, and that is a deliberate omission rather than an oversight: the Auditor treats a
     * completed construction at zero integrity while still active as an inconsistency, and the tick takes such a
     * thing down in the same pass that wears it out. A "past mending" list would be prose for a state the world
     * is not allowed to be in.
     */
    /**
     * What the sky is doing, asked plainly (#37).
     *
     * <p>Act fifteen swept what a person says about the world over their head, and <b>22 of 35 phrasings reached
     * nothing</b> — while "what is the weather doing" and "what season is it" answered well. The hour, the month,
     * the wind and the frost were all simulated and none of them could be asked:
     *
     * <pre>
     *   what time is it        how long until dark     is it getting dark
     *   how high is the sun    what month is it        is it near winter
     *   what is the wind doing is the wind getting up  is it going to rain
     *   is there frost         will it freeze tonight  which way is north
     * </pre>
     *
     * <p><b>{@code world_weather.wind_speed_kph} is the sharpest of them</b>: a column the simulation maintains,
     * carried all the way into {@link com.devosphere.draugr.simulation.BiomeClimate.Local} as a FELT wind at this
     * elevation and aspect, and no sentence in the game could reach it.
     *
     * <p>Read-only, and all of it already known: the hour and the month from {@code simulation_clock}, the felt
     * wind and temperature from the same local climate the body is charged against, and the frost from whether
     * that temperature is near freezing. Day runs 06:00 to 20:00, the same hours {@link #isDark} uses, so the
     * answer about the light can never disagree with whether fine work is possible.
     */
    private String skyReading(UUID location, java.time.Instant at) {
        java.time.ZonedDateTime now = at.atZone(java.time.ZoneOffset.UTC);
        int hour = now.getHour();
        com.devosphere.draugr.simulation.BiomeClimate.Local local = localClimate(location);

        java.util.List<String> said = new java.util.ArrayList<>();
        // WHERE YOU ARE READING IT FROM (#37). Inside a cave mouth at noon this reading used to open "The sun
        // stands at its highest. You have about 8 hours of light left" and go on to "Snow is coming down" — a
        // report on a sky the Chronicle cannot see, about weather that is not falling on them. The world knew:
        // BiomeClimate has taken the wind off a cave since it existed, and tooDarkForFineWork knows the rock is
        // dark at noon. Only the prose claimed otherwise.
        //
        // The two biomes are not the same place and are not described as one. At a mouth you can see out; in the
        // interior there is no sky to read at all, and what the reading can honestly offer is the hour you have
        // been keeping and the stillness of the rock.
        String standingIn = jdbc.query("SELECT biome FROM world_chunk WHERE id=?",
            rs -> rs.next() ? rs.getString(1) : null, location);
        boolean insideTheRock = "CAVE_INTERIOR".equals(standingIn);
        boolean underTheRock = "CAVE_MOUTH".equals(standingIn);
        // What the SKY is doing is a different question from what is falling on YOU, and under the rock those
        // two answers differ — which is the whole point. BiomeClimate now returns CLEAR for a cave because
        // nothing lands on you in one, and the first cut of this reading printed that as "the sky is open, with
        // nothing in it that threatens rain" while it was snowing outside: one false claim about an unseen sky
        // swapped for another. From a cave MOUTH a person can see out, so the useful answer is both at once.
        String outsideKind = jdbc.query(
            "SELECT local_weather_kind(?)",
            rs -> rs.next() ? rs.getString(1) : null, location);
        if (insideTheRock) said.add("You are in under the rock, where there is no sky to read");
        else if (underTheRock) said.add("You read it from the mouth of the cave, with the rock over you");
        // The hour, as a person tells it — by where the light is, not by a number nobody here could read.
        said.add(insideTheRock ? "By your own reckoning of the hours, it is around " + hour + ":00"
               : hour < 6 ? "It is still dark, the small hours before any light"
               : hour < 9 ? "The light is new and low, the morning not long up"
               : hour < 12 ? "The sun is climbing and the morning is well on"
               : hour < 14 ? "The sun stands at its highest, as near noon as makes no difference"
               : hour < 17 ? "The sun is past its height and going down the sky"
               : hour < 20 ? "The light is going amber and long, the day nearly done"
               : "The light has gone and the dark is full in");
        // How long until dark, which is the question behind most of the others.
        if (hour >= 6 && hour < 20) {
            int left = 20 - hour;
            said.add(left <= 1 ? "You have less than an hour of working light"
                   : "You have about " + left + " hours of light left");
        } else {
            int untilLight = hour < 6 ? 6 - hour : 30 - hour;
            said.add("First light is some " + untilLight + (untilLight == 1 ? " hour off" : " hours off"));
        }
        // The month and where it stands in the year, since the season decides what the ground will give.
        said.add("It is " + now.getMonth().getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)
               + ", and the season is " + seasonNamed(now.getMonthValue()));

        // The wind, FELT here rather than the world's figure — the thing nothing could ask.
        int wind = local.windKph();
        // Not inside the rock, where the stillness is said below in the rock\x27s own terms rather than twice.
        if (!insideTheRock) said.add(wind < 5 ? "The air is almost still"
               : wind < 15 ? "There is a steady breeze, enough to feel and no more"
               : wind < 30 ? "The wind is up and working at everything loose"
               : "The wind is hard enough to lean on, and it will take heat out of you faster than the cold alone");

        double t = local.temperatureC();
        if (t <= 0) said.add("It is below freezing, and there is frost on everything that holds it");
        else if (t <= 3) said.add("It is near enough freezing that there will be frost before morning");
        String kind = local.kind() == null ? "CLEAR" : local.kind();
        String sky = outsideKind == null ? "CLEAR" : outsideKind;
        if (insideTheRock) {
            // No claim about a sky, because none can be made from here. The stillness and the even cold of the
            // rock are what a person in one would remark on, and BiomeClimate already models both.
            said.add("The air in here is dead still, and the cold is the stone's own rather than the wind's");
        } else if (underTheRock) {
            said.add(sky.contains("RAIN") || sky.contains("STORM")
                       ? "Rain is falling outside, and none of it reaches you under the rock"
                   : sky.contains("SNOW")
                       ? "Snow is coming down outside, and none of it reaches you under the rock"
                   : sky.contains("OVERCAST") || sky.contains("CLOUD")
                       ? "The sky outside is closed over and could turn to rain"
                   : "The sky outside is open, with nothing in it that threatens rain");
        }
        else if (kind.contains("RAIN") || kind.contains("STORM")) said.add("Rain is falling and shows no sign of easing");
        else if (kind.contains("SNOW")) said.add("Snow is coming down");
        else if (kind.contains("OVERCAST") || kind.contains("CLOUD")) said.add("The sky is closed over and could turn to rain");
        else said.add("The sky is open, with nothing in it that threatens rain");
        // Which way is north, which the sun answers at any hour of the day it is up — and cannot in the rock,
        // where there is no sun to take it from.
        if (insideTheRock) said.add("There is nothing in here to take a bearing from");
        else if (hour >= 6 && hour < 20) said.add(hour < 11 ? "The sun is in the east, so north is to your left as you face it"
                                    : hour < 14 ? "The sun is due south at this hour, so north is at your back as you face it"
                                    : "The sun is in the west, so north is to your right as you face it");
        else said.add("With the sun down there is nothing to take a bearing from but the stars");
        return String.join(". ", said) + ".";
    }

    /** The season a month falls in — the same mapping WeatherSimulationService drives the weather by, so the
     *  sky cannot name one season while the world is simulating another. */
    private static String seasonNamed(int month) {
        return switch (month) { case 12, 1, 2 -> "winter"; case 3, 4, 5 -> "spring"; case 6, 7, 8 -> "summer"; default -> "autumn"; };
    }

    /** The climate as FELT on this ground — the same reading the body is charged against (#28/#159). */
    /**
     * The sky over one chunk, read from the one place that knows how (#77/V430).
     *
     * <p>This method used to carry its own copy of the environment query — one of SIX longhand copies across
     * the services, each with its own COALESCE defaults. Six copies of one query is the shape that produced the
     * unwearable-garment defect, where a catalogue and a CHECK constraint kept separate lists of the same
     * thing, and it drifts the moment one copy learns something the others do not. The weather gate on
     * construction needed the same reading, so rather than write a seventh it went into
     * {@link com.devosphere.draugr.simulation.LocalWeatherService} and this delegates there.
     *
     * <p>Four older callers still hold their own copy — ExaminationService, ChroniclePhysiologyService,
     * ChronicleService and VisualContextService — and folding those in is its own piece of work, recorded on
     * #77 rather than smuggled into a feature.
     */
    private com.devosphere.draugr.simulation.BiomeClimate.Local localClimate(UUID location) {
        return com.devosphere.draugr.simulation.LocalWeatherService.at(jdbc, location);
    }

    /**
     * Going round the camp and accounting for it (#37), and saying truthfully which of it is yours (#1013).
     *
     * <p>This asked the same question {@code standingHere} asked — what stands on this ground — and made the same
     * unexamined claim about the answer: "what you have raised here", of a camp the Chronicle may have walked
     * into on its first morning. Worse than the look-around, the empty case asserted "Whatever you make of this
     * place, none of it is made yet" while a sound hut, a latrine and a fire pit stood in plain sight — a
     * stocktake that counts nothing is the one sentence a stocktake must never get wrong.
     */
    /** The screens that turn some weather and are not a roof (#1174). */
    private static final java.util.Set<String> PARTIAL_COVER = java.util.Set.of("WINDBREAK", "RAIN_COVER", "SUNSHADE");

    private String campStocktake(UUID location, UUID chronicleId) {
        java.util.List<String> sound = new java.util.ArrayList<>(), inheritedSound = new java.util.ArrayList<>(),
                               unknownSound = new java.util.ArrayList<>(), partial = new java.util.ArrayList<>();
        boolean[] roofed = {false};
        jdbc.query(
            // Parenthesised, not comma'd: in a joined list "drying rack, coming apart, well, weathered, and the
            // latrine" reads as five things rather than three.
            // A STRUCTURE THE CATALOGUE HAS NO ROW FOR STILL STANDS (#1174). This was an inner join on construction_kind,
            // and the windbreak, rain cover, sunshade and stone ring had no row, so a windbreak built the moment before
            // was dropped and the ground reported as empty. V527 gives them rows; the LEFT JOIN, named by the object's
            // own name when there is none, keeps the next missing kind from vanishing the same way.
            "SELECT lower(COALESCE(ck.display_name, w.display_name)) || CASE WHEN cp.integrity_percent < "
            + com.devosphere.draugr.construction.ConstructionService.COMING_APART_BELOW + " THEN ' (coming apart)' " +
            "       WHEN cp.integrity_percent < 70 THEN ' (weathered)' ELSE '' END, " +
            "       cp.built_by AS builder, COALESCE(ck.is_shelter, false) AS roofed, cp.project_kind AS kind " +
            "FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "LEFT JOIN construction_kind ck ON ck.project_kind=cp.project_kind " +
            "WHERE w.current_location_id=? AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE' " +
            "ORDER BY cp.integrity_percent, COALESCE(ck.display_name, w.display_name)",
            rs -> {
                if (rs.getBoolean("roofed")) roofed[0] = true;
                if (PARTIAL_COVER.contains(rs.getString("kind"))) partial.add(rs.getString(1));
                switch (com.devosphere.draugr.chronicle.WhoseWork.of(rs.getObject("builder", UUID.class), chronicleId)) {
                    case MINE -> sound.add(rs.getString(1));
                    case ANOTHERS -> inheritedSound.add(rs.getString(1));
                    default -> unknownSound.add(rs.getString(1));
                }
            },
            location);
        java.util.List<String> started = new java.util.ArrayList<>(), inheritedStarted = new java.util.ArrayList<>(),
                               unknownStarted = new java.util.ArrayList<>();
        jdbc.query(
            "SELECT lower(COALESCE(ck.display_name, w.display_name)) || ' (' || cp.progress_percent || ' in the hundred)', " +
            "       cp.built_by AS builder " +
            "FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "LEFT JOIN construction_kind ck ON ck.project_kind=cp.project_kind " +
            "WHERE w.current_location_id=? AND cp.state <> 'COMPLETED' AND w.lifecycle_state='ACTIVE' " +
            "ORDER BY cp.progress_percent DESC, COALESCE(ck.display_name, w.display_name)",
            rs -> {
                switch (com.devosphere.draugr.chronicle.WhoseWork.of(rs.getObject("builder", UUID.class), chronicleId)) {
                    case MINE -> started.add(rs.getString(1));
                    case ANOTHERS -> inheritedStarted.add(rs.getString(1));
                    default -> unknownStarted.add(rs.getString(1));
                }
            },
            location);
        // AND THE RUINS, WHICH NOTHING NARRATED AT ALL (#1013: "exclude destroyed predecessors from lists of
        // active usable structures; narrate ruins separately if visible"). The first half was already right --
        // every list above requires an ACTIVE object at better than zero integrity, so a collapsed hut has
        // never been offered as shelter. The second half was simply missing: two structures have collapsed on
        // the live world's wetland camp and a Chronicle walking that ground was told nothing about either, so
        // a camp that had been lived in and lost read exactly like open country.
        //
        // Said HERE and not in the look-around, which is the split this method's own note already drew: a ruin
        // does not stand, so it is not part of what stands here; going round the camp deliberately is when a
        // person finds the wreck of one.
        //
        // ASKED OF destroyed_location_id AS WELL, which is the whole difficulty: collapsing sets
        // current_location_id to NULL and records where it ended in destroyed_location_id, so a query that
        // asks only where a thing IS can never find a ruin. My first version of this query asked exactly
        // that and found nothing on ground carrying one, which a probe run caught.
        //
        // AND ONLY WHAT CAME DOWN. A structure taken apart on purpose is not a ruin — its materials were
        // recovered and the ground is clear — so this asks for the collapse cause rather than for destruction
        // in general. The ACTIVE-at-zero case is the moment after it fails and before the tick clears it.
        java.util.List<String> ruins = new java.util.ArrayList<>();
        jdbc.query(
            "SELECT lower(COALESCE(ck.display_name, w.display_name)) FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "LEFT JOIN construction_kind ck ON ck.project_kind=cp.project_kind " +
            "WHERE COALESCE(w.current_location_id, w.destroyed_location_id)=? " +
            "  AND (w.destroyed_cause='CONSTRUCTION_COLLAPSED' " +
            "       OR (w.lifecycle_state='ACTIVE' AND cp.state='COMPLETED' AND cp.integrity_percent<=0)) " +
            "ORDER BY 1 LIMIT 6",
            rs -> { ruins.add(rs.getString(1)); }, location);

        if (sound.isEmpty() && started.isEmpty() && inheritedSound.isEmpty() && inheritedStarted.isEmpty()
                && unknownSound.isEmpty() && unknownStarted.isEmpty() && ruins.isEmpty())
            return "You walk the ground over and there is nothing of yours on it — no shelter, no pit, no pen, "
                 + "nothing begun. Whatever you make of this place, none of it is made yet.";
        StringBuilder s = new StringBuilder();
        if (!sound.isEmpty()) s.append("You go round what you have raised here: ").append(joinAnd(sound)).append(". ");
        else if (!inheritedSound.isEmpty() || !inheritedStarted.isEmpty() || !unknownSound.isEmpty() || !unknownStarted.isEmpty())
            s.append("You go round the ground and none of what stands on it is yours. ");
        if (!started.isEmpty()) s.append("Still unfinished: ").append(joinAnd(started)).append(". ");
        // "BEFORE EVER YOU CAME" IS A CLAIM, and for most of this world there is nothing behind it (#1013,
        // reopened): sixty-two of ninety-five structures record no maker, so grouping unknown provenance with
        // a predecessor's work asserts something the records do not support.
        if (!inheritedSound.isEmpty()) s.append("Left by an earlier Chronicle: ").append(joinAnd(inheritedSound)).append(". ");
        if (!inheritedStarted.isEmpty()) s.append("And left part-built by someone who came before you: ").append(joinAnd(inheritedStarted)).append(". ");
        if (!unknownSound.isEmpty()) s.append("Standing here with nothing to say who raised ")
            .append(unknownSound.size() == 1 ? "it" : "them").append(": ").append(joinAnd(unknownSound)).append(". ");
        if (!unknownStarted.isEmpty()) s.append("And part-built, with nothing to say by whom: ").append(joinAnd(unknownStarted)).append(". ");
        // A SCREEN IS NOT A ROOF (#1174): a windbreak turns the wind and a rain cover the worst of a shower, and neither
        // is somewhere to be under cover. Said when nothing standing here is.
        if (!partial.isEmpty() && !roofed[0])
            s.append(joinAnd(partial).substring(0, 1).toUpperCase(java.util.Locale.ROOT)).append(joinAnd(partial).substring(1))
             .append(partial.size() == 1 ? " gives" : " give").append(" some cover from the weather, but none of it is a roof: there is nowhere here to get under. ");
        if (!ruins.isEmpty()) s.append(ruins.size() == 1 ? "There is a ruin on this ground too: " : "There are ruins on this ground too: ")
            .append(joinAnd(ruins)).append(", come down and good for nothing but what can be stripped out of ")
            .append(ruins.size() == 1 ? "it" : "them").append(". ");
        return s.toString().trim();
    }

    /** The best standing structure here that the water is drawn through (#77, V329): its name, how much of a raw draw's risk it clears, and whether it fills vessels filtered. */
    private record DrawTreatment(String name, int clarifies, boolean filtered) {}
    private DrawTreatment drawTreatment(UUID location) {
        return jdbc.query(
            "SELECT lower(ck.display_name), ck.clarifies_draw, ck.draws_filtered FROM construction_project cp " +
            "JOIN world_object w ON w.id=cp.object_id JOIN construction_kind ck ON ck.project_kind=cp.project_kind " +
            "WHERE w.current_location_id=? AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE' " +
            "AND (ck.clarifies_draw>0 OR ck.draws_filtered) ORDER BY ck.clarifies_draw DESC, ck.draws_filtered DESC LIMIT 1",
            rs -> rs.next() ? new DrawTreatment(rs.getString(1), rs.getInt(2), rs.getBoolean(3)) : null, location);
    }
    /** A spring on this ground, walled and covered by a standing structure that shields it (#77, V329). */
    private boolean springShielded(UUID location) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM ecology_site es WHERE es.chunk_id=? AND " + com.devosphere.draugr.ecology.FreshWater.springs("es") + ") " +
            "AND EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "JOIN construction_kind ck ON ck.project_kind=cp.project_kind WHERE w.current_location_id=? AND ck.shields_spring " +
            "AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE')", Boolean.class, location, location));
    }
    /** Whether raw water here is safe to drink untreated (#71): moving water — a river bank, spring, or stream —
     *  is clean; standing water (a wetland) is not, and drinking it raw carries a gut-illness risk. */
    /**
     * What bites you while you lie still on the wrong ground (#219).
     *
     * <p>{@code insect_colony_kind} carries a mosquito swarm: WETLAND, spring through autumn, crepuscular, with a
     * declared {@code hazard_kind} of ILLNESS. It has no {@code harvest_intent}, and the only code that ever read
     * a colony's hazard applied it <em>after harvesting that colony</em> — so the one thing in the catalogue you
     * could never harvest was also the one whose hazard could never reach you. A marsh at dusk in high summer was
     * as harmless as a dry hill at noon.
     *
     * <p>A biting swarm is a hazard of the ground, not of going looking for it. It finds a Chronicle who spends a
     * long stretch lying still on its ground, in its season, at its hours. Smoke turns it: an active fire here
     * keeps the air moving and bitter, which is the oldest answer there is to biting insects. So does sleeping
     * inside something built. Bites accumulate as illness the way untreated water does — one night is a misery,
     * a season of them is how a person sickens.
     */
    private String bittenWhileStill(ActiveChronicle chronicle, Instant at, int minutes) {
        if (minutes < 45) return "";                       // a moment's pause is not a night in the marsh
        String season = switch (at.atZone(java.time.ZoneOffset.UTC).getMonthValue()) {
            case 3, 4, 5 -> "SPRING"; case 6, 7, 8 -> "SUMMER"; case 9, 10, 11 -> "AUTUMN"; default -> "WINTER"; };
        // A long rest spans hours, and the clock here reads the END of it. A swarm that is out at dusk finds a
        // Chronicle who lay down at dusk, whatever hour they wake at — so the whole span is what matters, not the
        // moment it finished.
        String cycleAtEnd = cycleOf(at), cycleAtStart = cycleOf(at.minus(java.time.Duration.ofMinutes(minutes)));
        java.util.Map<String,Object> swarm = jdbc.query(
            "SELECT ck.colony_kind, ck.hazard_min, ck.hazard_max, ck.smoke_suppresses FROM insect_colony_kind ck " +
            "JOIN world_chunk c ON c.id = ? " +
            "WHERE ck.harvest_intent IS NULL AND ck.hazard_kind IS NOT NULL AND ck.hazard_max > 0 " +
            "  AND ck.biome_affinity ILIKE '%' || c.biome || '%' " +
            "  AND (ck.season_active='ALL' OR ck.season_active ILIKE ?) " +
            "  AND (ck.activity_cycle='ALL' OR ck.activity_cycle IN (?, ?)) " +
            "ORDER BY ck.hazard_max DESC LIMIT 1",
            rs -> rs.next() ? java.util.Map.of("kind", rs.getString(1), "min", rs.getInt(2), "max", rs.getInt(3)) : null,
            chronicle.location(), "%" + season + "%", cycleAtStart, cycleAtEnd);
        if (swarm == null) return "";

        // Smoke is the oldest answer to biting insects, and a roof is the other one.
        if (fireInReach(chronicle.location()) || shelterInReach(chronicle.location()))
            return " The air here is thick with biting insects, but the smoke keeps them off you and they settle on nothing.";

        int severity = Math.max(1, (int) swarm.get("min"));
        physiology.applyWaterborneRisk(chronicle.id(), severity);
        return " You are not left alone: the air over this ground is alive with biting insects, and they work at every "
             + "patch of skin you leave out. You come away marked, itching, and no more rested for the hours.";
    }

    /** Which part of the day an hour falls in, in the terms the ecology registry uses. */
    private static String cycleOf(Instant at) {
        int hour = at.atZone(java.time.ZoneOffset.UTC).getHour();
        if (hour >= 20 || hour < 4) return "NOCTURNAL";
        if (hour < 8 || hour >= 17) return "CREPUSCULAR";
        return "DIURNAL";
    }

    /** Deep night, when there is no working light to see fine detail by (#75): before dawn or after dusk. */
    private static boolean isDark(java.time.Instant at) {
        int h = at.atZone(java.time.ZoneOffset.UTC).getHour();
        return h < 6 || h >= 20;
    }

    /**
     * Hours of dark still to come, or 0 by day (#37) — what decides whether a fire will last the night.
     *
     * <p>Derived from {@link #isDark}'s own 06:00–20:00 so the fire reading can never disagree with the sky
     * reading about when the night ends. A keeper told their fuel will see the night out, by a reckoning of
     * nightfall the rest of the game does not share, has been given a number and no use for it.
     */
    private static int darkHoursLeft(java.time.Instant at) {
        if (!isDark(at)) return 0;
        int h = at.atZone(java.time.ZoneOffset.UTC).getHour();
        return h >= 20 ? (24 - h) + 6 : 6 - h;   // before midnight: round to dawn; after: straight to it
    }

    /**
     * Too dark for close work here and now (#75/#158): nightfall, or inside the rock at any hour of the day.
     *
     * <p>A cave mouth is dark whatever the sky is doing — the perception written for it says the daylight gets a
     * few paces in and no further — so fine work in one turns on the same light a midnight camp does. That is what
     * makes a lamp, a rushlight or a hooded flame worth carrying to a place rather than only to an hour.
     *
     * <p>Deliberately a SEPARATE question from {@link #isDark}, which stays purely about the hour. The other
     * caller of that is the night predator raid, and a cave being dark inside must not make wolves take your
     * stock at noon. Same flag, two questions, is the mistake this cycle has spent its time undoing.
     */
    /**
     * Whether what you are wearing suits the sky (#37).
     *
     * <p>Every number here is read from the rule that charges the body, not described a second time: summed
     * {@code insulation_value} plus whatever each garment has been lined with, capped at 80% of the cold kept
     * out; summed {@code water_resistance} capped at 60% of the rain shed; the wind cut to a quarter under
     * cover and a half behind a windbreak; and the 1.6x penalty for wearing it wet, which is how people
     * actually die of cold in weather that is not itself lethal.
     *
     * <p>The caps are the point of saying it at all. A player cannot otherwise learn that a stack of rags does
     * not repeal the cold, that no outfit stays dry in a storm, or that the cloak they are proud of is worth
     * nothing while it is soaked — and all three are already true of their body every turn.
     */
    private String[] judgeClothing(ActiveChronicle chronicle, java.time.Instant at) {
        com.devosphere.draugr.simulation.BiomeClimate.Local local = localClimate(chronicle.location());
        java.util.Map<String,Object> worn = jdbc.queryForMap(
            "SELECT COALESCE(SUM(d.insulation_value + COALESCE(i.lining_bonus,0)),0) AS warmth, " +
            "       COALESCE(SUM(d.water_resistance),0) AS shed, COUNT(*) AS pieces, " +
            "       COALESCE(SUM(CASE WHEN COALESCE(i.lining_bonus,0) > 0 THEN 1 ELSE 0 END),0) AS lined " +
            "FROM equipment_attachment e JOIN item_instance i ON i.object_id=e.item_id " +
            "JOIN item_definition d ON d.item_key=i.item_key " +
            "JOIN world_object w ON w.id=e.item_id AND w.lifecycle_state='ACTIVE' " +
            "WHERE e.chronicle_id=?", chronicle.id());
        int warmth = ((Number) worn.get("warmth")).intValue();
        int shed = ((Number) worn.get("shed")).intValue();
        int pieces = ((Number) worn.get("pieces")).intValue();
        int lined = ((Number) worn.get("lined")).intValue();
        int wetness = jdbc.queryForObject(
            "SELECT COALESCE(wetness_level,0) FROM chronicle_physiology WHERE chronicle_id=?", Integer.class, chronicle.id());

        // The same two caps the body is charged against, said as a fraction a person could reason with.
        int coldKeptOut = (int) Math.round(Math.min(0.80, warmth / 100.0) * 100);
        int rainKeptOff = (int) Math.round(Math.min(0.60, shed / 40.0) * 100);

        StringBuilder b = new StringBuilder();
        if (pieces == 0) return new String[]{"SUCCEEDED",
            "You are wearing nothing at all, so the weather has you exactly as it finds you."};

        b.append("You have ").append(pieces).append(pieces == 1 ? " thing on" : " things on")
         .append(lined > 0 ? ", " + (lined == 1 ? "one of them lined" : lined + " of them lined") : "").append(". ");

        b.append(coldKeptOut <= 0 ? "They keep out none of the cold"
               : coldKeptOut < 20 ? "They keep out very little of the cold"
               : coldKeptOut < 45 ? "They keep out some of the cold"
               : coldKeptOut < 80 ? "They keep out a good deal of the cold"
               : "They keep out as much of the cold as any clothing can — the rest is fire, shelter and food")
         .append(". ");

        // THE WET PENALTY, which is the one a player would never guess and the one that kills.
        if (wetness >= 60) b.append("Soaked as they are, they are worth a fraction of that until they dry. ");

        double t = local.temperatureC();
        String kind = local.kind() == null ? "CLEAR" : local.kind();
        boolean raining = kind.contains("RAIN") || kind.contains("STORM") || kind.contains("SNOW");
        if (raining) b.append(rainKeptOff <= 0
            ? "Nothing you have on sheds water, so what is falling is reaching your skin. "
            : rainKeptOff < 35 ? "A little of the wet runs off and the rest soaks in. "
            : "Most of the wet runs off, which is as much as anything sheds. ");

        // And whether it is enough FOR THIS SKY, which is the question actually asked. Soaked counts against
        // the verdict and not only against the garments: the first cut of this said "you are dressed for it so
        // long as you keep dry" to a Chronicle who was already wet through, which is two sentences of the same
        // answer disagreeing with each other.
        boolean soaked = wetness >= 60;
        if (t <= 0) b.append(soaked
            ? "It is below freezing and you are soaked, and that is not being dressed for it whatever you have on:"
                + " dry out by a fire before the cold finds its way in."
            : coldKeptOut >= 45
            ? "It is below freezing, and you are dressed for it so long as you keep dry and fed."
            : "It is below freezing and you are not dressed for it: another layer, or a lining in what you have.");
        else if (t <= 10) b.append(soaked
            ? "It is cold out and you are wet through, which will tell on you long before the air alone would."
            : coldKeptOut >= 20
            ? "It is cold out, and what you have will serve."
            : "It is cold out and you are thinly dressed for it.");
        else if (t >= 26) b.append(coldKeptOut >= 45
            ? "It is hot, and you are dressed for cold — you will work the harder for it."
            : "It is hot, and you are dressed lightly enough for it.");
        else b.append("The air is mild, and what you have on is beside the point for now.");

        return new String[]{"SUCCEEDED", b.toString().trim()};
    }

    /**
     * Whether you can see to work, and what you have to burn (#37).
     *
     * <p>Four finished rules met here and none of them could be asked about. {@link #tooDarkForFineWork} knows
     * that night is dark and that inside the rock is dark at noon. {@code consumePortableLight} spends what you
     * carry in a considered order — a burning brand first, then a resin torch, a rushlight, a tallow candle, and
     * last a lamp burning fish oil or rendered tallow. {@code guttering} knows that weather takes a bare flame,
     * and that a stone lantern cover is what stops it. And a fire already burning where you stand needs none of
     * it. A Chronicle could spend an hour of an evening finding all that out by failing at close work, and
     * could not ask.
     *
     * <p>Read-only, and it reads the same rules the acts read rather than describing them a second time: the
     * order recited here IS the order they are spent in, and the hood question is the one guttering asks. A
     * reading that kept its own copy of either would be the drift this project has spent cycles undoing.
     */
    private String[] judgeLight(ActiveChronicle chronicle, java.time.Instant at) {
        boolean dark = tooDarkForFineWork(chronicle.location(), at);
        boolean night = isDark(at);
        boolean fireHere = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM fire_state fs JOIN world_object pit ON pit.id=fs.construction_id " +
            "WHERE fs.active=true AND pit.current_location_id=? AND pit.lifecycle_state='ACTIVE')",
            Boolean.class, chronicle.location()));

        // What is to hand, in the order it would be spent. Named from the same list consumePortableLight walks.
        java.util.List<String> toBurn = new java.util.ArrayList<>();
        if (items.hasAtLeast(chronicle.id(), "firebrand", 1)) toBurn.add("a burning brand");
        if (items.hasAtLeast(chronicle.id(), "resin_torch", 1)) toBurn.add("a resin torch");
        if (items.hasAtLeast(chronicle.id(), "rush_light", 1)) toBurn.add("a rushlight");
        if (items.hasAtLeast(chronicle.id(), "tallow_candle", 1)) toBurn.add("a tallow candle");
        boolean lamp = items.hasAtLeast(chronicle.id(), "oil_lamp", 1);
        boolean oil = items.hasAtLeast(chronicle.id(), "fish_oil", 1);
        boolean tallow = items.hasAtLeast(chronicle.id(), "rendered_tallow", 1);
        if (lamp && (oil || tallow)) toBurn.add("an oil lamp with " + (oil ? "fish oil" : "rendered tallow") + " to burn in it");

        StringBuilder b = new StringBuilder();
        if (!dark) b.append("There is light enough here for close work. ");
        else if (!night) b.append("It is daylight outside, but in here the light gets a few paces in and no further, "
            + "and close work wants better than that. ");
        else b.append("It is dark, and close work — reading, writing, sketching, fine measuring — wants a light. ");

        if (fireHere) b.append("A fire is burning where you stand, and that is light enough to work by without "
            + "spending anything you carry. ");

        if (toBurn.isEmpty()) {
            b.append(lamp
                ? "You have a lamp and nothing to burn in it; it wants fish oil or rendered tallow. "
                : "You have nothing on you that will burn for a light. ");
            if (dark && !fireHere) b.append("A resin torch, a rushlight, a tallow candle or a lamp with oil would "
                + "answer it, and so would a fire lit where you are working. ");
        } else {
            b.append("You are carrying ").append(joinAnd(toBurn)).append(", which would be spent in that order. ");
        }

        // The weather question, which is the half nobody could have guessed at: a bare flame does not stand in a
        // gale, and the one thing that answers that is a stone cover the catalogue already describes.
        if (!toBurn.isEmpty() && items.guttering(chronicle.id())) {
            boolean hooded = items.hasAtLeast(chronicle.id(), "stone_lantern_cover", 1);
            boolean coveredFlame = lamp && (oil || tallow);
            if (hooded) b.append("The weather would take a bare flame, but the stone cover you carry hoods it. ");
            else if (coveredFlame) b.append("The weather would take a bare flame; the lamp is a covered flame and holds. ");
            else b.append("And the weather would have a bare flame out before it lit anything — a stone lantern "
                + "cover, or the lamp, would hold it. ");
        }
        return new String[]{"SUCCEEDED", b.toString().trim()};
    }

    private boolean tooDarkForFineWork(UUID location, java.time.Instant at) {
        if (isDark(at)) return true;
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM world_chunk WHERE id=? AND biome IN ('CAVE_MOUTH','CAVE_INTERIOR'))",
            Boolean.class, location));
    }
    /** Intents that are fine, close, sight-dependent work — impossible in the dark without a light (#75). */
    private static boolean isSightWork(Intent intent, String text) {
        // Reckoning up how long you have been somewhere is not sight work (#37). MEASURE covers weighing, counting
        // and sounding a depth, which all want light -- and, since act nine, the question "how long have I been
        // here", which wants only the count a person carries in their head. Gated on the intent alone, that
        // question was refused in the dark with "it is too dark to see the fine of it", which is nonsense: you do
        // not need a candle to know it has been about a week.
        if (intent == Intent.MEASURE && reckonsElapsedTime(text)) return false;
        return switch (intent) {
            case WRITE, EDIT_DOCUMENT, READ, EXAMINE, ANALYZE, INVESTIGATE, MEASURE, SKETCH_MAP -> true;
            default -> false;
        };
    }

    /** Whether these words ask how long, rather than how many or how heavy. Mirrors the branch in
     *  {@link ExaminationService#measure} that answers it, so the gate and the answer agree about which it is. */
    private static boolean reckonsElapsedTime(String text) {
        String v = text == null ? "" : text.toLowerCase(Locale.ROOT);
        return (v.contains("day") || v.contains("long") || v.contains("week"))
            && (v.contains("woke") || v.contains("awoke") || v.contains("waking") || v.contains("arrived")
                || v.contains("been here") || v.contains("i have been") || v.contains("ive been")
                || v.contains("since i") || v.contains("so far"));
    }
    /** The refuse level at which a camp is visibly choked and its water is no longer worth calling clean. */
    private static final int FOULED_DRAW_REFUSE = 40;

    /**
     * Water here fit to drink untreated.
     *
     * <p>This used to call a river bank or any moving-freshwater site clean, unconditionally, so a keeper could
     * foul their camp to refuse 100 with their own leavings and their livestock's muck, stand on the bank, and
     * draw water that carried no risk at all, for ever. Refuse is wired to real consequences everywhere else —
     * it draws predators, costs the body condition, docks the shelf life of stored food — and the one place it
     * could not reach was the water, which is the first thing a fouled camp ruins.
     *
     * <p>Ground the Chronicle themselves designated for waste is never a clean draw, at any refuse level (V295).
     * They said what the place was for; a latrine upstream of the pot is not made safe by the stream moving.
     *
     * <p>Neither is a punishment invented for the occasion. MAINTAIN_CAMP clears refuse and a latrine contains
     * it, so a fouled camp is always recoverable — and the water comes back with it.
     */
    /**
     * What can be told about this water by looking at it (#37) — and nothing more than that.
     *
     * <p>"is the water safe to drink" reached DRINK and was answered by drinking it: <i>"You drink from the marsh
     * water. It eases the dryness, but it is not clean, and the gut will know it."</i> The Chronicle asked WHETHER,
     * and the world took the risk on their behalf. Every part of the honest answer already existed —
     * {@link #safeWaterSource} reads whether the water moves and whether the ground above it is fouled or was
     * designated for waste, {@link #drawTreatment} reads a structure that clears a raw draw, {@link #waterNamed}
     * says what the water is called — and none of it could be asked for without swallowing a mouthful first.
     *
     * <p>It judges what is <b>visible</b>: moving or standing, the state of the camp above it, and what is to hand
     * to treat it with. It never returns a verdict on what is not visible, because a person looking at a stream
     * cannot see what is in it — so the answer ends where certainty ends, which is at boiling.
     */
    private String[] judgeWater(UUID location) {
        if (!waterInReach(location))
            return new String[]{"FAILED", "There is no water here to judge — nothing running, nothing standing, "
                + "and nothing built to hold any."};

        String named = waterNamed(location);
        boolean clean = safeWaterSource(location);
        DrawTreatment through = drawTreatment(location);
        Integer refuse = jdbc.queryForObject("SELECT COALESCE((SELECT refuse_level FROM chunk_refuse WHERE chunk_id=?),0)", Integer.class, location);
        boolean foul = refuse != null && refuse >= FOULED_DRAW_REFUSE;

        StringBuilder said = new StringBuilder("You crouch at " + named + " and look at it properly. ");
        if (clean) said.append("It runs, and running water carries its own filth away — it is as good a draw as "
            + "this ground offers. ");
        else if (foul) said.append("The camp above it is in a state, and what is on that ground goes into this "
            + "water. You would not want it as it stands. ");
        else said.append("It lies still, with the look of water that has been sitting where it is: no current to "
            + "carry anything off, and whatever the ground has given it is still in it. ");

        if (through != null) said.append("The " + through.name() + " standing here takes the worst of it out on "
            + "the way to the pot. ");
        said.append(clean
            ? "Boiled it would be beyond question; raw, it is a risk worth taking if you must."
            : "Boiled, it would be safe enough. Raw, it is a bet against your own gut, and the odds are poor.");
        return new String[]{"SUCCEEDED", said.toString()};
    }

    private boolean safeWaterSource(UUID location) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        boolean water = "RIVER_BANK".equals(biome);
        if (!water) {
            Integer moving = jdbc.queryForObject("SELECT COUNT(*) FROM ecology_site WHERE chunk_id=? AND (" + com.devosphere.draugr.ecology.FreshWater.sites() + ")", Integer.class, location);
            water = moving != null && moving > 0;
        }
        if (!water) return false;

        Integer refuse = jdbc.queryForObject("SELECT COALESCE((SELECT refuse_level FROM chunk_refuse WHERE chunk_id=?),0)", Integer.class, location);
        // A walled, covered spring head (#77) is fed from below: the refuse of a fouled camp does not run into it.
        if (refuse != null && refuse >= FOULED_DRAW_REFUSE && !springShielded(location)) return false;

        return !Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM chronicle_named_location nl JOIN district_purpose dp ON dp.purpose_tag=nl.purpose_tag " +
            "WHERE nl.chunk_id=? AND dp.fouls_water)", Boolean.class, location));
    }
    /** What the water on this ground is called, read from the same sites that make it water (#37, FreshWater). */
    /**
     * Why there is nothing here to drink, said as what the Chronicle is looking at (#30).
     *
     * <p>This used to be one line for everywhere: "no stream, no spring, only dry ground that gives nothing back". On
     * a shore that is false, because the whole horizon is water and the reason it cannot be drunk is that it is the
     * sea's. In rain it is false as well, and a player standing in a downpour notices. The weather is the one read at
     * the start of the action, so the line agrees with the sky the setting clause describes.
     */
    private String noWaterToDrink(UUID location, String weather) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        if ("COAST".equals(biome) || "OCEAN".equals(biome))
            return "The only water here is the sea's. One mouthful is enough to know it would leave you thirstier than before.";
        if ("RAIN".equals(weather) || "STORM".equals(weather))
            return "Rain wets your face and runs off your hands, too little of it to drink, and there is no stream or spring here.";
        if ("SNOW".equals(weather))
            return "Snow lies about, but there is no running water here, and snow in the mouth numbs more than it quenches.";
        return "You look about, but there is no water here fit to drink — no stream, no spring, only dry ground that gives nothing back.";
    }

    /** The words a drink can be drawn FROM that are water on the ground, not a vessel (#931). */
    private static final Pattern WATER_SOURCE_WORD = Pattern.compile(
        "\\b(?:spring|stream|river|brook|creek|beck|rill|well|catchment|cistern|pool|pond|lake|mere|marsh|bog|"
        + "source|waterhole|water hole|seep|filter bed|sand bed|settling basin|spring head|sea|ocean)s?\\b");
    /** Where a drink is said to come from: the object of each preposition, up to the next one. */
    private static final Pattern DRINK_PREPOSITION = Pattern.compile("\\b(?:from|at|out of|in|of)\\s+");
    /** The plain "of water" that says WHAT is drunk, not where from — `take a drink of water from the stream`. */
    private static final Pattern JUST_WATER = Pattern.compile("^(?:some |the |a little |a mouthful of |fresh )?water(?: here)?$");

    /**
     * Whether a drink phrase names water on the ground to drink from (#931), as against `drink water`, which names
     * no source and so takes what is carried. The FIRST place the drink is said to come from decides, so `drink from
     * the cup I filled at the stream` is the cup and `drink at the spring` is the spring; a bare "of water" says what
     * is drunk and is passed over. "Well" only counts as a place (`at the well`), never as `drink well`, because only
     * the object of a preposition is read. Pure over text, so it is tested without a database.
     */
    static boolean namesAWaterSource(String lower) {
        if (lower == null) return false;
        Matcher m = DRINK_PREPOSITION.matcher(lower);
        List<int[]> spans = new java.util.ArrayList<>();
        while (m.find()) spans.add(new int[]{m.start(), m.end()});
        for (int i = 0; i < spans.size(); i++) {
            int end = i + 1 < spans.size() ? spans.get(i + 1)[0] : lower.length();
            String object = lower.substring(spans.get(i)[1], end).replaceAll("[^a-z' -]", " ").trim().replaceAll("\\s+", " ");
            if (object.isEmpty() || JUST_WATER.matcher(object).matches()) continue;
            return WATER_SOURCE_WORD.matcher(object).find();
        }
        return false;
    }

    private String waterNamed(UUID location) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        return com.devosphere.draugr.ecology.FreshWater.name(
            jdbc.queryForList(com.devosphere.draugr.ecology.FreshWater.SITE_KINDS_ON_CHUNK, String.class, location), biome);
    }

    /** Water a body could wash in, as a predicate over the chunk aliased {@code n} — fresh, or the sea (#911). */
    private static final String WASHABLE_WATER_ON_N =
        "(n.biome IN ('WETLAND','RIVER_BANK','OCEAN','COAST') OR EXISTS(SELECT 1 FROM ecology_site e "
      + " WHERE e.chunk_id=n.id AND " + com.devosphere.draugr.ecology.FreshWater.sites("e") + "))";

    /**
     * WHERE THE FILTH COULD BE ANSWERED (#1079).
     *
     * <p>Chronicle 58's first evening: <i>"The character had no known reachable water for washing."</i> Hygiene
     * had reached Hazardous after a day's gathering and crafting, which is working as designed, and the filth
     * was feeding a real illness pressure. #1060 fixed the arithmetic so that pressure is survivable. It did
     * nothing about the situation, and the situation was the complaint: <b>the simulation named a cause, priced
     * it, warned about it, and offered nothing to do about it.</b>
     *
     * <p><b>The water was never the problem.</b> Measured over the canonical world (560 chunks, pinned seed):
     * every single chunk a Chronicle can wake on is at most TWO chunks from water it could wash in, the mean is
     * 0.70, and 43% of viable starts have water on the ground itself. {@code arrival_viability()} has guaranteed
     * a path to water since #124 and it keeps its word. The operative word in that playthrough note is
     * <em>known</em>: the water was there, within reach, and nothing the Chronicle could ask would say so.
     *
     * <p>So this is the other half of the counterplay, said where the cause is said. The fire warnings name a
     * poker and the smoke warning names a vent; filth names the water. Nothing here invents a remedy — washing
     * has existed since #32 and in the sea since #911 — it only tells a player what the world is already
     * holding.
     *
     * <p>Bounded by what the Chronicle can actually know, which is the same bound every other reading keeps:
     * water on this ground is known whatever the hour, the next ground over is known only in daylight, and
     * beyond that only ground already walked. When there is genuinely nothing, it says so plainly — "you know
     * of no water" is an answer a player acts on, and silence is not.
     */
    private String theFilthsAnswer(ActiveChronicle chronicle, ChroniclePhysiologyService.BodyHudSnapshot b, Instant at) {
        if (b == null) return "";
        // Only where bodyReading has just named the filth, so the answer never arrives without its question.
        if (!"Filthy".equals(b.hygiene()) && !"Hazardous".equals(b.hygiene())) return "";
        UUID location = chronicle.location();

        if (waterInReach(location))
            return " " + com.devosphere.draugr.ecology.FreshWater.capitalised(waterNamed(location))
                 + " is on this ground, and washing in it would take the worst of it off you.";
        if (seaInReach(location))
            return " The sea is at hand, and salt water takes dirt off as well as fresh — though you would come "
                 + "out of it wet through and stiff with salt.";

        // THE NEXT GROUND OVER, in daylight only: the shape of the country one ring out is plain from where
        // anyone stands, and past that it is scouting rather than looking. The same bound WHICH_WAY keeps.
        if (!isDark(at) && !"CAVE_INTERIOR".equals(jdbc.queryForObject(
                "SELECT biome FROM world_chunk WHERE id=?", String.class, location))) {
            java.util.Map<String,Object> near = jdbc.query(
                "SELECT n.grid_x - c.grid_x AS dx, n.grid_y - c.grid_y AS dy, n.biome, " +
                " (SELECT e.site_kind FROM ecology_site e WHERE e.chunk_id=n.id AND " +
                com.devosphere.draugr.ecology.FreshWater.sites("e") + " ORDER BY e.site_kind LIMIT 1) AS site " +
                "FROM world_chunk c JOIN world_chunk n ON n.world_id=c.world_id " +
                "  AND abs(n.grid_x-c.grid_x)+abs(n.grid_y-c.grid_y)=1 " +
                // Fresh before salt: both wash, and only one of them is also a drink.
                "WHERE c.id=? AND " + WASHABLE_WATER_ON_N +
                " ORDER BY (n.biome IN ('OCEAN','COAST')) LIMIT 1",
                rs -> rs.next() ? java.util.Map.of("dx", rs.getInt(1), "dy", rs.getInt(2),
                        "biome", rs.getString(3), "site", rs.getString(4) == null ? "" : rs.getString(4))
                    : null, location);
            if (near != null) {
                String bearing = com.devosphere.draugr.world.Compass.of(
                    (Integer) near.get("dx"), (Integer) near.get("dy"));
                String site = (String) near.get("site");
                String what = !site.isEmpty() ? "a " + site.toLowerCase(Locale.ROOT)
                            : groundSpoken((String) near.get("biome"));
                if (bearing != null)
                    return " There is no water on this ground, but " + bearing + " lies " + what
                         + " — near enough to go to, wash, and be back before the day is done.";
            }
        }

        // GROUND ALREADY WALKED, which is knowledge the Chronicle genuinely has: chronicle_chunk_visit has
        // counted every arrival since the table existed. Not a map of the world — only water they have stood at.
        String remembered = jdbc.query(
            "SELECT n.grid_x - c.grid_x AS dx, n.grid_y - c.grid_y AS dy, n.biome, " +
            " (SELECT e.site_kind FROM ecology_site e WHERE e.chunk_id=n.id AND " +
            com.devosphere.draugr.ecology.FreshWater.sites("e") + " ORDER BY e.site_kind LIMIT 1) AS site " +
            "FROM world_chunk c JOIN chronicle_chunk_visit v ON v.chronicle_id=? " +
            "  JOIN world_chunk n ON n.id=v.chunk_id AND n.world_id=c.world_id " +
            "WHERE c.id=? AND n.id<>c.id AND " + WASHABLE_WATER_ON_N +
            " ORDER BY abs(n.grid_x-c.grid_x)+abs(n.grid_y-c.grid_y) LIMIT 1",
            rs -> {
                if (!rs.next()) return null;
                String bearing = com.devosphere.draugr.world.Compass.of(rs.getInt(1), rs.getInt(2));
                if (bearing == null) return null;
                String site = rs.getString(4);
                String what = site != null ? "the " + site.toLowerCase(Locale.ROOT)
                            : groundSpoken(rs.getString(3));
                return " There is no water within sight of this ground. The nearest you have stood at is " + what
                     + ", which lies " + bearing + " of here, and you know the way back to it.";
            }, chronicle.id(), location);
        if (remembered != null) return remembered;

        return " There is no water on this ground, none within sight of it, and none you have stood at that you "
             + "could go back to. Until you find some, the filth will keep working at you — it is worth looking "
             + "for before it is worth bearing.";
    }

    /** A fire burning within reach here — for warming and drying (#66). */
    private boolean fireInReach(UUID location) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM fire_state fs JOIN world_object w ON w.id=fs.construction_id WHERE w.current_location_id=? AND fs.active=true)", Boolean.class, location));
    }
    /** A completed, standing shelter here — for getting out of the weather (#66). Any roofed,
     * enclosing form counts (#61): a lean-to, or the huts whose walls and roof actually keep weather off. */
    private boolean shelterInReach(UUID location) {
        // Any completed build you can be inside counts, not a hardcoded four — and the four other places that ask
        // this same question now ask it through the same constant, so none of them can drift again. This check was
        // put onto is_shelter first, which reads too wide: thirty-four kinds carry that, fourteen of them doors,
        // walls, screens, a roofing frame, a smoke hood and furniture. A bark door on open grassland is not cover.
        //
        // A cave mouth shelters without being built (#158). It is the oldest roof there is, and the first reason
        // to walk into one: rock over your head keeps the rain off whether or not you ever raised anything. The
        // chamber behind it shelters more completely still — no weather reaches it at all — so both count.
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM world_chunk c WHERE c.id=? AND c.biome IN ('CAVE_MOUTH','CAVE_INTERIOR')) " +
            "    OR EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "WHERE w.current_location_id=? AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE' " +
            "AND " + com.devosphere.draugr.construction.Shelters.ENCLOSING + ")",
            Boolean.class, location, location));
    }
    /**
     * The effort/skill yield bonus for a gather (#68): 0–2 extra units where the source holds them. A careful,
     * thorough, take-it-all wording (Layer 2) plus the LOAD mastery (Layer 3) win a little more; a bare command
     * from an unpractised hand gets the biome baseline. Capacity and source depletion still cap the actual take.
     */
    /** Numbers a player writes as words, which an Action Composer sentence does as often as digits. */
    private static final java.util.Map<String, Integer> SPELLED_OUT = java.util.Map.of(
        "one", 1, "two", 2, "three", 3, "four", 4, "five", 5, "six", 6, "seven", 7, "eight", 8, "nine", 9, "ten", 10);

    /**
     * HOW MANY THE SENTENCE ASKED FOR, or 1 when it does not say (#989/#992).
     *
     * <p>Nothing read this before. "Add 2 lengths of wood to the fire" put one branch on and reported it in
     * the singular, and a player who states a number and is silently given one has been overruled without
     * being told. Bounded, because a request is not a licence: asking for a hundred branches is still
     * limited by what is there, what will be carried, and what the act costs.
     *
     * <p>Deliberately ignores a number that is part of a measurement the sentence is QUALIFYING rather than
     * counting — "2 hours", "3 metres" — since those say how long or how far, not how many.
     */
    static int howManyAsked(String text, int cap) {
        return Math.max(1, statedCount(text, cap));
    }

    /**
     * HOW MANY THE SENTENCE SAID, or 0 when it named no number at all (#1056).
     *
     * <p>{@link #howManyAsked} answers 1 both for "gather one loose field stone" and for "gather field
     * stones", so a gatherer could not tell a player who asked for exactly one from a player who left the
     * amount to the ground, and it handed the asker of one the default two. A gather needs the difference:
     * an unsaid amount takes what the ground usually gives, and a said amount is the target and the ceiling.
     * "A single stone" is a said amount too.
     */
    static int statedCount(String text, int cap) {
        if (text == null) return 0;
        String v = text.toLowerCase(Locale.ROOT);
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("\\b(\\d{1,3}|one|two|three|four|five|six|seven|eight|nine|ten|single)\\s+"
                   + "(?!hour|hours|minute|minutes|day|days|metre|metres|meter|meters|pace|paces|step|steps|time|times)"
                   + "([a-z]+)")
            .matcher(v);
        if (!m.find()) return 0;
        return countWord(m.group(1), cap);
    }

    /** The words a gather of each kind is counted in (#1056). Word starts, so plurals come free. */
    static final String STONE_WORDS = "stone|rock|cobble|pebble|boulder";
    static final String WOOD_WORDS = "branch|stick|wood|length|log|twig|bough|limb|kindling|deadfall|faggot";
    static final String FIBRE_WORDS = "fib|bundle|handful|strand|plant|stem|nettle|grass|reed|rush|bark";

    /**
     * HOW MANY OF <em>THIS</em> THE SENTENCE SAID, or 0 (#1056). Only a number that counts the gathered
     * thing itself is read, with up to three describing words between ("one loose field stone", "four dry
     * branches"). Now that a stated amount is a ceiling, "gather stones for one fire pit" must not become
     * one stone: there the one counts a fire pit, so the amount is unsaid.
     *
     * @param nounStems a regex alternation of word starts naming the thing, e.g. {@code "stone|rock"}
     */
    /** The words a set is counted in (#1166). Word starts, so plurals come free. */
    static final String TRAP_WORDS = "snare|trap|deadfall|pit|cage|net|set\\b|sets\\b";
    /** A sentence may set a line of traps at once, not an unbounded one (#1166): a request is not a licence. */
    static final int MOST_SETS_AT_ONCE = 12;

    static int statedCountOf(String text, int cap, String nounStems) {
        if (text == null) return 0;
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("\\b(\\d{1,3}|one|two|three|four|five|six|seven|eight|nine|ten|single)\\s+"
                   + "(?:[a-z-]+\\s+){0,3}?(?:" + nounStems + ")")
            .matcher(text.toLowerCase(Locale.ROOT));
        return m.find() ? countWord(m.group(1), cap) : 0;
    }

    private static int countWord(String n, int cap) {
        int asked = "single".equals(n) ? 1 : SPELLED_OUT.containsKey(n) ? SPELLED_OUT.get(n) : Integer.parseInt(n);
        return Math.max(0, Math.min(cap, asked));
    }

    /**
     * WHY FEWER CAME BACK THAN WERE ASKED FOR (#989).
     *
     * <p>"Gather 4 fallen dry branches" returned three and said nothing about the fourth; "gather 3 loose
     * field stones" returned two. The yields alone do not tell a player whether the ground was bare, their
     * pack was full, or the request was simply ignored — and it WAS simply ignored, because nothing read
     * the number at all. Now that the target is honoured, a shortfall has a reason and the reason is said.
     */
    private String shortOfWhatWasAsked(UUID chronicle, String itemKey, int asked, int got) {
        if (asked <= 1 || got >= asked) return "";
        return items.packIsFullOf(chronicle, itemKey)
            ? " You meant to take " + asked + ", but there is no room left in the pack for more."
            : " You meant to take " + asked + "; that is all this ground had loose within reach.";
    }

    private int gatherBonus(String text, UUID chronicle) {
        double spec = SuccessModel.specificity(text, GATHER_SIGNALS);
        double fam = capability.familiarity(chronicle, "LOAD");
        int bonus = (int) Math.round(spec * 1.5 + Math.min(0.5, fam * 5.0));
        return Math.max(0, Math.min(2, bonus));
    }
    private String attentionLevel(String text, Intent intent) {
        if (intent == Intent.OBSERVE) return "HIGH";
        String v = text.toLowerCase(Locale.ROOT);
        for (String cue : ATTENTION_CUES) if (v.contains(cue)) return "HIGH";
        if (intent == Intent.MOVE || intent == Intent.TRAVEL) return "MODERATE";
        return "LOW";
    }
    /**
     * What the tick and this action together changed in the body since the previous
     * frame, aspect by aspect. Only genuine transitions are reported — hunger sliding
     * from Hungry to Starving, energy climbing from Fatigued to Rested. The frame
     * carries these for a Simulation Agent to weave into sensory narration; the
     * qualitative Body HUD, not the prose, remains the authoritative physiology display.
     */
    private List<StateChange> physiologyDelta(ChroniclePhysiologyService.BodyHudSnapshot a, ChroniclePhysiologyService.BodyHudSnapshot b) {
        List<StateChange> d = new java.util.ArrayList<>();
        if (a == null || b == null) return d;
        addChange(d, "health", a.health(), b.health());
        addChange(d, "condition", a.condition(), b.condition());
        addChange(d, "hunger", a.hunger(), b.hunger());
        addChange(d, "thirst", a.thirst(), b.thirst());
        addChange(d, "energy", a.energy(), b.energy());
        addChange(d, "temperature", a.temperature(), b.temperature());
        addChange(d, "wetness", a.wetness(), b.wetness());
        addChange(d, "bladder", a.bladder(), b.bladder());
        addChange(d, "bowel", a.bowel(), b.bowel());
        addChange(d, "hygiene", a.hygiene(), b.hygiene());
        return d;
    }
    private void addChange(List<StateChange> d, String aspect, String from, String to) { if (from != null && !from.equals(to)) d.add(new StateChange(aspect, from, to)); }
    /**
     * Whether an act leaves the chronicle open to being reached by something hunting
     * this ground. Sustained outdoor work with the hands and eyes occupied does;
     * a moment spent equipping, dropping, or naming a place does not, and an act
     * that was already a wildlife encounter is not doubled.
     */
    /**
     * The multiplier wet weather puts on an ignition attempt (#127): rain or storm quarters the odds, but dry
     * kindling off a covered fuel rack at the chunk eases that to a light penalty — the surroundings are still
     * wet, but you start from something that will catch. Fair weather, or a method that needs no dry, leaves the
     * odds untouched. Package-private so the fuel-rack regression can assert the exact multiplier deterministically.
     */
    double wetFireOdds(UUID location, boolean requiresDry, String weather) {
        if (!requiresDry || weather == null || !(weather.equals("RAIN") || weather.equals("STORM"))) return 1.0;
        boolean dryFuel = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "WHERE w.current_location_id=? AND cp.project_kind='FUEL_RACK' AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE')",
            Boolean.class, location));
        return dryFuel ? 0.7 : 0.25;
    }
    /**
     * The bench crafts and repairs whose setting-up a tool shed shortens (#207 heritage TOOL_SHED): fabrication and
     * mending, where having tools and made stock to hand saves the hunting-out at the start. Field labour (felling,
     * gathering, raising structures) and body/fire/writing acts are unaffected — the shed speeds the workbench, not
     * the whole camp. Package-private so the regression can assert the exact set deterministically.
     */
    boolean speededByToolShed(Intent intent) {
        return switch (intent) {
            case CRAFT_GARMENT, CRAFT_FIRE_TOOL, CRAFT_BASKET, CRAFT_SPEAR, CRAFT_KNIFE, CRAFT_HAMMER, CRAFT_PICKAXE,
                 CRAFT_HATCHET, CRAFT_FIRE_KIT, CRAFT_TINDER, CRAFT_DESK, CRAFT_CHAIR, CRAFT_SHELF, CRAFT_WORKSTATION,
                 CRAFT_NET, CRAFT_BELT, PROCESS_MATERIAL, REFINE, REWORK, REPAIR_ITEM, ADVANCE_ASSEMBLY -> true;
            default -> false;
        };
    }
    /** Whether a completed, standing tool shed keeps this ground — the read behind the prep-time saving. */
    boolean hasToolShed(UUID location) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "WHERE w.current_location_id=? AND cp.project_kind='TOOL_SHED' AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE')",
            Boolean.class, location));
    }
    /** Whether a utility belt is worn — tools kept in its loops are to hand, the read behind the belt's prep cut (#57). */
    boolean wearsUtilityBelt(UUID chronicle) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM equipment_attachment e JOIN item_instance i ON i.object_id=e.item_id " +
            // The primitive tool carriers count too. A cordage tool belt and a reed tool loop are the same idea as a
            // utility belt — tools kept to hand instead of set down and hunted for — but only 'utility_belt' was read
            // here, so both were craftable, wearable and completely inert. The fix named them in a second list, and
            // the leather tool girdle (V248) then went unread the same way; what counts is now tool_carrier (V315).
            "JOIN tool_carrier tc ON tc.item_key=i.item_key " +
            "JOIN world_object w ON w.id=e.item_id WHERE e.chronicle_id=? AND w.lifecycle_state='ACTIVE')",
            Boolean.class, chronicle));
    }
    /**
     * The documentation work a standing desk shortens (#207 heritage KNOWLEDGE_STATION): putting marks to a page —
     * writing a record, revising one, sketching a map. Package-private so the regression can assert the set.
     */
    boolean easedByDesk(Intent intent) {
        return switch (intent) { case WRITE, EDIT_DOCUMENT, SKETCH_MAP -> true; default -> false; };
    }
    /** Whether a steady work surface (a built wooden desk) stands on this ground — the read behind the writing ease. */
    boolean hasWritingSurface(UUID location) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
            "WHERE w.current_location_id=? AND i.item_key='wooden_desk' AND w.lifecycle_state='ACTIVE')",
            Boolean.class, location));
    }
    private boolean exposesToWildlife(Intent intent) {
        return switch (intent) {
            case EQUIP, UNEQUIP, DROP, DESIGNATE, MARK, REFINE, EDIT_DOCUMENT, INSPECT,
                 EXAMINE, ANALYZE, INVESTIGATE, SCOUT,
                 CONFRONT_WILDLIFE, HARVEST_CARCASS, PERSONAL_ACT, AGGRESSION_WILDLIFE,
                 AGGRESSION_INANIMATE, UNKNOWN -> false;
            default -> true;
        };
    }
    /** Route an insect colony's hazard to the body: stings and bites wound, venom sickens. */
    private void applyInsectHazard(UUID chronicle, PhysicalItemService.InsectHarvest r, UUID actionId, Instant at) {
        if (r.hazardSeverity() <= 0 || r.hazardKind() == null) return;
        String source = r.hazardKind().toLowerCase(Locale.ROOT);
        if ("STING".equals(r.hazardKind()) || "BITE".equals(r.hazardKind())) physiology.applyInjury(chronicle, r.hazardSeverity(), actionId, at, source);
        else physiology.applyIllness(chronicle, r.hazardSeverity(), actionId, at, source);
    }
    /** A terse, machine-facing hour label for the frame, distinct from the prose the survey narrates. */
    private String timeOfDayLabel(Instant at) {
        int h = at.atZone(java.time.ZoneOffset.UTC).getHour();
        if (h < 5) return "NIGHT";
        if (h < 8) return "DAWN";
        if (h < 12) return "MORNING";
        if (h < 15) return "MIDDAY";
        if (h < 19) return "AFTERNOON";
        if (h < 22) return "DUSK";
        return "NIGHT";
    }
    public record ActionResult(UUID actionId, String intent, String outcome, int durationMinutes, Instant resolvedAt, String perception, ChroniclePhysiologyService.BodyHudSnapshot body, PerceptionFrame frame, boolean died) { }

    /**
     * What a sleep says (#900). Waking is said only of a body that lived through the span: a sleep the
     * Chronicle died in ends as the sleep closing over them, and the death coda names the cause after it.
     */
    /**
     * What a night reads as (#893). FOUR KINDS OF NIGHT, NOT TWO.
     *
     * <p>This took one boolean — was there a roof — and a Chronicle who had gathered reeds, worked them into
     * a pallet and lain down on it at an open camp was told they "settled onto the bare ground". The bedding
     * was in the recovery arithmetic the whole time and in none of the words, so nothing a player built to
     * sleep on could be seen to have helped. A roof and a bed are separate goods and the sentence says which
     * of them the night had.
     */
    static String sleepNarration(boolean survived, boolean sheltered, boolean bedded, String span) {
        return sleepNarration(survived, sheltered, bedded, span, false);
    }

    /**
     * AND A NIGHT CANNOT PROMISE WHAT THE BODY HAD NOTHING TO PAY FOR (#999/#1019).
     *
     * <p>Every line below said the deep tiredness had gone out of the limbs, and said it to a Chronicle
     * whose store was empty — who woke, by the very next tick, exactly as tired as they lay down. The bed
     * and the roof were real and are still described; what is added is the reason the rest did not take.
     * The hunger is named, not the number, because the Body HUD is where numbers belong.
     */
    /**
     * AND WHAT THE BODY WOKE AT (#1019). Twice, a Chronicle sleeping under cover on bedding was told it woke
     * "warm through" while the Body HUD beside it read <b>Hypothermic</b> — because this read the SHELTER and
     * BEDDING flags and nothing else. A roof is a cause of warmth, not a measurement of it: it turns the
     * weather, and on a winter night in a debris hut that can still leave a body below 35°C.
     *
     * <p>{@code warmth} is the HUD's own band for the core temperature on waking, from the same
     * {@code temperature(double)} the HUD uses, so the prose and the panel cannot disagree. The older
     * overloads pass "Comfortable", which is what they always implied.
     */
    static String sleepNarration(boolean survived, boolean sheltered, boolean bedded, String span,
                                 boolean heldBackByHunger, String warmth) {
        return sleepNarration(survived, sheltered, bedded, span,
            heldBackByHunger ? ChroniclePhysiologyService.RestUnspent.STORES_EMPTY
                             : ChroniclePhysiologyService.RestUnspent.NOTHING_HELD_IT_BACK,
            false, warmth);
    }

    /**
     * WHAT A SHORT NIGHT IS ALLOWED TO CLAIM (#1126).
     *
     * <p>A Chronicle who had hunted twice, cooked and eaten both, whose hunger read Full and whose stomach
     * still held 751 kcal, slept six hours, woke measurably less tired — Exhausted to Fatigued — and was
     * told: "There is nothing in the body to mend with: sleep cannot stand in for a meal, and no bed will
     * make it." Two things wrong in one sentence. The recovery was real and was denied; and the advice was
     * to eat, which was the one thing that body had already done and could not usefully do again.
     *
     * <p>The cause was a single boolean standing for three different ceilings. What bound that night was
     * {@code 20 + reserves * 0.8} — the stores were at 33, so the ceiling was 46, and the body woke at
     * exactly 46 with its dinner still in the stomach on its way to becoming stores. Nothing was missing
     * except time.
     *
     * <p>So each ceiling says its own true thing, and all of them first report the rest that DID take,
     * because a night that gave something and a night that gave nothing are not the same night.
     */
    static String sleepNarration(boolean survived, boolean sheltered, boolean bedded, String span,
                                 ChroniclePhysiologyService.RestUnspent whyShort, boolean someRestTook,
                                 String warmth) {
        if (!survived) return sleepNarrationWithRest(false, sheltered, bedded, span, warmth);
        if (whyShort == null || whyShort == ChroniclePhysiologyService.RestUnspent.NOTHING_HELD_IT_BACK
            || whyShort == ChroniclePhysiologyService.RestUnspent.ALREADY_RESTED)
            return sleepNarrationWithRest(true, sheltered, bedded, span, warmth) + stillColdOnWaking(warmth);
        return theNightAsItWasLain(sheltered, bedded, span) + whatTheRestCameTo(whyShort, someRestTook)
             + stillColdOnWaking(warmth);
    }

    /** The lying down itself, which is true of every night however it paid. */
    private static String theNightAsItWasLain(boolean sheltered, boolean bedded, String span) {
        return sheltered && bedded ? "You lie down under cover, up off the cold ground, and sleep for " + span + "."
             : sheltered ? "You lie down under cover and sleep for " + span + "."
             : bedded ? "You stretch out on your bedding, up off the cold earth, and sleep through " + span + "."
             : "You settle onto the bare ground and drift through " + span + " of broken, shallow sleep.";
    }

    /**
     * WHAT THE REST CAME TO, named by the ceiling that bound it.
     *
     * <p>Each of these says the rest that took before it says what stopped the rest going further, and none
     * of them tells a fed body to eat. The ticket's words: separate the actual gain, the unmet gain, and the
     * reason — and do not advise a meal as the sole answer when hunger already reads Full.
     */
    private static String whatTheRestCameTo(ChroniclePhysiologyService.RestUnspent whyShort, boolean someRestTook) {
        // The waking clause is the only part that moves with the gain. Each reason below is a WHOLE sentence
        // of its own, and STORES_EMPTY's is #999's word for word -- a test pins that phrasing, rightly: the
        // sentence was never wrong, it was being said to the wrong bodies.
        String took = someRestTook
            ? " You wake with some of the tiredness lifted, though not all of it."
            : " You wake, and the tiredness is still in you.";
        return took + switch (whyShort) {
            case STILL_DIGESTING ->
                " The meal is in you but not yet of you: what you ate is still in your stomach, and the body"
              + " cannot spend what it has not finished taking in. Another will not hurry it — only hours will.";
            case STORES_EMPTY ->
                " There is nothing in the body to mend with: sleep cannot stand in for a meal, and no bed"
              + " will make it.";
            case STARVING ->
                " You are too far into starvation for rest to reach: a body this far down holds nothing back"
              + " for repair, whatever the night was like. Food first, and then sleep will mean something.";
            // Unreachable through the service, which routes these two to the fully-rested line; kept so an
            // added ceiling cannot slip through with an empty sentence.
            case ALREADY_RESTED, NOTHING_HELD_IT_BACK -> " The night gave what it had to give.";
        };
    }

    /**
     * The cold a body woke carrying, when it is dangerous enough to say (#1019).
     *
     * <p>Only the two bands that matter. "Comfortable" and above say nothing — a warm body needs no remark,
     * and the rest of the narration has already reported the night. Hypothermia is stated as the emergency it
     * is, because the player's next decision depends on knowing it.
     */
    static String stillColdOnWaking(String warmth) {
        if ("Hypothermic".equals(warmth))
            return " But the cold has not gone out of you. It sits in the middle of you still, past shivering,"
                 + " and sleep has not shifted it: get to heat, or this is what ends you.";
        if ("Cold".equals(warmth))
            return " The chill has not quite left you, though — it is still in your hands and feet.";
        return "";
    }

    static String sleepNarration(boolean survived, boolean sheltered, boolean bedded, String span,
                                 boolean heldBackByHunger) {
        if (survived && heldBackByHunger)
            return theNightAsItWasLain(sheltered, bedded, span)
                 + whatTheRestCameTo(ChroniclePhysiologyService.RestUnspent.STORES_EMPTY, false);
        return sleepNarrationWithRest(survived, sheltered, bedded, span);
    }

    private static String sleepNarrationWithRest(boolean survived, boolean sheltered, boolean bedded, String span) {
        return sleepNarrationWithRest(survived, sheltered, bedded, span, "Comfortable");
    }

    /**
     * @param warmth the HUD's band for the body on waking (#1019). Only the sheltered-and-bedded line ever
     *        claimed warmth outright — "warm through" — and that is the claim a cold body must not be given.
     *        The rest it earned is reported either way: a good bed under a roof DID rest the Chronicle, and
     *        saying so is true even when the night was bitter. Only the temperature is corrected.
     */
    private static String sleepNarrationWithRest(boolean survived, boolean sheltered, boolean bedded, String span,
                                                 String warmth) {
        boolean cold = "Hypothermic".equals(warmth) || "Cold".equals(warmth);
        if (!survived) return "You lie down and let sleep close over you, and somewhere within " + span
            + " you slip beyond waking.";
        if (sheltered && bedded) return "You lie down under cover, up off the cold ground, and let sleep take you for "
            + span + ". You wake to a changed sky" + (cold ? "" : ", warm through")
            + ", the deep tiredness gone out of your limbs.";
        if (sheltered) return "You lie down under cover and let sleep take you for " + span
            + ". You wake to a changed sky, the deep tiredness lifted from your limbs.";
        if (bedded) return "You stretch out on your bedding, up off the cold earth though there is nothing over you, "
            + "and sleep through " + span + ". You wake with the weather on your face and the rest of you rested.";
        return "You settle onto the bare ground and drift through " + span
            + " of broken, shallow sleep, waking stiff and only half-rested as the light shifts.";
    }
    /**
     * What an act the Chronicle died in the middle of says (#884): it was begun and not finished, and it says
     * nothing of what the hands found or failed to find, because what they found was read off a body already
     * gone. No cause — the death coda names it.
     */
    static String diedBeforeItWasDone(String span) {
        return "You set your hands to it, but somewhere within " + span
            + " your body gives out, and the work is left where it lies, unfinished.";
    }
    /** A witnessed closing line for a chronicle that died this action, by cause. */
    private static String deathCoda(String cause) {
        String c = cause == null ? null : switch (cause) {
            case "Critical Dehydration" -> "thirst";
            case "Critical Starvation" -> "hunger";
            case "Critical Blood Loss" -> "blood loss";
            case "Fatal Trauma" -> "trauma";
            case "Severe Hypothermia" -> "cold";
            case "Severe Hyperthermia" -> "heat";
            default -> "sickness";
        };
        return (c == null ? " " : " The " + c + " takes the last of you. ") + "Your chronicle's journey ends here.";
    }
    /**
     * @param hearth what the hearth on this ground is doing, or null when there is none (#903).
     *               <p>The AI narrator was given the biome, the sky, a count of object types and the body, and
     *               nothing at all about fire — so on a snowy pre-dawn tile where a Chronicle had just RINGED
     *               FOUR STONES and never once struck a light, it wrote that ash and snow were melting between
     *               the stones and warmth was rising from gathered wood. Nothing in the frame contradicted it,
     *               because nothing in the frame mentioned the fire either way. The distinction matters: it is
     *               what a hypothermic Chronicle reads when deciding whether it is safe to lie down.
     */
    public record PerceptionFrame(String intent, String outcome, LocationView location, String timeOfDay, WeatherView weather, String attention, List<String> nearbyObjects, ChroniclePhysiologyService.BodyHudSnapshot physiology, List<StateChange> sinceLastFrame, String narration, String hearth) { }
    public record LocationView(UUID chunkId, String name, String biome, int gridX, int gridY) { }
    public record WeatherView(String kind, int intensity) { }
    /** A single qualitative transition between the previous frame and this one — e.g. hunger "Hungry" → "Starving". */
    public record StateChange(String aspect, String from, String to) { }
    /**
     * One line of the living timeline: what the world answered, and what was asked to provoke it (#873).
     *
     * <p>{@code actionText} is the player's own words. {@code submittedAt} is shared by every step of one
     * multi-step submission, so a reader can present six resolved steps as the one procedure they were.
     */
    public record NarrationEntry(UUID id, Instant occurredAt, String narration, String actionText, Instant submittedAt,
                                 String submissionText, List<String> stepsSetAside, String setAsideBecause,
                                 boolean takenUpLater) { }

    /**
     * The undone steps of a plan that stopped on this action, or an empty list — never null, so no reader
     * has to guard it. A TEXT[] that cannot be read is treated as no remainder rather than failing a page of
     * history: the steps are a courtesy to someone reading back, and losing them must not lose the prose.
     */
    public static List<String> stepsSetAside(java.sql.Array steps) {
        if (steps == null) return List.of();
        try {
            Object[] raw = (Object[]) steps.getArray();
            if (raw == null) return List.of();
            List<String> out = new java.util.ArrayList<>(raw.length);
            for (Object s : raw) if (s != null && !s.toString().isBlank()) out.add(s.toString());
            return List.copyOf(out);
        } catch (java.sql.SQLException unreadable) { return List.of(); }
    }
    public record NarrationPage(List<NarrationEntry> entries, boolean hasMore) { }

    /**
     * WHY THE HAFTING DID NOT HAPPEN, naming the part that was actually missing (#899).
     *
     * <p>The old sentence for all five tools said "the stone and loose fiber never settle into a usable edge"
     * whatever was wrong -- including to a Chronicle holding good retted bast, who had the binding and was
     * told they did not. If the lashing is the missing piece this says so and says what would serve; if the
     * lashing is in hand then something else is short, and it says that instead.
     */
    private String noLashing(String lash, String wants) {
        return lash == null
            ? "You have nothing to bind it with. " + Character.toUpperCase(wants.charAt(0)) + wants.substring(1)
              + ", and something to lash the two together \u2014 fibre, retted bast, twisted cordage or sinew."
            : Character.toUpperCase(wants.charAt(0)) + wants.substring(1)
              + ", and you have not got it. The lashing you carry is sound enough.";
    }

    /**
     * The words people use for clothes they have on (#901).
     *
     * <p>Drawn from the display names of the catalogue's insulating wearables, which is where the Chronicle's
     * own starting shirt, trousers and shoes come from. Deliberately NOT every worn thing: a quiver, a
     * backpack, a carry sling and a splint all have an insulation value and none of them is a garment you
     * stuff, so they are left out and the omission is the point rather than an oversight.
     *
     * <p>Singular and plural both, because a person says "my boots" and the catalogue says "fur boot (left)".
     */
    private static final java.util.Set<String> WORDS_FOR_CLOTHES = java.util.Set.of(
        "boot", "boots", "shoe", "shoes", "sandal", "sandals", "snowshoe", "snowshoes", "sock", "socks",
        "mitten", "mittens", "glove", "gloves", "bracer", "bracers", "gaiter", "gaiters",
        "hood", "hoods", "hat", "hats", "cap", "caps", "headband", "headbands",
        "cloak", "cloaks", "cape", "capes", "shawl", "shawls", "coat", "coats",
        "jerkin", "jerkins", "vest", "vests", "cuirass", "armour", "armor",
        "shirt", "shirts", "tunic", "tunics", "shift", "shifts",
        "kilt", "kilts", "skirt", "skirts", "trousers", "breeches", "legging", "leggings",
        "garment", "garments", "clothes", "clothing");

    /**
     * Whether the sentence names a garment, as a WHOLE WORD.
     *
     * <p>Whole words because {@code classify()} matches with raw {@code contains}, which is where every
     * collision this project has found came from: {@code contains("hat")} is true of "what" and "that",
     * {@code contains("cap")} of "escape", {@code contains("vest")} of "harvest". Splitting on non-letters
     * and comparing whole tokens costs nothing and cannot do that.
     */
    static boolean namesSomethingWorn(String value) {
        if (value == null) return false;
        for (String word : value.toLowerCase(Locale.ROOT).split("[^a-z]+"))
            if (WORDS_FOR_CLOTHES.contains(word)) return true;
        return false;
    }

    /** The item key of the weapon this Chronicle would drill with, or a bare-hands marker. */
    private String heldWeaponKey(UUID chronicle) {
        String key = jdbc.query(
            "SELECT i.item_key FROM world_object o JOIN item_instance i ON i.object_id = o.id " +
            "  JOIN weapon_profile w ON w.item_key = i.item_key " +
            "  LEFT JOIN equipment_attachment e ON e.item_id = o.id AND e.chronicle_id = ? " +
            " WHERE o.current_owner_id = ? AND o.lifecycle_state = 'ACTIVE' AND w.combat_role <> 'ARROW' " +
            " ORDER BY (e.item_id IS NOT NULL) DESC, " +
            "          CASE w.edge_tier WHEN 'STEEL' THEN 5 WHEN 'IRON' THEN 4 WHEN 'BRONZE' THEN 3 " +
            "                           WHEN 'HARDENED' THEN 2 ELSE 1 END DESC LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, chronicle, chronicle);
        return key == null ? "your own hands" : key;
    }

    /**
     * What half an hour of drill feels like, which depends on how much of it you have already done (#965).
     *
     * <p>No number reaches the player — this is the same rule the rest of the progression follows. A novice
     * is told their arms ache and the thing feels wrong in their hand; a practised one is told the motion
     * has stopped being a decision.
     */
    private String drillNarration(String weapon, double competence) {
        if (competence < 0.08)
            return "You set up a post and go at it with the " + weapon + ". The weight is wrong in your hand, "
                 + "the blows land flat as often as true, and your shoulders are burning before the light has "
                 + "moved. Nothing about it is comfortable yet.";
        if (competence < 0.30)
            return "You work the " + weapon + " against the post: the same cut, the same recovery, over and "
                 + "over. It is coming truer than it was, and you are starting to feel the difference between "
                 + "a blow that lands and one that only arrives.";
        if (competence < 0.60)
            return "You drill with the " + weapon + " until the motion stops being a decision. Step, cut, "
                 + "recover, and the post takes it in the same place each time. You stop because the light "
                 + "has gone, not because you were tired.";
        return "You take the " + weapon + " through its work the way someone does who no longer has to think "
             + "about it. The post is marked in one place and one place only. There is nothing here you are "
             + "still trying to get right; you are keeping what you have.";
    }
}
