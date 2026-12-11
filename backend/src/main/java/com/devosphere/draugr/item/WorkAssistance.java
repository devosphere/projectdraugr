package com.devosphere.draugr.item;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * WHAT A RIGHT TOOL IS WORTH, as arithmetic rather than as a dice roll behind a database (#257, #1051).
 *
 * <p>A workstation or the right tool in hand biases a yield toward the high end of its range: the better of
 * two rolls rather than one. It never gates the work — bare hands still manage — and it never changes the
 * minimum guarantee. That is the whole of the rule, and it was five lines inside
 * {@code PhysicalItemService.executeProcess} where nothing could reach it.
 *
 * <p>So the rule was being checked the only way it could be: by DOING IT HUNDREDS OF TIMES THROUGH THE WHOLE
 * STACK and comparing the averages. Five integration tests between them spent <b>907 seconds — fifteen
 * minutes of every CI run</b> on 660 database round-trips, all to measure one expression:
 *
 * <pre>
 *   DryingMatIntegrationTest          367s   300 rounds   1 test
 *   RackStationIntegrationTest        318s   300 rounds   2 tests
 *   SpindleSpinningIntegrationTest    121s   120 rounds   1 test
 *   WoodenMalletRivingIntegrationTest  73s   120 rounds   1 test
 *   GrindingSetIntegrationTest         28s   120 rounds   1 test
 * </pre>
 *
 * <p>And hundreds of rounds was not excessive — it was the honest price of the method. RackStation's own
 * comment records paying it: <i>"Forty rounds of the old roll separated the means by only about two and a half
 * standard deviations and failed twice in CI as a flake. Three hundred rounds of this roll put the cohort
 * means more than six standard deviations apart."</i> A statistical claim needs samples, and samples through a
 * database cost what a database costs.
 *
 * <p>The samples were never the point, though. The rule is pure arithmetic over four numbers, and here it can
 * be sampled two hundred thousand times in a few milliseconds — power far past six sigma, with the exact
 * expected values available in closed form besides. What is left for an integration test is the thing only an
 * integration test can show: that the running code actually LOOKS for the tool.
 */
public final class WorkAssistance {

    private WorkAssistance() { }

    /**
     * Which held items assist which process, and the whole of it in one place.
     *
     * <p>Every item here was craftable-but-inert before #257 — a thing the catalogue offered and no mechanic
     * read, which this project treats as a defect in itself. Keeping the list as data rather than as a
     * condition buried in a method is what lets a test hold it to account: that every process named exists,
     * that every tool named exists, and that no process claims a tool it cannot use.
     */
    public static final Map<String, List<String>> ASSISTED_BY = assistance();

    private static Map<String, List<String>> assistance() {
        Map<String, List<String>> m = new LinkedHashMap<>();
        // A mortar AND a pestle — one without the other grinds nothing. The only pair in the table, and the
        // reason this maps to a LIST rather than to a single key.
        for (String grinding : List.of("grind_flour", "grind_salt", "grind_pigment"))
            m.put(grinding, List.of("stone_mortar", "stone_pestle"));
        // A drop spindle draws and twists an even thread where fingers alone leave it slubbed and wasteful.
        m.put("spin_wool_yarn", List.of("drop_spindle"));
        // A drying mat spreads food so air passes above and below and it dries evenly — less spoils, so more
        // is preserved.
        for (String drying : List.of("dry_fish", "dry_meat", "dry_mushrooms", "dry_herbs"))
            m.put(drying, List.of("drying_mat"));
        // A wooden mallet drives the froe or wedge through the grain with even, controlled blows, so a log
        // rives cleaner and less is lost to run-out — more usable stock off the same wood.
        for (String riving : List.of("split_planks", "rive_shakes", "rive_bow_stave", "split_wedges"))
            m.put(riving, List.of("wooden_mallet"));
        return Map.copyOf(m);
    }

    /**
     * Does what this Chronicle holds assist this process?
     *
     * <p>{@code holds} answers "is at least one of these in reach?" — the caller keeps the database, this
     * keeps the rule. ALL of a process's items must be held, because a mortar without a pestle is an ornament.
     */
    public static boolean assists(String processKey, Predicate<String> holds) {
        List<String> needed = ASSISTED_BY.get(processKey);
        if (needed == null) return false;
        for (String item : needed) if (!holds.test(item)) return false;
        return true;
    }

    /** Every item that assists anything, so a test can ask whether each one is real. */
    public static List<String> everyAssistingItem() {
        return ASSISTED_BY.values().stream().flatMap(List::stream).distinct().sorted().toList();
    }

    /**
     * HOW MANY COME OFF ONE WORKING, given the range, whether the work was assisted, and two rolls.
     *
     * <p>Lifted unchanged out of {@code executeProcess}. The second roll is drawn by the caller either way and
     * ignored when the work is unassisted, which is exactly what the original did by not drawing it — the
     * distribution is the same and the arithmetic is now reachable.
     *
     * <p>The minimum guarantee is never touched: assistance can only raise the roll, so it can only move the
     * result up inside the range the recipe already allowed.
     */
    public static int yieldFrom(int lo, int hi, boolean assisted, double firstRoll, double secondRoll) {
        double roll = (assisted && hi > lo) ? Math.max(firstRoll, secondRoll) : firstRoll;
        return Math.max(1, lo + (hi > lo ? (int) (roll * (hi - lo + 1)) : 0));
    }

    /**
     * What a working of this range yields ON AVERAGE, in closed form — no sampling at all.
     *
     * <p>Unassisted, each of the {@code n = hi - lo + 1} outcomes is equally likely, so the mean is the middle
     * of the range. Assisted, the roll is the greater of two uniforms, and outcome {@code k} (zero-based) is
     * taken when the greater of the two lands in its slice: {@code ((k+1)/n)^2 - (k/n)^2}, which is
     * {@code (2k+1)/n^2}. This is what the five integration tests were approximating with hundreds of rounds
     * each, and a test can now simply assert it.
     */
    public static double expectedYield(int lo, int hi, boolean assisted) {
        if (hi <= lo) return Math.max(1, lo);
        int n = hi - lo + 1;
        if (!assisted) return (lo + hi) / 2.0;
        double mean = 0;
        for (int k = 0; k < n; k++) mean += Math.max(1, lo + k) * ((2.0 * k + 1) / ((double) n * n));
        return mean;
    }

    /** How much more an assisted working yields, as a fraction. Positive for every range worth assisting. */
    public static double assistanceIsWorth(int lo, int hi) {
        double bare = expectedYield(lo, hi, false);
        return bare == 0 ? 0 : (expectedYield(lo, hi, true) - bare) / bare;
    }
}
