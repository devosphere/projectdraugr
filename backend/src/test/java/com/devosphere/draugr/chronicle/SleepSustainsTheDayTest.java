package com.devosphere.draugr.chronicle;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * #987 — a body must be able to break even, and hard work must cost more than sitting still.
 *
 * <p>These are the ticket's own agreed targets, held as arithmetic rather than left as an intention:
 *
 * <blockquote>"Six hours of sleep should provide meaningful, lasting energy recovery sufficient for roughly
 * eight hours of moderate activity for a healthy Chronicle under favorable conditions."</blockquote>
 *
 * <blockquote>"Energy consumption and muscle strain should be proportionate to the action's physical
 * intensity."</blockquote>
 *
 * <p>Both failed before this change, and the failure was arithmetic rather than tuning — see {@link Exertion}
 * for the measurement over all 158 costed catalogue cards.
 */
class SleepSustainsTheDayTest {

    @Test
    @DisplayName("six hours of good sleep carries eight hours of moderate work — the agreed target")
    void theAgreedTarget() {
        assertThat(Exertion.sleepCovers(6, 1.85, 8, 6))
            .as("six hours of sheltered sleep did not cover eight hours of moderate work").isTrue();

        // And with room to spare rather than exactly: "a healthy Chronicle under favourable conditions"
        // should not finish the day on empty.
        double gained = 6 * Exertion.BEST_SLEEP_PER_HOUR;
        double spent = 8 * Exertion.MODERATE_PER_HOUR;
        assertThat(gained - spent).as("the day left nothing over").isGreaterThan(20);
    }

    @Test
    @DisplayName("eight hours of sleep supports more than six, which is the other half of the target")
    void moreSleepBuysMore() {
        assertThat(8 * Exertion.BEST_SLEEP_PER_HOUR).isGreaterThan(6 * Exertion.BEST_SLEEP_PER_HOUR);
        assertThat(Exertion.sleepCovers(8, 1.85, 12, 6))
            .as("eight hours did not carry a long moderate day").isTrue();
    }

    @Test
    @DisplayName("even ordinary sleep roughly covers an ordinary day, so a camp is survivable before it is comfortable")
    void ordinarySleepIsNotADeathSentence() {
        // Unsheltered, no bed: recovery 1.0. A full night must still roughly answer a working day, or a
        // Chronicle cannot reach the point of building the shelter that would make sleep better.
        double aNight = 8 * Exertion.ORDINARY_SLEEP_PER_HOUR;
        double aDay = 8 * Exertion.MODERATE_PER_HOUR + 8 * Exertion.SEDENTARY_PER_HOUR;
        assertThat(aNight).as("a rough night could not answer a working day: %s vs %s", aNight, aDay)
            .isGreaterThanOrEqualTo(aDay);
    }

    /**
     * THE DEFECT ITSELF. Before this change heavy labour cost 1.48x sedentary PER HOUR, because the flat
     * per-action charge was very nearly cancelled by the longer duration of the harder job.
     */
    @Test
    @DisplayName("an hour of felling trees costs far more than an hour of looking at the sky")
    void theTierIsARateAndNotALabel() {
        assertThat(Exertion.perHourFor(12))
            .as("heavy labour is not meaningfully dearer than sedentary")
            .isGreaterThanOrEqualTo(5 * Exertion.perHourFor(2));

        // And the ladder rises at every step; two tiers must never cost the same per hour.
        int[] ladder = {
            Exertion.perHourFor(0), Exertion.perHourFor(2), Exertion.perHourFor(5),
            Exertion.perHourFor(8), Exertion.perHourFor(12),
        };
        for (int i = 1; i < ladder.length; i++) {
            assertThat(ladder[i]).as("tier %s is not dearer than the one below it", i)
                .isGreaterThan(ladder[i - 1]);
        }
    }

    @Test
    @DisplayName("every tier is cheaper per hour than sleep repays, so no way of living is unsurvivable")
    void nothingOutrunsRecovery() {
        assertThat((double) Exertion.HEAVY_PER_HOUR)
            .as("a day of heavy labour cannot be slept off even at best")
            .isLessThan(Exertion.BEST_SLEEP_PER_HOUR);
        assertThat((double) Exertion.MODERATE_PER_HOUR)
            .as("ordinary sleep cannot answer ordinary work")
            .isLessThan(Exertion.ORDINARY_SLEEP_PER_HOUR);
    }

    @Test
    @DisplayName("the catalogue's existing labour values keep meaning what they meant")
    void theCardsDoNotHaveToBeRewritten() {
        assertThat(Exertion.tierOf(0)).isEqualTo("RESTING");
        assertThat(Exertion.tierOf(1)).isEqualTo("SEDENTARY");   // judge the light, check the fire
        assertThat(Exertion.tierOf(2)).isEqualTo("SEDENTARY");   // inspect, read, observe, listen
        assertThat(Exertion.tierOf(3)).isEqualTo("LIGHT");
        assertThat(Exertion.tierOf(6)).isEqualTo("MODERATE");    // crafting, cooking, gathering
        assertThat(Exertion.tierOf(12)).isEqualTo("HEAVY");      // felling, mining, building
    }

    @Test
    @DisplayName("a short job is cheap but never free, and a missing duration never means free labour")
    void nothingCostedComesOutAtNothing() {
        assertThat(Exertion.costOf(6, 2)).isGreaterThan(0);
        assertThat(Exertion.costOf(12, 1)).isGreaterThan(0);

        // A catalogue gap must not become a way of working for nothing.
        assertThat(Exertion.costOf(12, 0)).isEqualTo(Exertion.HEAVY_PER_HOUR);
        assertThat(Exertion.costOf(6, -5)).isEqualTo(Exertion.MODERATE_PER_HOUR);

        // Rest really is free.
        assertThat(Exertion.costOf(0, 480)).isZero();
    }

    @Test
    @DisplayName("a long job costs by its length, which is what makes the rate a rate")
    void durationIsWhatIsCharged() {
        assertThat(Exertion.costOf(12, 120)).isEqualTo(2.0 * Exertion.HEAVY_PER_HOUR);
        assertThat(Exertion.costOf(6, 30)).isEqualTo(Exertion.MODERATE_PER_HOUR / 2.0);
        assertThat(Exertion.costOf(6, 120)).isGreaterThan(Exertion.costOf(6, 30));
    }
}
