package com.devosphere.draugr.action;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1000 — WARN BEFORE YOU LIE DOWN, OR AT LEAST SAY WHAT HAPPENED.
 *
 * <p>#1023 raised the banking caps to 420 fuel-minutes bare-handed and 540 with a poker, so an eight-hour night
 * became reachable — but only with a poker. A Chronicle without one banks to seven hours, asks for eight, and
 * was told nothing about the gap. They learned of it by waking cold, which is the same bookkeeping tedium the
 * ticket was filed about, arriving from the other end.
 *
 * <p>Said AFTER THE FACT rather than as a prediction, because the fire genuinely burns down during the sleep:
 * the fuel is read at bedtime, the sleep is resolved, and the sentence describes what the world did.
 */
class TheHearthThroughTheNightTest {

    private static String said(int before, int minutesSlept, int left) {
        return ChronicleActionService.theHearthThroughTheNight(before, minutesSlept, left);
    }

    /** The case from the report: banked to seven hours bare-handed, eight asked for. */
    @Test void sevenHoursBankedAgainstAnEightHourNight() {
        String s = said(420, 480, 0);
        assertTrue(s.contains("7 hours of fuel"), () -> s);
        assertTrue(s.contains("8 hours of sleep"), () -> s);
        assertTrue(s.contains("burned out an hour short"), () -> "and the gap is named: " + s);
        assertTrue(s.contains("slept the last of the night cold"), () -> s);
        assertTrue(s.contains("poker"), () -> "with the one thing that would have covered it: " + s);
    }

    /** With a poker the same night is covered, and the Chronicle is told so. */
    @Test void aPokerBankedFireSeesTheNightOut() {
        String s = said(540, 480, 60);
        assertTrue(s.contains("still holding when you woke"), () -> s);
        assertFalse(s.contains("cold"), () -> "nothing to warn about: " + s);
        assertFalse(s.contains("short"), () -> s);
    }

    /**
     * EXACTLY ENOUGH LASTS THE NIGHT AND THEN GOES OUT, which is the honest reading and not the one this test
     * first asserted. 480 minutes of fuel against 480 minutes of sleep burns to nothing at the moment of
     * waking: the Chronicle was never cold, and the pit is cold now. "Still holding" would be a lie about the
     * hearth they are looking at, and "burned out short" a lie about the night they had.
     */
    @Test void exactlyEnoughLastsTheNightAndIsThenCold() {
        String exact = said(480, 480, 0);
        assertTrue(exact.contains("cold ash"), () -> "the pit is out: " + exact);
        assertFalse(exact.contains("short"), () -> "but nothing ran short: " + exact);
        assertFalse(exact.contains("slept the last of the night cold"), () -> exact);

        assertTrue(said(479, 480, 0).contains("short"), "and one minute less did run short");
    }

    /**
     * #1020 — THE SENTENCE IS SETTLED BY WHAT IS IN THE PIT, NOT BY A CALCULATION.
     *
     * <p>The reported contradiction, in its own numbers. A hearth banked to "something over 3 hours" was slept
     * on for two, and the narration announced it had held an hour and thirty-five and burned out twenty-five
     * minutes short — while {@code check the fire} on the very next action found it banked with an hour and a
     * half of fuel in it.
     *
     * <p>#1029 read the hearth inside the SLEEP branch, which runs AFTER the clock has already burned the fire
     * down, so the figure it called "bedtime" was the remainder and the night was subtracted twice. The fix
     * passes both numbers, each read when it is true, and lets the REMAINDER decide the sentence: if there are
     * coals in the pit then the fire did not go out, whatever the sums say.
     */
    @Test void aFireWithCoalsLeftIsNeverReportedAsBurnedOut() {
        // 215 before the night, two hours slept, 95 left — the exact shape of the report.
        String s = said(215, 120, 95);
        assertTrue(s.contains("still holding when you woke"), () -> s);
        assertTrue(s.contains("an hour and 35 minutes of fuel in it yet"),
            () -> "and it says what is actually there, which is what check-the-fire will say: " + s);
        assertFalse(s.contains("burned out"), () -> "it did not burn out: " + s);
        assertFalse(s.contains("short"), () -> s);

        // THE OLD BUG, stated as the thing that must not happen: the remainder passed as the before-figure.
        // Were it read that way again, 95 against 120 would announce a 25-minute shortfall.
        String wrong = said(95, 120, 95);
        assertTrue(wrong.contains("still holding"),
            () -> "even misread, a pit with coals in it may not be called burned out: " + wrong);
    }

    /**
     * A COLD HEARTH SAYS NOTHING. A Chronicle sleeping rough has not failed to keep a fire they never lit, and
     * the sleep narration already reports shelter and bedding. Adding a reproach here would be the game
     * inventing a failure out of a choice.
     */
    @Test void noFireIsNotAFailedFire() {
        assertEquals("", said(0, 480, 0));
        assertEquals("", said(0, 60, 0));
    }

    /**
     * A SHORT SHORTFALL DOES NOT LECTURE. Twenty minutes short of a nap is worth stating and not worth advice;
     * the poker line is held for a gap big enough to be worth acting on.
     */
    @Test void theAdviceIsKeptForAGapWorthActingOn() {
        String small = said(100, 120, 0);
        assertTrue(small.contains("short"), () -> small);
        assertFalse(small.contains("poker"), () -> "no lecture over twenty minutes: " + small);
        assertTrue(said(60, 180, 0).contains("poker"), "but two hours short earns it");
    }
}
