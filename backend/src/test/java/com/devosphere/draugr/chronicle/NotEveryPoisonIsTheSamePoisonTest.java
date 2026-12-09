package com.devosphere.draugr.chronicle;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * #952 — a poison's rules belong to the poison, not to whoever ate it.
 *
 * <p>No database and no Spring context: every number here is arithmetic on {@link ToxinExposure}, which is
 * what makes the bounds the ticket asks for ("define dose, recovery, and bounds") checkable at all rather
 * than being three adjectives in a comment.
 *
 * <p>The catalogue values quoted below are V508's own, so if a later migration re-tunes a substance these
 * tests describe a world that no longer exists — which is the point of naming them.
 */
class NotEveryPoisonIsTheSamePoisonTest {

    // V508's catalogue, as the code will read it.
    private static final int AMATOXIN_DOSE = 55;         // death cap
    private static final boolean AMATOXIN_LEARNABLE = false;
    private static final double AMATOXIN_CEILING = 0;
    private static final double AMATOXIN_KEEPS = 0.34;
    private static final int AMATOXIN_CLEARS_H = 240;

    private static final int MUSCIMOL_DOSE = 22;         // fly agaric
    private static final boolean MUSCIMOL_LEARNABLE = true;
    private static final double MUSCIMOL_CEILING = 0.45;
    private static final double MUSCIMOL_KEEPS = 0;
    private static final int MUSCIMOL_CLEARS_H = 18;

    @Test
    @DisplayName("the two mushrooms that were one boolean are no longer the same event")
    void theTwoMushroomsDiffer() {
        assertThat(ToxinExposure.doseFelt(AMATOXIN_DOSE, 0))
            .isNotEqualTo(ToxinExposure.doseFelt(MUSCIMOL_DOSE, 0));
        // And the gap is not cosmetic: the death cap is the one that ends the Chronicle.
        assertThat(ToxinExposure.doseFelt(AMATOXIN_DOSE, 0))
            .isGreaterThan(2 * ToxinExposure.doseFelt(MUSCIMOL_DOSE, 0));
    }

    @Test
    @DisplayName("eating a death cap twice is worse than once, never easier")
    void amatoxinIsNeverLearned() {
        double tolerance = 0;
        double harm = 0;
        int firstDose = ToxinExposure.doseFelt(AMATOXIN_DOSE, tolerance);

        for (int meeting = 0; meeting < 5; meeting++) {
            tolerance = ToxinExposure.toleranceAfter(tolerance, AMATOXIN_CEILING, AMATOXIN_LEARNABLE);
            harm = ToxinExposure.harmAfter(harm, AMATOXIN_KEEPS);
        }

        assertThat(tolerance).as("a body learned to take amatoxin").isZero();
        assertThat(ToxinExposure.doseFelt(AMATOXIN_DOSE, tolerance))
            .as("the fifth death cap landed more softly than the first").isEqualTo(firstDose);
        assertThat(harm).as("five death caps left nothing behind").isEqualTo(1.0);
    }

    @Test
    @DisplayName("fly agaric is the one that is genuinely learned, and only as far as it allows")
    void muscimolIsLearnedUpToItsCeiling() {
        double tolerance = 0;
        for (int meeting = 0; meeting < 50; meeting++) {
            tolerance = ToxinExposure.toleranceAfter(tolerance, MUSCIMOL_CEILING, MUSCIMOL_LEARNABLE);
        }
        assertThat(tolerance).isLessThanOrEqualTo(MUSCIMOL_CEILING);
        assertThat(tolerance).isCloseTo(MUSCIMOL_CEILING, org.assertj.core.data.Offset.offset(0.001));

        // Still felt. A poison learned away entirely would be a food.
        assertThat(ToxinExposure.doseFelt(MUSCIMOL_DOSE, tolerance)).isGreaterThan(0);
        assertThat(ToxinExposure.harmAfter(0, MUSCIMOL_KEEPS)).isZero();
    }

    @Test
    @DisplayName("the first meeting teaches most, the twentieth almost nothing")
    void learningSlowsDown() {
        double first = ToxinExposure.toleranceAfter(0, MUSCIMOL_CEILING, true);
        double afterTen = 0;
        for (int i = 0; i < 10; i++) afterTen = ToxinExposure.toleranceAfter(afterTen, MUSCIMOL_CEILING, true);
        double eleventhTeaches = ToxinExposure.toleranceAfter(afterTen, MUSCIMOL_CEILING, true) - afterTen;

        assertThat(first).isGreaterThan(eleventhTeaches * 10);
    }

    @Test
    @DisplayName("a substance that refuses to be learned refuses it from any starting point")
    void aRefusedToleranceIsRefusedEvenIfSomethingWroteOne() {
        // Defensive: if any other code ever writes a tolerance for a kind that forbids it, reading it back
        // must not honour it. The rule belongs to the substance.
        assertThat(ToxinExposure.toleranceAfter(0.6, 0, false)).isZero();
        assertThat(ToxinExposure.toleranceAfter(0.6, 0.5, false)).isZero();
    }

    @Test
    @DisplayName("tolerance blunts a dose but never removes it")
    void toleranceNeverProtects() {
        for (double t : new double[]{0, 0.25, 0.45, 0.75, 1.0, 5.0, Double.NaN}) {
            assertThat(ToxinExposure.doseFelt(MUSCIMOL_DOSE, t))
                .as("tolerance %s", t).isGreaterThanOrEqualTo(1);
        }
        assertThat(ToxinExposure.doseFelt(MUSCIMOL_DOSE, 0.45))
            .isLessThan(ToxinExposure.doseFelt(MUSCIMOL_DOSE, 0));
    }

    @Test
    @DisplayName("harm accumulates, is capped, and never comes back down")
    void harmOnlyRises() {
        double harm = 0;
        for (int i = 0; i < 20; i++) {
            double next = ToxinExposure.harmAfter(harm, AMATOXIN_KEEPS);
            assertThat(next).isGreaterThanOrEqualTo(harm);
            harm = next;
        }
        assertThat(harm).isEqualTo(1.0);
        assertThat(ToxinExposure.harmAfter(0.5, 0)).isEqualTo(0.5);
        assertThat(ToxinExposure.harmAfter(0.5, -3)).as("a negative dose healed a body").isEqualTo(0.5);
    }

    @Test
    @DisplayName("recovery is the substance's own, so a second dose is cumulative only while the first holds")
    void recoveryIsPerSubstance() {
        Instant ate = Instant.parse("2026-06-15T12:00:00Z");

        // Fly agaric clears in 18 hours; amatoxin is still there ten days later.
        assertThat(ToxinExposure.stillInTheBlood(ate, MUSCIMOL_CLEARS_H, ate.plus(Duration.ofHours(17)))).isTrue();
        assertThat(ToxinExposure.stillInTheBlood(ate, MUSCIMOL_CLEARS_H, ate.plus(Duration.ofHours(19)))).isFalse();
        assertThat(ToxinExposure.stillInTheBlood(ate, AMATOXIN_CLEARS_H, ate.plus(Duration.ofHours(19)))).isTrue();
        assertThat(ToxinExposure.stillInTheBlood(ate, AMATOXIN_CLEARS_H, ate.plus(Duration.ofDays(11)))).isFalse();

        // Never met it at all.
        assertThat(ToxinExposure.stillInTheBlood(null, AMATOXIN_CLEARS_H, ate)).isFalse();
    }

    @Test
    @DisplayName("a dose on top of an unfinished one costs more, but is not a second full dose")
    void stackingIsASurchargeNotADoubling() {
        int felt = ToxinExposure.doseFelt(AMATOXIN_DOSE, 0);
        int extra = ToxinExposure.doseOnTopOfAnother(felt);
        assertThat(extra).isGreaterThan(0);
        assertThat(extra).isLessThan(felt);
    }

    @Test
    @DisplayName("the ledger cause is one V474 will accept")
    void theCauseIsWritable() {
        for (boolean learning : new boolean[]{true, false}) {
            assertThat(ToxinExposure.whyItMoved(learning))
                .isIn("PRACTICE", "NEGLECT", "RECOVERY", "EXPOSURE", "ILLNESS", "INJURY", "NOURISHMENT",
                      "CORRECTION");
        }
    }

    @Test
    @DisplayName("the prose reports how it felt and never names a diagnosis")
    void narrationInventsNothing() {
        assertThat(ToxinExposure.howItFelt(false, false, false)).isEmpty();

        String familiar = ToxinExposure.howItFelt(true, true, false);
        String unchanged = ToxinExposure.howItFelt(true, false, false);
        String stacked = ToxinExposure.howItFelt(true, false, true);
        assertThat(familiar).isNotEqualTo(unchanged);
        assertThat(stacked).isNotEqualTo(unchanged);

        // Nothing the body could not know about itself.
        for (String said : new String[]{familiar, unchanged, stacked}) {
            assertThat(said.toLowerCase())
                .doesNotContain("amatoxin").doesNotContain("muscimol").doesNotContain("liver")
                .doesNotContain("poisoning").doesNotContain("toxin").doesNotContain("death cap");
        }
    }
}
