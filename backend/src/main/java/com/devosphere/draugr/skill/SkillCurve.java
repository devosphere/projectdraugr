package com.devosphere.draugr.skill;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/**
 * WHAT COMPETENCE BUYS, AS ARITHMETIC (#1132). Pure and static, so every curve the game uses is tested without a
 * database, and every resolver that reads a skill reads it the same way.
 *
 * <p>The shape is front-loaded and bounded: {@code shape(c) = (1 - e^(-K c)) / (1 - e^(-K))}, which is 0 for a
 * novice, 1 for a master, monotonic, and concave -- the first season of practice teaches most, and the last
 * few points of mastery change little. There is no loop in it: an effect is read once, on the competence the
 * action was resolved with, before that action's own practice is credited.
 *
 * <p>The profile numbers (V530, {@code skill_performance_profile}) say how far each metric can move at
 * mastery; this class says how far it has moved at a given competence. Nothing here can make a cost zero,
 * a chance certain, or a recipe need less than it needs.
 */
public final class SkillCurve {

    private SkillCurve() { }

    /** How steep the early gains are. 3 puts about a third of the effect at competence 0.12 and 90% at 0.70. */
    static final double K = 3.0;

    /** The fraction of a profile's full effect reached at this competence, 0..1. */
    public static double shape(double competence) {
        double c = clamp01(competence);
        return (1 - Math.exp(-K * c)) / (1 - Math.exp(-K));
    }

    /**
     * A chance or quality, lifted by competence into the HEADROOM above it: {@code p + gain * shape * (1 - p)}.
     * A master with a 0.40 profile turns 0.50 into at most 0.70 and 0.90 into at most 0.94 -- never certainty,
     * and never more than was possible to gain.
     */
    public static double success(double baseline, double competence, double successAtMastery) {
        double p = clamp01(baseline);
        return p + successAtMastery * shape(competence) * (1 - p);
    }

    /** A cost multiplier between 1 (novice) and {@code atMastery} (master). Used for energy and active time. */
    public static double multiplier(double competence, double atMastery) {
        return 1 - (1 - atMastery) * shape(competence);
    }

    /**
     * Active minutes for work a novice does in {@code baseline} minutes. Never below one minute and never
     * below the profile's floor, so skilled work is never instant and never free of the time it really needs.
     */
    public static int activeMinutes(int baseline, double competence, double timeAtMastery) {
        if (baseline <= 0) return baseline;
        long effective = Math.round(baseline * multiplier(competence, timeAtMastery));
        return (int) Math.max(1, Math.max((long) Math.ceil(baseline * timeAtMastery - 1e-9), effective));
    }

    /** Active energy for work a novice pays {@code baseline} for. Never below the profile's share of it. */
    public static double activeEnergy(double baseline, double competence, double energyAtMastery) {
        if (baseline <= 0) return baseline;
        return baseline * multiplier(competence, energyAtMastery);
    }

    /**
     * The AVOIDABLE loss a worker of this competence still suffers, as a fraction of what a novice loses.
     * Applied only to loss -- miscuts, spoiled batches, bait taken, a shattered core -- and never to a
     * recipe's indispensable inputs: two hides are needed at any competence.
     */
    public static double lossKept(double competence, double wasteKeptAtMastery) {
        return multiplier(competence, wasteKeptAtMastery);
    }

    /**
     * Whole units from an expected fractional amount, without a per-action rounding exploit. Always rounding
     * down would make a small saving never happen; always rounding up would let a player farm it by splitting
     * work into many small acts. Instead the fraction is a deterministic draw keyed on the action: the
     * expectation is exact over many acts, and a replay of the SAME action rounds the same way (idempotent).
     */
    public static int wholeUnits(double expected, UUID action, String salt) {
        if (expected <= 0) return 0;
        int whole = (int) Math.floor(expected);
        double fraction = expected - whole;
        return whole + (unitDraw(action, salt) < fraction ? 1 : 0);
    }

    /** A number in [0, 1) fixed by the action and a salt, so the same act always draws the same. */
    static double unitDraw(UUID action, String salt) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(String.valueOf(action).getBytes(StandardCharsets.UTF_8));
            sha.update((byte) '|');
            sha.update(String.valueOf(salt).getBytes(StandardCharsets.UTF_8));
            byte[] d = sha.digest();
            long bits = 0;
            for (int i = 0; i < 7; i++) bits = (bits << 8) | (d[i] & 0xff);
            return bits / (double) (1L << 56);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static double clamp01(double v) {
        return Double.isNaN(v) ? 0 : Math.max(0, Math.min(1, v));
    }
}
