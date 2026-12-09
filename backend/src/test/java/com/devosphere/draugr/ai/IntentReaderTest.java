package com.devosphere.draugr.ai;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
}
