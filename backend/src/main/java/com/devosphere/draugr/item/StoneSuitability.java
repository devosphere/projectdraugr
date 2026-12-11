package com.devosphere.draugr.item;

import java.util.List;
import java.util.Set;

/**
 * WHY NO STONE IN REACH WILL DO, SAID IN A PERSON'S WORDS (#916).
 *
 * <p>Whether a stone suits a piece of work is answered in ONE place, and that place is the database:
 * {@code stone_suits(object, process)} (V510). It has to be, because two readers ask it — the gate that
 * refuses the work, and the choice of which stone to spend on it. This project has already paid for those
 * two disagreeing: {@code worstGradeAmong} capped a result from the poorest reachable item while the consume
 * took an arbitrary one, so a Chronicle lost the good stock <em>and</em> got the poor result.
 *
 * <p>So this class does not re-answer that question. It answers a different one, which is the half a SQL
 * predicate is bad at: given what the work wants and the best stone the player actually has, <em>which
 * property is missing</em> — because "you cannot do that" is not an answer a player can act on, and
 * "you need a bigger stone" is.
 *
 * <p>Pure statics over plain values, so every sentence can be held to account without a database.
 */
public final class StoneSuitability {

    private StoneSuitability() { }

    /** What a piece of work wants of a stone. A null field means this work does not care. */
    public record Requirement(Set<String> shapes, Integer minMassGrams, Integer maxMassGrams,
                              Integer minSharpness, Integer minSmoothness, String asks) { }

    /** What V504 says an ordinary stone is when nothing was ever recorded about it — an old save's cobble. */
    public static final int ORDINARY_GRAMS = 750;
    public static final String ORDINARY_SHAPE = "IRREGULAR";

    /**
     * The same verdict {@code stone_suits} reaches, for the one caller that has the values in hand rather
     * than an object id: the tests. Production asks the database, so there is still only one definition in
     * the path a player's action takes — and this is held against that definition by
     * {@code AStoneFitForTheWorkTest}, which runs the real function over the same cases.
     */
    public static boolean suits(PhysicalItemService.Stoneness s, Requirement r) {
        if (r == null) return true;
        String shape = s == null ? ORDINARY_SHAPE : s.shape();
        int grams = s == null ? ORDINARY_GRAMS : s.grams();
        int sharp = s == null ? 0 : s.sharpness();
        int smooth = s == null ? 0 : s.smoothness();
        return (r.shapes() == null || r.shapes().isEmpty() || r.shapes().contains(shape))
            && (r.minMassGrams() == null || grams >= r.minMassGrams())
            && (r.maxMassGrams() == null || grams <= r.maxMassGrams())
            && (r.minSharpness() == null || sharp >= r.minSharpness())
            && (r.minSmoothness() == null || smooth >= r.minSmoothness());
    }

    /**
     * THE ONE THING MOST WRONG WITH THE BEST STONE THE PLAYER HAS, or null if it suits.
     *
     * <p>One property, not a list. A player told "it is too small, the wrong shape, too dull and too rough"
     * learns nothing they can act on; a player told "it is too small" goes and finds a bigger one. Ordered by
     * what a person would notice first and can most easily fix by looking elsewhere: size, then shape, then
     * the edge, then the surface.
     */
    public static String whatIsWrong(PhysicalItemService.Stoneness s, Requirement r) {
        if (r == null || suits(s, r)) return null;
        String shape = s == null ? ORDINARY_SHAPE : s.shape();
        int grams = s == null ? ORDINARY_GRAMS : s.grams();
        int sharp = s == null ? 0 : s.sharpness();
        int smooth = s == null ? 0 : s.smoothness();

        if (r.minMassGrams() != null && grams < r.minMassGrams()) return "too small";
        if (r.maxMassGrams() != null && grams > r.maxMassGrams()) return "too big";
        if (r.shapes() != null && !r.shapes().isEmpty() && !r.shapes().contains(shape)) return "the wrong shape";
        if (r.minSharpness() != null && sharp < r.minSharpness()) return "too blunt";
        if (r.minSmoothness() != null && smooth < r.minSmoothness()) return "too rough";
        return "not right for it";
    }

    /**
     * WHAT THE PLAYER IS TOLD when the work is refused for want of a fit stone.
     *
     * <p>Three things, in the order a person needs them: that the stones in reach will not do, what is wrong
     * with the best of them, and what to go and look for. The last comes from the catalogue
     * ({@code process_stone_requirement.asks}), so the sentence is authored next to the rule it explains and
     * cannot drift from it.
     *
     * @param stoneName  the catalogue's word for the input, never its key
     * @param inReach    how many of them the Chronicle can reach; 0 is a different sentence
     * @param wrongWith  the verdict from {@link #whatIsWrong} on the best one, or null if there were none
     */
    public static String refusal(String stoneName, int inReach, String wrongWith, String asks) {
        if (inReach <= 0) {
            return "You have no " + stoneName + " within reach to work. What this takes is "
                + asks + ".";
        }
        String best = inReach == 1
            ? "You turn the " + stoneName + " over in your hands, and it is " + wrongWith + " for this."
            : "You go through the " + inReach + " " + plural(stoneName) + " you have, and the best of them is still "
                + wrongWith + " for this.";
        return best + " What this takes is " + asks + ".";
    }

    /** Crude but sufficient: the inputs this is ever asked about are catalogue nouns like "field stone". */
    static String plural(String name) {
        if (name == null || name.isBlank()) return "stones";
        if (name.endsWith("s") || name.endsWith("x") || name.endsWith("ch") || name.endsWith("sh")) return name + "es";
        return name + "s";
    }

    /** The order {@link #whatIsWrong} reports in, so a test can state the policy rather than restate the code. */
    public static final List<String> NOTICED_IN_THIS_ORDER =
        List.of("too small", "too big", "the wrong shape", "too blunt", "too rough");
}
