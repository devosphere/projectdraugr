package com.devosphere.draugr.action;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** #1166: how many sets a sentence asks for. Pure. */
class CountingSetsTest {

    private static int asked(String s) {
        return Math.max(1, ChronicleActionService.statedCountOf(s, ChronicleActionService.MOST_SETS_AT_ONCE, ChronicleActionService.TRAP_WORDS));
    }

    @Test
    void theNumberSaidIsTheNumberMeant() {
        assertEquals(3, asked("set 3 small-game snares"));
        assertEquals(3, asked("set three snares on the rabbit runs"));
        assertEquals(2, asked("build two deadfalls"));
        assertEquals(4, asked("dig 4 pit traps"));
        assertEquals(1, asked("set a snare"));
        assertEquals(1, asked("set snares"));
        assertEquals(12, asked("set 40 snares"), "a request is not a licence");
    }

    @Test
    void aNumberThatCountsSomethingElseIsNotTheCount() {
        assertEquals(1, asked("set a snare for 2 hours"));
        assertEquals(1, asked("set a snare baited with two berries"));
    }
}
