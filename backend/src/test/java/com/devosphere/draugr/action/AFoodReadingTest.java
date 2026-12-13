package com.devosphere.draugr.action;

import com.devosphere.draugr.chronicle.ChroniclePhysiologyService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** #1164: the words a look at food uses, and when they are qualified. Pure. */
class AFoodReadingTest {

    @Test
    void theBandsMeanWhatTheySay() {
        assertEquals("There is a full day of living in it, at rest.", ExaminationService.howFarItCarries(0.9));
        assertEquals("There is most of a day of living in it, at rest.", ExaminationService.howFarItCarries(0.6));
        assertTrue(ExaminationService.howFarItCarries(0.599).contains("not most of one"), "below six tenths is not most of a day");
        assertTrue(ExaminationService.howFarItCarries(0.35).contains("not most of one"));
        assertEquals("It carries you a few hours.", ExaminationService.howFarItCarries(0.349),
            "a third of a day is a few hours -- it was 'most of a day's strength'");
        assertEquals("There is little in it to live on.", ExaminationService.howFarItCarries(0.02));
        assertEquals("There is next to nothing in it to live on.", ExaminationService.howFarItCarries(0.019));
        for (double d = 0; d < 1.5; d += 0.01)
            assertFalse(ExaminationService.howFarItCarries(d).contains("strength"));
    }

    @Test
    void theLiveMealIsNotMostOfADayForTheBodyThatAskedOrForAWellOne() {
        // Raw game meat, one unit: 650 g at 140 kcal/100 g. Chronicle 60 was at nutrition 66 and illness 68.
        double sick = ChroniclePhysiologyService.daysOfLivingIn(910, 66, 68);
        double well = ChroniclePhysiologyService.daysOfLivingIn(910, 100, 0);
        assertFalse(ExaminationService.howFarItCarries(sick).contains("most of a day"), ExaminationService.howFarItCarries(sick));
        assertFalse(ExaminationService.howFarItCarries(well).contains("most of a day"), ExaminationService.howFarItCarries(well));
    }

    @Test
    void aSickOrColdBodyIsToldWhyItGoesLessFar() {
        assertEquals("", ExaminationService.qualified(0.5, 0, 100, false), "a well body at rest is told the band and nothing more");
        assertTrue(ExaminationService.qualified(0.5, 68, 100, false).contains("fever"));
        assertTrue(ExaminationService.qualified(0.5, 0, 40, false).contains("poorly fed"));
        assertTrue(ExaminationService.qualified(0.5, 68, 40, false).contains("fever on you and your body poorly fed"));
        assertTrue(ExaminationService.qualified(0.5, 0, 100, true).contains("cold"));
        assertEquals("", ExaminationService.qualified(0.5, 30, 95, false), "a mild ailment and a decent gut change nothing worth saying");
    }

    @Test
    void foodIsGradedAsFoodNotAsWorkmanship() {
        for (String g : new String[]{"FINE", "SOUND", "POOR", "DEFECTIVE", null})
            assertFalse(ExaminationService.foodGradeLine(g).toLowerCase().contains("workmanship")
                || ExaminationService.foodGradeLine(g).toLowerCase().contains("making"), String.valueOf(g));
    }
}
