package com.devosphere.draugr.persistence;

import com.devosphere.draugr.testsupport.DraugrDatabase;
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

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every skill has a profile, and a profile does what it says (#1132). A skill added to {@code skill_definition}
 * with no profile fails here, so no skill can quietly grow a number that improves nothing. Skips without Docker.
 */
@SpringBootTest
class SkillPerformanceProfileCoverageIntegrationTest {

    @BeforeAll static void startDatabase() { DraugrDatabase.start(); }
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry r) { DraugrDatabase.register(r); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired SkillPerformanceService performance;
    @Autowired JdbcTemplate jdbc;

    UUID me;

    @BeforeEach
    void aChronicle() {
        if (worldGenesis.current() == null) { worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault()); ecology.seed(); }
        me = chronicles.awaken().id();
        jdbc.update("DELETE FROM chronicle_skill_practice WHERE chronicle_id=?", me);
    }

    @Test
    void everySkillHasAProfileAndEveryBlankHasAReason() {
        List<String> unprofiled = jdbc.queryForList("SELECT d.skill_key FROM skill_definition d WHERE NOT EXISTS "
            + "(SELECT 1 FROM skill_performance_profile p WHERE p.skill_key=d.skill_key)", String.class);
        assertEquals(List.of(), unprofiled, "a skill with no performance profile grows a number that changes nothing");
        assertEquals(39, jdbc.queryForObject("SELECT COUNT(*) FROM skill_performance_profile", Integer.class));
        for (String skill : jdbc.queryForList("SELECT skill_key FROM skill_definition", String.class)) {
            SkillPerformanceService.Profile p = performance.profileOf(skill).orElseThrow();
            assertTrue(p.successAtMastery() != null || p.successNa() != null, skill + ": success decided");
            assertTrue(p.energyAtMastery() != null || p.energyNa() != null, skill + ": energy decided");
            assertTrue(p.timeAtMastery() != null || p.timeNa() != null, skill + ": time decided");
            assertTrue(p.wasteKeptAtMastery() != null || p.wasteNa() != null, skill + ": waste decided");
            assertTrue(p.wiredBy() >= 1133 && p.wiredBy() <= 1139, skill + ": names the child that wires it");
        }
    }

    @Test
    void theTableRefusesAProfileThatImprovesNothingOrLeavesAMetricUndecided() {
        // Each statement runs on its own (autocommit), so a refused one changes nothing; an accepted one is put back.
        assertRefused("UPDATE skill_performance_profile SET success_at_mastery=NULL WHERE skill_key='FORAGING'",
            "UPDATE skill_performance_profile SET success_at_mastery=0.25 WHERE skill_key='FORAGING'",
            "a metric with neither a number nor a reason");
        assertRefused("UPDATE skill_performance_profile SET success_na='both' WHERE skill_key='FORAGING'",
            "UPDATE skill_performance_profile SET success_na=NULL WHERE skill_key='FORAGING'",
            "a metric with both a number and a reason");
        assertRefused("UPDATE skill_performance_profile SET time_at_mastery=0.10 WHERE skill_key='FORAGING'",
            "UPDATE skill_performance_profile SET time_at_mastery=0.70 WHERE skill_key='FORAGING'",
            "a time floor below 0.60, which would make skilled work nearly free");
        assertRefused("UPDATE skill_performance_profile SET success_at_mastery=NULL, success_na='x' WHERE skill_key='OBSERVATION'",
            "UPDATE skill_performance_profile SET success_at_mastery=0.30, success_na=NULL WHERE skill_key='OBSERVATION'",
            "a profile that improves nothing at all");
        assertRefused("UPDATE skill_performance_profile SET status='WIRED' WHERE skill_key='FORAGING'",
            "UPDATE skill_performance_profile SET status='PENDING' WHERE skill_key='FORAGING'",
            "a WIRED status while success and waste are not wired (V531)");
        assertRefused("UPDATE skill_performance_profile SET wired_metrics=ARRAY['WASTE']::VARCHAR(10)[] WHERE skill_key='HAULING'",
            "UPDATE skill_performance_profile SET wired_metrics=ARRAY['TIME','ENERGY']::VARCHAR(10)[], status='WIRED' WHERE skill_key='HAULING'",
            "a wired metric the profile has no bound for");
    }

    @Test
    void onlyProficiencyDiffersAndTheExpertDoesBetter() {
        practise("FORAGING", 0.0);
        SkillPerformanceService.Effect novice = performance.effectFor(me, "FORAGING").orElseThrow();
        practise("FORAGING", 0.70);
        SkillPerformanceService.Effect expert = performance.effectFor(me, "FORAGING").orElseThrow();
        assertTrue(expert.competence() > novice.competence(), "the same body, more practice");

        assertTrue(expert.activeMinutes(60) < novice.activeMinutes(60), "quicker");
        assertTrue(expert.activeMinutes(60) >= 42, "but never below the profile's floor (0.70 of 60)");
        assertTrue(expert.activeEnergy(10) < novice.activeEnergy(10), "less effort");
        assertTrue(expert.success(0.5) > novice.success(0.5), "more often right");
        assertTrue(expert.success(0.5) < 1, "never certain");
        assertTrue(expert.avoidableLoss(4) < novice.avoidableLoss(4), "less spoiled");
        assertTrue(expert.avoidableLoss(4) >= 4 * 0.5 - 1e-9, "and never below the profile's floor");
    }

    @Test
    void aMetricTheSkillDoesNotChangeIsLeftExactlyAlone() {
        practise("OBSERVATION", 0.9);
        SkillPerformanceService.Effect eye = performance.effectFor(me, "OBSERVATION").orElseThrow();
        assertEquals(30, eye.activeMinutes(30), "a look takes the time it takes");
        assertEquals(2.0, eye.activeEnergy(2.0), 1e-12);
        assertEquals(1.0, eye.avoidableLoss(1.0), 1e-12);
        assertTrue(eye.success(0.4) > 0.4, "but a trained eye sees more");
    }

    @Test
    void anEffectIsRecordedOnceAndAnUnchangedOneNotAtAll() {
        practise("LOGGING", 0.5);
        SkillPerformanceService.Effect e = performance.effectFor(me, "LOGGING").orElseThrow();
        UUID action = UUID.randomUUID();
        int minutes = e.activeMinutes(90);
        performance.record(action, me, e, SkillPerformanceService.Metric.TIME, 90, minutes, "felling");
        performance.record(action, me, e, SkillPerformanceService.Metric.TIME, 90, minutes, "felling (replayed)");
        performance.record(action, me, e, SkillPerformanceService.Metric.SUCCESS, 0.6, 0.6, "unchanged");
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM skill_performance_receipt WHERE action_id=?", Integer.class, action));
        assertEquals(minutes, jdbc.queryForObject("SELECT effective FROM skill_performance_receipt WHERE action_id=? AND metric='TIME'",
            Double.class, action), 1e-9);
        assertEquals(e.competence(), jdbc.queryForObject("SELECT competence FROM skill_performance_receipt WHERE action_id=?",
            Double.class, action), 1e-5);
    }

    private void assertRefused(String bad, String restore, String what) {
        boolean accepted;
        try { jdbc.update(bad); accepted = true; } catch (org.springframework.dao.DataAccessException e) { accepted = false; }
        if (accepted) jdbc.update(restore);
        assertTrue(!accepted, "the table must refuse " + what);
    }

    private void practise(String skill, double proficiency) {
        jdbc.update("INSERT INTO chronicle_skill_practice (chronicle_id, skill_key, proficiency) VALUES (?,?,?) "
            + "ON CONFLICT (chronicle_id, skill_key) DO UPDATE SET proficiency=EXCLUDED.proficiency", me, skill, (float) proficiency);
    }
}
