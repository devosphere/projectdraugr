package com.devosphere.draugr.chronicle;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A FEVER CAN BE FED (#1162), as arithmetic over the tick's own constants. No database.
 *
 * <p>Chronicle 60's measured interval: a full stomach of cooked meat (1193 ml, 1751 kcal) emptying at about 80 ml an
 * hour, nutrition 66, illness 68. The old flat fever made that body's upkeep 121 kcal an hour against about 99
 * taken up, so it could not rebuild at rest and therefore could not mend. Held here: the same body now covers a
 * fever at rest; a grave fever still outruns that diet; a poorly nourished body still falls short; and a healthy
 * body's surplus is what it was.
 */
class AFeverCanBeFedTest {

    private static final double MEAT_KCAL_PER_ML = 1751 / 1193.0;
    private static final double MEAT_MEAL_ML_PER_HOUR = 80;

    /** kcal an hour the body takes up from this stomach, at this nutrition. */
    private static double takenUp(int nutrition) {
        return MEAT_MEAL_ML_PER_HOUR * MEAT_KCAL_PER_ML * ChroniclePhysiologyService.assimilationWorth(nutrition);
    }

    /** kcal an hour a body at rest, warm, spends at this illness. */
    private static double spentAtRest(int illness) {
        return (ChroniclePhysiologyService.BASAL_POINTS_PER_HOUR + ChroniclePhysiologyService.feverPointsPerHour(illness))
            * ChroniclePhysiologyService.KCAL_PER_RESERVE_POINT;
    }

    @Test
    void theFeverIsGradedFromNothingToItsWorst() {
        assertEquals(0, ChroniclePhysiologyService.feverPointsPerHour(0));
        assertEquals(0, ChroniclePhysiologyService.feverPointsPerHour(35), "the threshold is unchanged");
        assertEquals(ChroniclePhysiologyService.FEVER_POINTS_PER_HOUR_AT_WORST, ChroniclePhysiologyService.feverPointsPerHour(100), 1e-9);
        double last = 0;
        for (int i = 36; i <= 100; i++) {
            double f = ChroniclePhysiologyService.feverPointsPerHour(i);
            assertTrue(f > last, "a worse illness costs more: " + i);
            last = f;
        }
        assertTrue(ChroniclePhysiologyService.feverPointsPerHour(36) < 0.01, "and there is no step at the threshold");
    }

    @Test
    void theLiveBodyCoversItsFeverAtRestAndHasSomethingToRebuildWith() {
        double in = takenUp(66), out = spentAtRest(68);
        assertTrue(in > 95 && in < 105, "the measured uptake, about 99 kcal an hour: " + in);
        assertTrue(in - out > 5, () -> "a full stomach of cooked meat covers a fever at 68, at rest: " + in + " vs " + out);
        assertTrue(in - out < 25, () -> "and the margin is slow rebuilding, not a cure: " + (in - out));
    }

    @Test
    void aGraveFeverStillOutrunsThatDietAndAPoorGutStillFallsShort() {
        assertTrue(takenUp(66) < spentAtRest(95), () -> "a grave fever outruns a stomach of meat: " + takenUp(66) + " vs " + spentAtRest(95));
        assertTrue(takenUp(15) < spentAtRest(68), () -> "a body nourished at 15 cannot carry a fever at 68 on meat alone: "
            + takenUp(15) + " vs " + spentAtRest(68));
    }

    @Test
    void aHealthyBodyIsUntouched() {
        assertEquals(ChroniclePhysiologyService.BASAL_POINTS_PER_HOUR * ChroniclePhysiologyService.KCAL_PER_RESERVE_POINT,
            spentAtRest(20), 1e-9, "no fever below the threshold, so the #1049 calibration stands");
    }
}
