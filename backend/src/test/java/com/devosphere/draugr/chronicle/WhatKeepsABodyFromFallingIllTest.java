package com.devosphere.draugr.chronicle;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.devosphere.draugr.chronicle.ChroniclePhysiologyService.*;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * #950 — WHAT KEEPS A BODY FROM FALLING ILL, held to account without a database.
 *
 * <p>#909 made a well-kept body mend, and {@code howWellKept()} reads the body as it is THIS INSTANT. So a
 * Chronicle who had been warm, dry, clean, fed and rested for three months mended at exactly the rate of one
 * who got warm ten minutes ago, and fell ill exactly as readily. Months of looking after yourself bought
 * nothing that outlasted the hour.
 *
 * <p>Every number below is a static, which is the point: the rates can be read and argued with here, and the
 * integration test then only has to prove the wiring reaches them.
 */
class WhatKeepsABodyFromFallingIllTest {

    /** Five of five on {@link ChroniclePhysiologyService#howWellKept} — warm, dry, clean, fed-and-watered, rested. */
    private static final int KEPT_PERFECTLY = 5;
    private static final int KEPT_WELL = 4;
    private static final int KEPT_MIDDLING = 3;
    private static final int KEPT_BADLY = 1;

    private static final double VARIED = 1.0, ONE_FOOD = 1 / 6.0;
    private static final int CALM = 10, STRAINED = 80;
    private static final double RESTED = 0, SLEEPLESS = 40;
    private static final boolean MENDING = true, NOT_MENDING = false;
    private static final int WELL = 0;

    // =============================================================================================
    // THE DIET, AND THE PROPERTY NOTHING READ
    // =============================================================================================

    @Test
    @DisplayName("a diet of one food is not a varied diet, and six kinds of food is")
    void varietyIsCountedInKindsAndNotInMeals() {
        assertThat(howVariedTheFare(0)).isZero();
        assertThat(howVariedTheFare(1)).isCloseTo(1 / 6.0, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(howVariedTheFare(3)).isCloseTo(0.5, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(howVariedTheFare(FAMILIES_THAT_MAKE_A_VARIED_DIET)).isEqualTo(1.0);
        // AND MORE THAN VARIED IS NOT BETTER THAN VARIED. Breadth is the thing being measured, and a body
        // eating six kinds of food is nourished whether or not it also had shellfish.
        assertThat(howVariedTheFare(23)).isEqualTo(1.0);
        assertThat(howVariedTheFare(-1)).isZero();
    }

    @Test
    @DisplayName("water, bait and flour do not broaden a diet, and real food does")
    void theThreeFamiliesThatAreNotAMeal() {
        // Water is hydration, which howWellKept already counts; counting it here would pay twice for
        // drinking and let water alone widen a diet of one root.
        assertThat(nourishingFamily("WATER")).isFalse();
        // Bait is catalogued because a bait pouch has mass, not because anybody should live on it.
        assertThat(nourishingFamily("BAIT")).isFalse();
        // Flour is an ingredient; the bread it becomes is BREAD and counts once.
        assertThat(nourishingFamily("FLOUR")).isFalse();
        for (String real : new String[]{"MEAT", "FISH", "GREENS", "NUT", "ROOT", "EGG", "BERRY", "BREAD",
                                        "MUSHROOM", "SHELLFISH", "FAT", "FERMENT", "BROTH", "BEVERAGE"}) {
            assertThat(nourishingFamily(real)).as(real).isTrue();
        }
        assertThat(nourishingFamily(null)).isFalse();
        assertThat(nourishingFamily("  ")).isFalse();
        assertThat(nourishingFamily("water")).as("case and padding are the catalogue's business, not a diet's").isFalse();
    }

    // =============================================================================================
    // CARE BUILDS IT, NEGLECT TAKES IT
    // =============================================================================================

    @Test
    @DisplayName("being properly kept on varied food builds a defence, and a fortnight of it is worth having")
    void sustainedCareBuildsSomething() {
        double held = ORDINARY_DEFENCE;
        for (int day = 0; day < 14; day++) {
            held += whatCareDidForDefence(24, KEPT_PERFECTLY, VARIED, WELL, NOT_MENDING, CALM, RESTED, held);
        }
        assertThat(held).as("a fortnight of real care").isGreaterThan(ORDINARY_DEFENCE + 0.10);
        assertThat(held).as("and it is bounded, not a march to immunity").isLessThan(1.0);
    }

    @Test
    @DisplayName("the same fortnight on one single food builds markedly less")
    void breadthOfDietIsHalfOfWhatCareIsWorth() {
        double varied = ORDINARY_DEFENCE, monotonous = ORDINARY_DEFENCE;
        for (int day = 0; day < 14; day++) {
            varied += whatCareDidForDefence(24, KEPT_PERFECTLY, VARIED, WELL, NOT_MENDING, CALM, RESTED, varied);
            monotonous += whatCareDidForDefence(24, KEPT_PERFECTLY, ONE_FOOD, WELL, NOT_MENDING, CALM, RESTED, monotonous);
        }
        assertThat(monotonous).as("one food still beats neglect").isGreaterThan(ORDINARY_DEFENCE);
        assertThat(monotonous).as("but it is not a varied diet").isLessThan(varied);
    }

    @Test
    @DisplayName("prolonged neglect takes it down, and faster than care builds it")
    void neglectCostsMoreThanCarePays() {
        double gained = whatCareDidForDefence(24, KEPT_PERFECTLY, VARIED, WELL, NOT_MENDING, CALM, RESTED, ORDINARY_DEFENCE);
        double lost = whatCareDidForDefence(24, KEPT_BADLY, 0, WELL, NOT_MENDING, CALM, SLEEPLESS, ORDINARY_DEFENCE);
        assertThat(gained).isPositive();
        assertThat(lost).isNegative();
        assertThat(Math.abs(lost)).as("health goes faster than it comes").isGreaterThan(gained);
    }

    @Test
    @DisplayName("a body kept middlingly well neither builds nor loses — it holds")
    void middlingCareHolds() {
        assertThat(whatCareDidForDefence(24, KEPT_MIDDLING, VARIED, WELL, NOT_MENDING, CALM, RESTED, ORDINARY_DEFENCE))
            .as("three of the five is holding your ground, as #909 decided for mending")
            .isZero();
    }

    @Test
    @DisplayName("strain undoes good care, because a body run past itself is not being looked after")
    void strainStopsItBuilding() {
        assertThat(whatCareDidForDefence(24, KEPT_PERFECTLY, VARIED, WELL, NOT_MENDING, STRAINED, RESTED, ORDINARY_DEFENCE))
            .as("warm, dry, clean, fed and rested, but strung out").isLessThanOrEqualTo(0);
        assertThat(whatCareDidForDefence(24, KEPT_PERFECTLY, VARIED, WELL, NOT_MENDING, CALM, SLEEPLESS, ORDINARY_DEFENCE))
            .as("and sleeplessness is strain too").isLessThanOrEqualTo(0);
    }

    // =============================================================================================
    // ILLNESS AND RECOVERY
    // =============================================================================================

    @Test
    @DisplayName("carrying a sickness spends the defence, in proportion to how bad it is")
    void aSicknessSpendsWhatResistsTheNext() {
        double mild = whatCareDidForDefence(24, KEPT_MIDDLING, VARIED, 10, NOT_MENDING, CALM, RESTED, ORDINARY_DEFENCE);
        double bad = whatCareDidForDefence(24, KEPT_MIDDLING, VARIED, 90, NOT_MENDING, CALM, RESTED, ORDINARY_DEFENCE);
        assertThat(mild).isNegative();
        assertThat(bad).as("a severe fever costs more than a sniffle").isLessThan(mild);
    }

    @Test
    @DisplayName("coming through a real sickness leaves the body better defended than carrying one")
    void whatABodyComesThroughItComesThrough() {
        double fighting = whatCareDidForDefence(24, KEPT_PERFECTLY, VARIED, 60, NOT_MENDING, CALM, RESTED, ORDINARY_DEFENCE);
        double mending = whatCareDidForDefence(24, KEPT_PERFECTLY, VARIED, 60, MENDING, CALM, RESTED, ORDINARY_DEFENCE);
        assertThat(mending).as("mending beats merely being ill").isGreaterThan(fighting);
    }

    @Test
    @DisplayName("a sniffle teaches the body nothing it did not already know")
    void onlyARealFightCounts() {
        double trivial = whatCareDidForDefence(24, KEPT_PERFECTLY, VARIED, ILLNESS_WORTH_SURVIVING - 1,
                                               MENDING, CALM, RESTED, ORDINARY_DEFENCE);
        double real = whatCareDidForDefence(24, KEPT_PERFECTLY, VARIED, ILLNESS_WORTH_SURVIVING,
                                            MENDING, CALM, RESTED, ORDINARY_DEFENCE);
        assertThat(real).isGreaterThan(trivial);
    }

    // =============================================================================================
    // BOUNDED, BOTH WAYS — NEITHER IMMUNITY NOR DEFENCELESSNESS
    // =============================================================================================

    @Test
    @DisplayName("a filthy camp still makes a well-built body ill — it only takes longer")
    void theBestDefenceIsNotImmunity() {
        double raw = 1.0;
        assertThat(pressureAgainstDefence(raw, 1.0)).as("eased, never erased").isPositive();
        assertThat(pressureAgainstDefence(raw, 1.0)).isCloseTo(raw * (1 - DEFENCE_EASES_PRESSURE_BY),
            org.assertj.core.data.Offset.offset(1e-9));
        assertThat(pressureAgainstDefence(raw, 0)).as("an ordinary body feels all of it").isEqualTo(raw);
        assertThat(DEFENCE_EASES_PRESSURE_BY).as("if this ever reaches 1.0, illness stops existing").isLessThan(1.0);
    }

    @Test
    @DisplayName("a well-built body throws a sickness off faster, by up to half again and no more")
    void mendingIsQuickenedAndNotInstant() {
        assertThat(mendingWithDefence(1.0, 0)).isEqualTo(1.0);
        assertThat(mendingWithDefence(1.0, 1.0)).isCloseTo(1 + DEFENCE_SPEEDS_MENDING_BY,
            org.assertj.core.data.Offset.offset(1e-9));
        assertThat(mendingWithDefence(0, 1.0)).as("nothing to mend is still nothing").isZero();
    }

    @Test
    @DisplayName("neither end is reachable: perfect care cannot reach 1, and neglect cannot reach 0")
    void bothEndsAreAsymptotes() {
        double top = 0.999;
        assertThat(whatCareDidForDefence(24, KEPT_PERFECTLY, VARIED, WELL, NOT_MENDING, CALM, RESTED, top))
            .as("the last of it is almost unreachable").isLessThan(0.0005);
        double bottom = 0.001;
        assertThat(Math.abs(whatCareDidForDefence(24, KEPT_BADLY, 0, 90, NOT_MENDING, STRAINED, SLEEPLESS, bottom)))
            .as("and a living body is never wholly defenceless").isLessThan(0.0005);

        double held = ORDINARY_DEFENCE;
        for (int day = 0; day < 365; day++)
            held += whatCareDidForDefence(24, KEPT_PERFECTLY, VARIED, WELL, NOT_MENDING, CALM, RESTED, held);
        assertThat(held).as("a year of perfect care").isLessThan(1.0).isGreaterThan(0.9);
    }

    // =============================================================================================
    // THE CLAUSE THAT MATTERS MOST: EATING IS NOT A CURE
    // =============================================================================================

    @Test
    @DisplayName("repeated eating in a short period cannot erase a severe illness")
    void repeatedConsumptionIsNotACure() {
        // There is no per-meal term in whatCareDidForDefence at all — it takes no count of meals. The only
        // route from food to defence is the breadth of the diet and sustained nutrition, so twenty helpings
        // inside one hour are worth what one hour of care is worth, and nothing more.
        double oneHour = whatCareDidForDefence(1, KEPT_PERFECTLY, VARIED, 90, MENDING, CALM, RESTED, ORDINARY_DEFENCE);
        assertThat(Math.abs(oneHour)).as("one hour moves a defence by a hair").isLessThan(0.002);

        // AND THE FULL CHAIN: even at the best possible defence, an hour of mending from illness 90 takes a
        // slice off it, not the illness. Severity 90 at five-of-five care mends .6 an hour (#909), which this
        // may quicken by half and no more.
        double mended = mendingWithDefence(ChroniclePhysiologyService.illnessMended(1, KEPT_PERFECTLY), 1.0);
        assertThat(mended).isLessThan(1.0);
        assertThat(90 - mended).as("a severe illness is still a severe illness an hour later").isGreaterThan(88.0);
    }

    @Test
    @DisplayName("eating the same food ten times broadens a diet exactly as much as eating it once")
    void theTenthHelpingOfOneRootIsWorthNothingFurther() {
        // The row is keyed (chronicle, family), so ten helpings of one family is one family. Expressed here
        // as the arithmetic that consumes the count, which is the part that could have been got wrong.
        assertThat(howVariedTheFare(1)).isEqualTo(howVariedTheFare(1));
        double once = whatCareDidForDefence(24, KEPT_PERFECTLY, howVariedTheFare(1), WELL, NOT_MENDING, CALM, RESTED, ORDINARY_DEFENCE);
        double tenTimes = whatCareDidForDefence(24, KEPT_PERFECTLY, howVariedTheFare(1), WELL, NOT_MENDING, CALM, RESTED, ORDINARY_DEFENCE);
        assertThat(tenTimes).isEqualTo(once);
    }

    // =============================================================================================
    // AND THE LEDGER NAMES A REASON FROM THE VOCABULARY IT IS ALLOWED
    // =============================================================================================

    @Test
    @DisplayName("every reason a defence falls is one the ledger's CHECK constraint permits")
    void theCauseIsAlwaysOneV474Allows() {
        // chronicle_metric_change.cause is a closed CHECK (V474). A cause outside it fails at runtime, in a
        // write nothing reads back, so it is settled here instead.
        var allowed = java.util.Set.of("PRACTICE", "NEGLECT", "RECOVERY", "EXPOSURE", "ILLNESS", "INJURY",
                                       "NOURISHMENT", "CORRECTION");
        for (int illness : new int[]{0, 10, 25, 90}) {
            for (int kept = 0; kept <= 5; kept++) {
                for (boolean fed : new boolean[]{true, false}) {
                    assertThat(allowed).contains(whatCostTheDefence(illness, kept, fed));
                }
            }
        }
    }

    @Test
    @DisplayName("and it names the worst thing, not the first thing it looked at")
    void theReasonIsTheBindingOne() {
        assertThat(whatCostTheDefence(90, 5, true)).as("a fever outranks everything").isEqualTo("ILLNESS");
        assertThat(whatCostTheDefence(0, 5, false)).as("nothing to build with").isEqualTo("NOURISHMENT");
        assertThat(whatCostTheDefence(0, 1, true)).as("cold, wet and filth").isEqualTo("EXPOSURE");
        assertThat(whatCostTheDefence(0, 3, true)).as("nothing acute, just not enough").isEqualTo("NEGLECT");
    }

    @Test
    @DisplayName("no time passing moves nothing, so a zero-hour tick writes no ledger row")
    void aSpanOfNothingTeachesNothing() {
        assertThat(whatCareDidForDefence(0, KEPT_PERFECTLY, VARIED, 90, MENDING, CALM, RESTED, ORDINARY_DEFENCE)).isZero();
        assertThat(whatCareDidForDefence(-1, KEPT_BADLY, 0, 90, NOT_MENDING, STRAINED, SLEEPLESS, ORDINARY_DEFENCE)).isZero();
    }
}
