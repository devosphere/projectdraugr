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
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A clean fall keeps the timber a poor one splits (#1133 slice 4, V534), through the real resolver and the logs
 * left on the ground. A tree's yield is a draw between its least and its most; the shortfall below the most is
 * what a poor fall loses, and only that is the feller's to keep. Because the draw is random, each fall is held to
 * its own receipt -- what a novice would have lost from THIS fall -- rather than to another fall's luck.
 * Skips without Docker.
 */
@SpringBootTest
class ACleanFallIntegrationTest {

    @BeforeAll static void startDatabase() { DraugrDatabase.start(); }
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry r) { DraugrDatabase.register(r); }

    static final Timestamp MORNING = Timestamp.from(Instant.parse("2031-06-10T09:00:00Z"));
    /** oak: flora_drop AXE_CLASS gives oak_log 1..3. */
    static final int MOST = 3;

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired JdbcTemplate jdbc;

    UUID me, here;
    String biomeBefore;

    @BeforeEach
    void aFellerInAnOakWood() {
        if (worldGenesis.current() == null) { worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault()); ecology.seed(); }
        me = chronicles.awaken().id();
        here = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        biomeBefore = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, here);
        jdbc.update("UPDATE world_chunk SET biome='TEMPERATE_FOREST' WHERE id=?", here);
        UUID axe = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id, object_type, display_name, current_owner_id) VALUES (?, 'ITEM', 'Iron axe', ?)", axe, me);
        jdbc.update("INSERT INTO item_instance (object_id, item_key, condition_state) VALUES (?, 'iron_axe', 'SOUND')", axe);
    }

    @AfterEach
    void putTheWoodBack() {
        if (biomeBefore != null) jdbc.update("UPDATE world_chunk SET biome=? WHERE id=?", biomeBefore, here);
        jdbc.update("DELETE FROM chronicle_skill_practice WHERE chronicle_id=?", me);
    }

    @Test
    void aPractisedFellerKeepsSomeOfWhatAPoorFallWouldLoseAndNeverMoreThanTheTreeHolds() {
        int wouldHaveLost = 0, actuallyLost = 0;
        for (int i = 0; i < 30; i++) {
            ChronicleActionService.ActionResult r = fell(0.9);
            int logs = logsFrom(r);
            assertTrue(logs >= 1 && logs <= MOST, "never more wood than the tree holds: " + logs);
            Double baseline = receipt(r, "baseline");
            int shortfall = baseline == null ? 0 : (int) Math.round(baseline);
            assertTrue(MOST - logs <= shortfall, "never worse than a novice's fall of the same tree");
            wouldHaveLost += shortfall;
            actuallyLost += MOST - logs;
        }
        assertTrue(wouldHaveLost > 0, "thirty falls must include some poor ones, or this measures nothing");
        assertTrue(actuallyLost < wouldHaveLost, "a practised feller keeps some of it: lost " + actuallyLost + " of " + wouldHaveLost);
        assertTrue(actuallyLost >= Math.floor(wouldHaveLost * 0.60) - 3,
            "but a master still loses most of it (0.60): lost " + actuallyLost + " of " + wouldHaveLost);
    }

    @Test
    void aNoviceFellsAsTheTreeFallsAndLeavesNoRecord() {
        for (int i = 0; i < 6; i++) {
            ChronicleActionService.ActionResult r = fell(0.0);
            assertTrue(logsFrom(r) >= 1 && logsFrom(r) <= MOST);
            assertEquals(null, receipt(r, "baseline"), "a novice changes nothing, so nothing is recorded");
        }
    }

    // ---------------------------------------------------------------------------------------------------------

    private ChronicleActionService.ActionResult fell(double proficiency) {
        // The test owns everything but proficiency: the hour, the body, the stand and the ground's loose logs.
        jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", MORNING);
        jdbc.update("UPDATE chronicle_physiology SET energy_level=100, last_metabolic_update=? WHERE chronicle_id=?", MORNING, me);
        jdbc.update("DELETE FROM chunk_flora WHERE chunk_id=?", here);
        jdbc.update("INSERT INTO chunk_flora (chunk_id, flora_key, quantity, capacity, last_harvested_at) VALUES (?, 'oak', 16, 16, NULL)", here);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', current_location_id=NULL WHERE current_location_id=? "
            + "AND id IN (SELECT object_id FROM item_instance WHERE item_key='oak_log')", here);
        jdbc.update("DELETE FROM chronicle_skill_practice WHERE chronicle_id=?", me);
        jdbc.update("DELETE FROM chronicle_capability_adaptation WHERE chronicle_id=?", me);
        jdbc.update("INSERT INTO chronicle_capability_adaptation (chronicle_id) VALUES (?)", me);
        if (proficiency > 0)
            jdbc.update("INSERT INTO chronicle_skill_practice (chronicle_id, skill_key, proficiency) VALUES (?, 'LOGGING', ?)",
                me, (float) proficiency);
        ChronicleActionService.ActionResult r = actions.resolve("fell an oak");
        assertEquals("FELL_TREE", r.intent(), r.perception());
        assertEquals("SUCCEEDED", r.outcome(), r.perception());
        return r;
    }

    private int logsFrom(ChronicleActionService.ActionResult r) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM world_object w JOIN item_instance i ON i.object_id=w.id "
            + "WHERE w.current_location_id=? AND w.lifecycle_state<>'DESTROYED' AND i.item_key='oak_log'", Integer.class, here);
    }

    private Double receipt(ChronicleActionService.ActionResult r, String column) {
        return jdbc.query("SELECT " + column + " FROM skill_performance_receipt WHERE action_id=? AND metric='WASTE'",
            rs -> rs.next() ? rs.getDouble(1) : null, r.actionId());
    }
}
