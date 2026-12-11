package com.devosphere.draugr.action;

import com.devosphere.draugr.chronicle.ChroniclePhysiologyService;
import com.devosphere.draugr.chronicle.ChroniclePhysiologyService.RestUnspent;
import org.junit.jupiter.api.Test;

import static com.devosphere.draugr.chronicle.ChroniclePhysiologyService.whatTheNightCouldNotGive;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A NIGHT NAMES WHAT IT COULD NOT GIVE (#1126).
 *
 * <p>Chronicle 60 hunted twice, cooked and ate both, read Full, slept six hours under cover, woke
 * measurably less tired — Exhausted to Fatigued — and was told: "There is nothing in the body to mend with:
 * sleep cannot stand in for a meal, and no bed will make it." The recovery was real and was denied, and the
 * advice was to eat, which was the one thing that body had already done.
 *
 * <p>The cause was one boolean standing for three ceilings. These are the five cases the ticket asked for,
 * and none of them needs a database: the ceiling arithmetic is a pure static.
 */
class ANightNamesWhatItCouldNotGiveTest {

    /** The reporter's own numbers, read off the save immediately after the sleep. */
    private static final double CHRONICLE_60_RESERVES = 33;
    private static final double CHRONICLE_60_STOMACH_KCAL = 751;

    @Test
    void theReportedNightWasDigestion_notAnEmptyBody() {
        // 20 + round(33 * 0.8) = 46, which is exactly the energy_level that save woke at. The stores bound
        // it, and the stores were low because dinner had not finished becoming stores.
        RestUnspent why = whatTheNightCouldNotGive(16, 72, CHRONICLE_60_RESERVES, 0, CHRONICLE_60_STOMACH_KCAL);
        assertEquals(RestUnspent.STILL_DIGESTING, why);

        String told = ChronicleActionService.sleepNarration(true, true, false, "6 hours", why, true, "Comfortable");
        assertFalse(told.contains("nothing in the body to mend with"),
            () -> "the body had 751 kcal in it: " + told);
        assertTrue(told.contains("not yet of you") || told.contains("still in your stomach"),
            () -> "say what is actually true of it: " + told);
        assertTrue(told.contains("some of the tiredness lifted"),
            () -> "the recovery was real and must be reported: " + told);
        assertFalse(told.toLowerCase().contains("stand in for a meal"),
            () -> "do not advise a meal to a body that has just eaten: " + told);
    }

    @Test
    void anEmptyBodyIsStillToldSo() {
        // The sentence was not wrong; it was being said in the wrong place. Where it IS true it survives
        // word for word, because #999 wrote it for exactly this body.
        RestUnspent why = whatTheNightCouldNotGive(0, 72, 0, 0, 0);
        assertEquals(RestUnspent.STORES_EMPTY, why);

        String told = ChronicleActionService.sleepNarration(true, true, true, "6 hours", why, false, "Comfortable");
        assertTrue(told.contains("nothing in the body to mend with"), () -> told);
        assertTrue(told.contains("sleep cannot stand in for a meal"), () -> told);
        assertTrue(told.contains("the tiredness is still in you"),
            () -> "and this one really did give nothing: " + told);
        // BYTE FOR BYTE what #999 shipped. Where the old sentence was true it is not merely preserved in
        // spirit: a Chronicle with an empty store reads exactly the words it read before.
        assertEquals("You lie down under cover, up off the cold ground, and sleep for 6 hours."
            + " You wake, and the tiredness is still in you. There is nothing in the body to mend with:"
            + " sleep cannot stand in for a meal, and no bed will make it.", told);
    }

    @Test
    void aWellFedNightThatSimplyRanOutOfRoomIsNotHunger() {
        // 99 to 100 on a sound store: the gain falls short of what was asked because there is nowhere left
        // for it to go. The old boolean called this hunger. It is the opposite of hunger.
        RestUnspent why = whatTheNightCouldNotGive(1, 72, 100, 0, 0);
        assertEquals(RestUnspent.ALREADY_RESTED, why);
        assertFalse(new ChroniclePhysiologyService.Slept(true, true, 37.0, why, 1).heldBackByHunger(),
            "a body at a hundred was not held back by hunger");

        String told = ChronicleActionService.sleepNarration(true, true, true, "6 hours", why, true, "Comfortable");
        assertFalse(told.contains("nothing in the body to mend with"), () -> told);
        assertTrue(told.contains("deep tiredness gone out of your limbs"),
            () -> "a body that woke as rested as a body gets reads as rested: " + told);
    }

    @Test
    void starvationHasItsOwnCeilingAndItsOwnSentence() {
        // Past 60 the ceiling is 35 whatever the stores say, so the reason must be starvation even when
        // there is food in the stomach: a body this far down is not short of dinner, it is short of time.
        RestUnspent why = whatTheNightCouldNotGive(2, 72, 90, 75, 400);
        assertEquals(RestUnspent.STARVING, why);

        String told = ChronicleActionService.sleepNarration(true, false, false, "6 hours", why, true, "Comfortable");
        assertTrue(told.contains("starvation"), () -> told);
        assertFalse(told.contains("nothing in the body to mend with"), () -> told);
    }

    @Test
    void aNightThatPaidInFullSaysNothingAboutCeilings() {
        assertEquals(RestUnspent.NOTHING_HELD_IT_BACK, whatTheNightCouldNotGive(72, 72, 80, 0, 0));
        assertEquals(RestUnspent.NOTHING_HELD_IT_BACK, whatTheNightCouldNotGive(90, 72, 10, 90, 0),
            "a gain at or past what was asked is not short, whatever the body is like");

        String told = ChronicleActionService.sleepNarration(true, true, true, "8 hours",
            RestUnspent.NOTHING_HELD_IT_BACK, true, "Comfortable");
        assertTrue(told.contains("deep tiredness gone out of your limbs"), () -> told);
        assertFalse(told.contains("nothing in the body"), () -> told);
    }

    @Test
    void everyShortNightReportsTheRestThatTookAndNoneOfThemContradictsItself() {
        for (RestUnspent why : new RestUnspent[] {
                 RestUnspent.STILL_DIGESTING, RestUnspent.STORES_EMPTY, RestUnspent.STARVING }) {
            String gaveSome = ChronicleActionService.sleepNarration(true, true, true, "6 hours", why, true, "Comfortable");
            String gaveNone = ChronicleActionService.sleepNarration(true, true, true, "6 hours", why, false, "Comfortable");
            assertTrue(gaveSome.contains("some of the tiredness lifted"), () -> why + ": " + gaveSome);
            assertTrue(gaveNone.contains("the tiredness is still in you"), () -> why + ": " + gaveNone);
            assertFalse(gaveSome.contains("deep tiredness gone out of your limbs"),
                () -> "a short night must not also claim a full one: " + gaveSome);
            // #1019 still holds: a cold body is told so whatever the ceiling was.
            String cold = ChronicleActionService.sleepNarration(true, true, true, "6 hours", why, true, "Hypothermic");
            assertTrue(cold.contains("get to heat"), () -> why + " lost the cold warning: " + cold);
        }
    }
}
