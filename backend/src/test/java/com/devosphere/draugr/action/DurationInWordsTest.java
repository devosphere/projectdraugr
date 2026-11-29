package com.devosphere.draugr.action;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * A duration written in words is still a duration (#1008). Live: {@code sleep for two hours inside the debris hut}
 * slept 480 minutes (the SLEEP card's default) while {@code sleep for 2 hours} slept 120, and the extra six hours
 * ran the banked fire out and left the Chronicle hypothermic.
 */
class DurationInWordsTest {

    @Test
    void theLiveSentenceSleepsTheTwoHoursItAskedFor() {
        assertEquals(120, ChronicleActionService.requestedMinutes("sleep for two hours inside the debris hut"));
    }

    @Test
    void wordsAndDigitsAgree() {
        assertEquals(ChronicleActionService.requestedMinutes("sleep for 2 hours"),
            ChronicleActionService.requestedMinutes("sleep for two hours"));
        assertEquals(180, ChronicleActionService.requestedMinutes("Rest For Three Hours"));
        assertEquals(20, ChronicleActionService.requestedMinutes("wait twenty minutes"));
        assertEquals(45, ChronicleActionService.requestedMinutes("rest for forty-five minutes"));
        assertEquals(24 * 60, ChronicleActionService.requestedMinutes("sleep for twenty-four hours"));
        assertEquals(21 * 60, ChronicleActionService.requestedMinutes("sleep twenty-one hours"));
    }

    @Test
    void theSpanIsStillClampedToADay() {
        assertEquals(24 * 60, ChronicleActionService.requestedMinutes("sleep for ninety hours"));
    }

    @Test
    void aSentenceNamingNoSpanLeavesItToTheCard() {
        assertNull(ChronicleActionService.requestedMinutes("sleep inside the debris hut"));
        assertNull(ChronicleActionService.requestedMinutes("wait a minute"));
        assertNull(ChronicleActionService.requestedMinutes("gather two stones"));
        assertNull(ChronicleActionService.requestedMinutes("someone hours"));
    }
}
