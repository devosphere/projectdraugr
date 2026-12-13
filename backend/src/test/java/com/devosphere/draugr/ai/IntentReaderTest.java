package com.devosphere.draugr.ai;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The act reader (#988) against a stub model — no network, no key, no database.
 *
 * <p>It guards the three properties the game leans on, and nothing about the model's taste:
 *
 * <ol>
 *   <li><b>Inert with AI off.</b> The reader is never consulted, so the game is byte-identical.</li>
 *   <li><b>It can only ever name an act the caller offered.</b> The dispatcher turns the reply straight into an
 *       act with {@code Intent.valueOf}, so a name the game does not own must not survive the parse — however
 *       confidently it was said, and whatever else was in the reply.</li>
 *   <li><b>One act or none.</b> A reply that could not decide between two has not read the words, and the
 *       deterministic answer — even "nothing here answers to this" — is the honest one.</li>
 * </ol>
 */
class IntentReaderTest {

    private static final Set<String> ON_OFFER = Set.of("LISTEN", "OBSERVE", "SENSE_BODY", "TAKE_STOCK_OF_GEAR");

    private AiProperties disabled() { AiProperties p = new AiProperties(); p.setEnabled(false); return p; }

    private AiProperties enabledStub() {
        AiProperties p = new AiProperties();
        p.setEnabled(true);
        p.setApiKey("test-key-not-a-real-secret"); // isUsable() needs a non-blank key; the stub never calls out
        return p;
    }

    /** A reader whose model always says the same thing, and which never touches a database (jdbc null). */
    private IntentReader saying(String reply) {
        return new IntentReader((m, s, u) -> Optional.of(reply), enabledStub(), null);
    }

    @Test void inertWhenDisabled() {
        IntentReader r = new IntentReader((m, s, u) -> Optional.of("LISTEN confidence=99"), disabled(), null);
        assertTrue(r.read("listen for running water", List.of("LISTEN")).isEmpty(),
            "with AI off the reader must not even be asked");
    }

    @Test void inertWhenThereIsNothingToSay() {
        assertTrue(saying("LISTEN confidence=99").read(null, List.of("LISTEN")).isEmpty(), "no words");
        assertTrue(saying("LISTEN confidence=99").read("   ", List.of("LISTEN")).isEmpty(), "blank words");
        assertTrue(saying("LISTEN confidence=99").read("listen", List.of()).isEmpty(), "nothing on offer");
        assertTrue(saying("LISTEN confidence=99").read("listen", null).isEmpty(), "no offer at all");
    }

    @Test void inertWhenTheModelFails() {
        IntentReader r = new IntentReader((m, s, u) -> Optional.empty(), enabledStub(), null);
        assertTrue(r.read("listen for running water", List.of("LISTEN")).isEmpty(), "never throws, never guesses");
    }

    /**
     * THE LOAD-BEARING PARSE. {@code Intent.valueOf} is one line downstream of this, so anything that is not an
     * offered act has to die here.
     */
    @Test void onlyAnActTheCallerOfferedSurvives() {
        assertEquals("LISTEN", IntentReader.sole("LISTEN confidence=90", ON_OFFER));
        assertEquals("LISTEN", IntentReader.sole("listen", ON_OFFER), "case-insensitive");
        assertEquals("TAKE_STOCK_OF_GEAR", IntentReader.sole("The act is TAKE_STOCK_OF_GEAR.", ON_OFFER),
            "an act named inside prose is still that act");
        assertEquals("LISTEN", IntentReader.sole("LISTEN, LISTEN, LISTEN", ON_OFFER), "de-duplicated to one");
        assertNull(IntentReader.sole("NONE", ON_OFFER), "NONE is not an act");
        assertNull(IntentReader.sole("FLY_TO_THE_MOON confidence=100", ON_OFFER),
            "an act the game does not own cannot be smuggled in at any confidence");
        assertNull(IntentReader.sole("AGGRESSION_WILDLIFE", ON_OFFER),
            "a REAL act that was not offered is refused too — the offer is the authority, not the enum");
        assertNull(IntentReader.sole("here is my reading of the words", ON_OFFER), "prose names nothing");
        assertNull(IntentReader.sole("", ON_OFFER));
        assertNull(IntentReader.sole(null, ON_OFFER));
    }

    @Test void aReplyThatNamesTwoActsHasNotReadTheWords() {
        assertNull(IntentReader.sole("LISTEN, OBSERVE", ON_OFFER),
            "the player asked for one thing; a reply that could not choose is thrown out whole");
        assertNull(IntentReader.sole("either SENSE_BODY or TAKE_STOCK_OF_GEAR confidence=95", ON_OFFER),
            "and a high confidence in an undecided reply is worth no more than a low one");
    }

    /**
     * THE BAR, and why it is higher than the procedure interpreter's forty. A composed process chain is checked
     * again by physics at the moment it runs, so a weak guess there costs a refusal; an act name is checked only
     * against its own prerequisites, so a weak guess here can succeed at the wrong thing.
     */
    @Test void aWeakReadingIsNotActedOn() {
        assertTrue(IntentReader.SURE_ENOUGH > ProcedureInterpreter.SURE_ENOUGH,
            "being wrong about an act costs more than being wrong about a chain");
        assertTrue(saying("LISTEN confidence=" + (IntentReader.SURE_ENOUGH - 1))
            .read("listen", List.of("LISTEN")).isEmpty(), "one under the bar is not acted on");
        assertFalse(saying("LISTEN confidence=" + IntentReader.SURE_ENOUGH)
            .read("listen", List.of("LISTEN")).isEmpty(), "and the bar itself is enough");
        // A reply that states no confidence at all is an even fifty (ProcedureInterpreter.confidence), which is
        // under this bar on purpose: a reader that will not say how sure it is does not get to move an action.
        assertTrue(saying("LISTEN").read("listen", List.of("LISTEN")).isEmpty(),
            "silence about confidence is not confidence");
    }

    @Test void aReadingCarriesTheConfidenceItWasGiven() {
        IntentReader.Reading reading = saying("OBSERVE confidence=88").read("look about", List.of("OBSERVE"));
        assertEquals("OBSERVE", reading.act());
        assertEquals(88, reading.confidence());
        assertFalse(reading.isEmpty());
        assertTrue(IntentReader.Reading.NOTHING.isEmpty());
        assertEquals(0, IntentReader.Reading.NOTHING.confidence());
    }

    /** The offer is normalised, so a caller that hands its vocabulary over in lower case is still served. */
    @Test void theOfferIsReadInEitherCase() {
        assertFalse(saying("LISTEN confidence=90").read("listen", List.of("listen")).isEmpty());
        assertEquals("LISTEN", saying("listen confidence=90").read("listen", List.of("listen")).act(),
            "and what comes back is the act's own name, ready for valueOf");
    }

    /** Recording a reading must never be the thing that breaks an action (#988). */
    @Test void theReceiptIsNeverLoadBearing() {
        IntentReader r = saying("LISTEN confidence=90");
        r.recordReading(null, "listen", new IntentReader.Reading("LISTEN", 90), java.time.Instant.EPOCH);
        r.recordReading(java.util.UUID.randomUUID(), "listen", null, java.time.Instant.EPOCH);
        r.recordReading(java.util.UUID.randomUUID(), "listen", IntentReader.Reading.NOTHING, java.time.Instant.EPOCH);
    }

    /**
     * EVERY CODE THIS WRITES IS ONE THE CONSTRAINT NAMES, checked at BUILD time and against the migrations.
     *
     * <p>The savepoint {@code recordReading} takes already means a bad row cannot cost the Chronicle the
     * action: it rolls back to the savepoint and the action's own work survives. So this is not that
     * guarantee — it is the one that makes the savepoint never have to fire for the commonest reason it could.
     *
     * <p>Worth having separately because the two failure modes are not alike. A rolled-back savepoint is
     * silent: the action succeeds, the receipt is simply missing, and a missing receipt is exactly the signal
     * this table exists to give — "the reader was never asked". A reason code the CHECK does not name would
     * therefore present as the deterministic game being untouched, which is the one lie the receipt must not be
     * able to tell. Caught here, it cannot reach a database at all.
     *
     * <p>Read out of V359, V372, V511 and V528 rather than restated, so widening the writer without widening the
     * constraint fails before anything runs.
     */
    @Test void everyCodeThisWritesIsOneTheConstraintNames() throws Exception {
        String migrations = Files.list(Path.of("src/main/resources/db/migration"))
            .filter(p -> p.getFileName().toString().matches("V(359|372|511|528)__.*\\.sql"))
            .sorted()
            .map(p -> { try { return Files.readString(p); } catch (Exception e) { throw new RuntimeException(e); } })
            .reduce("", (a, b) -> a + "\n" + b);
        assertTrue(migrations.contains("ai_procedure_receipt_reason_code_check"),
            "the reason-code constraint must be in the migrations this reads, or the check below is vacuous");

        // The last CHECK wins, because the migrations run in order and V511 drops and re-adds it.
        Matcher reasons = Pattern.compile("reason_code IN \\(([^)]*)\\)").matcher(migrations);
        String reasonList = null;
        while (reasons.find()) reasonList = reasons.group(1);
        assertNotNull(reasonList, "no reason_code CHECK found at all");
        for (String code : List.of("FILLED_A_VOID", "NO_READING", "MAKES_SOMETHING_ELSE"))
            assertTrue(reasonList.contains("'" + code + "'"),
                code + " is written by recordReading but the CHECK does not name it: " + reasonList);

        Matcher verdicts = Pattern.compile("verdict IN \\(([^)]*)\\)").matcher(migrations);
        String verdictList = null;
        while (verdicts.find()) verdictList = verdicts.group(1);
        assertNotNull(verdictList, "no verdict CHECK found at all");
        for (String v : List.of("ACCEPTED", "REJECTED"))
            assertTrue(verdictList.contains("'" + v + "'"),
                v + " is written by recordReading but the CHECK does not name it: " + verdictList);

    }

    /**
     * AND recordReading DOES NOT ASK FOR A TRANSACTION OF ITS OWN — the standing guard on the defect that
     * cost six hours of CI, kept because the reasoning behind it was reasonable and somebody will have it
     * again. The row is a note ABOUT a decision, so it looks like it belongs OUTSIDE the decision. It cannot
     * be. Anything this method writes carries a foreign key to the Chronicle row the caller is holding
     * {@code FOR UPDATE}, so a separate transaction's key check waits on that lock — and waits forever,
     * because the holder is suspended in the JVM where no deadlock detector can see it.
     *
     * <p>A savepoint is the answer, and a savepoint is the SAME transaction, which is why this guard reads the
     * propagation rather than the presence of the savepoint: {@code REQUIRED} is the thing that must not
     * change. It runs in the unit lane with no database, so the regression costs seconds instead of six hours
     * — which is the whole point, since the integration test that would catch it HANGS rather than fails.
     */
    @Test void theReceiptNeverAsksForATransactionOfItsOwn() throws Exception {
        var write = IntentReader.class.getMethod("recordReading",
            java.util.UUID.class, String.class, IntentReader.Reading.class, java.time.Instant.class);
        var tx = write.getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        var forbidden = java.util.EnumSet.of(
            org.springframework.transaction.annotation.Propagation.REQUIRES_NEW,
            org.springframework.transaction.annotation.Propagation.NESTED,
            org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED);
        // No annotation is correct and is what it has: it writes through the JdbcTemplate on whatever
        // transaction the caller already opened, and takes a SQL savepoint on that one. What must never come
        // back is a propagation that gives this write a transaction, or a connection, of its own.
        if (tx != null)
            assertFalse(forbidden.contains(tx.propagation()),
                "the receipt must share the action's transaction, but declares " + tx.propagation()
                + ". A separate transaction's foreign-key check waits on the FOR UPDATE that "
                + "ChronicleActionService.resolve holds on the Chronicle row, and waits forever: the holder is "
                + "suspended in the JVM, so no deadlock detector can see it. That cost six hours of CI once.");
        // #1125's overload writes the same row, for a reading the game refused, and is held to the same rule.
        var withFit = IntentReader.class.getMethod("recordReading",
            java.util.UUID.class, String.class, IntentReader.Reading.class, java.time.Instant.class, boolean.class);
        var txFit = withFit.getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        if (txFit != null)
            assertFalse(forbidden.contains(txFit.propagation()),
                "the refused-reading receipt must share the action's transaction too, but declares " + txFit.propagation());

        // And the savepoint is really there, because without it "a bad row cannot cost the action" is only
        // intended. Asserted on the source, since a savepoint is three SQL statements and not an annotation.
        String src = java.nio.file.Files.readString(
            java.nio.file.Path.of("src/main/java/com/devosphere/draugr/ai/IntentReader.java"));
        for (String sql : java.util.List.of(
                "SAVEPOINT intent_reading_receipt",
                "RELEASE SAVEPOINT intent_reading_receipt",
                "ROLLBACK TO SAVEPOINT intent_reading_receipt"))
            assertTrue(src.contains("execute(\"" + sql + "\")"),
                "the receipt must be written behind a savepoint, and this statement is missing: " + sql
                + ". Asked as the whole execute(...) argument on purpose: the bare name of the first is a "
                + "substring of the other two, so a looser check passes with the savepoint deleted.");
    }
}
