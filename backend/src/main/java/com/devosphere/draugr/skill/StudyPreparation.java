package com.devosphere.draugr.skill;

/**
 * WHAT IS UNDERSTOOD BEFORE THE HANDS KNOW IT — #954's "study and instruction can improve preparation
 * and learning, while practical experience develops both execution and understanding. Mastery requires
 * relevant practice."
 *
 * <p>Pure arithmetic, no database, so the whole shape of it can be held to account without a world:
 * the same reason {@code Exertion}, {@code StoneSuitability}, {@code TravelPace} and {@code TrapDraw}
 * are statics in this package's neighbours.
 *
 * <h2>Why preparation is a multiplier and never a proficiency</h2>
 *
 * <p>The ticket is explicit that <b>mastery requires relevant practice</b>, and it warns against
 * "recursive gain loops". Both are answered by the same decision: study writes nothing to
 * {@code chronicle_skill_practice.proficiency}. It raises an understanding that multiplies what the
 * NEXT real act teaches, and does so only where there is inexperience for it to act on. Reading about
 * the anvil makes your first hour there less wasteful. It does not make you a smith, and no amount of
 * it ever will, because:
 *
 * <ul>
 *   <li>{@link #preparednessFor} is weighted by {@code (1 - proficiency)}, so its help fades as the
 *       hands learn and is worth nothing at all to a master;</li>
 *   <li>{@link #understandingAfterStudy} saturates — the tenth reading of one subject teaches far less
 *       than the first — and is capped well below certainty;</li>
 *   <li>{@link #understandingSpentOnPractice} consumes it. Preparation is <i>spent</i> by being used,
 *       which is what the word means. You cannot study once and draw on it forever;</li>
 *   <li>{@link #understandingAfterDecay} fades what is never put to use.</li>
 * </ul>
 *
 * <p>Nothing here reads a skill's proficiency to decide understanding, and nothing reads understanding
 * to decide understanding. The loop the ticket warns about has no edge to travel along.
 */
public final class StudyPreparation {

    private StudyPreparation() { }

    /** The most one sitting with a subject can add, before saturation is applied. */
    static final double MOST_FROM_ONE_SITTING = 0.18;

    /**
     * How far understanding alone can ever reach. Deliberately short of certainty and short of the
     * {@code 1.0} a practised skill approaches: a person who has read everything and done nothing
     * knows a great deal and can do little, and this number is that sentence.
     */
    static final double CEILING = 0.60;

    /** Sittings at one subject before saturation has halved what another one is worth. */
    static final double SITTINGS_TO_HALVE = 4.0;

    /**
     * How much a full head of understanding can multiply what one act teaches, at most — a novice who
     * has prepared learns a little over half again as fast as one who walked in cold. Bounded because
     * #954 asks for "bounded assistance" everywhere it asks for assistance at all.
     */
    static final double HELPS_AT_MOST = 0.55;

    /** The share of understanding one act of real practice spends. */
    static final double SPENT_BY_PRACTICE = 0.25;

    /** Hours for unused understanding to fade by half. Eleven days: a slow fade, but a fade. */
    static final double HOURS_TO_HALVE = 264.0;

    private static double held(double understanding) {
        return Double.isNaN(understanding) ? 0.0 : Math.max(0.0, Math.min(CEILING, understanding));
    }

    /**
     * Understanding after one sitting with this subject — a reading, or an hour at the elbow of
     * somebody who does the work.
     *
     * <p>Saturating in two ways at once, and both are needed. {@code sittings} is how often this
     * chronicle has studied THIS subject, so the twentieth reading of one page is nearly worthless;
     * and the step is taken against the remaining room below {@link #CEILING}, so understanding
     * approaches its limit and never arrives. Without the first, one page read in a loop would be a
     * farm. Without the second, enough different pages would be.
     *
     * @param understanding what is understood now, 0..{@link #CEILING}
     * @param sittings      how many times this subject has been studied before, 0 upward
     */
    public static double understandingAfterStudy(double understanding, int sittings) {
        double now = held(understanding);
        double saturation = 1.0 / (1.0 + Math.max(0, sittings) / SITTINGS_TO_HALVE);
        double room = (CEILING - now) / CEILING;
        return Math.min(CEILING, now + MOST_FROM_ONE_SITTING * saturation * room);
    }

    /**
     * What one act of practice multiplies its gain by, given what was understood going in.
     *
     * <p>Weighted by inexperience, which is the whole of why this cannot become mastery: at
     * {@code proficiency = 0} a prepared head is worth its full {@link #HELPS_AT_MOST}, and at
     * {@code proficiency = 1} it is worth exactly nothing. The curve between is linear on purpose —
     * there is no evidence in this project for a cleverer shape, and a figure invented to look
     * sophisticated is worse than one that can be read off.
     *
     * <p>Always at least 1.0: preparation cannot make an act teach less than it would have.
     */
    public static double preparednessFor(double understanding, double proficiency) {
        double prof = Double.isNaN(proficiency) ? 0.0 : Math.max(0.0, Math.min(1.0, proficiency));
        return 1.0 + HELPS_AT_MOST * held(understanding) * (1.0 - prof);
    }

    /**
     * Understanding left after it has been drawn on. Preparation is spent by being used — the word
     * means readiness for a thing not yet done, and once it is done it has been spent on it.
     *
     * <p>This is the guard that makes the whole mechanism safe against repetition rather than merely
     * slow: a chronicle who studies once and then works all week is prepared for the first of those
     * acts and ordinary by the last, exactly as a person is.
     */
    public static double understandingSpentOnPractice(double understanding) {
        return held(understanding) * (1.0 - SPENT_BY_PRACTICE);
    }

    /**
     * Understanding after time has passed without the subject being studied or practised. A half-life,
     * because that is what forgetting looks like and because it never reaches zero: something is
     * always kept.
     */
    public static double understandingAfterDecay(double understanding, double hoursSince) {
        if (!(hoursSince > 0)) return held(understanding);
        return held(understanding) * Math.pow(0.5, hoursSince / HOURS_TO_HALVE);
    }

    /**
     * What the chronicle is told, or null when the sitting changed too little to be worth a sentence.
     * Never a number — the same rule the rest of this package keeps: progression metrics stay off the
     * Body HUD and out of the prose.
     */
    public static String whatWasUnderstood(String displayName, double before, double after) {
        double moved = after - before;
        if (moved < 0.01) return null;
        String subject = displayName == null || displayName.isBlank() ? "the work" : displayName.toLowerCase();
        if (before < 0.01)
            return " Some of it you had never had put to you in order before. You will know what you are "
                 + "looking at, the first time you come to " + subject + " yourself.";
        if (moved >= 0.05)
            return " It settles into place against what you already half-knew about " + subject + ", and "
                 + "something that had been a knack becomes a reason.";
        // Naming the subject here too. The test caught that this one branch did not, and a sentence about
        // what you just studied that does not say what it was is the one of the three least worth having.
        return " Little of it is new to you now -- you have been over " + subject + " before -- but going "
             + "through it again does no harm.";
    }
}
