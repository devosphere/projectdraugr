package com.devosphere.draugr.action;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1019 — THE PROSE AND THE HUD MUST AGREE ABOUT THE BODY.
 *
 * <p>Chronicle 57 slept four hours under cover on bedding, twice, and was told both times:
 *
 * <blockquote>You wake to a changed sky, <b>warm through</b>, the deep tiredness gone out of your limbs.</blockquote>
 *
 * <p>The Body HUD beside it read <b>Hypothermic</b>. The next action was to warm by the fire, which moved the
 * visible temperature to Cold — so the body really was below 35°C while the prose called it warm through.
 *
 * <p>THE CAUSE: the narration read the SHELTER and BEDDING flags and nothing else. A roof overhead bought the
 * words "warm through" whatever the temperature had done. But a roof is a CAUSE of warmth, not a measurement
 * of it: it turns the weather, and on a winter night in a debris hut that can still leave a body hypothermic.
 *
 * <p>The fix reads the core temperature the body woke at, through the same {@code temperature(double)} band the
 * HUD itself uses — so the two cannot disagree by construction rather than by agreement.
 */
class WakingColdIsNotWakingWarmTest {

    private static String woke(boolean sheltered, boolean bedded, String warmth) {
        return ChronicleActionService.sleepNarration(true, sheltered, bedded, "4 hours", false, warmth);
    }

    /** The sentence from the report, under the condition from the report. */
    @Test void aHypothermicBodyIsNotToldItWokeWarmThrough() {
        String s = woke(true, true, "Hypothermic");
        assertFalse(s.contains("warm through"), () -> "the one claim a frozen body must not be given: " + s);
        assertTrue(s.contains("the cold has not gone out of you"), () -> "and the danger is stated: " + s);
        assertTrue(s.contains("get to heat"), () -> "with what to do about it: " + s);
    }

    /**
     * THE REST IT EARNED IS STILL REPORTED. A good bed under a roof genuinely did rest the Chronicle, and
     * saying so is true even when the night was bitter — only the TEMPERATURE was wrong. Stripping the whole
     * sentence would trade one false claim for another.
     */
    @Test void theRestIsStillReportedWhenOnlyTheWarmthWasWrong() {
        String s = woke(true, true, "Hypothermic");
        assertTrue(s.contains("deep tiredness gone out of your limbs"), () -> "the bed did its work: " + s);
        assertTrue(s.contains("under cover, up off the cold ground"), () -> "and the night is described: " + s);
    }

    /** A warm body reads exactly as it always did. A fix that changes the ordinary case is a regression. */
    @Test void aWarmBodyStillWakesWarm() {
        String s = woke(true, true, "Comfortable");
        assertTrue(s.contains("warm through"), () -> s);
        assertFalse(s.contains("cold has not gone out"), () -> s);
        assertFalse(s.contains("chill has not quite left"), () -> s);
    }

    /** Merely chilled is said, and said more quietly — it is a discomfort, not an emergency. */
    @Test void beingChilledIsMentionedWithoutAlarm() {
        String s = woke(true, true, "Cold");
        assertFalse(s.contains("warm through"), () -> "still no warmth claim: " + s);
        assertTrue(s.contains("chill has not quite left you"), () -> s);
        assertFalse(s.contains("this is what ends you"), () -> "but no emergency either: " + s);
    }

    /**
     * EVERY SLEEPING ARRANGEMENT, not just the one in the report. Only the sheltered-and-bedded line ever
     * claimed warmth outright, but a body can wake hypothermic from any of the four, and all four must say so.
     */
    @Test void everyArrangementReportsTheCold() {
        for (boolean sheltered : new boolean[]{true, false})
            for (boolean bedded : new boolean[]{true, false}) {
                String s = woke(sheltered, bedded, "Hypothermic");
                assertTrue(s.contains("the cold has not gone out of you"),
                    () -> "sheltered=" + sheltered + " bedded=" + bedded + ": " + s);
                assertFalse(s.contains("warm through"),
                    () -> "sheltered=" + sheltered + " bedded=" + bedded + ": " + s);
            }
    }

    /**
     * AND A STARVED BODY THAT IS ALSO FROZEN HEARS BOTH. #999 made the prose admit when hunger, not the night,
     * limited the rest; the two conditions are independent and a Chronicle can be in both.
     */
    @Test void hungerAndColdAreBothReported() {
        String s = ChronicleActionService.sleepNarration(true, true, true, "4 hours", true, "Hypothermic");
        assertTrue(s.contains("sleep cannot stand in for a meal"), () -> "the hunger (#999): " + s);
        assertTrue(s.contains("the cold has not gone out of you"), () -> "and the cold (#1019): " + s);
    }

    /** A death in the night is still a death in the night; no temperature remark follows it. */
    @Test void aFatalSleepSaysNothingAboutWarmth() {
        String s = ChronicleActionService.sleepNarration(false, true, true, "4 hours", false, "Hypothermic");
        assertTrue(s.contains("slip beyond waking"), () -> s);
        assertFalse(s.contains("get to heat"), () -> "there is no one left to warm: " + s);
    }
}
