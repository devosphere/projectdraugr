package com.devosphere.draugr.chronicle;

import com.devosphere.draugr.capability.CausalMetricService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * MEETING A PARTICULAR POISON (#952).
 *
 * <p>Until now the game had one answer for every toxic thing in it: {@code applyFoodborneIllness}, a flat
 * twelve points of illness, whether what went in the mouth was a fly agaric or a death cap. Five things in
 * the catalogue were poisonous and all five were the same event.
 *
 * <p>V508 gave each substance its own rules; {@link ToxinExposure} is the arithmetic that reads them; this
 * is the only place that writes what a body has met. It keeps the per-substance history the ticket asks
 * for — what, how often, when, what was learned, what was kept — and hands the physiological consequence to
 * the existing {@code applyIllness}, so nothing about how illness works is re-implemented here.
 *
 * <p><b>Why this is not a method on {@code ChroniclePhysiologyService}:</b> the exposure record is keyed on
 * (chronicle, substance), not on the body as a whole, and every number the physiology service owns is one
 * row per Chronicle. Keeping the keyed thing separate is also what stops a later change from reaching for
 * {@code CausalMetricService.move}, which would read one substance's figure and write the result to every
 * substance the Chronicle has ever met. See the note in V508.
 */
@Service
public class ToxinService {

    private final JdbcTemplate jdbc;
    private final ChroniclePhysiologyService physiology;
    private final CausalMetricService metrics;

    public ToxinService(JdbcTemplate jdbc, ChroniclePhysiologyService physiology, CausalMetricService metrics) {
        this.jdbc = jdbc;
        this.physiology = physiology;
        this.metrics = metrics;
    }

    /** What a meeting with a substance did, for the prose that reports it. */
    public record Meeting(String toxinKey, int severityFelt, boolean metBefore, boolean easierThanLast,
                          boolean stillCarryingTheLast, String howItFelt) { }

    /**
     * A body meets a substance.
     *
     * <p>Order matters and is deliberate: the dose is felt against the tolerance held BEFORE this meeting,
     * because a body does not learn from a thing while it is still going down. The learning and the harm are
     * written afterwards, and both are reported to the causal ledger so a later reading can say why either
     * moved rather than finding a number that changed for no recorded reason.
     *
     * @return what happened, or null if the substance is not one the catalogue knows
     */
    @Transactional
    public Meeting met(UUID chronicleId, String toxinKey, UUID actionId, Instant at) {
        if (chronicleId == null || toxinKey == null) return null;

        Map<String, Object> kind = jdbc.query(
            "SELECT severity_per_dose, builds_tolerance, tolerance_ceiling, lasting_harm_per_dose, "
          + "clears_after_hours FROM toxin_kind WHERE toxin_key = ?",
            rs -> rs.next() ? Map.of(
                "dose", rs.getInt(1), "learnable", rs.getBoolean(2), "ceiling", rs.getDouble(3),
                "keeps", rs.getDouble(4), "clears", rs.getInt(5)) : null, toxinKey);
        if (kind == null) return null;

        int severityPerDose = (int) kind.get("dose");
        boolean learnable = (boolean) kind.get("learnable");
        double ceiling = (double) kind.get("ceiling");
        double keepsPerDose = (double) kind.get("keeps");
        int clearsAfterHours = (int) kind.get("clears");

        // What this body already knows about this substance. Absent means never met.
        Map<String, Object> held = jdbc.query(
            "SELECT times_met, last_met_at, tolerance, lasting_harm FROM chronicle_toxin_exposure "
          + "WHERE chronicle_id = ? AND toxin_key = ?",
            rs -> {
                if (!rs.next()) return null;
                Timestamp last = rs.getTimestamp(2);
                return mapOf(rs.getInt(1), last == null ? null : last.toInstant(),
                             rs.getDouble(3), rs.getDouble(4));
            }, chronicleId, toxinKey);

        int timesMet = held == null ? 0 : (int) held.get("times");
        Instant lastMetAt = held == null ? null : (Instant) held.get("last");
        double toleranceBefore = held == null ? 0 : (double) held.get("tolerance");
        double harmBefore = held == null ? 0 : (double) held.get("harm");

        boolean metBefore = timesMet > 0;
        boolean stillCarrying = ToxinExposure.stillInTheBlood(lastMetAt, clearsAfterHours, at);

        // THE DOSE, AGAINST WHAT WAS KNOWN BEFORE THIS MEETING.
        int felt = ToxinExposure.doseFelt(severityPerDose, toleranceBefore);
        if (stillCarrying) felt += ToxinExposure.doseOnTopOfAnother(felt);

        double toleranceAfter = ToxinExposure.toleranceAfter(toleranceBefore, ceiling, learnable);
        double harmAfter = ToxinExposure.harmAfter(harmBefore, keepsPerDose);

        jdbc.update(
            "INSERT INTO chronicle_toxin_exposure (chronicle_id, toxin_key, times_met, last_met_at, tolerance, "
          + "lasting_harm) VALUES (?,?,?,?,?,?) "
          + "ON CONFLICT (chronicle_id, toxin_key) DO UPDATE SET times_met = EXCLUDED.times_met, "
          + "last_met_at = EXCLUDED.last_met_at, tolerance = EXCLUDED.tolerance, "
          + "lasting_harm = EXCLUDED.lasting_harm",
            chronicleId, toxinKey, Math.min(Short.MAX_VALUE, timesMet + 1), Timestamp.from(at),
            toleranceAfter, harmAfter);

        // The consequence itself goes through the one path that already knows how illness works.
        physiology.applyIllness(chronicleId, felt, actionId, at, "TOXIN_" + toxinKey);

        // And the account. recordApplied, not move: this service owns the column because only it knows which
        // substance the number belongs to.
        metrics.recordApplied(chronicleId, "TOXIN_TOLERANCE", toleranceBefore, toleranceAfter,
            ToxinExposure.whyItMoved(true), actionId, "TOXIN_" + toxinKey, null, at);
        metrics.recordApplied(chronicleId, "TOXIN_HARM", harmBefore, harmAfter,
            ToxinExposure.whyItMoved(false), actionId, "TOXIN_" + toxinKey, null, at);

        boolean easier = toleranceBefore > 0;
        return new Meeting(toxinKey, felt, metBefore, easier, stillCarrying,
            ToxinExposure.howItFelt(metBefore, easier, stillCarrying));
    }

    private static Map<String, Object> mapOf(int times, Instant last, double tolerance, double harm) {
        java.util.HashMap<String, Object> m = new java.util.HashMap<>(4);
        m.put("times", times);
        m.put("last", last);
        m.put("tolerance", tolerance);
        m.put("harm", harm);
        return m;
    }
}
