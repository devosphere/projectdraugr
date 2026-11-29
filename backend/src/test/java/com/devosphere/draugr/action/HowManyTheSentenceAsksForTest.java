package com.devosphere.draugr.action;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * #992 / #989 — HOW MANY THE SENTENCE ASKED FOR.
 *
 * <p>Nothing read this before. "Add 2 lengths of wood to the fire" put ONE branch on and said so in the
 * singular, and the fire check afterwards reported the fuel of one. A player who states a number and is
 * silently given one has been overruled without being told.
 */
class HowManyTheSentenceAsksForTest {

    private static int asked(String text) { return ChronicleActionService.howManyAsked(text, 8); }

    @Test void readsADigit() {
        assertEquals(2, asked("Add 2 lengths of wood to the fire"));
        assertEquals(4, asked("Gather 4 fallen dry branches from the immediate surroundings"));
        assertEquals(3, asked("gather 3 loose field stones from the ground"));
    }

    @Test void readsANumberWrittenOut() {
        assertEquals(2, asked("add two lengths of wood to the fire"));
        assertEquals(6, asked("Gather six dry branches"));
    }

    @Test void oneWhenTheSentenceSaysNoNumber() {
        assertEquals(1, asked("feed the fire"));
        assertEquals(1, asked("gather dry branches"));
        assertEquals(1, asked(null));
    }

    /**
     * A MEASUREMENT IS NOT A COUNT. "Sleep for 2 hours" says how long, not how many, and reading it as a
     * quantity is how a duration becomes a shopping list.
     */
    @Test void aDurationIsNotAQuantity() {
        assertEquals(1, asked("Sleep on the raised bed platform for 2 hours."));
        assertEquals(1, asked("rest for 30 minutes"));
        assertEquals(1, asked("walk 3 paces north"));
    }

    /** A request is not a licence: the cap is what the act can actually do. */
    @Test void theCapHolds() {
        assertEquals(8, asked("add 40 lengths of wood to the fire"));
        assertEquals(2, ChronicleActionService.howManyAsked("gather 9 stones", 2));
    }
}
