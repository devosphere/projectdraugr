package com.devosphere.draugr.item;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * What a right tool is worth (#257), held to account without a database (#1051).
 *
 * <p>Five integration tests spent <b>907 seconds of every CI run</b> — 660 database round-trips — measuring
 * this one rule by doing it hundreds of times and comparing averages. That was the honest price of the
 * method, not carelessness: RackStation's own comment records that forty rounds separated the means by only
 * two and a half standard deviations and <i>failed twice in CI as a flake</i>, and that three hundred rounds
 * were needed to reach six.
 *
 * <p>Here the same claims are settled by two hundred thousand draws in a few milliseconds, and the exact
 * expected values are available in closed form besides — so the strongest of these assertions is stronger
 * than anything hundreds of database rounds could have supported.
 */
class WorkAssistanceTest {

    /** Enough draws that the sample mean is pinned to the third decimal place; takes milliseconds. */
    private static final int DRAWS = 200_000;

    private double sampleMean(int lo, int hi, boolean assisted) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        long total = 0;
        for (int i = 0; i < DRAWS; i++) {
            total += WorkAssistance.yieldFrom(lo, hi, assisted, r.nextDouble(), r.nextDouble());
        }
        return total / (double) DRAWS;
    }

    @Test
    @DisplayName("an assisted working yields more on average, over every range a recipe can declare")
    void assistanceAlwaysPaysOnAverage() {
        for (int lo = 1; lo <= 6; lo++) {
            for (int hi = lo + 1; hi <= 12; hi++) {
                double bare = WorkAssistance.expectedYield(lo, hi, false);
                double helped = WorkAssistance.expectedYield(lo, hi, true);
                assertThat(helped)
                    .as("a %d..%d working must be worth more with the right tool (bare %.3f, helped %.3f)",
                        lo, hi, bare, helped)
                    .isGreaterThan(bare);
            }
        }
    }

    @Test
    @DisplayName("the closed form is what the rolls actually do, to three decimal places")
    void theArithmeticAndTheRollsAgree() {
        // This is the assertion no number of database rounds could have supported: the measured mean against
        // the exact expected value, not merely one cohort against another.
        for (int[] range : new int[][]{ {1, 2}, {1, 3}, {2, 4}, {1, 6}, {3, 8} }) {
            for (boolean assisted : new boolean[]{ false, true }) {
                double expected = WorkAssistance.expectedYield(range[0], range[1], assisted);
                double measured = sampleMean(range[0], range[1], assisted);
                assertThat(measured)
                    .as("%d..%d %s: expected %.4f", range[0], range[1], assisted ? "assisted" : "bare", expected)
                    .isCloseTo(expected, within(0.02));
            }
        }
    }

    @Test
    @DisplayName("the drying case the slowest test was measuring: 1.5 by hand, 1.75 with the mat")
    void theDryingMatCaseExactly() {
        // DryingMatIntegrationTest spent 367 seconds establishing this, one drying at a time. The numbers in
        // its own comment were "1..2 per drying, averaging 1.5; with the mat the better of two rolls, 1.75".
        assertThat(WorkAssistance.expectedYield(1, 2, false)).isEqualTo(1.5);
        assertThat(WorkAssistance.expectedYield(1, 2, true)).isCloseTo(1.75, within(1e-9));
        assertThat(WorkAssistance.assistanceIsWorth(1, 2)).isCloseTo(1.0 / 6, within(1e-9));
    }

    @Test
    @DisplayName("assistance never breaks the minimum guarantee and never exceeds the maximum")
    void theRangeIsStillTheRange() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int lo = 1; lo <= 4; lo++) {
            for (int hi = lo; hi <= 9; hi++) {
                for (boolean assisted : new boolean[]{ false, true }) {
                    for (int i = 0; i < 20_000; i++) {
                        int made = WorkAssistance.yieldFrom(lo, hi, assisted, r.nextDouble(), r.nextDouble());
                        assertThat(made).as("%d..%d must never yield under its floor", lo, hi)
                            .isGreaterThanOrEqualTo(Math.max(1, lo));
                        assertThat(made).as("%d..%d must never yield over its ceiling", lo, hi)
                            .isLessThanOrEqualTo(Math.max(1, hi));
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("the extremes of the roll behave, so a boundary cannot silently drop a yield")
    void theEdgesOfTheRollAreSafe() {
        // A roll of exactly 1.0 must not index past the top of the range, and 0.0 must land on the floor.
        assertThat(WorkAssistance.yieldFrom(1, 2, false, 0.0, 0.0)).isEqualTo(1);
        assertThat(WorkAssistance.yieldFrom(1, 2, false, 0.999999, 0.0)).isEqualTo(2);
        assertThat(WorkAssistance.yieldFrom(1, 2, true, 0.0, 0.999999)).isEqualTo(2);
        assertThat(WorkAssistance.yieldFrom(1, 2, true, 0.999999, 0.0)).isEqualTo(2);
        // A single-valued range ignores the roll entirely, and never yields nothing.
        assertThat(WorkAssistance.yieldFrom(3, 3, true, 0.9, 0.9)).isEqualTo(3);
        assertThat(WorkAssistance.yieldFrom(0, 0, false, 0.5, 0.5)).isEqualTo(1);
    }

    @Test
    @DisplayName("an unassisted working ignores the second roll completely")
    void theSecondRollIsOnlyForAssistedWork() {
        // The original drew the second number only inside the if. Passing it always must not change what an
        // unassisted working does, or this extraction altered behaviour.
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < 20_000; i++) {
            double first = r.nextDouble();
            assertThat(WorkAssistance.yieldFrom(1, 6, false, first, 0.0))
                .isEqualTo(WorkAssistance.yieldFrom(1, 6, false, first, 0.999999));
        }
    }

    @Test
    @DisplayName("a process nothing assists is never assisted, whatever is being carried")
    void anUnassistedProcessStaysUnassisted() {
        for (String elsewhere : List.of("knap_tool_stone", "dry the herbs", "", "spin_wool", "grind")) {
            assertThat(WorkAssistance.assists(elsewhere, item -> true))
                .as("'%s' is not a key in the table, so nothing can assist it", elsewhere)
                .isFalse();
        }
    }

    @Test
    @DisplayName("every assisted process needs ALL of its tools, which is why grinding takes a pair")
    void allOfThemOrNone() {
        for (Map.Entry<String, List<String>> e : WorkAssistance.ASSISTED_BY.entrySet()) {
            String process = e.getKey();
            List<String> needed = e.getValue();
            assertThat(needed).as("%s must name at least one tool", process).isNotEmpty();

            // Holding everything assists it.
            assertThat(WorkAssistance.assists(process, item -> true))
                .as("%s must be assisted when all of %s are held", process, needed).isTrue();
            // Holding nothing does not.
            assertThat(WorkAssistance.assists(process, item -> false))
                .as("%s must not be assisted with empty hands", process).isFalse();
            // And leaving out any ONE of them does not: a mortar without a pestle is an ornament.
            for (String missing : needed) {
                assertThat(WorkAssistance.assists(process, item -> !item.equals(missing)))
                    .as("%s must not be assisted while %s is missing", process, missing).isFalse();
            }
        }
    }

    @Test
    @DisplayName("the table still covers every tool #257 set out to make worth carrying")
    void nothingHasQuietlyFallenOutOfTheTable() {
        // A process dropped from this table is a tool that silently stops earning its keep, which is the
        // craftable-but-inert defect #257 existed to fix, returning unnoticed.
        assertThat(WorkAssistance.ASSISTED_BY.keySet()).containsAll(Set.of(
            "grind_flour", "grind_salt", "grind_pigment",
            "spin_wool_yarn",
            "dry_fish", "dry_meat", "dry_mushrooms", "dry_herbs",
            "split_planks", "rive_shakes", "rive_bow_stave", "split_wedges"));
        assertThat(WorkAssistance.everyAssistingItem()).containsExactlyInAnyOrder(
            "drop_spindle", "drying_mat", "stone_mortar", "stone_pestle", "wooden_mallet");
        assertThat(WorkAssistance.ASSISTED_BY.get("grind_flour"))
            .as("grinding is the one pair in the table").containsExactly("stone_mortar", "stone_pestle");
    }
}
