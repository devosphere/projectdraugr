package com.devosphere.draugr.persistence;

import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The reaper's hands keep some of what a late stand would lose (#1133 slice 3, V533), through the real resolver
 * and the persisted pack: the same stand, soil, hour and sentence, with only FARMING proficiency changed. The
 * shattering is the stand's; only the handling is the reaper's. Skips without Docker.
 */
@SpringBootTest
class TheReapersHandsIntegrationTest {

    @BeforeAll static void startDatabase() { DraugrDatabase.start(); }
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry r) { DraugrDatabase.register(r); }

    static final Instant MORNING = Instant.parse("2031-06-10T09:00:00Z");
    /** Matures in 20 days; reaped clean for 14 more, then shattering, and lost outright after 21: this is day 17. */
    static final int LATE = 20 + 17, PROMPT = 21;

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired JdbcTemplate jdbc;

    UUID me, here;

    @BeforeEach
    void aChronicleInAField() {
        if (worldGenesis.current() == null) { worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault()); ecology.seed(); }
        me = chronicles.awaken().id();
        here = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
    }

    @AfterEach
    void clearTheField() {
        jdbc.update("DELETE FROM crop_stand WHERE chunk_id=? AND harvested=false", here);
        jdbc.update("DELETE FROM chronicle_skill_practice WHERE chronicle_id=?", me);
    }

    @Test
    void aPractisedReaperSavesSomeOfALateStandAndNeverMoreThanItHad() {
        int rounds = 6, novice = 0, expert = 0;
        for (int i = 0; i < rounds; i++) {
            novice += reaped(0.0, LATE);
            expert += reaped(0.9, LATE);
        }
        int full = reaped(0.0, PROMPT);
        assertTrue(expert > novice, "practised hands keep more of a brittle stand: novice " + novice + ", expert " + expert);
        assertTrue(expert / (double) rounds < full, "but never the whole stand back: a late stand is still a late stand ("
            + expert + " over " + rounds + " against " + full + " from a prompt reaping)");
    }

    @Test
    void aStandReapedInTimeLosesNothingAndSoSkillSavesNothing() {
        int novice = reaped(0.0, PROMPT);
        ChronicleActionService.ActionResult r = reap(0.9, PROMPT);
        assertEquals(novice, carriedHeads(), "nothing was going to be lost, so nothing is saved");
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM skill_performance_receipt WHERE action_id=? AND metric='WASTE'",
            Integer.class, r.actionId()));
    }

    @Test
    void theSavingIsOnTheRecordWithinTheProfile() {
        ChronicleActionService.ActionResult r = reap(0.9, LATE);
        double wouldLose = jdbc.queryForObject("SELECT baseline FROM skill_performance_receipt WHERE action_id=? AND metric='WASTE'",
            Double.class, r.actionId());
        double lost = jdbc.queryForObject("SELECT effective FROM skill_performance_receipt WHERE action_id=? AND metric='WASTE'",
            Double.class, r.actionId());
        assertTrue(wouldLose > 0 && lost < wouldLose && lost >= wouldLose * 0.60 - 1e-6,
            "a master still loses at least 0.60 of it: would lose " + wouldLose + ", lost " + lost);
    }

    // ---------------------------------------------------------------------------------------------------------

    private int reaped(double proficiency, int daysOld) {
        reap(proficiency, daysOld);
        return carriedHeads();
    }

    private ChronicleActionService.ActionResult reap(double proficiency, int daysOld) {
        // The test owns everything but proficiency: the hour, the body, the pack, the soil and the stand.
        Timestamp now = Timestamp.from(MORNING);
        jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", now);
        jdbc.update("UPDATE chronicle_physiology SET energy_level=100, last_metabolic_update=? WHERE chronicle_id=?", now, me);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', current_owner_id=NULL WHERE current_owner_id=? "
            + "AND id IN (SELECT object_id FROM item_instance WHERE item_key='wild_grain_head')", me);
        jdbc.update("DELETE FROM field_soil WHERE chunk_id=?", here);
        jdbc.update("DELETE FROM crop_stand WHERE chunk_id=? AND harvested=false", here);
        jdbc.update("INSERT INTO crop_stand (id, chunk_id, crop_key, sown_at, maturity_days, tilled) VALUES (gen_random_uuid(), ?, 'emmer_wheat', ?, 20, TRUE)",
            here, Timestamp.from(MORNING.minus(Duration.ofDays(daysOld))));
        jdbc.update("DELETE FROM chronicle_skill_practice WHERE chronicle_id=?", me);
        jdbc.update("DELETE FROM chronicle_capability_adaptation WHERE chronicle_id=?", me);
        jdbc.update("INSERT INTO chronicle_capability_adaptation (chronicle_id) VALUES (?)", me);
        if (proficiency > 0)
            jdbc.update("INSERT INTO chronicle_skill_practice (chronicle_id, skill_key, proficiency) VALUES (?, 'FARMING', ?)",
                me, (float) proficiency);
        ChronicleActionService.ActionResult r = actions.resolve("harvest the crop");
        assertEquals("HARVEST_CROP", r.intent(), r.perception());
        assertEquals("SUCCEEDED", r.outcome(), r.perception());
        return r;
    }

    private int carriedHeads() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM world_object w JOIN item_instance i ON i.object_id=w.id "
            + "WHERE w.current_owner_id=? AND w.lifecycle_state<>'DESTROYED' AND i.item_key='wild_grain_head'", Integer.class, me);
    }
}
