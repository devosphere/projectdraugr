package com.devosphere.draugr.world;

/**
 * HOW FAST THIS BODY CROSSES THIS GROUND (#1042, requirements 3 and 6).
 *
 * <p>V335 gave every biome a going in minutes a tile, and #1042's fourth requirement made the clock and the
 * charge read the same span for the same journey. What neither read was <b>the body doing the walking</b>.
 * {@code ChroniclePhysiologyService.applyLabor} has scaled the energy of every action by the load on the back
 * since #77 — up to twice the cost at the carry limit — and the clock never asked. So a Chronicle hauling
 * forty kilos of stone across a fen arrived at exactly the same minute as one walking empty-handed, and paid
 * double for the privilege. The same for a body at the end of its strength: "Exhausted" on the Body HUD cost
 * more energy a step and not one minute more.
 *
 * <p><b>One question, one answer.</b> "How laden is this body?" is answered by {@link #ladenness}, and
 * {@code applyLabor}'s own {@code loadFraction} now calls it rather than dividing the two numbers a second
 * time. The figure that refuses a load, the figure that costs a body to carry one, and the figure that slows
 * the walk are the same figure.
 *
 * <p>NEITHER CONSTANT IS INVENTED.
 * <ul>
 *   <li>The load is measured against the <i>sustained</i> carry capacity — what the world says this body can
 *       shoulder all day, with its conditioning, its pack frame, its carry pole and any beast dragging a
 *       travois already counted in. At that capacity the walk is {@value #FULLY_LADEN_SLOWER} slower. Chosen
 *       deliberately below the doubling {@code applyLabor} charges in energy: a laden walker is slower, not
 *       half as fast, and the cost of a heavy load should land mostly on the body rather than on the clock.</li>
 *   <li>The body's strength is measured against <b>30</b>, which is not a new threshold — it is where
 *       {@code ChroniclePhysiologyService.energy} stops saying "Fatigued" and starts saying "Exhausted" on the
 *       Body HUD the player is already reading. A Chronicle told they are exhausted now walks like it, down to
 *       {@value #SPENT_SLOWER} slower at nothing left at all.</li>
 * </ul>
 *
 * <p>WHAT IS DELIBERATELY NOT HERE. Requirement 3 also names walking, wading, climbing, swimming and riding —
 * and asks to "reuse existing systems rather than creating competing models". Those are already read, and not
 * by a second model: the method falls out of the ground, because {@code terrain_going} <i>is</i> the method.
 * Grassland at 15 minutes a kilometre is 4 km/h walking, temperate forest at 22 is 2.7 km/h through
 * undergrowth, wetland at 36 is 1.7 km/h wading, mountain at 40 is 1.5 km/h climbing and ocean at 60 is
 * 1 km/h in the water. Riding has had its own share of the walking time since #108. Adding a movement-method
 * model on top would be the competing model the requirement warns against.
 *
 * <p>A pure static with no Spring and no database, as {@code Exertion}, {@code StoneSuitability} and
 * {@code WorkAssistance} are, so the arithmetic can be held to account without a world to walk in.
 */
public final class TravelPace {

    private TravelPace() { }

    /** How much slower the walk is at the full sustained carry capacity. */
    public static final double FULLY_LADEN_SLOWER = 0.40;

    /** How much slower the walk is with nothing left at all. */
    public static final double SPENT_SLOWER = 0.35;

    /** The Body HUD's own line between "Fatigued" and "Exhausted". Not a threshold invented here. */
    public static final int SPENT_BELOW = 30;

    /**
     * How near this body is to what it can shoulder, 0 to 1.
     *
     * <p>A body with no capacity recorded is unladen rather than infinitely burdened: a missing row must not
     * silently slow every journey in the game, exactly as it must not silently double every cost.
     */
    public static double ladenness(int carriedGrams, int sustainedCapacityGrams) {
        if (sustainedCapacityGrams <= 0) return 0;
        return Math.max(0, Math.min(1.0, carriedGrams / (double) sustainedCapacityGrams));
    }

    /**
     * The multiplier on the going, never below 1.
     *
     * <p>The two effects multiply rather than add, because they compound in the body: a spent Chronicle under a
     * full pack is worse off than the sum of being spent and being laden. Bounded above by construction at
     * 1.40 x 1.35 = 1.89, so no reading of a body can ever make a kilometre take more than about twice as long
     * as the ground says.
     */
    public static double slowdown(double ladenness, int energyLevel) {
        double laden = 1 + FULLY_LADEN_SLOWER * Math.max(0, Math.min(1.0, ladenness));
        double spent = energyLevel >= SPENT_BELOW ? 1.0
            : 1 + SPENT_SLOWER * (SPENT_BELOW - Math.max(0, energyLevel)) / (double) SPENT_BELOW;
        return laden * spent;
    }

    /**
     * The going, as this body walks it. At least a minute, and at least the ground's own figure.
     *
     * @param goingMinutes what the country takes, from {@code terrain_going} and any laid way over it
     */
    public static int minutesFor(int goingMinutes, double ladenness, int energyLevel) {
        if (goingMinutes <= 0) return goingMinutes;
        return Math.max(goingMinutes, (int) Math.round(goingMinutes * slowdown(ladenness, energyLevel)));
    }

    /**
     * WHAT MADE IT SLOW, in the player's words and never in figures — or null when neither did.
     *
     * <p>#1042's sixth requirement asks for "load-related effort" to be reported and says natural-language
     * estimates are sufficient. A journey that took half again as long for a reason the player cannot see is
     * worse than one that was simply long: the clock moved and nothing said why.
     */
    public static String whatSlowedYou(double ladenness, int energyLevel) {
        boolean laden = ladenness >= 0.5;
        boolean spent = energyLevel < SPENT_BELOW;
        if (laden && spent) return "You went slowly, and you went slowly for both reasons: what you were "
            + "carrying and what little was left in you.";
        if (laden) return ladenness >= 0.85
            ? "The pack was the whole journey. You stopped more than you walked, and each start was harder "
              + "than the last."
            : "What you were carrying told on you, and the way was longer for it.";
        if (spent) return energyLevel < 10
            ? "You had nothing left to walk on. It was put one foot down and then find the other, the whole way."
            : "You were too tired for the distance, and it took what a rested body would not have given it.";
        return null;
    }

    /**
     * HOW FAR, in words. One tile is one kilometre (#1042's first requirement), stated where the going is
     * derived, and this is the one place the player hears it said.
     *
     * <p>Never a bare figure past a few: "about nine kilometres" is what a person says, and "9 km" is what a
     * spreadsheet says. The project's narration rule is that prose carries no raw internal numbers.
     */
    public static String farInWords(int tiles) {
        return switch (Math.max(0, tiles)) {
            case 0 -> "no distance at all";
            case 1 -> "a kilometre";
            case 2 -> "a couple of kilometres";
            case 3 -> "three kilometres";
            case 4 -> "four kilometres";
            case 5 -> "five kilometres";
            case 6 -> "six kilometres";
            case 7 -> "seven kilometres";
            case 8 -> "eight kilometres";
            case 9 -> "nine kilometres";
            case 10 -> "ten kilometres";
            default -> tiles <= 15 ? "a dozen kilometres and more"
                 : tiles <= 25 ? "the better part of a day's walk"
                 : "a journey of days";
        };
    }

    /**
     * HOW LONG, in words. The span the clock actually advanced, so the sentence cannot disagree with the time
     * the Chronicle lost.
     */
    public static String longInWords(int minutes) {
        int m = Math.max(0, minutes);
        if (m < 8) return "a few minutes";
        if (m < 20) return "a quarter of an hour";
        if (m < 38) return "half an hour";
        if (m < 53) return "three quarters of an hour";
        if (m < 75) return "an hour";
        if (m < 105) return "an hour and a half";
        if (m < 150) return "a couple of hours";
        if (m < 210) return "three hours";
        if (m < 330) return "most of a morning";
        if (m < 540) return "the better part of a day";
        if (m < 900) return "a whole day's walking";
        return "days on the road";
    }
}
