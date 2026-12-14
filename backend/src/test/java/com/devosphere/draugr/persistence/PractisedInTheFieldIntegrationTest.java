package com.devosphere.draugr.persistence;

import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.skill.SkillPerformanceService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Practice reaches the time and effort of work in the field (#1134, slice 1, V536), through the real action
 * resolver and its persisted rows: the same body, the same ground and the same sentence, with only proficiency
 * changed. Skips without Docker.
 */
@SpringBootTest
class PractisedInTheFieldIntegrationTest {

    @BeforeAll static void startDatabase() { DraugrDatabase.start(); }
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry r) { DraugrDatabase.register(r); }

    static final Instant MORNING = Instant.parse("2031-06-10T09:00:00Z");

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired SkillPerformanceService performance;
    @Autowired JdbcTemplate jdbc;

    UUID me;

    @BeforeEach
    void aChronicle() {
        if (worldGenesis.current() == null) { worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault()); ecology.seed(); }
        me = chronicles.awaken().id();
    }

    @Test
    void aPractisedTrackerReadsSignInLessTimeAndEffortThanANovice() {
        ChronicleActionService.ActionResult novice = asA(0.0, "TRACKING", "look for tracks");
        assertEquals("TRACK", novice.intent(), novice.perception());
        ChronicleActionService.ActionResult expert = asA(0.9, "TRACKING", "look for tracks");

        int noviceMinutes = minutesOf(novice), expertMinutes = minutesOf(expert);
        assertEquals(25, noviceMinutes, "a novice takes the card's time");
        assertTrue(expertMinutes < noviceMinutes, "practice is quicker: " + expertMinutes);
        assertTrue(expertMinutes >= Math.ceil(25 * 0.70), "but never below the tracking floor: " + expertMinutes);

        assertEquals(0, receipts(novice), "a novice's work is not changed, so nothing is recorded");
        double baseline = receipt(expert, "ENERGY", "baseline"), effective = receipt(expert, "ENERGY", "effective");
        assertTrue(effective < baseline && effective >= baseline * 0.90 - 1e-6, "less effort, within the floor");
        assertEquals(25.0, receipt(expert, "TIME", "baseline"), 1e-9);
        assertEquals(expertMinutes, receipt(expert, "TIME", "effective"), 1e-9);
    }

    @Test
    void eachFieldSkillShortensItsOwnWorkAndNoOther() {
        // Scouting is tracking's; a hunter's practice is no help reading the country.
        ChronicleActionService.ActionResult scouted = asA(0.9, "TRACKING", "scout the area");
        assertEquals("SCOUT", scouted.intent(), scouted.perception());
        assertTrue(minutesOf(scouted) < 20, "tracking practice shortens a scout");
        assertEquals(20, minutesOf(asA(0.9, "HUNTING", "scout the area")), "a hunter's hands are no help reading the land");
        // Each of the other three reaches its own work, through the same reader on the card's own span.
        assertSkillShortens("HUNTING", "SET_TRAP");
        assertSkillShortens("FISHING", "FISH");
        assertSkillShortens("HUSBANDRY", "GROOM_ANIMAL");
    }

    @Test
    void aSpanThePlayerStatedIsTheSpanSpent() {
        ChronicleActionService.ActionResult r = asA(0.9, "TRACKING", "look for tracks for an hour");
        assertEquals("TRACK", r.intent(), r.perception());
        assertEquals(60, minutesOf(r), "an hour asked for is an hour worked; the skill does not end it early");
    }

    @Test
    void theFieldSkillsAreWiredForTimeAndEffortAndNothingElseYet() {
        for (String skill : new String[]{"FISHING", "HUNTING", "TRACKING", "HUSBANDRY"}) {
            assertEquals("{TIME,ENERGY}", jdbc.queryForObject(
                "SELECT wired_metrics::text FROM skill_performance_profile WHERE skill_key=?", String.class, skill), skill);
            assertEquals("PENDING", jdbc.queryForObject(
                "SELECT status FROM skill_performance_profile WHERE skill_key=?", String.class, skill),
                skill + " still bounds a SUCCESS that is not wired");
        }
    }

    // ---------------------------------------------------------------------------------------------------------

    private void assertSkillShortens(String skill, String intent) {
        int card = jdbc.queryForObject("SELECT duration_minutes FROM activity_impact WHERE intent_key=?", Integer.class, intent);
        assertEquals(skill, jdbc.queryForObject("SELECT skill_key FROM activity_impact WHERE intent_key=?", String.class, intent),
            intent + " is practised as " + skill);
        reset();
        practise(skill, 0.9);
        SkillPerformanceService.Effect e = performance.wiredFor(me, skill, SkillPerformanceService.Metric.TIME).orElseThrow();
        assertTrue(e.activeMinutes(card) < card, skill + " shortens " + intent);
        assertTrue(performance.wiredFor(me, skill, SkillPerformanceService.Metric.ENERGY).isPresent(), skill + " ENERGY is wired");
    }

    private ChronicleActionService.ActionResult asA(double proficiency, String skill, String sentence) {
        reset();
        if (proficiency > 0) practise(skill, proficiency);
        return actions.resolve(sentence);
    }

    private void reset() {
        // Only proficiency differs: the supporting aptitudes, the body and the hour are put back each time.
        jdbc.update("DELETE FROM chronicle_skill_practice WHERE chronicle_id=?", me);
        jdbc.update("DELETE FROM chronicle_capability_adaptation WHERE chronicle_id=?", me);
        jdbc.update("INSERT INTO chronicle_capability_adaptation (chronicle_id) VALUES (?)", me);
        jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", Timestamp.from(MORNING));
        jdbc.update("UPDATE chronicle_physiology SET energy_level=100, last_metabolic_update=? WHERE chronicle_id=?", Timestamp.from(MORNING), me);
    }

    private void practise(String skill, double proficiency) {
        jdbc.update("INSERT INTO chronicle_skill_practice (chronicle_id, skill_key, proficiency) VALUES (?,?,?) "
            + "ON CONFLICT (chronicle_id, skill_key) DO UPDATE SET proficiency=EXCLUDED.proficiency", me, skill, (float) proficiency);
    }

    private int minutesOf(ChronicleActionService.ActionResult r) {
        return jdbc.queryForObject("SELECT duration_minutes FROM chronicle_action WHERE id=?", Integer.class, r.actionId());
    }

    private int receipts(ChronicleActionService.ActionResult r) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM skill_performance_receipt WHERE action_id=?", Integer.class, r.actionId());
    }

    private double receipt(ChronicleActionService.ActionResult r, String metric, String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM skill_performance_receipt WHERE metric=? AND action_id=?", Double.class, metric, r.actionId());
    }
}
