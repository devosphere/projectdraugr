package com.devosphere.draugr.chronicle;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * #1042 requirement 5 — A DAY OF HAULING COSTS MORE THAN A DAY OF SITTING.
 *
 * <p>Requirement 5 asks for the early-game supply trip to be reassessed "together with recovery, cold
 * exposure and food consumption rather than on its own". Measured first: food consumption was not in the
 * balance. {@code applyLabor} charged energy, hygiene, sweat and thirst and never touched the food store, so
 * a sixteen-hour day of hauling stone cost the same calories as sixteen hours by the fire.
 *
 * <p>No database: {@link Exertion} is pure statics, the way the tier rates already were, so the derived rate
 * can be held to the reasoning that produced it rather than to a number someone liked.
 */
class WhatAHaulCostsToEatTest {

    /** The one that would have caught the defect: work the body did must cost the body food. */
    @Test void workCostsFoodAndNotOnlyFatigue() {
        double anHourOfFelling = Exertion.costOf(12, 60);
        assertEquals(Exertion.HEAVY_PER_HOUR, anHourOfFelling, 1e-9,
            "an hour at the heavy tier should cost the heavy rate");
        assertTrue(Exertion.reservePointsFor(anHourOfFelling) > 0,
            "an hour of felling must cost the body food, not only fatigue — before #1042 requirement 5 it "
          + "cost none at all, and a day of hauling ate exactly what a day of sitting ate");
    }

    /**
     * THE RATE IS DERIVED. A full working day should cost about what a day of being alive costs — that is
     * the whole justification for 0.14, and it is asserted here rather than written in a comment and
     * trusted. Both inputs are read from the classes that own them, so if either moves this fails.
     */
    @Test void aWorkingDayCostsAboutWhatBeingAliveCosts() {
        double sixteenWakingHoursOfModerateWork = Exertion.costOf(7, 16 * 60);
        double aDayOfUpkeep = 24 * ChroniclePhysiologyService.BASAL_POINTS_PER_HOUR;
        double whatTheDaysWorkEats = Exertion.reservePointsFor(sixteenWakingHoursOfModerateWork);
        assertEquals(aDayOfUpkeep, whatTheDaysWorkEats, aDayOfUpkeep * 0.05,
            "a full working day should eat about what a day of being alive eats (upkeep " + aDayOfUpkeep
          + " points, the day's work " + whatTheDaysWorkEats + ") — this is where 0.14 comes from");
    }

    /** And in the units the catalogue is really written in, so the figure can be sanity-checked by a person. */
    @Test void theFiguresAreTheOnesAWorkingForagerEats() {
        int kcalPerPoint = ChroniclePhysiologyService.KCAL_PER_RESERVE_POINT;
        double upkeepKcalPerDay = 24 * ChroniclePhysiologyService.BASAL_POINTS_PER_HOUR * kcalPerPoint;
        double heavyHourKcal = Exertion.reservePointsFor(Exertion.costOf(12, 60)) * kcalPerPoint;
        assertTrue(upkeepKcalPerDay > 1500 && upkeepKcalPerDay < 1900,
            "basal upkeep should be a plausible resting day, got " + Math.round(upkeepKcalPerDay) + " kcal");
        assertTrue(heavyHourKcal > 120 && heavyHourKcal < 260,
            "an hour of heavy labour should cost a plausible amount above upkeep, got "
          + Math.round(heavyHourKcal) + " kcal");
    }

    /**
     * THE LOAD IS ALREADY IN IT, and must not be read twice. applyLabor multiplies the energy charge by
     * (1 + laden) before this rate is applied, so a laden haul costs more food with nothing written here
     * about carrying. A second reading of the load would be a second model of the same question.
     */
    @Test void aLadenHaulEatsMoreBecauseTheEnergyChargeAlreadyKnows() {
        double emptyHanded = Exertion.costOf(7, 60);
        double fullyLaden  = emptyHanded * 2.0;   // what applyLabor's (1 + laden) does at full load
        assertEquals(2.0, Exertion.reservePointsFor(fullyLaden) / Exertion.reservePointsFor(emptyHanded), 1e-9,
            "the food cost must scale with the energy charge, so the load reaches the stomach through it");
    }

    /** Resting is free, and must stay free: RESTING's rate is zero, so time not working costs only upkeep. */
    @Test void restingEatsNothingBeyondBeingAlive() {
        assertEquals(0, Exertion.reservePointsFor(Exertion.costOf(0, 480)), 1e-9,
            "eight hours of rest is not work and must add no food cost beyond basal upkeep");
        assertEquals(0, Exertion.reservePointsFor(0), 1e-9);
        assertEquals(0, Exertion.reservePointsFor(-5), 1e-9, "a negative charge must not feed the body");
    }

    /**
     * THE SUPPLY TRIP ITSELF, which is what requirement 5 names: three chunks of temperate forest out, six
     * heavy gathers, three chunks back fully laden and therefore slower. Asserted as a RANGE, because the
     * point is the order of magnitude — a trip must be worth a real meal and must not be ruinous.
     */
    @Test void anEarlyGameSupplyTripCostsARealMealAndNotADaysFood() {
        double out    = Exertion.costOf(7, 3 * 22);                 // 22 min/chunk, empty hands
        double gather = Exertion.costOf(12, 6 * 25) * 1.5;          // six heavy gathers, pack filling
        double back   = Exertion.costOf(7, (int) (3 * 22 * 1.40)) * 2.0;  // laden: slower AND twice the charge
        double kcal = Exertion.reservePointsFor(out + gather + back)
                    * ChroniclePhysiologyService.KCAL_PER_RESERVE_POINT;
        double aDaysUpkeep = 24 * ChroniclePhysiologyService.BASAL_POINTS_PER_HOUR
                           * ChroniclePhysiologyService.KCAL_PER_RESERVE_POINT;
        assertTrue(kcal > 600, "a laden supply trip should be worth a real meal, got " + Math.round(kcal) + " kcal");
        assertTrue(kcal < aDaysUpkeep, "but one trip must not eat a whole day's upkeep on its own, got "
                                     + Math.round(kcal) + " against " + Math.round(aDaysUpkeep));
    }

    /**
     * AND SLEEP STILL PAYS FOR THE DAY. The energy half of the balance is #987's and must not be disturbed
     * by this: the agreed target is that six hours of sleep supports roughly eight hours of moderate work.
     * Asserted here too because a food cost that made the day unaffordable would be a rebalance that broke
     * the balance it was asked to reassess.
     */
    @Test void theEnergyBalanceRequirementFiveWasAskedToPreserveIsStillKept() {
        double sixHoursOfOrdinarySleep = 6 * Exertion.ORDINARY_SLEEP_PER_HOUR;
        double eightHoursOfModerateWork = Exertion.costOf(7, 8 * 60);
        assertTrue(sixHoursOfOrdinarySleep >= eightHoursOfModerateWork * 0.9,
            "six hours of sleep should still support about eight hours of moderate work (sleep "
          + sixHoursOfOrdinarySleep + " against work " + eightHoursOfModerateWork + ")");
    }
}
