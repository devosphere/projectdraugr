package com.devosphere.draugr.action;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** #1163: whether a sentence asks to let a catch go. Pure. */
class LettingACatchGoTest {

    @Test
    void releasingWhatATrapHolds() {
        for (String s : new String[]{
                "release the harpy from the snare without harming it.",
                "free the fox from the cage",
                "let the rabbit go from the net",
                "let it go from the trap",
                "set the hare free from the snare",
                "untangle the bird from the net",
                "please release what is in the pit trap"})
            assertTrue(ChronicleActionService.lettingACatchGo(s), s);
    }

    @Test
    void notTheseThings() {
        for (String s : new String[]{
                "set a snare on the rabbit run",       // snaring
                "check the snare",                     // looking
                "empty the snare",                     // taking the catch
                "release the snare",                   // the set itself, not what it holds
                "release the wolf",                    // a tamed animal; no trap in view
                "free my hands"})                      // nothing caught at all
            assertFalse(ChronicleActionService.lettingACatchGo(s), s);
    }
}
