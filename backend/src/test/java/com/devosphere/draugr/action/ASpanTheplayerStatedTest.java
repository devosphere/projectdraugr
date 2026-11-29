package com.devosphere.draugr.action;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * #1008 — A SPAN THE PLAYER STATED, IN WORDS.
 *
 * <p>The duration pattern matched digits only, so "Sleep for two hours" carried no recognised duration and
 * fell through to the SLEEP card's default of EIGHT HOURS. A Chronicle who asked for two slept the night
 * through, past the fuel they had banked for, and woke hypothermic with Failing health.
 *
 * <p>A stated span that is silently quadrupled is worse than no parsing at all: the player had every reason
 * to think they had said it clearly, because they had.
 *
 * <p>This asks {@link ChronicleActionService#requestedMinutes} itself — the one reader {@code durationFor}
 * consults. A test that re-derives the arithmetic from the pattern is testing its own copy of the reader,
 * and would pass while the real one was wrong.
 */
class ASpanTheplayerStatedTest {

    private static Integer stated(String text) { return ChronicleActionService.requestedMinutes(text); }

    /** The sentence from the report. Two hours is two hours. */
    @Test void twoHoursIsTwoHours() {
        assertEquals(120, stated("Sleep on the raised bed platform for 2 hours."));
        assertEquals(120, stated("Sleep for two hours"));
        assertEquals(120, stated("sleep under the lean-to for two hours before dawn"));
    }

    @Test void everyWordItUnderstands() {
        assertEquals(60, stated("rest for one hour"));
        assertEquals(180, stated("sleep three hours"));
        assertEquals(480, stated("sleep eight hours"));
        assertEquals(720, stated("sleep twelve hours"));
        assertEquals(45, stated("tend the fire for forty-five minutes"));
        assertEquals(1440, stated("sleep twenty-four hours"), "and the longest word is read whole");
    }

    /**
     * THE TWO THAT ARE NOT NUMBER WORDS. "half an" is a fraction and "an" is an article standing in for one;
     * neither can live in the number-word map, and both are how people actually state a short span.
     */
    @Test void theWaysPeopleSayTheShortOnes() {
        assertEquals(30, stated("rest for half an hour"));
        assertEquals(60, stated("sleep for an hour"));
        assertEquals(60, stated("rest an hour by the fire"));
        assertEquals(20, stated("wait 20 minutes"));
    }

    /**
     * "half an" must win over the bare "an" sitting inside it, or `half an hour` is read as one hour — twice
     * what was asked, which is the shape of the defect this ticket is about.
     */
    @Test void halfAnHourIsNotAnHour() {
        assertEquals(30, stated("rest for half an hour"));
        assertEquals(60, stated("rest for an hour"));
    }

    /** Nothing stated is still nothing stated, so the activity card's own span stands. */
    @Test void silenceLeavesTheCardInCharge() {
        assertNull(stated("sleep"));
        assertNull(stated("go to sleep under cover"));
        assertNull(stated("wait a minute"), "a bare 'a' is not a count, and this card never read it as one");
    }

    /** Digits never stopped working, and must not start failing now. */
    @Test void digitsStillWork() {
        assertEquals(120, stated("sleep for 2 hours"));
        assertEquals(5, stated("wait 5 minutes"));
        assertEquals(1440, stated("sleep for 30 hours"), "and the day's cap still holds");
    }
}
