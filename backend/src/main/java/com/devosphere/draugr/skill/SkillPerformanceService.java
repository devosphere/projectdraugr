package com.devosphere.draugr.skill;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * THE ONE READER OF WHAT A SKILL IMPROVES (#1132, EPIC #1131). Resolvers ask this service, never the profile
 * table and never their own constants, so every skill is improved the same way and recorded the same way.
 *
 * <p>The order a resolver follows:
 * <ol>
 *   <li>{@link #effectFor} -- read the competence the action is done with, BEFORE its practice is credited,
 *       so a skilled act's own gain never feeds back into itself;</li>
 *   <li>apply the returned effect to the action's baseline duration (before the clock advances, so
 *       metabolism, weather and fire fuel see the real span), energy (once) and avoidable loss;</li>
 *   <li>{@link #record} each metric that changed, with the action id;</li>
 *   <li>credit practice for the minutes actually worked. Skilled work is shorter and earns per minute what
 *       any work earns: practice is exposure, and a faster hand gets less exposure for the same task.</li>
 * </ol>
 *
 * <p>Competence is {@link SkillProgressionService#competence}: 65% what was practised, 35% the aptitudes that
 * support it. A resolver must not add the same aptitude again on top -- that is counting one strength twice.
 */
@Service
public class SkillPerformanceService {

    private static final Logger LOG = LoggerFactory.getLogger(SkillPerformanceService.class);

    public enum Metric { SUCCESS, ENERGY, TIME, WASTE }

    /** One skill's profile: a metric at mastery, or null where the skill does not change it (with the reason). */
    public record Profile(String skill, Double successAtMastery, String successNa, Double energyAtMastery,
                          String energyNa, Double timeAtMastery, String timeNa, Double wasteKeptAtMastery,
                          String wasteNa, int wiredBy, String status,
                          java.util.Set<Metric> wired) {
        /** Whether the live resolvers apply this metric yet (V531): a profile never acts ahead of its tested code. */
        public boolean wires(Metric metric) { return wired.contains(metric); }
    }

    /** What this competence does to one action, with the competence it was read at. */
    public record Effect(String skill, double competence, Profile profile) {
        public double success(double baseline) {
            return profile.successAtMastery() == null ? baseline
                : SkillCurve.success(baseline, competence, profile.successAtMastery());
        }
        public int activeMinutes(int baseline) {
            return profile.timeAtMastery() == null ? baseline
                : SkillCurve.activeMinutes(baseline, competence, profile.timeAtMastery());
        }
        public double activeEnergy(double baseline) {
            return profile.energyAtMastery() == null ? baseline
                : SkillCurve.activeEnergy(baseline, competence, profile.energyAtMastery());
        }
        /** Avoidable loss kept: {@code baseline} is what a novice would lose. */
        public double avoidableLoss(double baseline) {
            return profile.wasteKeptAtMastery() == null ? baseline
                : baseline * SkillCurve.lossKept(competence, profile.wasteKeptAtMastery());
        }
    }

    private final JdbcTemplate jdbc;
    private final SkillProgressionService skills;

    public SkillPerformanceService(JdbcTemplate jdbc, SkillProgressionService skills) {
        this.jdbc = jdbc;
        this.skills = skills;
    }

    @Transactional(readOnly = true)
    public Optional<Profile> profileOf(String skill) {
        if (skill == null) return Optional.empty();
        return jdbc.query("SELECT skill_key, success_at_mastery, success_na, energy_at_mastery, energy_na, "
                + "time_at_mastery, time_na, waste_kept_at_mastery, waste_na, wired_by, status, wired_metrics "
                + "FROM skill_performance_profile WHERE skill_key = ?",
            rs -> rs.next() ? Optional.of(new Profile(rs.getString(1), num(rs.getObject(2)), rs.getString(3),
                num(rs.getObject(4)), rs.getString(5), num(rs.getObject(6)), rs.getString(7), num(rs.getObject(8)),
                rs.getString(9), rs.getInt(10), rs.getString(11), wiredOf(rs.getArray(12)))) : Optional.<Profile>empty(), skill);
    }

    /**
     * The effect of this Chronicle's competence in this skill, read now -- which must be before the action's
     * practice is credited. Empty for a skill with no profile, which the coverage guard does not allow to ship.
     */
    @Transactional(readOnly = true)
    public Optional<Effect> effectFor(UUID chronicle, String skill) {
        return profileOf(skill).map(p -> new Effect(skill, skills.competence(chronicle, skill), p));
    }

    /**
     * The effect to APPLY to one metric of a live action: present only when the skill has a profile AND that
     * metric is wired (V531). Resolvers ask this, never {@link #effectFor}, so wiring is a recorded decision.
     */
    @Transactional(readOnly = true)
    public Optional<Effect> wiredFor(UUID chronicle, String skill, Metric metric) {
        return profileOf(skill).filter(p -> p.wires(metric))
            .map(p -> new Effect(skill, skills.competence(chronicle, skill), p));
    }

    /**
     * Put one changed metric on the record: the competence read, the baseline a novice would have had, the
     * value applied, and why. A replay of the same action records it once. Unchanged metrics are not written.
     */
    @Transactional
    public void record(UUID action, UUID chronicle, Effect effect, Metric metric, double baseline, double effective,
                       String reason) {
        if (Math.abs(baseline - effective) < 1e-9) return;
        LOG.debug("skill {} {} on action {}: competence {} took {} to {} ({})", effect.skill(), metric, action,
            effect.competence(), baseline, effective, reason);
        jdbc.update("INSERT INTO skill_performance_receipt (action_id, chronicle_id, skill_key, metric, competence, "
                + "baseline, effective, reason) VALUES (?,?,?,?,?,?,?,?) "
                + "ON CONFLICT (action_id, skill_key, metric) WHERE action_id IS NOT NULL DO NOTHING",
            action, chronicle, effect.skill(), metric.name(), effect.competence(), baseline, effective, reason);
    }

    private static java.util.Set<Metric> wiredOf(java.sql.Array array) throws java.sql.SQLException {
        java.util.EnumSet<Metric> wired = java.util.EnumSet.noneOf(Metric.class);
        if (array != null) for (Object m : (Object[]) array.getArray()) wired.add(Metric.valueOf(m.toString()));
        return wired;
    }

    private static Double num(Object o) {
        return o == null ? null : ((Number) o).doubleValue();
    }
}
