package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.simulation.SimulationTickService;
import com.devosphere.draugr.testsupport.DraugrDatabase;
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
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SLEEP BEHIND THE WINDBREAK (#1175), through the player's own words.
 *
 * <p>Chronicle 1, hypothermic, said "Sleep for two hours on the bedding in the sun behind the windbreak." It became
 * TILL_GROUND (the substrings "break" and "the bed"), was refused for want of a digging stick, and the refusal took the
 * two hours. Held here: the live sentence sleeps; and ground that cannot be broken is refused in a moment, not in the
 * hours the sentence asked for. Skips without Docker.
 */
@SpringBootTest
class SleepBehindTheWindbreakIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired PhysicalItemService items;
    @Autowired SimulationTickService ticks;
    @Autowired JdbcTemplate jdbc;

    private UUID me;

    @BeforeEach
    void awake() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary s = chronicles.awaken();
        assertNotNull(s, "awakening must produce a living Chronicle");
        me = s.id();
        Instant now = ticks.current().simulatedAt();
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=?, hours_without_food=0, hours_without_water=0, sleep_debt_hours=10 " +
            "WHERE chronicle_id=?", Timestamp.from(now), me);
    }

    @Test
    void theLiveSentenceSleeps() {
        ChronicleActionService.ActionResult r = actions.resolve("Sleep for two hours on the bedding in the sun behind the windbreak.");
        assertEquals("SLEEP", r.intent(), r::perception);
    }

    @Test
    void groundThatCannotBeBrokenIsRefusedInAMoment() {
        // THE TEST OWNS THE GROUND: an uncleared forest tile is no ground to break, whatever tool lies about.
        UUID forest = jdbc.queryForObject("SELECT wc.id FROM world_chunk wc WHERE wc.biome='TEMPERATE_FOREST' " +
            "AND NOT EXISTS (SELECT 1 FROM cleared_ground cg WHERE cg.chunk_id=wc.id) ORDER BY wc.grid_x, wc.grid_y LIMIT 1", UUID.class);
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", forest, me);
        assertTrue(items.tillageRefusedBeforeItBegins(me, forest), "SETUP: this ground cannot be broken");
        Instant before = ticks.current().simulatedAt();
        ChronicleActionService.ActionResult r = actions.resolve("break the ground for two hours");
        assertEquals("TILL_GROUND", r.intent(), r::perception);
        assertEquals("FAILED", r.outcome(), r::perception);
        long spent = Duration.between(before, ticks.current().simulatedAt()).toMinutes();
        assertTrue(spent <= 1, "a refusal known before the work costs a moment, not the two hours asked: " + spent + " min");
    }
}
