package com.devosphere.draugr.chronicle;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1164: how far food carries a body is the tick's own sum, never a copy of it. The look-over read a
 * hard-coded 110 x 20.4 = 2,244 kcal day long after basal upkeep became 0.65 points an hour. Pure.
 */
class DaysOfLivingTest {

    /** A day at rest, from the constants the tick charges -- whatever they are when this runs. */
    private static double aDayAtRestKcal() { return 24 * BASAL_POINTS * ChroniclePhysiologyService.KCAL_PER_RESERVE_POINT; }
    private static final double BASAL_POINTS = ChroniclePhysiologyService.BASAL_POINTS_PER_HOUR;

    @Test
    void aWellFedBodyAtRestIsKeptADayByADaysUpkeep() {
        assertEquals(1.0, ChroniclePhysiologyService.daysOfLivingIn(aDayAtRestKcal(), 100, 0), 1e-9,
            "a day's basal upkeep, taken up whole, is one day -- read from the constants, so a recalibration moves both");
        assertEquals(1716.0, aDayAtRestKcal(), 1e-9, "and that day is the 1,716 kcal #1049 calibrated, not the old 2,244");
    }

    @Test
    void aPoorlyNourishedGutAndAFeverEachMakeItGoLessFar() {
        double well = ChroniclePhysiologyService.daysOfLivingIn(1000, 100, 0);
        double thin = ChroniclePhysiologyService.daysOfLivingIn(1000, 66, 0);
        double feverish = ChroniclePhysiologyService.daysOfLivingIn(1000, 100, 68);
        assertEquals(well * ChroniclePhysiologyService.assimilationWorth(66), thin, 1e-9, "the gut takes up what the tick says it does");
        assertEquals(well * BASAL_POINTS / (BASAL_POINTS + ChroniclePhysiologyService.feverPointsPerHour(68)), feverish, 1e-9,
            "and the fever costs what the tick charges for it");
        assertTrue(feverish < well && thin < well);
        assertEquals(well, ChroniclePhysiologyService.daysOfLivingIn(1000, 100, 35), 1e-9, "no fever, no extra cost");
    }
}
