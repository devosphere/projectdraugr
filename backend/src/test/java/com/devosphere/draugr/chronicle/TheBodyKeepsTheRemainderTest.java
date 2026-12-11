package com.devosphere.draugr.chronicle;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #997 / #998 — A BODY DOES NOT FORGET THE HALF-HOUR.
 *
 * <p>starvation, reserves and nutrition drift by hundredths of a point an hour, and the tick rounded each
 * of them at the end of every update with nothing carrying the remainder. The arithmetic therefore depended
 * on how the player happened to cut their play into actions, which is not a fact about the body:
 *
 * <pre>
 *   starvation 16, ideally fed — the mend is 0.0974 points an hour
 *     one 16-hour update   round(16 - 1.559) = 14
 *     four 4-hour updates  round(16 - 0.390) = 16, four times over   NOTHING
 * </pre>
 *
 * <p>These are pure arithmetic over {@link ChroniclePhysiologyService#integrate}, so they run here rather
 * than needing a database: the property under test is that the integral of a rate over a span does not
 * depend on where the span is cut.
 */
class TheBodyKeepsTheRemainderTest {

    /** Drive a delta-per-hour over `totalHours`, cut into `pieces` equal updates. */
    private static int after(int start, double perHour, double totalHours, int pieces) {
        int value = start;
        double carry = 0;
        for (int i = 0; i < pieces; i++) {
            ChroniclePhysiologyService.Carried step =
                ChroniclePhysiologyService.integrate(value, carry, perHour * (totalHours / pieces), 0, 100);
            value = step.value();
            carry = step.carry();
        }
        return value;
    }

    /**
     * THE HEADLINE. Sixteen hours of mending is sixteen hours of mending, whether the player spent it in one
     * action or in a hundred and ninety-two five-minute ones.
     */
    @Test void theSameElapsedTimeMendsTheSameAmountHoweverItIsCutUp() {
        double mendPerHour = -0.11 * (1.0 - 16 / 140.0);     // the #960 rate at starvation 16

        int oneLongAction = after(16, mendPerHour, 16, 1);
        int fourHourActions = after(16, mendPerHour, 16, 4);
        int fiveMinuteActions = after(16, mendPerHour, 16, 192);

        assertEquals(14, oneLongAction, "one sixteen-hour update mends two points");
        assertEquals(oneLongAction, fourHourActions,
            "and four four-hour updates must mend the same, not nothing: " + fourHourActions);
        assertEquals(oneLongAction, fiveMinuteActions,
            "and so must a hundred and ninety-two five-minute ones: " + fiveMinuteActions);
    }

    /**
     * #998's arithmetic, which was the starker of the two: the best diet in the world drifts at 0.09/hour,
     * so every four-hour update earned 0.36 and threw all of it away.
     */
    @Test void nutritionClimbsOnShortActionsToo() {
        int oneLongAction = after(70, 0.09, 16, 1);
        int fourHourActions = after(70, 0.09, 16, 4);

        assertEquals(71, oneLongAction);
        assertEquals(oneLongAction, fourHourActions,
            "four four-hour updates on the same diet must reach the same place: " + fourHourActions);
    }

    /** And the cost of simply being alive, which short actions used to round away entirely. */
    @Test void theStoreIsSpentByShortActionsAsWellAsLongOnes() {
        // basal is 0.85 reserve points an hour; a five-minute act costs 0.0708.
        int oneHour = after(60, -0.85, 1, 1);
        int twelveFiveMinuteActs = after(60, -0.85, 1, 12);

        assertEquals(59, oneHour);
        assertEquals(oneHour, twelveFiveMinuteActs,
            "twelve five-minute acts cost what the hour costs: " + twelveFiveMinuteActs);
    }

    /** A carry is the part below the whole number, so it is always in [0, 1) and never negative. */
    @Test void theCarryIsAlwaysAFraction() {
        for (double delta : new double[]{ -3.7, -0.9, -0.01, 0, 0.01, 0.9, 3.7 })
            for (int start : new int[]{ 0, 1, 50, 99, 100 }) {
                ChroniclePhysiologyService.Carried c =
                    ChroniclePhysiologyService.integrate(start, 0, delta, 0, 100);
                assertTrue(c.carry() >= 0 && c.carry() < 1,
                    "carry out of range for " + start + " + " + delta + ": " + c.carry());
                assertTrue(c.value() >= 0 && c.value() <= 100, "value out of range: " + c.value());
            }
    }

    /**
     * AND A BOUND DROPS IT. A body pinned at nought is not quietly accruing credit toward minus one, which
     * would make the next real rise arrive late.
     */
    @Test void aBoundedValueCarriesNothing() {
        ChroniclePhysiologyService.Carried floored =
            ChroniclePhysiologyService.integrate(0, 0.9, -5, 0, 100);
        assertEquals(0, floored.value());
        assertEquals(0, floored.carry(), "nothing is carried below the floor");

        ChroniclePhysiologyService.Carried ceilinged =
            ChroniclePhysiologyService.integrate(100, 0.9, 5, 0, 100);
        assertEquals(100, ceilinged.value());
        assertEquals(0, ceilinged.carry(), "nor above the ceiling");
    }

    /** The fix must not make a long action lurch: one update still moves exactly what the rate says. */
    @Test void aSingleLongUpdateIsUnchanged() {
        assertEquals(14, after(16, -0.0974285714, 16, 1),
            "the sixteen-hour answer is the one the model always meant");
    }
}
