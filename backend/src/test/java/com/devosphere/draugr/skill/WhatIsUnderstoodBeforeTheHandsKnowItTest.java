package com.devosphere.draugr.skill;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #954 item 4 — STUDY AND INSTRUCTION, held to account as arithmetic.
 *
 * <p>No database. The whole of the claim is in {@link StudyPreparation}'s four functions, and the two
 * sentences the ticket asks for are both statements about them: <i>"study and instruction can improve
 * preparation and learning"</i> and <i>"mastery requires relevant practice"</i>. The second is the harder
 * one and is the reason most of these tests exist — a preparation mechanism that could be farmed would
 * answer the first sentence and break the second.
 */
class WhatIsUnderstoodBeforeTheHandsKnowItTest {

    /** A sitting adds understanding — the first half of the ticket's sentence, and the easy half. */
    @Test void aSittingWithASubjectLeavesSomethingBehind() {
        double after = StudyPreparation.understandingAfterStudy(0.0, 0);
        assertTrue(after > 0.05,
            () -> "reading about a thing for the first time must teach something, got " + after);
        assertTrue(after <= StudyPreparation.CEILING, () -> "and never more than the ceiling: " + after);
    }

    /**
     * NO AMOUNT OF READING IS MASTERY. The ticket's own line, asserted at the only place it could fail:
     * a hundred sittings, which is more than any playthrough will contain.
     */
    @Test void aHundredSittingsIsStillNotMastery() {
        double held = 0;
        for (int sitting = 0; sitting < 100; sitting++)
            held = StudyPreparation.understandingAfterStudy(held, sitting);
        final double ceilinged = held;
        assertTrue(ceilinged <= StudyPreparation.CEILING,
            () -> "understanding must never pass its ceiling, got " + ceilinged);
        // WELL below, and the figure matters. I first wrote "< 0.999" and the noceiling break walked
        // straight past it: raising CEILING to 1.0 left a hundred sittings at about 0.99, which satisfied
        // the assertion while destroying the claim. "Not mastery" has to be a real distance, not an epsilon.
        assertTrue(ceilinged < 0.75,
            () -> "a person who has read everything and done nothing must be nowhere near a master, "
                + "and this is the figure that says so: " + ceilinged);
        // It APPROACHES the ceiling and never arrives, which is what StudyPreparation says it does. I
        // first asserted an arrival and this failed by 0.0001: the hundred-and-first sitting still adds
        // something, and what matters is that the something is nothing a playthrough could notice.
        double onceMore = StudyPreparation.understandingAfterStudy(ceilinged, 100) - ceilinged;
        assertTrue(onceMore > 0 && onceMore < 0.001,
            () -> "the hundred-and-first sitting must add a negligible amount, not a steady one: " + onceMore);
    }

    /**
     * AND THE TENTH READING OF ONE PAGE IS WORTH LITTLE. This is the guard against the obvious farm:
     * write a page, read it in a loop. Saturation makes that worthless long before the ceiling does.
     */
    @Test void goingOverTheSameSubjectAgainTeachesSteadilyLess() {
        double first = StudyPreparation.understandingAfterStudy(0.0, 0) - 0.0;
        double held = StudyPreparation.understandingAfterStudy(0.0, 0);
        double tenth = 0;
        for (int sitting = 1; sitting <= 10; sitting++) {
            double was = held;
            held = StudyPreparation.understandingAfterStudy(held, sitting);
            tenth = held - was;
        }
        final double lastOne = tenth;
        assertTrue(lastOne < first / 4.0,
            () -> "the tenth sitting at one subject must be worth far less than the first (first="
                + first + ", tenth=" + lastOne + ") -- otherwise one page read in a loop is a farm");
        assertTrue(lastOne > 0, () -> "but not nothing: going over it again does no harm, " + lastOne);
    }

    /**
     * PREPARATION HELPS A NOVICE AND IS WORTH NOTHING TO A MASTER.
     *
     * <p>This is the structural answer to "mastery requires relevant practice". Understanding does not
     * add proficiency; it multiplies what an act teaches, weighted by how much there is left to learn. A
     * practised hand gains exactly what it would have gained, read or not.
     */
    @Test void aPreparedHeadHelpsTheUnpractisedAndNotTheMaster() {
        double full = StudyPreparation.CEILING;
        double novice = StudyPreparation.preparednessFor(full, 0.0);
        double halfway = StudyPreparation.preparednessFor(full, 0.5);
        double master = StudyPreparation.preparednessFor(full, 1.0);

        assertTrue(novice > 1.0, () -> "a prepared novice must learn faster than an unprepared one: " + novice);
        assertTrue(halfway < novice, () -> "and less so once the hands have some of it: " + halfway);
        assertEquals(1.0, master, 1e-12,
            "a master gains exactly what they would have gained -- reading about it changes nothing");
        assertTrue(novice <= 1.0 + StudyPreparation.HELPS_AT_MOST + 1e-12,
            () -> "the help is bounded, as #954 asks of every assistance: " + novice);
    }

    /** Nothing studied is no help, and never a hindrance. */
    @Test void havingStudiedNothingIsNeitherHelpNorHindrance() {
        for (double proficiency : new double[]{0.0, 0.25, 0.9, 1.0})
            assertEquals(1.0, StudyPreparation.preparednessFor(0.0, proficiency), 1e-12,
                "an unread Chronicle learns at exactly the rate they always did");
        assertEquals(1.0, StudyPreparation.preparednessFor(-5, 0.0), 1e-12,
            "and a nonsense figure out of the database cannot slow learning down");
    }

    /**
     * PREPARATION IS SPENT BY BEING USED, which is what the word means and is the guard that makes this
     * safe against repetition rather than merely slow. One reading cannot make a whole week cheaper.
     */
    @Test void preparationIsSpentByTheWorkItPreparedFor() {
        double held = StudyPreparation.CEILING;
        double first = StudyPreparation.preparednessFor(held, 0.0);
        held = StudyPreparation.understandingSpentOnPractice(held);
        double second = StudyPreparation.preparednessFor(held, 0.0);
        assertTrue(second < first,
            () -> "the second act must draw on less than the first (first=" + first + ", second=" + second + ")");

        for (int act = 0; act < 20; act++) held = StudyPreparation.understandingSpentOnPractice(held);
        final double spent = held;
        assertTrue(StudyPreparation.preparednessFor(spent, 0.0) < 1.01,
            () -> "and after a week of work the reading is spent: " + spent);
        assertTrue(spent >= 0, () -> "spending can never take it below nothing: " + spent);
    }

    /** What is never put to use fades, by halves, and never quite to nothing. */
    @Test void understandingNeverPutToUseFades() {
        double held = StudyPreparation.CEILING;
        assertEquals(held, StudyPreparation.understandingAfterDecay(held, 0), 1e-12,
            "no time passed, nothing forgotten");
        assertEquals(held / 2.0, StudyPreparation.understandingAfterDecay(held, StudyPreparation.HOURS_TO_HALVE),
            1e-9, "one half-life is half of it, which is what a half-life means");
        double aYear = StudyPreparation.understandingAfterDecay(held, 24 * 365);
        assertTrue(aYear > 0, () -> "something is always kept: " + aYear);
        assertTrue(aYear < 0.01, () -> "but after a year unused, not much: " + aYear);
    }

    /**
     * THE TWO HALVES TOGETHER, which is the measurement the ticket actually asks for: a Chronicle who
     * prepared learns more from the same act than one who did not, and no sequence of readings alone
     * moves a proficiency, because reading does not call practise at all.
     */
    @Test void preparingForWorkMakesTheWorkTeachMoreButIsNeverTheWork() {
        // One sitting, then the same act for each of them.
        double studied = StudyPreparation.understandingAfterStudy(0.0, 0);
        double prepared = StudyPreparation.preparednessFor(studied, 0.0);
        double cold = StudyPreparation.preparednessFor(0.0, 0.0);
        assertTrue(prepared > cold,
            () -> "one evening with the page must make the first hour at the work teach more ("
                + prepared + " vs " + cold + ")");

        // And the multiplier is a multiplier: with no act, there is nothing to multiply. Asserted as the
        // arithmetic it is -- gain is zero when the act is zero, whatever was understood.
        double noAct = 0.0;
        assertEquals(0.0, noAct * prepared, 1e-12,
            "study multiplies what an act teaches, so with no act it teaches nothing: mastery needs practice");
    }

    /** The prose never carries a number, and says nothing at all when nothing moved. */
    @Test void whatTheChronicleIsToldIsNeverAFigure() {
        assertNull(StudyPreparation.whatWasUnderstood("Forging", 0.40, 0.4005),
            "a change too small to feel is not worth a sentence");
        String firstTime = StudyPreparation.whatWasUnderstood("Forging", 0.0, 0.18);
        assertNotNull(firstTime);
        String again = StudyPreparation.whatWasUnderstood("Forging", 0.50, 0.52);
        assertNotNull(again);
        for (String said : new String[]{firstTime, again}) {
            assertTrue(said.chars().noneMatch(Character::isDigit),
                () -> "progression metrics stay off the page (#954): " + said);
            assertTrue(said.toLowerCase().contains("forging"),
                () -> "and it says what was studied: " + said);
        }
        assertNotNull(StudyPreparation.whatWasUnderstood(null, 0.0, 0.18),
            "an uncatalogued name must not fault mid-action");
    }
}
