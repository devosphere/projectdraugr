package com.devosphere.draugr.chronicle;

/**
 * WHAT WORK COSTS PER HOUR, BY HOW HARD IT IS (#987).
 *
 * <p>#987 asks for "energy consumption proportionate to the action's physical intensity" and reports that
 * players reach Exhausted before they can build the things that would keep them alive. Both have one cause,
 * and it is arithmetic rather than tuning.
 *
 * <p><b>The tiers were already there and the arithmetic flattened them.</b> {@code activity_impact.labor_energy}
 * runs 0–12 and maps cleanly onto the Sedentary/Light/Moderate/Heavy classification the ticket asks for. But
 * the cost was charged PER ACTION, and an action's duration rises with its tier, which very nearly cancels
 * the tier out. Measured over all 158 costed cards in the live catalogue:
 *
 * <pre>
 *   labor  1  (judge the light, check the fire)   15.0 energy/hour
 *   labor  2  (inspect, read, observe, listen)    12.0
 *   labor  6  (crafting, cooking, gathering)      14.4
 *   labor 12  (felling, mining, building)         18.0
 *
 *   sedentary+light mean 15.3/h   heavy mean 22.6/h   ratio 1.48x
 * </pre>
 *
 * <p>An hour spent looking at the sky cost 15 points and an hour felling trees cost 18. The real ratio is
 * nearer five to eight.
 *
 * <p><b>And nothing could break even.</b> The mean across all costed actions was 17.9 points per waking hour
 * on a 0–100 scale, while sleep returns {@code hours × 9 × recovery} and the best recovery this world offers
 * is 1.85 — so the finest hour of sleep available, sheltered and warm on a built bed, returned 16.65. A body
 * spent more per waking hour than it could regain per sleeping hour. That is the compounding deterioration
 * the report describes, and no amount of adjusting individual cards would have fixed it.
 *
 * <p><b>So the tier becomes a rate.</b> The numbers below are chosen against the balance target agreed on the
 * ticket — "six hours of sleep should support roughly eight hours of moderate activity for a healthy
 * Chronicle under favourable conditions" — and {@code SleepSustainsTheDayTest} holds them to it rather than
 * leaving it as an intention.
 */
public final class Exertion {

    private Exertion() { }

    /** What an hour of each kind of work costs, on the 0–100 energy scale. */
    public static final int RESTING = 0;
    public static final int SEDENTARY_PER_HOUR = 2;
    public static final int LIGHT_PER_HOUR = 4;
    public static final int MODERATE_PER_HOUR = 7;
    public static final int HEAVY_PER_HOUR = 12;

    /**
     * WHAT A PIECE OF WORK COSTS TO EAT, in reserve points per point of energy (#1042 requirement 5).
     *
     * <p>Work used to cost water and never food. {@code applyLabor} charged energy, hygiene, sweat and
     * thirst, and the store that food fills was drawn down only by basal upkeep, the cold and illness — so a
     * sixteen-hour day of hauling cost precisely the calories that sixteen hours of sitting cost. The
     * disagreement was visible four lines apart in one method: heavy work made a Chronicle sweat and thirst
     * sooner, and not one calorie hungrier.
     *
     * <p><b>Derived, not chosen.</b> The figure is set so that a full working day costs about what being
     * alive for a day costs:
     *
     * <pre>
     *   sixteen waking hours of moderate work = 16 * MODERATE_PER_HOUR      = 112 energy
     *   a day of basal upkeep                 = 24 * BASAL_POINTS_PER_HOUR  =  15.6 reserve points
     *   15.6 / 112                            =   0.139
     * </pre>
     *
     * <p>Which is the figure it ought to be: ~1,716 kcal of upkeep and about as much again for a hard day
     * afield, for the ~3,400 kcal a working forager eats. A heavy hour costs 1.68 points — 185 kcal above
     * upkeep — and a moderate hour 0.98.
     *
     * <p>Deliberately expressed per point of ENERGY rather than per hour of work, so the tier, the duration,
     * the load on the back and the heat of the air are all already in it: they are all already in the energy
     * charge by the time {@code applyLabor} has it, and a second reading of any of them would be a second
     * model of the same question.
     */
    public static final double WORK_RESERVE_POINTS_PER_ENERGY = 0.14;

    /**
     * The food a piece of work costs, given what it cost in energy.
     *
     * <p>Returned as a FRACTION and the caller keeps the remainder, for the reason {@link #costOf} is a
     * fraction: {@code energy_reserves} is a smallint, a twenty-minute gather costs a third of a point, and
     * rounding per action would make a hundred small jobs free. {@code labour_reserve_carry} (V515) holds
     * what is owed — the sixth carry on that table, and its own, because the metabolic sweep's
     * {@code reserves_carry} is written on a different schedule and two writers sharing one remainder would
     * each lose the other's fraction.
     */
    public static double reservePointsFor(double energyCost) {
        if (energyCost <= 0) return 0;
        return energyCost * WORK_RESERVE_POINTS_PER_ENERGY;
    }

    /** What one hour of ideal sleep returns, as {@code ChroniclePhysiologyService} applies it. */
    public static final double BEST_SLEEP_PER_HOUR = 9 * 1.85;

    /** What one hour of ordinary, unsheltered sleep returns. */
    public static final double ORDINARY_SLEEP_PER_HOUR = 9;

    /**
     * The exertion tier of a labour card, named rather than numbered.
     *
     * <p>Reads the SAME {@code labor_energy} the catalogue already declares, so no card has to be re-authored
     * and the 158 existing values keep meaning what whoever wrote them meant. What changes is that the tier
     * now decides a RATE instead of a flat charge.
     */
    public static int perHourFor(int laborEnergy) {
        if (laborEnergy <= 0) return RESTING;
        if (laborEnergy <= 2) return SEDENTARY_PER_HOUR;
        if (laborEnergy <= 5) return LIGHT_PER_HOUR;
        if (laborEnergy <= 8) return MODERATE_PER_HOUR;
        return HEAVY_PER_HOUR;
    }

    /** The tier's name, for prose and for a test to read without restating the thresholds. */
    public static String tierOf(int laborEnergy) {
        if (laborEnergy <= 0) return "RESTING";
        if (laborEnergy <= 2) return "SEDENTARY";
        if (laborEnergy <= 5) return "LIGHT";
        if (laborEnergy <= 8) return "MODERATE";
        return "HEAVY";
    }

    /**
     * WHAT A PIECE OF WORK COSTS: its rate, for as long as it took.
     *
     * <p>RETURNED AS A FRACTION, and the caller keeps the remainder. At these rates a sedentary ten-minute
     * job costs a third of a point and {@code energy_level} is an integer, so rounding per action would make
     * a hundred small jobs free — replacing one defect with a worse one. {@code chronicle_physiology.labour_carry}
     * (V509) holds what is owed, the fifth carry on that table and the same pattern as the other four.
     *
     * <p>A zero or missing duration falls back to charging the tier's hourly rate once rather than zero,
     * because a card with no duration is a catalogue gap and a gap must not become free labour.
     */
    public static double costOf(int laborEnergy, int durationMinutes) {
        int perHour = perHourFor(laborEnergy);
        if (perHour == 0) return 0;
        if (durationMinutes <= 0) return perHour;
        return perHour * (durationMinutes / 60.0);
    }

    /** Whether work of this tier is hard enough to sweat a body and dry it out (#217's heavy tier). */
    public static boolean isHeavy(int laborEnergy) {
        return perHourFor(laborEnergy) >= HEAVY_PER_HOUR;
    }

    /**
     * Whether a night of sleep covers a day of work of a given kind — the ticket's own agreed target,
     * expressed as the question it actually asks.
     *
     * @param sleepHours    hours slept
     * @param sleepQuality  the recovery multiplier that sleep was taken at (1.0 ordinary, up to 1.85 ideal)
     * @param workHours     hours of work that follow
     * @param laborEnergy   the tier of that work
     */
    public static boolean sleepCovers(double sleepHours, double sleepQuality, double workHours, int laborEnergy) {
        double gained = sleepHours * 9 * sleepQuality;
        double spent = perHourFor(laborEnergy) * workHours;
        return gained >= spent;
    }
}
