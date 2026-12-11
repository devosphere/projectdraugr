package com.devosphere.draugr.chronicle;

import org.junit.jupiter.api.Test;

import static com.devosphere.draugr.chronicle.ChroniclePhysiologyService.ACCLIMATION_LIFTS_BY;
import static com.devosphere.draugr.chronicle.ChroniclePhysiologyService.COLD_INJURY_BELOW_C;
import static com.devosphere.draugr.chronicle.ChroniclePhysiologyService.Hardening;
import static com.devosphere.draugr.chronicle.ChroniclePhysiologyService.TOO_SPENT_TO_ADAPT;
import static com.devosphere.draugr.chronicle.ChroniclePhysiologyService.howWellPlacedToAdapt;
import static com.devosphere.draugr.chronicle.ChroniclePhysiologyService.thermoregulate;
import static com.devosphere.draugr.chronicle.ChroniclePhysiologyService.whatHeldTheBodyBack;
import static com.devosphere.draugr.chronicle.ChroniclePhysiologyService.whatTheSpanTaught;
import static com.devosphere.draugr.chronicle.ChroniclePhysiologyService.workInTheWeather;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #951 — A BODY THAT HAS WINTERED IS NOT THE BODY THAT ARRIVED.
 *
 * <p>Temperature answered to weather, clothing, shelter, fire, food and energy, and never to time: a
 * Chronicle who had lived out three months of frost felt the cold exactly as they had on their first
 * morning. These tests hold the two claims nothing else could make — what counts as exposure worth adapting
 * to, and what the adaptation then does — and they hold them without a database, because the whole of both
 * is arithmetic.
 *
 * <p>The claim the ticket cares most about is the NEGATIVE one: "without granting immunity to hypothermia or
 * heat injury". It is asserted twice over, from the two independent reasons it is true.
 */
class WhatTheBodyGetsUsedToTest {

    /** Naked, still air, no fire, well fed: the bare thermal model, so the hardening is the only variable. */
    private static double coreAfterHours(double ambient, double hours, double coldHardened) {
        return thermoregulate(37.0, hours, ambient, 0, 1.0, 1.0, 1.0, 0, coldHardened, 0).core();
    }

    // =============================================================================================
    // WHAT THE ADAPTATION DOES
    // =============================================================================================

    /**
     * THE POINT OF IT. The equilibrium a body can hold is {@code ambient + maxHeat/kEnv}, so an
     * unhardened one defends 37 C down to about 17 C of still air and a fully hardened one down to about
     * 10 C. Twelve degrees is the decisive case: one body holds, the other does not.
     */
    @Test
    void wheelingOutTheWinterLetsABodyHoldItsSetPointInAirThatWouldHaveChilledIt() {
        double unhardened = coreAfterHours(12, 12, 0.0);
        double hardened   = coreAfterHours(12, 12, 1.0);
        assertTrue(unhardened < 36.5,
            () -> "a body new to the cold must give ground in 12 C still air; held " + unhardened);
        assertEquals(37.0, hardened, 1e-9,
            "and one that has wintered must hold its set point there, which is the whole of the benefit");
    }

    /**
     * AND IT IS NOT IMMUNITY, reason one: the lift is a fraction of a ceiling. Fully hardened, naked and at
     * freezing, a body still goes down — which is what "severe exposure still causes harm" has to mean.
     */
    @Test
    void aFullyHardenedBodyStillFreezesInAirThatFreezesPeople() {
        double hardened = coreAfterHours(0, 24, 1.0);
        assertTrue(hardened < COLD_INJURY_BELOW_C,
            () -> "a day naked at freezing must still put a fully hardened body into hypothermia; "
                + "held " + hardened);
        assertTrue(coreAfterHours(-20, 24, 1.0) < coreAfterHours(0, 24, 1.0),
            "and colder air must still be worse, hardened or not");
    }

    /** The ceiling is a ceiling: the lift is exactly what it says, not an open-ended multiplier. */
    @Test
    void theLiftIsBoundedAndAskingForMoreThanAllOfItChangesNothing() {
        assertEquals(coreAfterHours(12, 8, 1.0), coreAfterHours(12, 8, 4.0), 1e-9,
            "more than fully hardened is fully hardened");
        assertEquals(coreAfterHours(12, 8, 0.0), coreAfterHours(12, 8, -3.0), 1e-9,
            "and less than nothing is nothing");
        assertTrue(ACCLIMATION_LIFTS_BY > 0 && ACCLIMATION_LIFTS_BY < 1,
            "a lift of 100% or more would be a different model, not a bounded benefit");
    }

    /**
     * AND THE EXISTING MODEL IS UNTOUCHED. Every pure test of #1081's thermal model calls the eight-argument
     * form, and an unacclimatised body is what it was before #951 — asserted, not assumed.
     */
    @Test
    void anUnacclimatisedBodyBehavesExactlyAsItDidBeforeThisTicket() {
        for (double ambient : new double[]{-20, 0, 12, 18, 37, 45}) {
            assertEquals(thermoregulate(37, 6, ambient, 10, 1.0, 1.0, 1.0, 0).core(),
                         thermoregulate(37, 6, ambient, 10, 1.0, 1.0, 1.0, 0, 0, 0).core(), 1e-12,
                () -> "the eight-argument form must mean 'unacclimatised' at " + ambient + " C");
        }
    }

    // =============================================================================================
    // WHAT COUNTS AS EXPOSURE WORTH ADAPTING TO
    // =============================================================================================

    /** GRADUAL, which is the word the ticket uses: a day in the cold is a nudge, not a transformation. */
    @Test
    void adaptationComesOnGraduallyAndWithDiminishingReturns() {
        Hardening firstDay = whatTheSpanTaught(-5, 36.0, 24, 0.0, 0.0, 1.0);
        assertTrue(firstDay.cold() > 0, "a day genuinely cold and come through must harden a body");
        assertTrue(firstDay.cold() < 0.15,
            () -> "but one day must not do most of the work; gained " + firstDay.cold());

        Hardening laterDay = whatTheSpanTaught(-5, 36.0, 24, 0.6, 0.0, 1.0);
        assertTrue(laterDay.cold() < firstDay.cold(),
            "and the same day teaches a hardened body less than it teaches a new one");
        assertEquals(0, whatTheSpanTaught(-5, 36.0, 24, 1.0, 0.0, 1.0).cold(), 1e-12,
            "a body that is fully used to the cold has nothing left to learn from it");

        assertTrue(whatTheSpanTaught(-5, 36.0, 48, 0.0, 0.0, 1.0).cold()
                 > whatTheSpanTaught(-5, 36.0, 24, 0.0, 0.0, 1.0).cold(),
            "and longer in it must teach more, or the hours are decoration");
    }

    /**
     * THE BAND IS THE WHOLE DESIGN. A Chronicle who sits out the winter in good furs beside a good fire is
     * protected by them, and learns nothing from the winter — which is a real trade, not an oversight.
     */
    @Test
    void beingNearColdIsNotBeingCold() {
        assertEquals(0, whatTheSpanTaught(-20, 37.0, 24, 0.0, 0.0, 1.0).cold(), 1e-12,
            "a body that never gave ground has nothing to have come through");
        assertEquals(0, whatTheSpanTaught(18, 36.0, 24, 0.0, 0.0, 1.0).cold(), 1e-12,
            "and mild air teaches nothing however the core happens to sit");
        assertEquals(0, whatTheSpanTaught(-20, 36.0, 0, 0.0, 0.0, 1.0).cold(), 1e-12,
            "nor does no time at all");
    }

    /** THE TWO ARE KEPT APART: a summer on the shore does nothing for a winter on the mountain. */
    @Test
    void heatAndColdAreTwoAdaptationsAndNeitherIsTheOther() {
        Hardening wintered = whatTheSpanTaught(-5, 36.0, 24, 0.0, 0.0, 1.0);
        assertTrue(wintered.cold() > 0 && wintered.heat() == 0, "cold hardens only the cold side");
        Hardening summered = whatTheSpanTaught(38, 37.6, 24, 0.0, 0.0, 1.0);
        assertTrue(summered.heat() > 0 && summered.cold() == 0, "and heat only the heat side");
    }

    /**
     * BEING BROKEN BY IT IS NOT PRACTICE AT IT. Past hypothermia the cold is doing damage, and damage sets
     * the hardening back — so the way to winter well is not to nearly die of it repeatedly.
     */
    @Test
    void nearlyFreezingToDeathSetsABodyBackRatherThanTeachingIt() {
        Hardening frozen = whatTheSpanTaught(-20, 34.0, 6, 0.5, 0.0, 1.0);
        assertTrue(frozen.cold() < 0,
            () -> "hypothermia must cost a body hardening, not build it; got " + frozen.cold());
        Hardening cooked = whatTheSpanTaught(45, 40.0, 6, 0.0, 0.5, 1.0);
        assertTrue(cooked.heat() < 0, () -> "and so must heat injury; got " + cooked.heat());

        assertEquals(0, whatTheSpanTaught(-20, 34.0, 6, 0.0, 0.0, 1.0).cold(), 1e-12,
            "though a body with nothing to lose cannot lose any, which is the floor doing its job");
    }

    /**
     * EXPOSURE WITHOUT RECOVERY IS ATTRITION — the ticket asks for benefits "through tolerable exposure AND
     * recovery", and for weakening from "poor physiological condition". Starving in the cold is both.
     */
    @Test
    void aBodyWithNothingSpareWearsDownInsteadOfAdapting() {
        Hardening starving = whatTheSpanTaught(-5, 36.0, 24, 0.5, 0.5, 0.0);
        assertTrue(starving.cold() < 0 && starving.heat() < 0,
            () -> "a body with nothing spare loses what it had, in both directions: " + starving);

        Hardening halfSpent = whatTheSpanTaught(-5, 36.0, 24, 0.5, 0.0, TOO_SPENT_TO_ADAPT / 2);
        assertTrue(halfSpent.cold() < 0 && halfSpent.cold() > starving.cold(),
            () -> "and the nearer to coping it is, the less it loses: " + halfSpent.cold()
                + " against " + starving.cold());

        assertTrue(whatTheSpanTaught(-5, 36.0, 24, 0.0, 0.0, TOO_SPENT_TO_ADAPT).cold() > 0,
            "while a body just inside coping is adapting, not wearing down");
        assertTrue(whatTheSpanTaught(-5, 36.0, 24, 0.0, 0.0, 0.5).cold()
                 < whatTheSpanTaught(-5, 36.0, 24, 0.0, 0.0, 1.0).cold(),
            "and a well-placed body gets more out of the same cold than a struggling one");
    }

    // =============================================================================================
    // WHETHER A BODY IS PLACED TO ADAPT AT ALL
    // =============================================================================================

    /** THE WEAKEST LINK, not an average: one that is fed and rested but feverish is adapting to nothing. */
    @Test
    void oneShortageIsEnoughToStopABodyAdapting() {
        assertEquals(1.0, howWellPlacedToAdapt(100, 100, 0, 0, 0), 1e-9,
            "a sound, fed, rested body has spare capacity");
        assertEquals(0.0, howWellPlacedToAdapt(100, 100, 0, 60, 0), 1e-9, "a feverish one has none");
        assertEquals(0.0, howWellPlacedToAdapt(100, 100, 40, 0, 0), 1e-9, "nor a starving one");
        assertEquals(0.0, howWellPlacedToAdapt(100, 0, 0, 0, 0), 1e-9, "nor one with an empty store");
        assertEquals(0.0, howWellPlacedToAdapt(0, 100, 0, 0, 0), 1e-9, "nor an exhausted one");
        assertEquals(0.0, howWellPlacedToAdapt(100, 100, 0, 0, 48), 1e-9, "nor one two days without sleep");
        assertTrue(howWellPlacedToAdapt(100, 100, 0, 30, 0) < 0.6,
            "and half a shortage is half the capacity, not all of it");
    }

    /** A loss nothing can account for is the defect #953 exists to prevent, so the shortage is named. */
    @Test
    void whatStoppedTheBodyIsNamedInWordsTheLedgerAlreadyAllows() {
        assertEquals("ILLNESS", whatHeldTheBodyBack(100, 0, 60), "a fever is the shortage when it is one");
        assertEquals("NOURISHMENT", whatHeldTheBodyBack(0, 0, 0), "an empty store is nourishment");
        assertEquals("NOURISHMENT", whatHeldTheBodyBack(100, 40, 0), "and so is starvation");
        assertEquals("EXPOSURE", whatHeldTheBodyBack(100, 0, 0),
            "a body with nothing wrong with its supply has simply been worn down by what it endured");
        for (String cause : new String[]{whatHeldTheBodyBack(0, 40, 60), whatHeldTheBodyBack(10, 5, 5)})
            assertTrue(java.util.Set.of("PRACTICE", "NEGLECT", "RECOVERY", "EXPOSURE", "ILLNESS",
                                        "INJURY", "NOURISHMENT", "CORRECTION").contains(cause),
                () -> "V474's CHECK refuses anything else, so a new word here would be a runtime failure: "
                    + cause);
    }

    // =============================================================================================
    // AND THE EXERTION HALF
    // =============================================================================================

    /** Work cost nothing extra for the air it was done in. #951 asks for exertion as well as temperature. */
    @Test
    void workCostsMoreInWeatherTheBodyIsNotUsedTo() {
        assertEquals(10, workInTheWeather(10, 15, 0, 0), "comfortable air adds nothing");
        assertTrue(workInTheWeather(10, 35, 0, 0) > 10, "a hot day taxes the work");
        assertTrue(workInTheWeather(10, 42, 0, 0) > workInTheWeather(10, 35, 0, 0),
            "and a hotter one taxes it more");
        assertTrue(workInTheWeather(10, -20, 0, 0) > 10, "and so does deep cold");
        assertEquals(0, workInTheWeather(0, 42, 0, 0), "no work, no cost");
    }

    /** EASED, NEVER WAIVED — the same bounded-benefit rule as the thermal side, for the same reason. */
    @Test
    void beingUsedToTheWeatherEasesTheWorkWithoutMakingItFree() {
        int unused = workInTheWeather(10, 42, 0, 0);
        int used   = workInTheWeather(10, 42, 0, 1);
        assertTrue(used < unused, () -> "heat hardening must ease hot work: " + used + " against " + unused);
        assertTrue(used > 10, () -> "but working through the hottest hour must still cost more than "
            + "working in the shade; got " + used);

        assertEquals(workInTheWeather(10, 42, 1, 0), unused,
            "and cold hardening must do nothing whatever for the heat");
        assertTrue(workInTheWeather(10, -20, 1, 0) < workInTheWeather(10, -20, 0, 0),
            "while the cold side eases the cold");
        assertTrue(workInTheWeather(10, -20, 1, 0) > 10, "also without making it free");
    }
}
