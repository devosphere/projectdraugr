package com.devosphere.draugr.persistence;

import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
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

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Practice reaches the time and effort of land work (#1133, slice 1, V531), through the real action resolver
 * and its persisted rows: the same body, the same ground and the same sentence, with only proficiency changed.
 * Skips without Docker.
 */
@SpringBootTest
class PracticeAtTheLandWorkIntegrationTest {

    @BeforeAll static void startDatabase() { DraugrDatabase.start(); }
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry r) { DraugrDatabase.register(r); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired JdbcTemplate jdbc;

    UUID me;

    @BeforeEach
    void aChronicle() {
        if (worldGenesis.current() == null) { worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault()); ecology.seed(); }
        me = chronicles.awaken().id();
        // Rested and fed, so nothing about the body refuses the work between the two halves of a comparison.
        jdbc.update("UPDATE chronicle_physiology SET energy_level=100 WHERE chronicle_id=?", me);
    }

    @Test
    void aPractisedGathererGathersInLessTimeAndEffortThanANovice() {
        ChronicleActionService.ActionResult novice = asA(0.0, "gather some dry branches");
        assertEquals("GATHER_BRANCHES", novice.intent());
        ChronicleActionService.ActionResult expert = asA(0.9, "gather some dry branches");

        int noviceMinutes = minutesOf(novice), expertMinutes = minutesOf(expert);
        assertEquals(25, noviceMinutes, "a novice takes the card's time");
        assertTrue(expertMinutes < noviceMinutes, "practice is quicker: " + expertMinutes);
        assertTrue(expertMinutes >= Math.ceil(25 * 0.70), "but never below the foraging floor: " + expertMinutes);

        assertEquals(0, receipts(novice), "a novice's work is not changed, so nothing is recorded");
        double baseline = receipt(expert, "ENERGY", "baseline"), effective = receipt(expert, "ENERGY", "effective");
        assertTrue(effective < baseline && effective >= baseline * 0.85 - 1e-6, "less effort, within the floor");
        assertEquals(25.0, receipt(expert, "TIME", "baseline"), 1e-9);
        assertEquals(expertMinutes, receipt(expert, "TIME", "effective"), 1e-9);
    }

    @Test
    void heavyWorkAtTheStoneIsShortenedByQuarryingNotByForaging() {
        ChronicleActionService.ActionResult r = asA(0.9, "QUARRYING", "gather some stones");
        assertEquals("GATHER_STONE", r.intent());
        assertTrue(minutesOf(r) < 25, "quarrying practice shortens it");
        jdbc.update("DELETE FROM chronicle_skill_practice WHERE chronicle_id=?", me);
        practise("FORAGING", 0.9);
        assertEquals(25, minutesOf(actions.resolve("gather some stones")), "a forager's hands are no help at the stone");
    }

    @Test
    void aSpanThePlayerStatedIsTheSpanSpent() {
        ChronicleActionService.ActionResult r = asA(0.9, "gather dry branches for an hour");
        assertEquals("GATHER_BRANCHES", r.intent());
        assertEquals(60, minutesOf(r), "an hour asked for is an hour worked; the skill does not end it early");
    }

    @Test
    void aMetricThatIsNotWiredDoesNotAct() {
        jdbc.update("UPDATE skill_performance_profile SET wired_metrics=ARRAY['ENERGY','SUCCESS']::VARCHAR(10)[], status='PENDING' WHERE skill_key='FORAGING'");
        try {
            ChronicleActionService.ActionResult r = asA(0.9, "gather some dry branches");
            assertEquals(25, minutesOf(r), "TIME is not wired, so the profile cannot shorten the work");
            assertTrue(receipt(r, "ENERGY", "effective") < receipt(r, "ENERGY", "baseline"), "ENERGY still is");
        } finally {
            jdbc.update("UPDATE skill_performance_profile SET wired_metrics=ARRAY['TIME','ENERGY','SUCCESS']::VARCHAR(10)[], status='WIRED' WHERE skill_key='FORAGING'");
        }
    }

    // ---------------------------------------------------------------------------------------------------------

    private ChronicleActionService.ActionResult asA(double proficiency, String sentence) {
        return asA(proficiency, "FORAGING", sentence);
    }

    private ChronicleActionService.ActionResult asA(double proficiency, String skill, String sentence) {
        // Only proficiency differs: the supporting aptitudes are put back to a fresh body's each time.
        jdbc.update("DELETE FROM chronicle_skill_practice WHERE chronicle_id=?", me);
        jdbc.update("DELETE FROM chronicle_capability_adaptation WHERE chronicle_id=?", me);
        jdbc.update("INSERT INTO chronicle_capability_adaptation (chronicle_id) VALUES (?)", me);
        jdbc.update("UPDATE chronicle_physiology SET energy_level=100 WHERE chronicle_id=?", me);
        if (proficiency > 0) practise(skill, proficiency);
        return actions.resolve(sentence);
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
