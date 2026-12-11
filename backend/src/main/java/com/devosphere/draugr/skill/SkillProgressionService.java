package com.devosphere.draugr.skill;

import com.devosphere.draugr.capability.CausalMetricService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * SKILLS, AND THE APTITUDES THAT SUPPORT THEM (GitHub #954).
 *
 * <p>{@code CapabilityAdaptationService} already grows eight broad numbers from practice. At that grain,
 * sixty-seven intents share FINE_MOTOR and forty-seven share ATTENTION, so a chronicle who has woven a
 * hundred baskets is — to the simulation — exactly as practised at writing, cooking and skinning. This
 * class is the specific layer that makes a weaver a weaver.
 *
 * <p>THE ONE RULE THAT MATTERS is the asymmetry. Practice develops the SKILL strongly and its supporting
 * APTITUDES slowly; aptitudes then assist every skill they support, but they never confer its mastery.
 * An archer's practice makes their aim a little better, their aim helps them throw a javelin, and they
 * are still not a javelin thrower.
 *
 * <p>NO FEEDBACK LOOP IS POSSIBLE, by construction rather than by care. {@link #practise} computes the
 * gain from the event alone — its span, its difficulty, the state of the body, and how much of this one
 * skill is already held — and never reads an aptitude. The aptitude credit is then a fixed share of that
 * gain. Growth therefore flows practice → skill → aptitude and cannot flow back, so the loop #954 warns
 * about has nowhere to close. Aptitudes are read only by {@link #competence}, which decides how well the
 * work goes and writes nothing.
 *
 * <p>Everything here is hidden. There is no player-facing level, no number on the Body HUD, and no
 * progression summary; what the player gets is the work going better and a sentence saying so.
 */
@Service
public class SkillProgressionService {

    /** How much of a practice event's gain is shared out among the supporting aptitudes. */
    private static final double APTITUDE_SHARE_OF_GAIN = 0.25;
    /** The most one act can add to one skill, however long or hard it was. No single afternoon is a career. */
    private static final double MOST_FROM_ONE_ACT = 0.02;
    /** The scale of a practice event: a well-judged half hour of hard new work, at 0 proficiency. */
    private static final double BASE_GAIN = 0.010;

    private final JdbcTemplate jdbc;
    private final CausalMetricService metrics;

    public SkillProgressionService(JdbcTemplate jdbc, CausalMetricService metrics) {
        this.jdbc = jdbc;
        this.metrics = metrics;
    }

    /**
     * What one practice event did, for the narration and for the causal record.
     *
     * @param skill     the discipline practised
     * @param before    proficiency before the act (0..1)
     * @param after     proficiency after it
     * @param aptitudes the credit each supporting aptitude received from this same event
     */
    public record Practice(String skill, double before, double after, Map<String, Double> aptitudes) {
        /** The gain, which is what a narration wants rather than the two endpoints. */
        public double gain() { return after - before; }
    }

    /**
     * WHICH SKILL AN ACT PRACTISED, asked of the data in the order of precision: the weapon in hand
     * beats the process run, which beats the intent's own card.
     *
     * <p>That order is #954's "derive both changes from the actual practice event". A fight is about the
     * weapon actually held, not about hunting in general; a making is about the process actually run,
     * because PROCESS_MATERIAL alone stands behind a hundred and ninety-three of them; and everything
     * else is what the intent says it is.
     *
     * @param processKey the catalogued process this act ran, or null if it ran none
     * @param weaponSkill the discipline of the weapon in hand, or null if this was not a fight
     * @return the skill key, or null when the act is one of the fifteen with no discipline to acquire
     */
    @Transactional(readOnly = true)
    public String disciplineOf(String intentKey, String processKey, String weaponSkill) {
        if (weaponSkill != null && !weaponSkill.isBlank()) return weaponSkill;
        if (processKey != null && !processKey.isBlank()) {
            String fromProcess = jdbc.query("SELECT skill_key FROM material_process WHERE process_key = ?",
                rs -> rs.next() ? rs.getString(1) : null, processKey);
            if (fromProcess != null) return fromProcess;
        }
        return jdbc.query("SELECT skill_key FROM activity_impact WHERE intent_key = ?",
            rs -> rs.next() ? rs.getString(1) : null, intentKey);
    }

    /**
     * The discipline of the weapon this chronicle would fight with, or null if they hold none.
     *
     * <p>Read from {@code weapon_profile.combat_skill_key} so the answer is the catalogue's, not a list
     * written in Java that a new weapon would not join. An equipped weapon is preferred over a carried
     * one, and among equals the keenest edge, because that is the one a person actually raises.
     */
    @Transactional(readOnly = true)
    public String weaponInHand(UUID chronicle) {
        return jdbc.query(
            "SELECT w.combat_skill_key FROM world_object o " +
            "  JOIN item_instance i ON i.object_id = o.id " +
            "  JOIN weapon_profile w ON w.item_key = i.item_key " +
            "  LEFT JOIN equipment_attachment e ON e.item_id = o.id AND e.chronicle_id = ? " +
            " WHERE o.current_owner_id = ? AND o.lifecycle_state = 'ACTIVE' " +
            "   AND w.combat_role <> 'ARROW' " +
            " ORDER BY (e.item_id IS NOT NULL) DESC, " +
            "          CASE w.edge_tier WHEN 'STEEL' THEN 5 WHEN 'IRON' THEN 4 WHEN 'BRONZE' THEN 3 " +
            "                           WHEN 'HARDENED' THEN 2 ELSE 1 END DESC " +
            " LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, chronicle, chronicle);
    }

    /**
     * RECORD ONE PRACTICE EVENT, and return what it changed.
     *
     * <p>The gain answers #954's list of what must matter, each from the event itself:
     * <ul>
     *   <li>DIFFICULTY — a hard task teaches more than an easy one;</li>
     *   <li>MEANINGFUL REPETITION — the thousandth basket teaches almost nothing, through {@code novelty};</li>
     *   <li>DIMINISHING RETURNS — through {@code headroom}, which falls away as mastery is approached;</li>
     *   <li>FATIGUE, INJURY AND ILLNESS — a body that is spent, hurt or sick learns badly;</li>
     *   <li>the SPAN of the work, bounded so a long act cannot buy a career.</li>
     * </ul>
     *
     * <p>Returns null when nothing was recorded — an unknown skill, or a replay of an action already
     * credited. The second case is enforced by a UNIQUE index rather than trusted to this code: the
     * insert is attempted and a conflict means the award has already been made, so a caller that asks
     * twice for the same action cannot be paid twice.
     *
     * @param difficulty 0..1, how demanding this particular act was
     */
    @Transactional
    public Practice practise(UUID chronicle, UUID action, String skill, int minutes, double difficulty, Instant at) {
        return practise(chronicle, action, skill, minutes, difficulty, null, at);
    }

    /**
     * The same, told what the act asked of the body (#954 item 3, V503).
     *
     * <p>{@code exercisedDomain} tilts the supporting aptitudes' shares of this one gain toward the faculty
     * the work actually used, so the same skill credits strength for heavy work and dexterity for fine.
     * It never changes how much the SKILL gains, and never widens the aptitudes' pot — only how that pot is
     * divided. Null leaves the catalogued split exactly as V472 wrote it.
     */
    @Transactional
    public Practice practise(UUID chronicle, UUID action, String skill, int minutes, double difficulty,
                             String exercisedDomain, Instant at) {
        if (skill == null || skill.isBlank() || minutes <= 0) return null;
        Double weightTotal = jdbc.query("SELECT sum(weight) FROM skill_aptitude_support WHERE skill_key = ?",
            rs -> rs.next() ? (Double) (rs.getObject(1) == null ? null : rs.getDouble(1)) : null, skill);
        if (weightTotal == null || weightTotal <= 0) return null;   // not a catalogued skill

        jdbc.update("INSERT INTO chronicle_skill_practice (chronicle_id, skill_key) VALUES (?, ?) " +
                    "ON CONFLICT (chronicle_id, skill_key) DO NOTHING", chronicle, skill);
        double[] held = jdbc.query(
            "SELECT proficiency, practice_events FROM chronicle_skill_practice WHERE chronicle_id = ? AND skill_key = ?",
            rs -> rs.next() ? new double[]{rs.getDouble(1), rs.getDouble(2)} : new double[]{0, 0}, chronicle, skill);
        double before = held[0];
        double events = held[1];

        double diff = Math.max(0.0, Math.min(1.0, difficulty));
        double headroom = Math.pow(1.0 - before, 1.5);                 // mastery is approached, never arrived at
        double novelty  = 1.0 / (1.0 + events / 40.0);                 // familiar easy work pays less
        double effort   = Math.max(0.2, Math.min(2.0, minutes / 30.0));
        double demand   = 0.35 + 0.65 * diff;
        double fit      = bodyFitForLearning(chronicle);
        // WHAT WAS UNDERSTOOD BEFORE THE HANDS KNEW IT (#954 item 4, V514). Study and instruction prepare
        // a Chronicle for work they have not done; this is where that preparation is worth something and
        // the only place it is. Weighted by inexperience inside StudyPreparation, so it helps a novice and
        // is worth nothing at all to a master -- which is how "mastery requires relevant practice" is kept
        // structurally rather than carefully. Preparation never writes proficiency; it multiplies what one
        // real act teaches, and the act spends it.
        double prepared = preparednessFor(chronicle, skill, before);
        double gain     = Math.min(MOST_FROM_ONE_ACT,
                                   BASE_GAIN * headroom * novelty * effort * demand * fit * prepared);
        if (gain <= 0) return null;
        double after = Math.min(1.0, before + gain);

        // The supporting aptitudes take a fixed share of THIS gain, split by their catalogued weights.
        // Normalised by the weights' own total, so a drift in the data cannot widen the share.
        // The catalogued weights, and each aptitude's faculty and metric, read in one pass.
        Map<String, Double> weightByAptitude = new LinkedHashMap<>();
        Map<String, String> domainByAptitude = new LinkedHashMap<>();
        Map<String, String> metricByAptitude = new LinkedHashMap<>();
        // Each aptitude's column is one of metric_subject's tracked numbers (#953), so the credit is a
        // metric move like any other and lands in the causal ledger with this action as its cause.
        jdbc.query("SELECT a.aptitude_key, m.metric_key, s.weight, a.evidence_domain FROM skill_aptitude_support s " +
                   "JOIN aptitude a ON a.aptitude_key = s.aptitude_key " +
                   "JOIN metric_subject m ON m.source_table = 'chronicle_capability_adaptation' " +
                   "                     AND m.source_column = a.adaptation_column " +
                   "WHERE s.skill_key = ? ORDER BY s.weight DESC",
            rs -> {
                weightByAptitude.put(rs.getString(1), rs.getDouble(3));
                metricByAptitude.put(rs.getString(1), rs.getString(2));
                domainByAptitude.put(rs.getString(1), rs.getString(4));
            }, skill);

        // TILTED TOWARD WHAT THE WORK ASKED FOR (#954 item 3). The pot is the same either way — only its
        // division moves — so nothing here can inflate what one act is worth.
        Map<String, Double> shares =
            tiltedShares(weightByAptitude, domainByAptitude, exercisedDomain, APTITUDE_SHARE_OF_GAIN * gain);
        Map<String, Double> creditByMetric = new LinkedHashMap<>();
        StringBuilder sharesJson = new StringBuilder("{");
        for (Map.Entry<String, Double> e : shares.entrySet()) {
            creditByMetric.put(metricByAptitude.get(e.getKey()), e.getValue());
            if (sharesJson.length() > 1) sharesJson.append(',');
            sharesJson.append('"').append(e.getKey()).append("\":").append(e.getValue());
        }
        sharesJson.append('}');

        // THE AWARD AND ITS EVIDENCE, in that order: if the evidence row conflicts, this action has
        // already been credited and the practice row must not move either.
        int wrote = jdbc.update(
            "INSERT INTO chronicle_skill_practice_event " +
            "(chronicle_id, action_id, occurred_at, skill_key, exposure_minutes, difficulty, " +
            " proficiency_before, proficiency_after, aptitude_shares) " +
            "VALUES (?,?,?,?,?,?,?,?,?::jsonb) ON CONFLICT DO NOTHING",
            chronicle, action, Timestamp.from(at), skill, minutes, diff, before, after, sharesJson.toString());
        if (wrote == 0) return null;                                   // already credited for this action

        // Only now, with the award proven new, do the aptitudes move. Crediting them before the evidence
        // insert let a replayed action raise strength a second time while the skill itself stood still.
        // They move through CausalMetricService (#953) rather than a blind UPDATE, so what the skill did to
        // the body is on the ledger with its cause, and counts as practice against neglect.
        creditByMetric.forEach((metric, credit) ->
            metrics.move(chronicle, metric, credit, "PRACTICE", action, "practising " + skill,
                         minutes, null, at));

        jdbc.update("UPDATE chronicle_skill_practice SET proficiency = ?, practice_events = practice_events + 1, " +
                    "practised_minutes = practised_minutes + ?, last_practised_at = ? " +
                    "WHERE chronicle_id = ? AND skill_key = ?",
            after, minutes, Timestamp.from(at), chronicle, skill);
        // PREPARATION IS SPENT BY BEING USED, which is what the word means (#954 item 4). Without this a
        // single reading would make every act of a long week cheaper to learn from; with it, a Chronicle is
        // prepared for the first of them and ordinary by the last, as a person is. It is also the guard
        // that makes the mechanism safe against repetition rather than merely slow.
        if (prepared > 1.0)
            jdbc.update("UPDATE chronicle_study_preparation SET understanding = ? " +
                        " WHERE chronicle_id = ? AND skill_key = ?",
                StudyPreparation.understandingSpentOnPractice(understandingHeld(chronicle, skill)),
                chronicle, skill);
        return new Practice(skill, before, after, shares);
    }

    /**
     * WHAT A SITTING WITH A SUBJECT LEAVES BEHIND — #954 item 4's "study and instruction can improve
     * preparation and learning".
     *
     * <p>Writes to {@code chronicle_study_preparation} and to NOTHING ELSE. In particular it never touches
     * {@code chronicle_skill_practice}, so no amount of reading moves a proficiency and the ticket's
     * "mastery requires relevant practice" holds by the shape of the code rather than by its care. The
     * arithmetic -- saturation, the ceiling, the fade -- is in {@link StudyPreparation}.
     *
     * @param source STUDY for a reading, INSTRUCTION for an hour at somebody's elbow
     * @return what was understood before and after, or null when the skill is not one that can be practised
     */
    @Transactional
    public Studied studied(UUID chronicle, String skill, String source, Instant at) {
        if (chronicle == null || skill == null || skill.isBlank()) return null;
        if (!"STUDY".equals(source) && !"INSTRUCTION".equals(source)) return null;
        Double supported = jdbc.query("SELECT sum(weight) FROM skill_aptitude_support WHERE skill_key = ?",
            rs -> rs.next() ? (Double) (rs.getObject(1) == null ? null : rs.getDouble(1)) : null, skill);
        if (supported == null || supported <= 0) return null;   // not a catalogued skill

        // The fade is applied on READING rather than by a sweep, so there is no clock to run and no row to
        // visit that nobody asked about. Time since the last sitting is the only input it needs.
        double[] held = jdbc.query(
            "SELECT understanding, sittings, " +
            "       GREATEST(0, EXTRACT(EPOCH FROM (? - last_studied_at)) / 3600.0) " +
            "  FROM chronicle_study_preparation WHERE chronicle_id = ? AND skill_key = ?",
            rs -> rs.next() ? new double[]{rs.getDouble(1), rs.getDouble(2), rs.getDouble(3)}
                            : new double[]{0, 0, 0},
            Timestamp.from(at), chronicle, skill);
        double faded = StudyPreparation.understandingAfterDecay(held[0], held[2]);
        double before = faded;
        double after = StudyPreparation.understandingAfterStudy(faded, (int) held[1]);

        jdbc.update("INSERT INTO chronicle_study_preparation " +
                    "   (chronicle_id, skill_key, understanding, sittings, last_source, last_studied_at) " +
                    "VALUES (?, ?, ?, 1, ?, ?) " +
                    "ON CONFLICT (chronicle_id, skill_key) DO UPDATE " +
                    "   SET understanding = EXCLUDED.understanding, " +
                    "       sittings = chronicle_study_preparation.sittings + 1, " +
                    "       last_source = EXCLUDED.last_source, " +
                    "       last_studied_at = EXCLUDED.last_studied_at",
            chronicle, skill, after, source, Timestamp.from(at));
        return new Studied(skill, source, before, after);
    }

    /** How the catalogue names this discipline, for the prose. The key itself if it is not catalogued. */
    @Transactional(readOnly = true)
    public String displayNameOf(String skill) {
        if (skill == null || skill.isBlank()) return null;
        String name = jdbc.query("SELECT display_name FROM skill_definition WHERE skill_key = ?",
            rs -> rs.next() ? rs.getString(1) : null, skill);
        return name == null ? skill : name;
    }

    /** What one sitting with a subject changed. Never shown as a number (#954 keeps metrics off the HUD). */
    public record Studied(String skill, String source, double before, double after) { }

    /**
     * What a page or a lesson about this skill prepared this Chronicle for: the multiplier one act of
     * practice applies to its gain, 1.0 when nothing was studied.
     *
     * <p>Faded for the time since the last sitting at the point of reading, for the same reason
     * {@link #studied} does: the fade is a property of the number, not a job somebody has to run.
     */
    @Transactional(readOnly = true)
    public double preparednessFor(UUID chronicle, String skill, double proficiency) {
        return StudyPreparation.preparednessFor(understandingHeld(chronicle, skill), proficiency);
    }

    /**
     * What is understood of this skill right now, faded to this moment. 0 when nothing was ever studied.
     *
     * <p>The row and the hours come out of the database and the FADE ITSELF IS DONE IN JAVA, deliberately.
     * Writing it as SQL here would make {@link StudyPreparation#understandingAfterDecay} the second reader
     * of one question, and a half-life stated twice is a half-life that will disagree with itself. The
     * database is asked only for facts: what is held, and how long since.
     */
    @Transactional(readOnly = true)
    public double understandingHeld(UUID chronicle, String skill) {
        if (chronicle == null || skill == null || skill.isBlank()) return 0.0;
        double[] held = jdbc.query(
            "SELECT understanding, " +
            "       GREATEST(0, EXTRACT(EPOCH FROM (now() - last_studied_at)) / 3600.0) " +
            "  FROM chronicle_study_preparation WHERE chronicle_id = ? AND skill_key = ?",
            rs -> rs.next() ? new double[]{rs.getDouble(1), rs.getDouble(2)} : null, chronicle, skill);
        return held == null ? 0.0 : StudyPreparation.understandingAfterDecay(held[0], held[1]);
    }

    /**
     * WHICH DISCIPLINE A PIECE OF WRITING IS ABOUT, or null when it is about nothing this game can do.
     *
     * <p>Longest phrase first, because {@code the bow drill} must beat {@code the bow} -- the same rule
     * V318 settled for process keywords, and V514 carries a guard refusing any shorter subject that a
     * longer one holding it would permanently shadow. The vocabulary is in {@code study_subject} and not
     * in Java, so the next discipline joins it by being catalogued.
     */
    @Transactional(readOnly = true)
    public String subjectOf(String writing) {
        if (writing == null || writing.isBlank()) return null;
        String lower = writing.toLowerCase(java.util.Locale.ROOT);
        return jdbc.query(
            "SELECT skill_key FROM study_subject WHERE position(phrase IN ?) > 0 " +
            " ORDER BY length(phrase) DESC, phrase LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, lower);
    }

    /**
     * WHAT THESE PEOPLE CAN TEACH, as V514 argues it from their own declared made_goods — the discipline
     * best worth a Chronicle's hour with them, which is the one they are furthest ahead of it on.
     *
     * <p>Ordered by what the Chronicle understands LEAST, so an hour at their elbow is spent on what they
     * have most to give rather than on whichever row sorts first.
     */
    @Transactional(readOnly = true)
    public String whatTheyCanTeach(UUID chronicle, UUID community) {
        if (chronicle == null || community == null) return null;
        return jdbc.query(
            "SELECT i.skill_key FROM community_instruction i " +
            "  JOIN native_community nc ON nc.species_key = i.species_key " +
            "  LEFT JOIN chronicle_study_preparation p " +
            "         ON p.chronicle_id = ? AND p.skill_key = i.skill_key " +
            " WHERE nc.id = ? " +
            " ORDER BY COALESCE(p.understanding, 0), i.skill_key LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, chronicle, community);
    }

    /**
     * How fit this body is to learn right now, 0.35..1.0 — #954's "account for fatigue, injury, and
     * recovery". Exhaustion, pain, an open injury and illness all blunt what an hour teaches; none of
     * them stops it entirely, because people do learn things badly and still learn them.
     */
    @Transactional(readOnly = true)
    public double bodyFitForLearning(UUID chronicle) {
        Double fit = jdbc.query(
            "SELECT GREATEST(0.35, 1.0 " +
            "   - CASE WHEN energy_level < 25 THEN 0.30 WHEN energy_level < 50 THEN 0.12 ELSE 0 END " +
            "   - LEAST(0.25, injury_severity / 400.0) " +
            "   - LEAST(0.20, illness_severity / 500.0) " +
            "   - LEAST(0.15, GREATEST(0, sleep_debt_hours - 16) / 160.0) " +
            "   - LEAST(0.10, pain_level / 1000.0)) " +
            " FROM chronicle_physiology WHERE chronicle_id = ?",
            rs -> rs.next() ? rs.getDouble(1) : null, chronicle);
        return fit == null ? 1.0 : fit;
    }

    /** What this chronicle has actually practised at this skill, 0..1. 0 when they never have. */
    @Transactional(readOnly = true)
    public double proficiency(UUID chronicle, String skill) {
        Double v = jdbc.query("SELECT proficiency FROM chronicle_skill_practice WHERE chronicle_id = ? AND skill_key = ?",
            rs -> rs.next() ? rs.getDouble(1) : null, chronicle, skill);
        return v == null ? 0.0 : v;
    }

    /**
     * HOW WELL THIS CHRONICLE DOES THIS WORK, 0..1 — the number performance reads.
     *
     * <p>Mostly what they have practised, and partly what their body and mind bring to it. The aptitude
     * share is deliberately bounded and deliberately real: a strong, observant novice does better at
     * their first felling than a weak unobservant one, and neither of them is a woodsman. That is
     * #954's "bounded assistance", and it is why practising weaving helps the next carving a little
     * without ever making the weaver a carver.
     *
     * <p>A skill not in the catalogue returns 0 rather than faulting mid-action.
     */
    @Transactional(readOnly = true)
    public double competence(UUID chronicle, String skill) {
        if (skill == null || skill.isBlank()) return 0.0;
        // The aptitude catalogue says which column holds each faculty, so the mapping lives in exactly one
        // place. Reading it here rather than restating it as a CASE keeps the second reader from drifting
        // from the first — the defect this project keeps finding in itself.
        Map<String, Double> weightByColumn = new LinkedHashMap<>();
        jdbc.query("SELECT a.adaptation_column, s.weight FROM skill_aptitude_support s " +
                   "JOIN aptitude a ON a.aptitude_key = s.aptitude_key WHERE s.skill_key = ?",
            rs -> { weightByColumn.merge(rs.getString(1), rs.getDouble(2), Double::sum); }, skill);
        double practised = proficiency(chronicle, skill);
        if (weightByColumn.isEmpty()) return Math.min(1.0, 0.65 * practised);

        String columns = String.join(", ", weightByColumn.keySet());
        Map<String, Double> held = jdbc.query(
            "SELECT " + columns + " FROM chronicle_capability_adaptation WHERE chronicle_id = ?",
            rs -> {
                Map<String, Double> m = new LinkedHashMap<>();
                if (rs.next()) { int i = 1; for (String c : weightByColumn.keySet()) m.put(c, rs.getDouble(i++)); }
                return m;
            }, chronicle);

        double weightTotal = weightByColumn.values().stream().mapToDouble(Double::doubleValue).sum();
        double support = 0;
        for (Map.Entry<String, Double> e : weightByColumn.entrySet())
            support += e.getValue() * held.getOrDefault(e.getKey(), 0.0);
        support = weightTotal > 0 ? support / weightTotal : 0;
        return Math.max(0.0, Math.min(1.0, 0.65 * practised + 0.35 * support));
    }

    /**
     * HOW DEMANDING THIS ACT WAS, 0..1 — read from what the catalogue already decided, never guessed.
     *
     * <p>#954: "Account for difficulty... Familiar easy tasks should have diminishing returns." Difficulty
     * is deliberately NOT the clock: how long an act took is already in the gain as {@code effort}, and
     * counting a long easy haul as hard work would pay twice for the same hour.
     *
     * <p>What it is instead: {@code activity_impact.labor_energy}, the per-intent cost someone decided when
     * the impact cards were written (0 for looking at the sky, 12 for felling a tree); and where a
     * catalogued process ran, whatever that process demands — a tool, a fire, a workstation, or an hour
     * and a half of it. The harder of the two answers stands, because a hard process done under an easy
     * intent is still hard work.
     */
    /**
     * WHAT THE WORK ACTUALLY ASKED OF THE BODY (#954 item 3, V503) — a faculty, or null.
     *
     * <p>#954: "heavy hammering credits more strength than fine finishing". The catalogued weights in
     * {@code skill_aptitude_support} are per-SKILL and therefore identical every time a skill is practised,
     * so FORGING split its credit the same way whether the act was sledging a billet flat or chasing a line
     * into finished bronze. This is the per-ACT half of the question.
     *
     * <p>Read from the catalogue, never guessed: the tool class of the process that ran ({@code STRIKING}
     * and {@code AXE} are the back, {@code CUTTING} is the hand), else the intent's own
     * {@code capability_domain}. The process beats the intent for the same reason it does in
     * {@link #difficultyOf} — PROCESS_MATERIAL alone stands behind a hundred and ninety-three processes and
     * its card cannot tell any of them apart.
     *
     * <p>Deliberately NOT {@code labor_energy}, which {@link #difficultyOf} already spends as difficulty.
     * Its own reasoning applies: a figure counted twice pays twice for the same thing.
     */
    @Transactional(readOnly = true)
    public String exercisedDomainOf(String intentKey, String processKey) {
        return exercisedDomainOf(intentKey, processKey, null);
    }

    /**
     * The same, and told WHICH ACT it was, so a thing done five ways is not one demand (#954 item 2, V513).
     *
     * <p>FISHING is one skill and its catalogued mix is one mix, so spearing a pike, setting a trap in a
     * run, hauling a net and feeling for a take on a hand-line all credited the same four faculties in the
     * same proportions. The method was never in doubt and was never asked for: V489 has recorded
     * {@code fishing_attempt.resolved_method} at every one of the six exits since #1014, under the very
     * action id this credit is being written for, and the learning side simply never read it.
     *
     * <p>So it is read here, from {@code fishing_method_demand} — not from a list in Java, for the reason
     * {@link #weaponInHand} gives about the weapon: a method added to the one CHECK must be able to say
     * what it asks of the body, and V513 refuses a method that cannot.
     *
     * <p>FIRST IN THE CHAIN, ahead of the process and the intent card, on the same principle that puts the
     * process ahead of the intent: the more specific reading of what actually happened wins. Nothing is
     * lost when it is silent — a null action, an act that was not fishing, or the one exit that resolves no
     * method at all ({@code TARGET_ABSENT}, refused before the gear is ever read) all fall straight through
     * to the answer this method gave before.
     */
    @Transactional(readOnly = true)
    public String exercisedDomainOf(String intentKey, String processKey, java.util.UUID action) {
        if (action != null) {
            String fromMethod = jdbc.query(
                "SELECT d.evidence_domain FROM fishing_attempt f " +
                "  JOIN fishing_method_demand d ON d.resolved_method = f.resolved_method " +
                " WHERE f.action_id = ?",
                rs -> rs.next() ? rs.getString(1) : null, action);
            if (fromMethod != null) return fromMethod;
        }
        if (processKey != null && !processKey.isBlank()) {
            String fromTool = jdbc.query(
                "SELECT t.evidence_domain FROM material_process mp " +
                " JOIN tool_class_exertion t ON t.tool_class = mp.tool_class WHERE mp.process_key = ?",
                rs -> rs.next() ? rs.getString(1) : null, processKey);
            if (fromTool != null) return fromTool;
        }
        return jdbc.query("SELECT capability_domain FROM activity_impact WHERE intent_key = ?",
            rs -> rs.next() ? rs.getString(1) : null, intentKey);
    }

    /** How far the exercised faculty's share is lifted, and the others' lowered, before renormalising. */
    static final double EXERCISED_FACULTY_TILT = 0.6;

    /**
     * THE SHARE EACH APTITUDE TAKES OF ONE PRACTICE GAIN, tilted toward the faculty the act exercised.
     *
     * <p>Pure, so the arithmetic is testable without a world — and the arithmetic is the whole of the claim.
     *
     * <p><b>The total is preserved exactly.</b> The tilt redistributes a fixed pot and never widens it:
     * {@code APTITUDE_SHARE_OF_GAIN * gain} is what the supporting aptitudes get between them before and
     * after. That matters more than the tilt itself — #954 asks for no recursive gain loops, and a
     * weighting that could inflate the pot would be one.
     *
     * @param weightByAptitude the catalogued per-skill weights, by aptitude key
     * @param domainByAptitude each aptitude's evidence domain, by aptitude key
     * @param exercised        the faculty this act asked of the body, or null when nothing says
     * @param pot              the total credit to divide
     */
    static Map<String, Double> tiltedShares(Map<String, Double> weightByAptitude,
                                            Map<String, String> domainByAptitude,
                                            String exercised, double pot) {
        Map<String, Double> tilted = new LinkedHashMap<>();
        double total = 0;
        for (Map.Entry<String, Double> e : weightByAptitude.entrySet()) {
            double w = e.getValue();
            if (exercised != null) {
                boolean itIsThisOne = exercised.equals(domainByAptitude.get(e.getKey()));
                // One faculty up, the rest down, by the same fraction — so a skill supported by one
                // aptitude alone is unchanged, which it must be: there is nothing to tilt between.
                w *= itIsThisOne ? 1.0 + EXERCISED_FACULTY_TILT : 1.0 - EXERCISED_FACULTY_TILT;
            }
            w = Math.max(0, w);
            tilted.put(e.getKey(), w);
            total += w;
        }
        // Everything tilted away to nothing: fall back to the catalogued split rather than lose the credit.
        if (total <= 0) return tiltedShares(weightByAptitude, domainByAptitude, null, pot);
        Map<String, Double> shares = new LinkedHashMap<>();
        for (Map.Entry<String, Double> e : tilted.entrySet())
            shares.put(e.getKey(), pot * e.getValue() / total);
        return shares;
    }

    @Transactional(readOnly = true)
    public double difficultyOf(String intentKey, String processKey) {
        Double fromIntent = jdbc.query("SELECT labor_energy / 12.0 FROM activity_impact WHERE intent_key = ?",
            rs -> rs.next() ? rs.getDouble(1) : null, intentKey);
        double worst = fromIntent == null ? 0.3 : fromIntent;
        if (processKey != null && !processKey.isBlank()) {
            Double fromProcess = jdbc.query(
                "SELECT LEAST(1.0, 0.30 " +
                "  + CASE WHEN tool_class   IS NOT NULL THEN 0.20 ELSE 0 END " +
                "  + CASE WHEN requires_fire              THEN 0.20 ELSE 0 END " +
                "  + CASE WHEN station_kind IS NOT NULL THEN 0.15 ELSE 0 END " +
                "  + LEAST(0.15, COALESCE(duration_minutes,0) / 600.0)) " +
                " FROM material_process WHERE process_key = ?",
                rs -> rs.next() ? rs.getDouble(1) : null, processKey);
            if (fromProcess != null) worst = Math.max(worst, fromProcess);
        }
        return Math.max(0.15, Math.min(1.0, worst));
    }

    /** The thresholds at which a chronicle notices the work going better. */
    private static final double[] BANDS = {0.05, 0.12, 0.25, 0.45, 0.70};

    private static int bandOf(double proficiency) {
        int b = 0;
        for (double threshold : BANDS) if (proficiency >= threshold) b++;
        return b;
    }

    /**
     * A SENTENCE WHEN THE WORK HAS VISIBLY CHANGED, or null — which is almost always.
     *
     * <p>#954: "Keep progression metrics hidden from the Body HUD. Narrate concrete improvements such as
     * steadier aim, cleaner cuts, or reduced wasted effort." So no number ever reaches the player. What
     * reaches them is this, on the handful of acts that cross a threshold: a plain observation about
     * their own hands, in the register the rest of the prose uses.
     *
     * <p>Phrased by family rather than by skill, with the discipline named, because thirty-eight bespoke
     * sentences would drift out of step with the catalogue the first time a skill was added.
     */
    @Transactional(readOnly = true)
    public String improvementSentence(Practice practice) {
        if (practice == null) return null;
        int was = bandOf(practice.before()), now = bandOf(practice.after());
        if (now <= was) return null;
        String family = jdbc.query("SELECT family FROM skill_definition WHERE skill_key = ?",
            rs -> rs.next() ? rs.getString(1) : null, practice.skill());
        String name = jdbc.query("SELECT lower(display_name) FROM skill_definition WHERE skill_key = ?",
            rs -> rs.next() ? rs.getString(1) : null, practice.skill());
        if (family == null) return null;
        boolean early = now <= 2;
        return switch (family) {
            case "CRAFT" -> early
                ? " Your hands find the work without being told this time — the cuts come cleaner, and less of the stock goes to waste."
                : " You work at it the way someone does who has done it often: no hesitation, little waste, and the result would pass anywhere.";
            case "COMBAT" -> early
                ? " Something has settled in how you hold it. The weapon goes where you meant it to rather than where it happened to go."
                : " You handle it without thinking about handling it. Your " + name + " is no longer a thing you are attempting.";
            case "LAND" -> early
                ? " You are reading the ground better than you were. Less of the effort goes nowhere."
                : " The work costs you less than it did. You know where to put your hands, and where not to.";
            case "ANIMAL" -> early
                ? " You are beginning to know what the animals do before they do it, and to move accordingly."
                : " You move around them like someone they are used to, and the work goes quietly.";
            case "MIND" -> early
                ? " The work comes more easily than it did — your marks are steadier, and you second-guess them less."
                : " You set it down almost as fast as you think it, and what you set down holds up when you come back to it.";
            case "BODY" -> early
                ? " Your body does this more readily than it used to. It costs you less to get it right."
                : " You do it without thinking, and well.";
            case "SOCIAL" -> early
                ? " You are getting better at reading people — when to speak, and when the answer has already been given."
                : " You know how this goes now, and you carry yourself like it.";
            default -> null;
        };
    }
}
