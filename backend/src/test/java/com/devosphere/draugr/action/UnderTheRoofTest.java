package com.devosphere.draugr.action;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** #1172: whether an act's span is spent under a shelter's roof, where its smoke is. No database. */
class UnderTheRoofTest {

    @Test void theLiveRestWasOutdoors() {
        assertFalse(ChronicleActionService.underTheRoof("REST", "rest outdoors beside the fire for 1 hour in the fresh air."));
        assertFalse(ChronicleActionService.underTheRoof("SLEEP", "sleep outside under the stars"));
        assertFalse(ChronicleActionService.underTheRoof("EAT", "eat my meal in the open air"));
    }

    @Test void lyingUpAndKeepingYourselfAreDoneWhereYouLive() {
        for (String act : new String[]{"SLEEP", "REST", "SHELTER_BODY", "WARM_BODY", "DRY_BODY", "EAT", "DRINK", "TREAT_WOUND"})
            assertTrue(ChronicleActionService.underTheRoof(act, "do it"), act);
        assertTrue(ChronicleActionService.underTheRoof("REST", "rest by the hearth in the hut"));
        assertTrue(ChronicleActionService.underTheRoof("WARM_BODY", "warm myself beside the fire"), "a hearth inside is a fire too");
    }

    @Test void workAndTravelAreDoneInTheOpen() {
        for (String act : new String[]{"GATHER_WOOD", "TRAVEL", "CONFRONT_WILDLIFE", "SET_TRAP", "UNKNOWN"})
            assertFalse(ChronicleActionService.underTheRoof(act, "do it"), act);
    }
}
