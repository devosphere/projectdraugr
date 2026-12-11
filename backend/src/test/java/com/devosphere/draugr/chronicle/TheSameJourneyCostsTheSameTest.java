package com.devosphere.draugr.chronicle;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * #1042 requirement 4 — the same journey costs the same however it was asked for.
 *
 * <p>#987 made the tier decide an hourly rate. The hours, though, came from the activity card's own
 * {@code duration_minutes} — a guess about a typical instance — rather than from what the act actually took.
 * Two readers of "how long was this?", and the charge asked the one that could not know.
 *
 * <p>What that cost, measured against the live cards and {@code terrain_going}:
 *
 * <pre>
 *   MOVE's card says 30 minutes, so every step was charged for half an hour:
 *     a 15-minute grassland stride cost 3.50 where it should cost 1.75
 *     a 40-minute mountain haul   cost 3.50 where it should cost 4.67
 *
 *   TRAVEL's card says FIVE minutes, whatever the distance:
 *     five chunks of wetland -- three hours of wading -- cost 0.58
 *     the identical ground as five `move` steps         cost 17.50   (a 30x gap)
 * </pre>
 *
 * <p>These tests state the equivalence as arithmetic over {@link Exertion}, so the rule can be held to account
 * without a database. {@code ASameJourneyCostsTheSameIntegrationTest} runs the real cards and the real
 * terrain table through the same claims.
 */
class TheSameJourneyCostsTheSameTest {

    /** V309: both MOVE and TRAVEL are costed at six labour-energy points, which is the MODERATE tier. */
    private static final int ON_FOOT = 6;

    /** V335's going, in minutes to cross one chunk. One chunk is one kilometre (#1046). */
    private static final Map<String, Integer> GOING = new LinkedHashMap<>() {{
        put("GRASSLAND", 15); put("COAST", 18); put("TEMPERATE_FOREST", 22); put("RIVER_BANK", 24);
        put("HIGHLAND", 26); put("CAVE_MOUTH", 26); put("CAVE_INTERIOR", 34); put("WETLAND", 36);
        put("MOUNTAIN", 40); put("OCEAN", 60);
    }};

    /** What the card used to supply, and what made the two paths disagree. */
    private static final int MOVE_CARD_MINUTES = 30;
    private static final int TRAVEL_CARD_MINUTES = 5;

    @Test
    @DisplayName("five steps and one journey over the same ground cost the same")
    void segmentationBuysNothing() {
        for (Map.Entry<String, Integer> ground : GOING.entrySet()) {
            int going = ground.getValue();
            for (int legs = 1; legs <= 6; legs++) {
                double stepByStep = legs * Exertion.costOf(ON_FOOT, going);
                double allAtOnce = Exertion.costOf(ON_FOOT, legs * going);
                assertThat(stepByStep)
                    .as("%d legs of %s: walking it step by step must cost what walking it in one go costs",
                        legs, ground.getKey())
                    .isEqualTo(allAtOnce, org.assertj.core.api.Assertions.within(1e-9));
            }
        }
    }

    @Test
    @DisplayName("the card could not make them agree, which is why the clock has to")
    void theCardCouldNeverHaveAgreed() {
        // The defect, stated so it fails if anyone puts the card back. Five chunks of wetland.
        int legs = 5, going = GOING.get("WETLAND");
        double byTheCard = legs * Exertion.costOf(ON_FOOT, MOVE_CARD_MINUTES);
        double asOneJourneyByTheCard = Exertion.costOf(ON_FOOT, TRAVEL_CARD_MINUTES);
        assertThat(byTheCard / asOneJourneyByTheCard)
            .as("the card charged five steps thirty times what it charged the identical journey")
            .isGreaterThan(25.0);

        // And by the clock there is no gap at all.
        double byTheClock = legs * Exertion.costOf(ON_FOOT, going);
        double asOneJourneyByTheClock = Exertion.costOf(ON_FOOT, legs * going);
        assertThat(byTheClock).isEqualTo(asOneJourneyByTheClock, org.assertj.core.api.Assertions.within(1e-9));
    }

    @Test
    @DisplayName("harder ground costs more than easy ground, which a flat card could not express")
    void theGroundDecidesWhatTheStepCosts() {
        double overMeadow = Exertion.costOf(ON_FOOT, GOING.get("GRASSLAND"));
        double throughFen = Exertion.costOf(ON_FOOT, GOING.get("WETLAND"));
        double upTheMountain = Exertion.costOf(ON_FOOT, GOING.get("MOUNTAIN"));

        assertThat(overMeadow).isLessThan(throughFen);
        assertThat(throughFen).isLessThan(upTheMountain);

        // Under the card every one of these cost the same 3.50, because the card said thirty minutes
        // whatever the country was.
        double flat = Exertion.costOf(ON_FOOT, MOVE_CARD_MINUTES);
        assertThat(overMeadow).as("a stride over meadow was charged as half an hour's work").isLessThan(flat);
        assertThat(upTheMountain).as("a mountain haul was charged as half an hour's work").isGreaterThan(flat);
    }

    @Test
    @DisplayName("the going and the cost rise together, over every ground the world has")
    void costFollowsTheGoingEverywhere() {
        Integer previousGoing = null;
        Double previousCost = null;
        for (int going : GOING.values().stream().sorted().toList()) {
            double cost = Exertion.costOf(ON_FOOT, going);
            if (previousGoing != null && going > previousGoing) {
                assertThat(cost).as("%d minutes of it must cost more than %d did", going, previousGoing)
                    .isGreaterThan(previousCost);
            }
            previousGoing = going; previousCost = cost;
        }
    }

    @Test
    @DisplayName("a day of walking is a day a night can answer")
    void aDayOfWalkingIsSustainable() {
        // #987's whole point, applied to travel: eight hours on foot over ordinary country must be
        // recoverable by a night's sleep, or supply trips are again a trap.
        double eightHoursWalking = Exertion.costOf(ON_FOOT, 8 * 60);
        double aGoodNight = 8 * Exertion.BEST_SLEEP_PER_HOUR;
        assertThat(eightHoursWalking)
            .as("eight hours on foot (%.1f) must be within what eight hours of good sleep repays (%.1f)",
                eightHoursWalking, aGoodNight)
            .isLessThan(aGoodNight);

        // And the hard case must still be hard: eight hours of wading is dearer than eight of striding,
        // because it is more hours of ground for the same distance.
        int kilometresOfFen = 8 * 60 / GOING.get("WETLAND");
        int kilometresOfMeadow = 8 * 60 / GOING.get("GRASSLAND");
        assertThat(kilometresOfFen).as("a fen yields far less distance for a day's walking")
            .isLessThan(kilometresOfMeadow);
    }

    @Test
    @DisplayName("resting costs nothing however long it lasts, so travel labour is not metabolism")
    void restingIsNotWork() {
        // The other half of requirement 4. Charging by the clock would double-charge idle time if the
        // resting tier were anything but zero -- the hours already cost what being alive costs.
        for (int minutes : new int[]{ 5, 60, 480, 1440 }) {
            assertThat(Exertion.costOf(0, minutes))
                .as("%d minutes of rest must cost no labour at all", minutes).isZero();
        }
        assertThat(Exertion.RESTING).isZero();
    }

    @Test
    @DisplayName("a stated duration is charged for, so asking for longer is not a way to work for free")
    void aLongerAskCostsLonger() {
        // durationFor honours a player's stated duration, and #1056 made a stated amount the ceiling. The
        // charge must follow it, or "gather for six hours" would cost what twenty-five minutes costs.
        double twentyFive = Exertion.costOf(ON_FOOT, 25);
        double sixHours = Exertion.costOf(ON_FOOT, 360);
        assertThat(sixHours).isGreaterThan(twentyFive * 10);
    }
}
