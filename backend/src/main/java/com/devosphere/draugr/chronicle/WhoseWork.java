package com.devosphere.draugr.chronicle;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * WHOSE HANDS MADE THIS (GitHub #1013).
 *
 * <p>The bug was a sentence: a Chronicle who walked into a dead predecessor's camp on its first morning was
 * congratulated on a debris hut and a stone-walled fire pit it had never touched. The world persisting past
 * a death is the design; being told you built it is not.
 *
 * <p>#1044 settled that for structures by recording {@code built_by} and sorting a camp into three groups —
 * yours, a predecessor's, and work with nothing to say who raised it. What it did NOT settle is that the
 * question gets asked in more than one place. {@code standingHere} had the three groups; {@code
 * campStocktake} asked the same question of the same ground and kept two, so one camp read <em>"with
 * nothing to say who raised them"</em> when looked at and <em>"none of it your doing"</em> when walked
 * round. The second is the thing the ticket forbids in as many words: <em>"an unknown maker should be
 * described as unknown ... never asserted to be someone else's work."</em>
 *
 * <p>So the question is answered ONCE, here, and the readers ask it instead of each deciding. Pure statics
 * with no database, so every claim below can be held to account without a world.
 *
 * <p>AND THE SAME QUESTION ABOUT A THING IN YOUR HAND. The ticket asks for maker provenance "wherever
 * narration attributes makers", craftable items included, and keeps three ideas apart that are easy to run
 * together: <b>who made it</b>, <b>who holds it now</b>, and <b>who found it</b>. A knife a predecessor
 * knapped and the current Chronicle picked up is theirs to carry and never theirs to have made.
 */
public final class WhoseWork {

    private WhoseWork() { }

    /** Whose work a thing is, as far as the records can say — and no further. */
    public enum Hand {
        /** This Chronicle made it, on record. */
        MINE,
        /** Another Chronicle made it. Which one is deliberately not said; see {@link #of}. */
        ANOTHERS,
        /** It was made, and nothing says by whom. Claims nothing either way. */
        UNKNOWN,
        /** Nobody made it. It came out of the ground, the water, a carcass or a trap. */
        NOBODYS
    }

    /**
     * WHOSE WORK, FROM THE RECORDED MAKER AND NOTHING ELSE.
     *
     * <p>A null maker is {@link Hand#UNKNOWN} and never {@link Hand#ANOTHERS}: sixty-two of the ninety-five
     * structures standing in the live world record no maker, and treating missing provenance as a
     * predecessor's asserts something no record supports. Unknown is the safe way round for a sentence whose
     * whole job is attribution.
     *
     * <p>WHICH Chronicle is not returned, on purpose. Accurate provenance in the database is not knowledge
     * in the character's head, and the ticket asks for that line to be kept — a predecessor's work is "left
     * by an earlier Chronicle" and never "Chronicle 55's".
     */
    public static Hand of(UUID maker, UUID asking) {
        if (maker == null || asking == null) return Hand.UNKNOWN;
        return maker.equals(asking) ? Hand.MINE : Hand.ANOTHERS;
    }

    /**
     * WHOSE WORK A THING IN YOUR HAND IS, which takes the origin as well as the maker.
     *
     * <p>A missing maker means two different things depending on how the object came to be, and conflating
     * them is how "it was crafted by hand" ended up being said of a stone picked up off a hillside. Nobody
     * knapped a berry; a knife with no recorded maker was knapped by SOMEBODY. The first is
     * {@link Hand#NOBODYS} and gets no attribution at all; the second is {@link Hand#UNKNOWN} and says so.
     */
    public static Hand of(String originTransition, UUID maker, UUID asking) {
        if (!somebodyShapedIt(originTransition)) return Hand.NOBODYS;
        if (anotherPeopleShapedIt(originTransition)) return Hand.ANOTHERS;
        return of(maker, asking);
    }

    // =================================================================================================
    // WHERE A THING IN YOUR HAND CAME FROM
    //
    // Every item records how it entered the world, as the transition type on its first object_transition
    // row. Twenty-one kinds are written by the game and ExaminationService.originLine knew three of them --
    // one of which ("GATHERED") nothing has ever written -- so nearly every real origin fell through to
    // "its beginning is not written plainly on it" about objects whose beginning was written down exactly.
    //
    // These sets are the authority for both questions asked of an origin: was this MADE, and if so, by a
    // Chronicle or by somebody else. They are closed, and held to the codebase rather than to my memory of
    // it: every transition type reaching item creation is a string literal at its call site, and
    // WhoseWorkIsThisTest reads them back out of the source.
    // =================================================================================================

    /** A Chronicle's own hands shaped it, so there is a maker and the maker is a Chronicle. */
    private static final Set<String> SHAPED_BY_A_CHRONICLE =
        Set.of("CRAFTED", "PROCESSED", "ASSEMBLED", "COOKED_AT_FIRE");

    /**
     * Made, but not by any Chronicle — a native people's own work (#109), come by through trade, a gift or
     * shared labour. There is a maker, it is emphatically not you, and the Chronicle knows perfectly well
     * where it came from because they were handed it. A different sentence from both "yours" and
     * "nothing says".
     */
    private static final Set<String> ANOTHER_PEOPLES_WORK = Set.of(
        "MADE_BY_COMMUNITY", "MADE_BY_THEIR_OWN_HANDS", "SHARED_LABOUR");

    /**
     * Taken from the world rather than made in it: no maker exists to attribute it to.
     *
     * <p>Three of these took deciding rather than listing, and all three are deliberately NOT makings:
     *
     * <ul>
     *   <li>{@code SALVAGED} — stripping a thing for its material recovers what was already there. The
     *       planks off a dismantled rack were made by whoever made the rack, so crediting them to the one
     *       who pulled it apart would be the original bug wearing a different hat.</li>
     *   <li>{@code GATHERED_BY_COMMUNITY} and {@code PUT_BY_COMMUNITY} — a people's gathered stock and
     *       their stores. Gathered and kept, not made, however they came by it.</li>
     * </ul>
     */
    private static final Set<String> TAKEN_FROM_THE_WORLD = Set.of(
        "GATHERED", "FORAGED_FROM_GROUND", "COLLECTED", "COPPICED", "HARVESTED_CROP", "CAUGHT_FROM_WATER",
        "HARVESTED_FROM_CARCASS", "RECOVERED_FROM_TRAP", "TAKEN_FROM_TRAP", "TAKEN_FROM_SNARE",
        "TAKEN_FROM_WEIR", "TAKEN_FROM_A_NEST", "TAKEN_FROM_TAMED_ANIMAL", "SALVAGED",
        "GATHERED_BY_COMMUNITY", "PUT_BY_COMMUNITY");

    /** Whether a Chronicle's hands made the thing, which is the only case {@code made_by} can speak for. */
    public static boolean aChronicleShapedIt(String originTransition) {
        return originTransition != null && SHAPED_BY_A_CHRONICLE.contains(originTransition);
    }

    /** Whether it came from a people's own hands rather than a Chronicle's (#109). */
    public static boolean anotherPeopleShapedIt(String originTransition) {
        return originTransition != null && ANOTHER_PEOPLES_WORK.contains(originTransition);
    }

    /** Whether anyone at all made it, Chronicle or otherwise. */
    public static boolean somebodyShapedIt(String originTransition) {
        return aChronicleShapedIt(originTransition) || anotherPeopleShapedIt(originTransition);
    }

    /** Every origin the game writes, so a test can hold these sets to the code rather than to a claim. */
    public static Set<String> everyOriginWeWrite() {
        Set<String> all = new HashSet<>(SHAPED_BY_A_CHRONICLE);
        all.addAll(ANOTHER_PEOPLES_WORK);
        all.addAll(TAKEN_FROM_THE_WORLD);
        return Collections.unmodifiableSet(all);
    }
}
