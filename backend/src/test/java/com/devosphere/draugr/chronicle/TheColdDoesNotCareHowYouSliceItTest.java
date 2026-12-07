package com.devosphere.draugr.chronicle;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1067 — THERMOREGULATION SATURATED ON THE LENGTH OF THE SPAN, so what the cold cost depended on how
 * finely the player had sliced their play.
 *
 * <p>The three pulls on a body's temperature were each applied as an independent fraction of the gap, and
 * each fraction was capped:
 *
 * <pre>
 *   envExposure = (ambient - core) * Math.min(.22, hours * .04) - wind * hours * .004
 *   exposure   += (37 - core) * Math.min(.40, hours * .07) * metabolicVigour
 *   exposure   += (37 - core) * Math.min(0.5, hours * fireRate)
 * </pre>
 *
 * <p>Those caps bind at under six hours, under six hours, and within half an hour of a well-fed fire. One
 * long span therefore applied a cap once where a sequence of short spans applied a fraction of it
 * repeatedly — different numbers by construction. Measured on the live tick: twelve hours of 18°C air with
 * an 8 kph wind cost a bare body <b>10.3 reserve points in twelve one-hour spans and 19.2 in one
 * twelve-hour span.</b>
 *
 * <p>This is the third face of one defect. #1049 priced a span of upkeep at its endpoint; #1060 rounded
 * illness up once per tick, so a day lived in five-minute acts cost 288 illness points against the hundred
 * that kills. A quantity measured per hour has to come out the same however the hour arrives.
 *
 * <p><b>No database and no world.</b> {@code coreAfter} is a pure static, which is the whole point of
 * having extracted it: the arithmetic that decides whether a Chronicle freezes can be held to account in
 * milliseconds rather than inside a two-minute Spring context.
 */
class TheColdDoesNotCareHowYouSliceItTest {

    /**
     * A bare body in COLD, moving air: no clothing, no shade, full vigour, nothing burning.
     *
     * <p>Was 18 C, and since #1081 a fed body with nothing on holds its set point in air that mild — which is
     * the point of #1081 and makes this fixture useless for the question THIS class asks. An agreement
     * between two numbers that never moved is not a pass, so the air is cold enough to move one.
     */
    private static double bare(double core, double hours) {
        return ChroniclePhysiologyService.coreAfter(core, hours, 0.0, 8.0, 1.0, 1.0, 1.0, 0);
    }

    /** The same, beside a well-fed fire. */
    private static double byTheFire(double core, double hours) {
        return ChroniclePhysiologyService.coreAfter(core, hours, 18.0, 8.0, 1.0, 1.0, 1.0, 2.0);
    }

    /** What the pre-#1067 tick did, written out so the short-span claim is checked and not asserted. */
    private static double asItUsedToBe(double core, double hours, double ambient, double wind,
                                       double retained, double vigour, double fireRate) {
        double exposure = ((ambient - core) * Math.min(.22, hours * .04) - wind * hours * .004) * retained;
        exposure += (37.0 - core) * Math.min(.40, hours * .07) * vigour;
        if (fireRate > 0) exposure += (37.0 - core) * Math.min(0.5, hours * fireRate);
        return core + exposure;
    }

    private static double sliced(double core, int pieces, double totalHours, boolean fire) {
        double h = totalHours / pieces, c = core;
        for (int i = 0; i < pieces; i++) c = fire ? byTheFire(c, h) : bare(c, h);
        return c;
    }

    /**
     * The defect itself. Twelve hours of the same weather, divided three ways, must land on one temperature.
     *
     * <p>The tolerance is a ten-thousandth of a degree, which is floating-point noise rather than a band:
     * the closed form composes exactly, so there is nothing here to be approximately right about.
     */
    @Test void twelveHoursIsTwelveHoursHoweverItIsDividedUp() {
        double inOnePiece = sliced(37.0, 1, 12, false);
        double inHours = sliced(37.0, 12, 12, false);
        double inFiveMinuteActs = sliced(37.0, 144, 12, false);

        assertEquals(inOnePiece, inHours, 1e-4,
            "one twelve-hour span and twelve one-hour spans must agree");
        assertEquals(inOnePiece, inFiveMinuteActs, 1e-4,
            "and so must a hundred and forty-four five-minute acts");
        // And it must have gone somewhere: an agreement between two numbers that never moved is not a pass.
        assertTrue(inOnePiece < 36.0,
            () -> "twelve hours bare in freezing wind must cool the body: " + inOnePiece);
    }

    /** A fire does not change the question, so it must not change the answer either. */
    @Test void andNorDoesItWithAFireGoing() {
        double inOnePiece = sliced(30.0, 1, 8, true);
        double inHours = sliced(30.0, 8, 8, true);
        double inFiveMinuteActs = sliced(30.0, 96, 8, true);

        assertEquals(inOnePiece, inHours, 1e-4, "a night by the fire, slept in one piece or hour by hour");
        assertEquals(inOnePiece, inFiveMinuteActs, 1e-4, "or five minutes at a time");
    }

    /**
     * A SHORT ACT IS STILL A SHORT ACT, and since #1081 it is a slightly WARMER one — deliberately.
     *
     * <p>This asserted that a five-minute act landed exactly where the pre-#1067 tick put it, which was the
     * constraint on #1067: that change was about how long intervals are integrated, not about how cold the
     * world is. <b>#1081 is about how cold the world is</b>, so that anchor is gone and pretending otherwise
     * would be the fix hiding from its own consequences.
     *
     * <p>What is asserted instead is the shape of the difference, with the old number named: a body that can
     * defend its set point is warmer than one being dragged toward a weighted average, by a little over a
     * span this short and by a great deal over a night. Pinned so the change cannot be undone by accident.
     */
    @Test void aShortActIsAShortActAndSinceTheBodyDefendsItselfASlightlyWarmerOne() {
        for (double minutes : new double[] { 1, 5, 15, 30 }) {
            double h = minutes / 60.0;
            double now = ChroniclePhysiologyService.coreAfter(34.0, h, 18.0, 8.0, 1.0, 1.0, 1.0, 0);
            double then = asItUsedToBe(34.0, h, 18.0, 8.0, 1.0, 1.0, 0);
            assertTrue(now >= then,
                () -> minutes + " minutes: a body that defends 37 cannot come out colder than one that does "
                    + "not. Was " + then + ", is " + now);
            // Measured: a tenth of a degree at five minutes, 0.29 at half an hour. One act moves by a
            // fraction of a degree; it is over a NIGHT that the two models part company, which is the test
            // below. Half a degree is the band, stated from the measurement rather than guessed at.
            assertEquals(then, now, 0.5,
                () -> minutes + " minutes: one short act must move by a fraction of a degree, not a stride. "
                    + "Was " + then + ", is " + now);
        }
    }

    /**
     * AND THE EIGHT-HOUR NIGHT IS WHERE #1081 SHOWS, which is the other span the simulation really submits.
     *
     * <p>This asserted the night landed within half a degree of the old arithmetic. It no longer does, and
     * that is the ticket: a fed body with nothing on, in 5 C air, came out at 29.96 — Severe Hypothermia —
     * because the old term pulled it toward a weighted average of the air and 37 that it could never hold.
     * It defends itself now, loses ground slowly rather than inevitably, and comes out near 33.7.
     */
    @Test void andAnUnfiredNightIsWhereTheDifferenceTells() {
        double now = ChroniclePhysiologyService.coreAfter(37.0, 8, 5.0, 0, 1.0, 1.0, 1.0, 0);
        double then = asItUsedToBe(37.0, 8, 5.0, 0, 1.0, 1.0, 0);
        assertTrue(now > then + 2.0,
            () -> "eight hours in 5C air: the old model took a fed body to " + then + ", which is Severe "
                + "Hypothermia from one cool night. It must do markedly better than that now, and it is at " + now);
        assertTrue(now < 37.0,
            () -> "but 5C air with nothing on must still cost something: " + now);
    }

    /**
     * WARMING A BODY MUST NOT GIVE IT A FEVER. Three independent fractions of one gap can sum past 1, so a
     * cold body beside a good fire was carried PAST 37°C by the very terms meant to bring it back to 37.
     * The closed form moves the body a fraction of the way toward an equilibrium and never beyond it.
     */
    @Test void aColdBodyBesideAGoodFireIsNeverCarriedPastNormal() {
        for (double start : new double[] { 20.0, 25.0, 30.0, 34.0, 36.9 })
            for (double hours : new double[] { 0.0833, 0.5, 1, 8, 48 }) {
                double after = ChroniclePhysiologyService.coreAfter(start, hours, 35.0, 0, 1.0, 1.0, 1.0, 2.0);
                assertTrue(after <= 37.0 + 1e-9,
                    () -> "warming from " + start + " for " + hours + "h reached " + after);
                assertTrue(after >= start - 1e-9,
                    () -> "and in air at 35C a fire must not cool a body below where it started: "
                        + start + " -> " + after);
            }
    }

    /**
     * The old arithmetic did exactly that, which is why the guard above is a guard and not a comment. Warm
     * air and a good fire: the environment is no longer a drain to offset the other two fractions, they sum
     * past one, and the body is carried through 37°C by the terms meant to bring it back to 37.
     */
    @Test void theOldArithmeticCouldGiveThatFever() {
        double feverish = asItUsedToBe(30.0, 8, 35.0, 0, 1.0, 1.0, 2.0);
        assertTrue(feverish > 37.0,
            () -> "the summed-fractions form overshot 37C warming a cold body in warm air: " + feverish);
        // And the fix does not, under the very same conditions.
        assertTrue(ChroniclePhysiologyService.coreAfter(30.0, 8, 35.0, 0, 1.0, 1.0, 1.0, 2.0) <= 37.0);
    }

    /** A fire is worth having, and a better one is worth more. Direction, not magnitude. */
    @Test void aFireIsWorthHavingAndABetterOneIsWorthMore() {
        double cold = ChroniclePhysiologyService.coreAfter(30.0, 2, 2.0, 5.0, 1.0, 1.0, 1.0, 0);
        double embers = ChroniclePhysiologyService.coreAfter(30.0, 2, 2.0, 5.0, 1.0, 1.0, 1.0, 0.6);
        double steady = ChroniclePhysiologyService.coreAfter(30.0, 2, 2.0, 5.0, 1.0, 1.0, 1.0, 1.4);
        double wellFed = ChroniclePhysiologyService.coreAfter(30.0, 2, 2.0, 5.0, 1.0, 1.0, 1.0, 2.0);
        assertTrue(cold < embers && embers < steady && steady < wellFed,
            () -> cold + " < " + embers + " < " + steady + " < " + wellFed);
    }

    /**
     * And the things that were already true have to stay true: clothing slows the cold, wind quickens it,
     * and a starving body thermoregulates worse than a fed one.
     */
    @Test void clothingWindAndHungerStillDoWhatTheyDid() {
        double bareSkin = ChroniclePhysiologyService.coreAfter(37.0, 6, 2.0, 10.0, 1.0, 1.0, 1.0, 0);
        double clothed  = ChroniclePhysiologyService.coreAfter(37.0, 6, 2.0, 10.0, 0.3, 1.0, 1.0, 0);
        assertTrue(clothed > bareSkin, () -> "clothing must buy time: " + bareSkin + " vs " + clothed);

        double still = ChroniclePhysiologyService.coreAfter(37.0, 6, 2.0, 0, 1.0, 1.0, 1.0, 0);
        assertTrue(still > bareSkin, () -> "and wind must cost it: " + bareSkin + " vs " + still);

        double starving = ChroniclePhysiologyService.coreAfter(37.0, 6, 2.0, 10.0, 1.0, 1.0, .35, 0);
        assertTrue(starving < bareSkin,
            () -> "the cold takes the hungry first: " + starving + " vs " + bareSkin);
    }

    /** A span of no length measures nothing and must leave the body exactly as it stood. */
    @Test void aSpanOfNoLengthChangesNothing() {
        assertEquals(33.3, ChroniclePhysiologyService.coreAfter(33.3, 0, -10.0, 40.0, 1.0, 1.0, 1.0, 0), 1e-12);
        assertEquals(33.3, ChroniclePhysiologyService.coreAfter(33.3, -1, -10.0, 40.0, 1.0, 1.0, 1.0, 0), 1e-12);
        var still = ChroniclePhysiologyService.thermoregulate(33.3, 0, -10.0, 40.0, 1.0, 1.0, 1.0, 0);
        assertEquals(33.3, still.meanCore(), 1e-12,
            "and the mean of a span of no length is where the body is, not a division by zero");
    }

    private static ChroniclePhysiologyService.Thermal leg(double core, double hours) {
        return ChroniclePhysiologyService.thermoregulate(core, hours, 18.0, 8.0, 1.0, 1.0, 1.0, 0);
    }

    /**
     * AND THE PRICE OF THE COLD COMPOSES, which is the half of #1067 that the integrated pulls alone did not
     * fix. The cold is charged at the body's MEAN temperature over the span, so that mean has to be additive
     * over subintervals: the mean across twelve hours must be the average of twelve hourly means. The
     * trapezoid #1049 used is not — it is exact for a straight line and the trajectory is a curve.
     */
    @Test void theMeanTemperatureOverASpanIsAdditive() {
        double meanOfTheWhole = leg(37.0, 12).meanCore();

        double core = 37.0, summed = 0;
        for (int hour = 0; hour < 12; hour++) {
            var piece = leg(core, 1);
            summed += piece.meanCore();
            core = piece.core();
        }
        final double meanOfThePieces = summed / 12.0;
        assertEquals(meanOfTheWhole, meanOfThePieces, 1e-4,
            () -> "the mean over twelve hours must be the average of twelve hourly means: "
                + meanOfTheWhole + " against " + meanOfThePieces);
    }

    /**
     * And the claim that justifies replacing it: the trajectory is convex, so the mean of the two endpoints
     * sits ABOVE the true mean — the body is charged for being warmer than it was — and sits further above
     * it the longer the span. This is the 1.2 reserve points over twelve hours that #1067's own acceptance
     * test could not get rid of until the mean was exact.
     */
    @Test void theTrapezoidSitsAboveTheTrueMeanAndWorseTheLongerTheSpan() {
        final double atOne = overstatement(1);
        final double atTwelve = overstatement(12);
        assertTrue(atOne > 0,
            () -> "the endpoint mean must overstate how warm the body was over an hour: " + atOne);
        assertTrue(atTwelve > 0,
            () -> "and over twelve hours: " + atTwelve);
        assertTrue(atTwelve > atOne * 5,
            () -> "and it must overstate it far more over a long span than a short one: "
                + atOne + " at an hour against " + atTwelve + " at twelve");
    }

    /** By how much the mean of the two endpoints exceeds the body's true mean over this span. */
    private static double overstatement(double hours) {
        var span = leg(37.0, hours);
        return (37.0 + span.core()) / 2.0 - span.meanCore();
    }

    // =======================================================================================================
    //  AND THE PRICE OF THE COLD, WHICH WAS THE FOURTH SATURATING CAP AND THE LAST ONE FOUND
    // =======================================================================================================

    /** A body in air cold enough that the price of the cold hits its per-hour ceiling. */
    private static ChroniclePhysiologyService.Thermal freezing(double core, double hours) {
        return ChroniclePhysiologyService.thermoregulate(core, hours, -5.0, 12.0, 1.0, 1.0, 1.0, 0);
    }

    /**
     * The cold's PRICE has to compose as well as the body's temperature does.
     *
     * <pre>
     *   chill = hours * Math.min(1.6, (36.5 - coreThroughTheSpan) * 0.35)
     * </pre>
     *
     * <p>That ceiling bites below {@code 36.5 - 1.6/0.35 = 31.93°C}, and a ceiling evaluated at the span's
     * MEAN temperature is not the integral of a ceilinged rate — {@code min} is concave, so the one sits
     * above the other by an amount that depends on how the span was cut. It survived the first #1067 fix
     * and was worth 1.2 reserve points over twelve hours, which is what
     * {@code theSameFoodAndTimeInShortOrLongSpansAgree} kept tripping over.
     */
    @Test void theColdCostsTheSameHoweverTheSpanIsCut() {
        double inOnePiece = freezing(37.0, 12).chillPoints();

        double core = 37.0, summed = 0;
        for (int hour = 0; hour < 12; hour++) {
            var piece = freezing(core, 1);
            summed += piece.chillPoints();
            core = piece.core();
        }
        final double inHours = summed;

        double core2 = 37.0, summed2 = 0;
        for (int act = 0; act < 144; act++) {
            var piece = freezing(core2, 1.0 / 12.0);
            summed2 += piece.chillPoints();
            core2 = piece.core();
        }
        final double inFiveMinuteActs = summed2;

        assertEquals(inOnePiece, inHours, 1e-6,
            () -> "twelve hours of cold must cost the same in one span as in twelve: "
                + inOnePiece + " against " + inHours);
        assertEquals(inOnePiece, inFiveMinuteActs, 1e-6,
            () -> "and the same again in a hundred and forty-four five-minute acts: "
                + inOnePiece + " against " + inFiveMinuteActs);
        // And it has to have cost something, or three equal numbers prove nothing.
        assertTrue(inOnePiece > 1.0, () -> "twelve hours at -5C in wind is not free: " + inOnePiece);
    }

    /**
     * And the ceiling has to be REACHED in that test, or it is not exercising the thing that broke. Below
     * 31.93°C the price is pinned at 1.6 an hour, and it is only there that pricing-at-the-mean and
     * integrating-along-the-curve part company.
     */
    @Test void thatSpanIsColdEnoughForTheCeilingToBite() {
        var span = freezing(37.0, 12);
        double ceilingBitesBelow = ChroniclePhysiologyService.CHILL_BEGINS_BELOW_C
            - ChroniclePhysiologyService.CHILL_CEILING_PER_HOUR / ChroniclePhysiologyService.CHILL_PER_DEGREE;
        assertTrue(span.core() < ceilingBitesBelow,
            () -> "the body must get below " + ceilingBitesBelow + "C for the ceiling to bind: " + span.core());
        // The old way of pricing it, for the record: the mean, with the ceiling applied once.
        double pricedAtTheMean = 12 * Math.min(ChroniclePhysiologyService.CHILL_CEILING_PER_HOUR,
            (ChroniclePhysiologyService.CHILL_BEGINS_BELOW_C - span.meanCore()) * ChroniclePhysiologyService.CHILL_PER_DEGREE);
        assertTrue(Math.abs(pricedAtTheMean - span.chillPoints()) > 0.5,
            () -> "and the two ways of pricing it must actually differ, or this guards nothing: mean="
                + pricedAtTheMean + " integrated=" + span.chillPoints());
    }

    /** A span of no length costs nothing, and does not divide by zero working it out. */
    @Test void aSpanOfNoLengthCostsNothing() {
        assertEquals(0.0, freezing(20.0, 0).chillPoints(), 1e-12);
    }
}
