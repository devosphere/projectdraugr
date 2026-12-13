package com.devosphere.draugr.skill;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The shared performance curves (#1132), with no database: bounded, monotonic, front-loaded, never free, and
 * rounding that cannot be farmed. Read at the narration milestones and either side of them.
 */
class SkillCurveTest {

    static final double[] COMPETENCE = {0, 0.05, 0.12, 0.25, 0.45, 0.70, 0.95, 1.0};

    @Test
    void theShapeRunsFromNothingToEverythingAndNeverBack() {
        assertEquals(0.0, SkillCurve.shape(0), 1e-12);
        assertEquals(1.0, SkillCurve.shape(1), 1e-12);
        double last = -1;
        for (double c : COMPETENCE) {
            double s = SkillCurve.shape(c);
            assertTrue(s >= 0 && s <= 1, "bounded at " + c);
            assertTrue(s > last, "strictly rising at " + c);
            last = s;
        }
        // Front-loaded: the first stretch teaches more than the last stretch of the same length.
        assertTrue(SkillCurve.shape(0.25) - SkillCurve.shape(0) > SkillCurve.shape(1) - SkillCurve.shape(0.75));
        // Out-of-range and NaN competence are read as their nearest sane value, not propagated.
        assertEquals(0.0, SkillCurve.shape(-3), 1e-12);
        assertEquals(1.0, SkillCurve.shape(7), 1e-12);
        assertEquals(0.0, SkillCurve.shape(Double.NaN), 1e-12);
    }

    @Test
    void successRisesIntoTheHeadroomAndNeverReachesCertainty() {
        for (double baseline : new double[]{0, 0.3, 0.5, 0.9, 0.99}) {
            double last = -1;
            for (double c : COMPETENCE) {
                double p = SkillCurve.success(baseline, c, 0.40);
                assertTrue(p >= baseline, "never worse than a novice");
                assertTrue(p > last || c == 0, "rises with competence");
                assertTrue(p < 1.0 || baseline == 1.0, "never certain: " + baseline + " at " + c + " -> " + p);
                assertTrue(p <= baseline + 0.40 * (1 - baseline) + 1e-12, "never past the profile's headroom");
                last = p;
            }
        }
        assertEquals(0.5, SkillCurve.success(0.5, 0, 0.40), 1e-12, "a novice is the baseline");
        assertEquals(0.7, SkillCurve.success(0.5, 1, 0.40), 1e-12, "a master at 0.40 gains 40% of the headroom");
    }

    @Test
    void activeTimeShortensButIsNeverInstantOrBelowItsFloor() {
        for (int baseline : new int[]{1, 2, 3, 7, 15, 60, 240}) {
            int last = Integer.MAX_VALUE;
            for (double c : COMPETENCE) {
                int m = SkillCurve.activeMinutes(baseline, c, 0.70);
                assertTrue(m >= 1, "never instant");
                assertTrue(m >= Math.ceil(baseline * 0.70 - 1e-9), "never below the profile's floor: " + baseline + " at " + c);
                assertTrue(m <= baseline, "never longer than a novice");
                assertTrue(m <= last, "never longer for more skill");
                last = m;
            }
        }
        assertEquals(60, SkillCurve.activeMinutes(60, 0, 0.70));
        assertEquals(42, SkillCurve.activeMinutes(60, 1, 0.70));
        assertEquals(0, SkillCurve.activeMinutes(0, 1, 0.70), "passive or zero work gains no cost to discount");
    }

    @Test
    void energyAndLossFallToTheirFloorsAndNoFurther() {
        for (double c : COMPETENCE) {
            double e = SkillCurve.activeEnergy(10, c, 0.75);
            assertTrue(e <= 10 && e >= 7.5 - 1e-9, "energy within [floor, novice]: " + e);
            double kept = SkillCurve.lossKept(c, 0.40);
            assertTrue(kept <= 1 && kept >= 0.40 - 1e-9, "loss kept within [floor, all]: " + kept);
        }
        assertEquals(7.5, SkillCurve.activeEnergy(10, 1, 0.75), 1e-9);
        assertEquals(0.0, SkillCurve.activeEnergy(0, 1, 0.75), 1e-12, "no cost, no discount");
    }

    @Test
    void fractionalSavingsRoundFairlyAndTheSameActionRoundsTheSameWay() {
        UUID one = UUID.fromString("00000000-0000-0000-0000-000000000001");
        assertEquals(SkillCurve.wholeUnits(2.4, one, "WASTE"), SkillCurve.wholeUnits(2.4, one, "WASTE"),
            "an idempotent replay draws the same");
        assertEquals(0, SkillCurve.wholeUnits(0, one, "WASTE"));
        assertEquals(3, SkillCurve.wholeUnits(3.0, one, "WASTE"), "a whole amount is never rounded");

        // Over many actions the expectation is kept: no rounding exploit by splitting work into small acts.
        java.util.Random r = new java.util.Random(1132);
        int n = 20000;
        long total = 0;
        for (int i = 0; i < n; i++) {
            int units = SkillCurve.wholeUnits(0.3, new UUID(r.nextLong(), r.nextLong()), "WASTE");
            assertTrue(units == 0 || units == 1, "0.3 is never more than one unit");
            total += units;
        }
        assertEquals(0.3, total / (double) n, 0.015, "the fraction is kept on average");
    }
}
