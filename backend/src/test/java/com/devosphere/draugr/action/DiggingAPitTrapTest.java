package com.devosphere.draugr.action;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** #1165: digging a pit to catch with is building a pit trap. Pure. */
class DiggingAPitTrapTest {

    @Test
    void diggingAPitToCatchWith() {
        for (String s : new String[]{
                "dig a small-game pit trap",
                "dig a pit trap",
                "excavate a pit trap by the run",
                "dig a pitfall on the game trail",
                "dig a trap pit",
                "dig a pit to trap the boar",
                "sink a game pit across the path"})
            assertTrue(ChronicleActionService.diggingAPitTrap(s), s);
    }

    @Test
    void notTheseThings() {
        for (String s : new String[]{
                "dig for roots",
                "dig a latrine pit",
                "dig clay from the bank",
                "dig the bed over",
                "set a snare on the rabbit run",
                "check the pit trap",
                "build a pit trap"})                    // building, already SET_TRAP by its own rule
            assertFalse(ChronicleActionService.diggingAPitTrap(s), s);
    }
}
