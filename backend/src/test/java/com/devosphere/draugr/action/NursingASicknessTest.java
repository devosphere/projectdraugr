package com.devosphere.draugr.action;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** #1171: what nursing a sickness can honestly say, from the body's own figures. No database. */
class NursingASicknessTest {

    private static String said(int illness, int trend, int hygiene, int wetness, double core, int injury, boolean dosed) {
        return ChronicleActionService.whatNursingASicknessFinds(illness, trend, hygiene, wetness, core, injury, dosed);
    }

    @Test void nothingToDoseWithIsSaidAndNoCureIsPretended() {
        String s = said(96, 0, 80, 0, 37.0, 57, false);
        assertTrue(s.contains("nothing steeped or ready that treats a fever"), s);
        assertTrue(s.contains("warm, dry, clean, fed and watered"), s);
        assertFalse(s.contains("feeding it is"), "strain under sixty feeds nothing: " + s);
    }

    @Test void whatFeedsTheSicknessIsNamed() {
        String s = said(70, 2, 5, 85, 35.2, 65, false);
        assertTrue(s.contains("the filth on you"), s);
        assertTrue(s.contains("sodden, chilled clothes"), s);
        assertTrue(s.contains("the hurt in you that has not closed"), s);
    }

    @Test void anInfusionSoothesButDoesNotBreakIt() {
        String s = said(60, -1, 80, 0, 37.0, 0, true);
        assertTrue(s.contains("does not break the fever"), s);
        assertTrue(s.contains("It is easing"), s);
    }

    @Test void noFeverNoNursing() {
        assertTrue(said(5, 0, 80, 0, 37.0, 0, false).contains("do not find it"));
    }
}
