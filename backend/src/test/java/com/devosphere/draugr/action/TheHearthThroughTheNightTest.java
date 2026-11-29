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

    private static String said(int fuelAtBedtime, int minutesSlept) {
        return ChronicleActionService.theHearthThroughTheNight(fuelAtBedtime, minutesSlept);
    }

    /** The case from the report: banked to seven hours bare-handed, eight asked for. */
    @Test void sevenHoursBankedAgainstAnEightHourNight() {
        String s = said(420, 480);
        assertTrue(s.contains("7 hours of fuel"), () -> s);
        assertTrue(s.contains("8 hours of sleep"), () -> s);
        assertTrue(s.contains("burned out an hour short"), () -> "and the gap is named: " + s);
        assertTrue(s.contains("slept the last of the night cold"), () -> s);
        assertTrue(s.contains("poker"), () -> "with the one thing that would have covered it: " + s);
    }

    /** With a poker the same night is covered, and the Chronicle is told so. */
    @Test void aPokerBankedFireSeesTheNightOut() {
        String s = said(540, 480);
        assertTrue(s.contains("still holding when you woke"), () -> s);
        assertFalse(s.contains("cold"), () -> "nothing to warn about: " + s);
        assertFalse(s.contains("short"), () -> s);
    }

    /**
     * EXACTLY ENOUGH IS ENOUGH. An off-by-one here would report a fire that lasted as having failed, which is
     * worse than silence — it would send a player to gather wood they did not need.
     */
    @Test void exactlyEnoughLasts() {
        assertTrue(said(480, 480).contains("still holding"), "480 against 480 held");
        assertTrue(said(479, 480).contains("short"), "and one minute less did not");
    }

    /**
     * A COLD HEARTH SAYS NOTHING. A Chronicle sleeping rough has not failed to keep a fire they never lit, and
     * the sleep narration already reports shelter and bedding. Adding a reproach here would be the game
     * inventing a failure out of a choice.
     */
    @Test void noFireIsNotAFailedFire() {
        assertEquals("", said(0, 480));
        assertEquals("", said(0, 60));
    }

    /**
     * A SHORT SHORTFALL DOES NOT LECTURE. Twenty minutes short of a nap is worth stating and not worth advice;
     * the poker line is held for a gap big enough to be worth acting on.
     */
    @Test void theAdviceIsKeptForAGapWorthActingOn() {
        String small = said(100, 120);
        assertTrue(small.contains("short"), () -> small);
        assertFalse(small.contains("poker"), () -> "no lecture over twenty minutes: " + small);
        assertTrue(said(60, 180).contains("poker"), "but two hours short earns it");
    }
}
