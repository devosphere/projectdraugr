package com.devosphere.draugr.ecology;

import java.util.List;

/**
 * WHAT WALKED INTO A TRAP, AND WHETHER ANYTHING DID (#1026, extracted for #1051).
 *
 * <p>Three decisions used to sit inline in {@code WildlifeEncounterService.checkTrap}, each one a slice of a
 * string's hash code: has it caught, was it its quarry, and which one. The arithmetic was sound — that was
 * measured, not assumed — but it could only be exercised by setting a trap, advancing a clock and reading a
 * row back, sixty times over, and then asserting a PROPORTION on the result.
 *
 * <p><b>WHY THAT HAD TO MOVE.</b> {@code ACrayfishTrapIsSetNotRebuiltIntegrationTest} did exactly that and
 * <b>failed 2.08% of CI runs by construction</b>. Measured over 200,000 simulated runs of its own loop: a
 * crayfish trap at that water admits nine species and names one, so the true crayfish share is
 * {@code 0.5 + 0.5/9 = 55.5%} — and the test asserted it was at least 40% across a mean of 42 catches. One
 * run in forty-eight falls below that bar with nothing wrong anywhere. It went red on PR #1106, whose change
 * cannot reach this code at all.
 *
 * <p>#1051's own lesson, recorded when five tests spent 907 seconds of every CI run measuring one random
 * expression through the stack: <i>extract the arithmetic and assert the closed form; never cut the sample
 * size.</i> The closed form is {@link #quarryShare}, which is a formula and not an experiment, and the draws
 * below are swept four hundred thousand times in milliseconds with no database at all.
 *
 * <p>THE KEY IS THE TRAP AND THE HOUR, NEVER THE LOOK. #1026 required that "what walked into a trap is a fact
 * about the trap", because the original keyed on the action's own hash and so a Chronicle standing over an
 * aged snare could check it ten times for ten independent chances. Two looks in the same hour must see the
 * same trap holding the same animal; an hour later the draw is new, because the trap has stood an hour longer.
 * That is a property of this class now and {@code TrapDrawTest} holds it directly.
 */
public final class TrapDraw {

    private TrapDraw() { }

    /**
     * One trap, one hour, one answer — the seed every decision below is a different slice of.
     *
     * <p><b>AND THE HOUR HAS TO REACH THE SLICES, which it did not.</b> The seed was the bare
     * {@code (trapId + ":" + hoursOut).hashCode()}, and consecutive hours differ in one digit of that string,
     * so consecutive seeds differ <b>by exactly one</b>: 1747036189, 1747036190, 1747036191. The catch gate
     * takes {@code mod 100} off the low bits and moves with it, but every other decision reads HIGH bits —
     * bit twelve for the coin, bits four and up for the species — and plus-one almost never carries that far.
     *
     * <p>So #1026's own claim, written in the comment this replaced — "an hour later the draw is new, because
     * the trap has stood an hour longer" — was false in all but a few cases. Measured once the arithmetic was
     * extractable: checking a trap an hour later gave a DIFFERENT animal {@code 63} times in 2,000, where the
     * draw's own shape says it should be about two thirds. A trap that caught a dace at noon had caught a dace
     * at one, at two and at three. Nobody could see it, because the only way to look was through sixty rounds
     * of a database asserting a proportion — which is the argument for extraction in one paragraph.
     *
     * <p>Mixed with a 32-bit avalanche (the murmur3 finalizer) so one bit of input moves every bit of output.
     * Same input, same answer, which is the property two looks in one hour depend on; a different hour is now
     * genuinely a different draw. The distributions are unchanged and still measured below.
     */
    static int seedOf(String trapId, long hoursOut) {
        return avalanche((trapId + ":" + hoursOut).hashCode());
    }

    /** murmur3's 32-bit finalizer: spreads a one-bit change across the whole word. */
    private static int avalanche(int h) {
        h ^= h >>> 16;
        h *= 0x85ebca6b;
        h ^= h >>> 13;
        h *= 0xc2b2ae35;
        h ^= h >>> 16;
        return h;
    }

    /**
     * Whether the trap is holding anything at all.
     *
     * @param chance the percentage {@code chanceOfACatch} gives for this trap's hours and bait
     */
    public static boolean hasCaught(String trapId, long hoursOut, int chance) {
        return Math.floorMod(seedOf(trapId, hoursOut), 100) < chance;
    }

    /**
     * Whether what it holds is the quarry the trap was made for, rather than honest bycatch.
     *
     * <p>Bit twelve of the seed, which is a fair coin over real trap ids: measured at 50.04% over 400,000
     * draws, and independent of the {@code mod 100} the catch gate takes from the low bits — the two
     * overlapping slices of one hash was the first thing suspected here and the first thing ruled out.
     */
    public static boolean takesItsQuarry(String trapId, long hoursOut) {
        return Math.floorMod(seedOf(trapId, hoursOut) >>> 12, 2) == 0;
    }

    /**
     * What it holds: the quarry half the time, and whatever else the throat admits the rest.
     *
     * <p>A trap named for no species — a fish trap, a basket fish trap, a funnel woven on the spot — passes an
     * empty quarry and fishes the whole admitted water, which is the honest draw for it.
     *
     * @param quarry the species the trap's own name names, already narrowed to those living in this water
     * @param prey   every species the throat admits, in a stable order
     */
    public static String caught(List<String> quarry, List<String> prey, String trapId, long hoursOut) {
        if (prey == null || prey.isEmpty()) return null;
        int seed = seedOf(trapId, hoursOut);
        return quarry != null && !quarry.isEmpty() && takesItsQuarry(trapId, hoursOut)
            ? quarry.get(Math.floorMod(seed >>> 14, quarry.size()))
            : prey.get(Math.floorMod(seed >>> 4, prey.size()));
    }

    /**
     * THE CLOSED FORM: how often a made trap's catch is one of its named quarry.
     *
     * <p>Half the time by the coin, plus the quarry's share of the bycatch draw, since the quarry lives in this
     * water and the throat admits it. A formula rather than an experiment — which is the whole point of
     * extracting this. For a crayfish trap at a wetland, one quarry among nine admitted species, that is
     * {@code 0.5 + 0.5/9 = 0.5556}.
     *
     * @return the expected proportion, or the bycatch-only share when the trap names nothing
     */
    public static double quarryShare(int quarryCount, int preyCount) {
        if (preyCount <= 0) return 0;
        if (quarryCount <= 0) return 0;
        return 0.5 + 0.5 * (quarryCount / (double) preyCount);
    }
}
