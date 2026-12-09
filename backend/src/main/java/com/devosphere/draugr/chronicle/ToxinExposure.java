package com.devosphere.draugr.chronicle;

import java.time.Duration;
import java.time.Instant;

/**
 * WHAT A PARTICULAR POISON DOES TO A PARTICULAR BODY (#952).
 *
 * <p>The whole world's toxicology used to be one boolean. {@code flora_definition.is_poisonous} and
 * {@code wildlife_species.toxic} carried it, five things in the catalogue set it — death cap, fly agaric,
 * common toad, fire salamander, great crested newt — and eating any of them produced the same flat twelve
 * points of illness. A death cap and a fly agaric were the same fact about the world.
 *
 * <p>They are not the same fact. V508 gives each substance its own rules; this is the arithmetic that reads
 * them. It is deliberately a set of pure statics with no database and no Spring: every number below can be
 * held to account without a container, which is the only reason the bounds the ticket asks for ("define
 * dose, recovery, and bounds") are checkable at all.
 *
 * <p><b>The rule this exists to enforce:</b> #952 asks that "repeatedly consuming poison does not universally
 * grant resistance". Tolerance is therefore a property of the SUBSTANCE and never of the eater. A body that
 * eats death cap twice has not learned anything; it has a worse liver. {@link #toleranceAfter} cannot raise
 * tolerance for a kind that refuses it, because it is handed the kind's own ceiling and a ceiling of zero
 * admits no movement.
 */
public final class ToxinExposure {

    private ToxinExposure() { }

    /**
     * How much of its dose a substance still delivers once a body knows it.
     *
     * <p>Tolerance blunts; it never protects. The cap in V508 is 0.75 and it is a cap on the CEILING, so even
     * the most learnable poison here still lands a quarter of its dose on someone who has met it many times.
     * A poison that could be learned away entirely would be a food.
     */
    public static int doseFelt(int severityPerDose, double tolerance) {
        double blunted = severityPerDose * (1 - clampToUnit(tolerance));
        // Never rounds a real dose away to nothing: something that is catalogued as poison is always felt.
        return Math.max(1, (int) Math.round(blunted));
    }

    /**
     * What this exposure teaches, bounded by what the substance allows.
     *
     * <p>Approaches the ceiling and never reaches it, by closing a fixed fraction of the remaining gap — so
     * the first meeting with fly agaric teaches far more than the twentieth, which is how a body actually
     * hardens to anything. A ceiling of zero (the substance refuses to be learned) returns zero from any
     * starting point, including a value some other code wrote by mistake.
     */
    public static double toleranceAfter(double current, double ceiling, boolean buildsTolerance) {
        if (!buildsTolerance || ceiling <= 0) return 0;
        double held = Math.min(clampToUnit(current), ceiling);
        return held + (ceiling - held) * LEARNED_PER_MEETING;
    }

    /**
     * What the body keeps. This only ever goes up.
     *
     * <p>The counterweight to tolerance, and the reason a second death cap is worse than the first rather
     * than easier. Capped at 1, which is a body that has taken all of that substance it can take.
     */
    public static double harmAfter(double current, double perDose) {
        return Math.min(1, clampToUnit(current) + Math.max(0, perDose));
    }

    /**
     * Whether a dose is still working.
     *
     * <p>Recovery is per-substance: eighteen hours for fly agaric, ten days for amatoxin. A second dose
     * arriving while the first still has hold is the cumulative case the ticket asks for, and the caller
     * uses this to know which it is dealing with.
     */
    public static boolean stillInTheBlood(Instant lastMetAt, int clearsAfterHours, Instant now) {
        if (lastMetAt == null || now == null) return false;
        return now.isBefore(lastMetAt.plus(Duration.ofHours(Math.max(1, clearsAfterHours))));
    }

    /**
     * What a dose landing on top of an unfinished one adds beyond its own weight.
     *
     * <p>Not a doubling. The body is already working on the first dose, so the second arrives into less
     * capacity to deal with it — a surcharge, not a second full hit, because the full hit is counted
     * separately by {@link #doseFelt}.
     */
    public static int doseOnTopOfAnother(int feltDose) {
        return Math.max(1, (int) Math.round(feltDose * ON_TOP_OF_AN_UNFINISHED_DOSE));
    }

    /**
     * The cause written into the causal ledger, from V474's allowed set.
     *
     * <p>EXPOSURE when the body is meeting the thing; ILLNESS when what moved is harm it is keeping. Both
     * are in the CHECK constraint V474 declares, so neither can silently become an unwritable row.
     */
    public static String whyItMoved(boolean learning) {
        return learning ? "EXPOSURE" : "ILLNESS";
    }

    /**
     * Plain words for what just happened, without inventing a diagnosis.
     *
     * <p>#952 is explicit: "narration should describe supported symptoms and trends without inventing
     * diagnoses." So this never names a substance, an organ or a condition — a Chronicle who has eaten an
     * unfamiliar mushroom does not know it is amatoxin, and saying so would be the game knowing something
     * the body cannot. What it reports is whether this felt like last time.
     */
    public static String howItFelt(boolean metBefore, boolean easierThanLast, boolean stillCarryingTheLast) {
        if (!metBefore) return "";
        if (stillCarryingTheLast) {
            return " It arrives on top of something that has not finished with you yet.";
        }
        return easierThanLast
            ? " You have had this before. It is no less unpleasant, but your body seems to know the shape of it."
            : " You have had this before, and knowing it changes nothing about what it does to you.";
    }

    /** How much of the remaining gap to the ceiling one meeting closes. */
    static final double LEARNED_PER_MEETING = 0.34;

    /** What a dose costs extra when the last one has not cleared. */
    static final double ON_TOP_OF_AN_UNFINISHED_DOSE = 0.5;

    private static double clampToUnit(double v) {
        if (Double.isNaN(v)) return 0;
        return Math.max(0, Math.min(1, v));
    }
}
