package com.devosphere.draugr.ai;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The second half of the Procedure Interpreter's job (#988): reading ordinary language as one of the
 * <b>acts the game already owns</b>, rather than only as a chain of crafting processes.
 *
 * <p>WHY THIS CLASS EXISTS. {@link ProcedureInterpreter} is scoped to {@code material_process} keys, so its
 * prompt and its output format cannot express listening, observing, a body check or a stocktake of what is
 * worn and carried. An AI-enabled Chronicle whose plain English missed the keyword table therefore reached
 * the flat witness line — "nothing here answers to the attempt" — for an act the game implements in full.
 * Measured on the shipped classifier at the time of writing: {@code check what clothing and belongings I have}
 * and {@code assess the terrain for hazards}, two of the eight paragraphs in #988's own report, both resolved
 * UNKNOWN while {@code check my belongings} and {@code is this a good place to camp} worked. Adding the next
 * synonym closes one phrasing; there is always a next phrasing, which is what a reader is for.
 *
 * <p>IT NAMES; IT DOES NOT DO. The reply is one act name, handed back to the deterministic dispatcher, which
 * runs it through exactly the gates it always ran — darkness, reach, tools, physiology, the lot. So a reading
 * can be wrong about what the player meant and still never be wrong about what the world allows. This is the
 * same discipline {@code ProcedureInterpreter} keeps with process keys, and the reason neither needs the model
 * to be trustworthy: the parse keeps ONLY tokens that are acts the caller offered, so a name the game does not
 * own cannot survive the journey, however confidently it was said.
 *
 * <p>TOTAL AND SIDE-EFFECT-FREE. Disabled, no key, a timeout, a blank reply, NONE, a name that is not an act,
 * or a confidence under the bar all return {@link Reading#NOTHING}, and the caller keeps whatever the
 * deterministic classifier said. With AI off this class is never consulted at all and the game is unchanged.
 */
@Component
public class IntentReader {

    private static final String SYSTEM = """
        You read a survival-game player's own words and name the ONE act, from a fixed list, that they are
        asking to do.

        Reply with the act name EXACTLY as listed, on its own. Use only names from the list. If the player's
        words are not any act on the list, reply with the single word NONE.

        Read the player's PRIMARY request, not the detail they describe it with. "Remain still and listen for
        running water or nearby threats" is a listening; the water and the threats are what they are listening
        FOR, not separate acts. "Check what clothing and belongings I have" is a stocktake of what is worn and
        carried, not an inspection of the ground.

        Prefer NONE over a near miss. A wrong act spends the player's time and their body on something they did
        not ask for, and the game answers a plain refusal far better than it answers the wrong question.

        End your reply with a confidence from 0 to 100 on its own, as "confidence=NN".

        Do not explain. Do not name more than one act. Do not invent a name that is not in the list.""";

    /**
     * What the reader makes of the words: one act the caller offered, and how sure it says it is. Never prose,
     * never an act the game does not own, and never more than one.
     */
    public record Reading(String act, int confidence) {
        public static final Reading NOTHING = new Reading(null, 0);
        public boolean isEmpty() { return act == null; }
    }

    /**
     * Below this the reading is not acted on.
     *
     * <p>Deliberately above {@link ProcedureInterpreter#SURE_ENOUGH} (40). A composed process chain is checked
     * again by physics at the moment it runs, so a weak guess there costs a refusal; an act name is checked only
     * against its own prerequisites, so a weak guess here can succeed at the wrong thing. The cost of being
     * wrong is higher, so the bar is.
     */
    public static final int SURE_ENOUGH = 60;

    private final LanguageModel model;
    private final AiProperties props;
    private final JdbcTemplate jdbc;

    public IntentReader(LanguageModel model, AiProperties props, JdbcTemplate jdbc) {
        this.model = model;
        this.props = props;
        this.jdbc = jdbc;
    }

    /**
     * Whether the reader would consult a model at all. With AI off it is never asked, and nothing is recorded
     * about a reading that was never taken: the deterministic game is unchanged and the receipt table says so.
     */
    public boolean isActive() { return props.isInterpreterActive(); }

    /**
     * The one act the words ask for, or {@link Reading#NOTHING}.
     *
     * @param actionText     what the player typed
     * @param actsOnOffer    the act names the caller is willing to be given — the game's own vocabulary, minus
     *                       the acts that are not a player's sentence. The caller owns this list because the
     *                       caller owns the acts; nothing here may widen it.
     */
    @Transactional(readOnly = true)
    public Reading read(String actionText, List<String> actsOnOffer) {
        if (!props.isInterpreterActive() || actionText == null || actionText.isBlank()) return Reading.NOTHING;
        if (actsOnOffer == null || actsOnOffer.isEmpty()) return Reading.NOTHING;
        Set<String> valid = actsOnOffer.stream().map(a -> a.toUpperCase(Locale.ROOT))
            .collect(Collectors.toCollection(LinkedHashSet::new));
        String user = buildUser(actionText, valid);
        return model.generate(props.getInterpreterModel(), SYSTEM, user)
            .map(reply -> new Reading(sole(reply, valid), ProcedureInterpreter.confidence(reply)))
            .filter(reading -> !reading.isEmpty() && reading.confidence() >= SURE_ENOUGH)
            .orElse(Reading.NOTHING);
    }

    /**
     * The single act a reply names, or null.
     *
     * <p>Defensive in the same two ways the process parse is, and for the same reasons: a token survives only
     * if it is an act the caller offered, and a reply that names SEVERAL acts is thrown out whole rather than
     * resolved to its first. The player asked for one thing; a reply that could not decide between two has not
     * read the words, and the deterministic answer — even "nothing answers to this" — is the honest one.
     */
    static String sole(String reply, Set<String> valid) {
        if (reply == null) return null;
        List<String> named = new ArrayList<>();
        for (String token : reply.toUpperCase(Locale.ROOT).split("[^A-Z0-9_]+"))
            if (valid.contains(token) && !named.contains(token)) named.add(token);
        return named.size() == 1 ? named.get(0) : null;
    }

    /**
     * Record that the reader was consulted, what it proposed, and whether the proposal became the action (#988).
     *
     * <p>Written for BOTH outcomes on purpose. Chronicle 53 in the report had Haiku narration in
     * {@code chronicle_action_narration} and not one row in {@code ai_procedure_receipt}, and from outside the
     * two were indistinguishable: there was no way to tell a game that interpreted the words from a game that
     * keyword-matched them and then described the result beautifully. A row for a refusal is the half that
     * makes the absence of a row mean something.
     *
     * <p>Append-only by trigger (V359), and never load-bearing: the row is a record of a decision already made.
     *
     * <p>BEHIND A SAVEPOINT, which is what makes "never load-bearing" true rather than merely intended. A bad
     * row — a reason code the CHECK does not name, say — rolls back to the savepoint and leaves the action's own
     * transaction usable, so the Chronicle never loses a good action because the note about it could not be
     * filed. Caught at the call site as well, because the failure still propagates; the two together are the
     * whole guarantee.
     *
     * <p>NOT {@code REQUIRES_NEW}, and this is why. The caller holds {@code SELECT ... FROM chronicle ... FOR
     * UPDATE} for the whole action, and this row has a foreign key to that chronicle, so the insert needs a KEY
     * SHARE lock on the very row its own caller has locked. In a second transaction on a second connection that
     * waits for the caller to commit, while the caller waits in Java for this to return: a deadlock Postgres
     * cannot see, because only one side of it is a lock. It hung all four integration shards of #1105 for six
     * hours. A savepoint is the same transaction, so the lock is already its own.
     *
     * <p>And a SQL savepoint rather than {@code Propagation.NESTED}, because NESTED is refused under the JPA
     * transaction manager this application runs: {@code HibernateJpaDialect}'s transaction data is not a
     * {@code SavepointManager}, so Spring throws "JpaDialect does not support savepoints". The JdbcTemplate
     * shares the action's connection, so the savepoint is taken on exactly the transaction that holds the lock.
     */
    public void recordReading(java.util.UUID chronicle, String actionText, Reading reading, java.time.Instant at) {
        recordReading(chronicle, actionText, reading, at, true);
    }

    /**
     * ...and a reading the game would not take (#1125): an act whose handler does not make what the words named. It
     * is filed REJECTED / MAKES_SOMETHING_ELSE under the act it named, so the receipt says what was proposed and
     * why it was not run, rather than ACCEPTED for a reading that never ran.
     */
    public void recordReading(java.util.UUID chronicle, String actionText, Reading reading, java.time.Instant at, boolean fits) {
        if (jdbc == null || chronicle == null) return;
        boolean proposed = reading != null && !reading.isEmpty();
        boolean named = proposed && fits;
        boolean inATransaction = TransactionSynchronizationManager.isActualTransactionActive();
        if (inATransaction) jdbc.execute("SAVEPOINT intent_reading_receipt");
        try {
            jdbc.update("INSERT INTO ai_procedure_receipt (chronicle_id, action_text, candidate_key, step_index, " +
                "verdict, reason_code, confidence, cited_context, occurred_at) VALUES (?,?,?,1,?,?,?,?,?)",
                chronicle, actionText, proposed ? reading.act() : "NONE",
                named ? "ACCEPTED" : "REJECTED", named ? "FILLED_A_VOID" : proposed ? "MAKES_SOMETHING_ELSE" : "NO_READING",
                reading == null ? 0 : reading.confidence(), new String[0], java.sql.Timestamp.from(at));
            if (inATransaction) jdbc.execute("RELEASE SAVEPOINT intent_reading_receipt");
        } catch (RuntimeException unfiled) {
            if (inATransaction) jdbc.execute("ROLLBACK TO SAVEPOINT intent_reading_receipt");
            throw unfiled;
        }
    }

    /**
     * The acts on offer, each with the sentence {@code activity_impact} already keeps about what it does to the
     * ground it is done on.
     *
     * <p>Read from the table rather than written here. Every value of the act vocabulary has exactly one impact
     * card by that table's own rule (V307), so the catalogue cannot drift out of step with the game: a new act
     * without a card fails the existing invariant long before it reaches this prompt. The note is a family hint
     * — perception alters nothing, labour marks the ground — which is what separates a looking from a digging
     * for a reader that has only names to go on.
     */
    private String buildUser(String actionText, Set<String> valid) {
        List<Map<String, Object>> cards = jdbc == null ? List.of() : jdbc.queryForList(
            "SELECT intent_key, notes FROM activity_impact WHERE intent_key = ANY(?) ORDER BY intent_key",
            new Object[]{valid.toArray(new String[0])});
        Map<String, String> noteFor = cards.stream().collect(Collectors.toMap(
            r -> (String) r.get("intent_key"), r -> (String) r.get("notes"), (a, b) -> a));
        String acts = valid.stream().sorted()
            .map(a -> "- " + a + (noteFor.containsKey(a) ? ": " + noteFor.get(a) : ""))
            .collect(Collectors.joining("\n"));
        return """
            Player's words:
            %s

            Acts:
            %s""".formatted(actionText, acts);
    }
}
