package com.devosphere.draugr.chronicle;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1081 — NO AMOUNT OF CLOTHING KEPT A BODY WARM.
 *
 * <p>A body's own heat was a pull TOWARD 37 C, proportional to how far below it the body already was:
 *
 * <pre>exposure += (37.0 - core) * Math.min(.40, hours * .07) * metabolicVigour;</pre>
 *
 * <p>A term of that shape <b>cannot hold 37 C against any drain at all.</b> The resting equilibrium is a
 * weighted average of the air and 37, so it is strictly below 37 whenever the air is — and the warmest outfit
 * the catalogue can assemble settled into Severe Hypothermia outdoors in winter:
 *
 * <pre>
 *   naked, fed, 20 C air                 30.8 C
 *   naked, fed, 0 C air                  23.5 C
 *   best-clothed (the 80% cap), 0 C      33.2 C
 *   a well-fed fire, 0 C                 36.3 C
 * </pre>
 *
 * <p>Only a permanently burning fire kept a body alive, and no amount of clothing did. #1067's own fix is
 * what exposed it: the old {@code Math.min(.40, hours * .07)} ceiling meant the equilibrium was never
 * actually reached, so the bodies never arrived where the model always said they belonged.
 *
 * <p><b>The body defends its set point now, up to a limit.</b> It makes all the heat it can below 37 and
 * sheds all it can above, so clothing, fire, shelter, wind, wet and metabolic vigour decide WHETHER it holds
 * 37 rather than nudging an average it can never reach. Still first-order, so it still composes under any
 * slicing of a span, which #1067 requires.
 *
 * <p>Pure arithmetic; no database and no world.
 */
class TheBodyDefendsItsOwnHeatTest {

    /** Nothing worn: the environment carries its full coefficient. */
    private static final double NAKED = 1.0;
    /** The warmest the catalogue can assemble, which is the 80% insulation cap: retained = 1 - 0.80. */
    private static final double BEST_CLOTHED = 0.20;

    private static double after(double core, double hours, double ambient, double wind,
                                double retained, double vigour, double fire) {
        return ChroniclePhysiologyService.coreAfter(core, hours, ambient, wind, retained, 1.0, vigour, fire);
    }

    /** What the pre-#1081 term settled on: a weighted average of the air and 37, written out. */
    private static double theOldRestingPoint(double ambient, double retained, double vigour) {
        double kEnv = .04 * retained, kBody = .07 * vigour;
        return (kEnv * ambient + kBody * 37.0) / (kEnv + kBody);
    }

    /**
     * THE DEFECT, STATED AS ARITHMETIC. Not a number this test chose — the shape of the old term makes it
     * true for every air temperature below 37, which is why no amount of clothing could ever have been enough.
     */
    @Test void theOldTermCouldNotHoldThirtySevenAgainstAnyAirAtAll() {
        for (double ambient : new double[] { 0, 5, 10, 15, 20, 25, 30, 36 })
            for (double retained : new double[] { NAKED, 0.5, BEST_CLOTHED, 0.05 })
                assertTrue(theOldRestingPoint(ambient, retained, 1.0) < 37.0,
                    () -> "the old resting point in " + ambient + "C air at retained=" + retained + " was "
                        + theOldRestingPoint(ambient, retained, 1.0) + ", and no clothing could reach 37");
        // And the two figures the ticket was filed on.
        assertEquals(30.8, theOldRestingPoint(20, NAKED, 1.0), 0.1, "naked at 20C settled at 30.8");
        assertEquals(33.2, theOldRestingPoint(0, BEST_CLOTHED, 1.0), 0.1,
            "and the warmest outfit in the catalogue settled into Severe Hypothermia at 0C");
    }

    /** A fed body with nothing on holds its set point in mild air, which is simply what a body does. */
    @Test void aFedBodyWithNothingOnHoldsItsSetPointInMildAir() {
        assertEquals(37.0, after(37, 24, 20, 0, NAKED, 1, 0), 1e-9, "a day at 20C");
        assertEquals(37.0, after(37, 72, 20, 0, NAKED, 1, 0), 1e-9, "and three days of it");
        // The constant is calibrated to about 17C for a bare body, which is where a person really does begin
        // to lose ground. Named rather than asserted loosely, so a change to it fails here first.
        assertEquals(37.0, after(37, 72, 17, 0, NAKED, 1, 0), 1e-9, "down to about 17C, bare");
    }

    /** THE HEADLINE: clothing is now what clothing is for. */
    @Test void clothingIsNowWhatItIsFor() {
        assertEquals(37.0, after(37, 72, 0, 0, BEST_CLOTHED, 1, 0), 1e-9,
            "the warmest outfit the catalogue can assemble must hold a fed body at 0C -- it settled at 33.2");
        assertEquals(37.0, after(37, 72, -10, 0, BEST_CLOTHED, 1, 0), 1e-9, "and at -10C");
        assertTrue(after(37, 24, 0, 0, BEST_CLOTHED, 1, 0) > after(37, 24, 0, 0, NAKED, 1, 0),
            "and clothed must always beat bare in the same weather, which is the least it can do");
    }

    /** But the cold still wins when it is cold enough, and it still takes the hungry first. */
    @Test void theColdStillWinsAndStillTakesTheHungryFirst() {
        double bareAtZero = after(37, 24, 0, 0, NAKED, 1, 0);
        assertTrue(bareAtZero < 30.0, () -> "a day at 0C with nothing on must be dire: " + bareAtZero);
        assertTrue(after(37, 72, 0, 0, NAKED, 1, 0) < 25.0, "and three days of it must be fatal");

        // Vigour is the fuel: a starving body makes a fraction of the heat, and the ticket's own table put
        // this case near 17C.
        double starving = after(37, 72, 10, 0, NAKED, 0.35, 0);
        double fed = after(37, 72, 10, 0, NAKED, 1.0, 0);
        assertTrue(starving < fed - 5.0,
            () -> "the cold takes the hungry first: starving " + starving + " against fed " + fed);
        assertTrue(starving < 20.0, () -> "and 10C air kills a starving body: " + starving);
    }

    /** A cold body comes back, which the old term could do and the new one must not lose. */
    @Test void aColdBodyRewarms() {
        assertTrue(after(30, 8, 20, 0, NAKED, 1, 0) > 32.0,
            "a hypothermic body in mild air must recover; holding wherever it happens to be is not physiology");
        assertTrue(after(33, 4, 0, 0, NAKED, 1, 2.0) > 36.0, "and a good fire must bring one back in the cold");
        // Monotone in the span: longer always warmer, never oscillating past and back.
        double two = after(30, 2, 20, 0, NAKED, 1, 0), eight = after(30, 8, 20, 0, NAKED, 1, 0);
        assertTrue(eight > two && two > 30.0, () -> "rewarming must be monotone: " + two + " then " + eight);
    }

    /** THE SET POINT IS NEVER OVERSHOT, which is the defect #1067 fixed and must stay fixed. */
    @Test void makingHeatNeverCarriesABodyPastItsOwnSetPoint() {
        for (double hours : new double[] { 0.25, 1, 4, 12, 48 })
            for (double fire : new double[] { 0, 0.6, 1.4, 2.0 })
                for (double ambient : new double[] { 0, 18, 35 }) {
                    double end = after(30, hours, ambient, 0, NAKED, 1, fire);
                    assertTrue(end <= 37.0 + 1e-9,
                        () -> "a body warming toward 37 must never pass it: " + end + " after " + hours
                            + "h at " + ambient + "C with fire " + fire);
                }
    }

    /**
     * A HOT DAY COSTS WHAT IT ALWAYS COST, which is not symmetry for its own sake.
     *
     * <p>The old term stood in for sweating as well as shivering, so bounding heat production without
     * bounding heat loss would have made every hot day gentler — a change nobody asked for, in the lenient
     * direction. The shedding ceiling is calibrated against the old model at 45 C rather than chosen.
     */
    @Test void aHotDayCostsWhatItAlwaysCost() {
        double now = after(37, 72, 45, 0, NAKED, 1, 0);
        double then = theOldRestingPoint(45, NAKED, 1.0);
        assertEquals(then, now, 0.2,
            () -> "45C air used to settle a body at " + then + " and must still: " + now);
        assertTrue(after(37, 72, 50, 0, NAKED, 1, 0) > now,
            "and hotter must still be worse than hot");
    }

    /**
     * What DOES change on the hot side, and should: the old term put a body above 37 for any air warmer than
     * 37 at all, where a hydrated person in dry 40 C air holds their core by sweating and really does.
     */
    @Test void aBodyHoldsItsCoreInDryHeatUntilItIsOverwhelmed() {
        assertEquals(37.0, after(37, 72, 30, 0, NAKED, 1, 0), 1e-9, "30C is a warm day, not a fever");
        assertEquals(37.0, after(37, 72, 40, 0, NAKED, 1, 0), 1e-9, "and 40C dry air is survivable at rest");
        assertTrue(after(37, 72, 48, 0, NAKED, 1, 0) > 38.0,
            "but past the point sweating can cover, the core climbs -- which is where heatstroke belongs");
    }

    /**
     * AND IT STILL COMPOSES, which is #1067's requirement and the reason this had to stay first-order.
     *
     * <p>Exact, not approximate: the trajectory is a closed form, so one twelve-hour span and twelve
     * one-hour spans visit the same curve. Both the temperature and the cold's price are checked, because
     * #1067 was fixed twice for missing the second one.
     */
    @Test void itStillComposesHoweverTheSpanIsCut() {
        for (double[] weather : new double[][] { {0, NAKED, 0}, {0, BEST_CLOTHED, 0}, {18, NAKED, 2.0}, {45, NAKED, 0} }) {
            double ambient = weather[0], retained = weather[1], fire = weather[2];
            var whole = ChroniclePhysiologyService.thermoregulate(37, 12, ambient, 8, retained, 1.0, 1, fire);
            double running = 37, summed = 0;
            for (int i = 0; i < 12; i++) {
                var piece = ChroniclePhysiologyService.thermoregulate(running, 1, ambient, 8, retained, 1.0, 1, fire);
                summed += piece.chillPoints();
                running = piece.core();
            }
            final double core = running, chill = summed;
            assertEquals(whole.core(), core, 1e-9,
                () -> "twelve hours at " + ambient + "C must land in one place however it is cut");
            assertEquals(whole.chillPoints(), chill, 1e-9,
                () -> "and the cold must cost the same at " + ambient + "C: " + whole.chillPoints() + " against " + chill);
        }
    }

    /** A span of no length changes nothing, and is not a division by zero. */
    @Test void aSpanOfNoLengthCostsNothing() {
        var still = ChroniclePhysiologyService.thermoregulate(33.3, 0, -20, 40, NAKED, 1.0, 1, 0);
        assertEquals(33.3, still.core(), 1e-12);
        assertEquals(33.3, still.meanCore(), 1e-12);
        assertEquals(0.0, still.chillPoints(), 1e-12);
    }
}
