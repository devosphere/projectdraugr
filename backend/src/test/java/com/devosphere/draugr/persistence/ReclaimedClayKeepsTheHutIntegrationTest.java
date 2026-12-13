package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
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
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * RECLAIMED CLAY KEEPS THE HUT (#1173), through the player's own words.
 *
 * <p>Chronicle 60, Critical in winter, asked for a smoke vent "daubing the rim with the reclaimed clay" and the hut was
 * taken apart: "reclaimed" claimed the sentence as a DISMANTLE, and dismantle took the one structure standing whatever
 * was named. Held here, on a tile the test owns with only its hut on it: the live sentence does not take the hut down,
 * nor does "reclaim the clay"; naming the hut, or "dismantle it", still does. Skips without Docker.
 */
@SpringBootTest
class ReclaimedClayKeepsTheHutIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired SimulationTickService ticks;
    @Autowired JdbcTemplate jdbc;

    private UUID me;
    private UUID hut;

    @BeforeEach
    void aLoneHut() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary s = chronicles.awaken();
        assertNotNull(s, "awakening must produce a living Chronicle");
        me = s.id();
        Instant now = ticks.current().simulatedAt();
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=?, hours_without_food=0, hours_without_water=0, sleep_debt_hours=0 " +
            "WHERE chronicle_id=?", Timestamp.from(now), me);
        // THE TEST OWNS THE TILE: a chunk with nothing built on it, so "the only structure here" is this hut alone.
        UUID chunk = jdbc.queryForObject("SELECT wc.id FROM world_chunk wc WHERE wc.biome='TEMPERATE_FOREST' AND NOT EXISTS (" +
            "SELECT 1 FROM world_object w JOIN construction_project cp ON cp.object_id=w.id WHERE w.current_location_id=wc.id " +
            "AND w.lifecycle_state='ACTIVE' AND cp.state<>'DESTROYED') ORDER BY wc.grid_y DESC, wc.grid_x DESC LIMIT 1", UUID.class);
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", chunk, me);
        hut = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION','Debris hut',?)", hut, chunk);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,integrity_percent) VALUES (?,'WATTLE_AND_DAUB_HUT','COMPLETED',100,?,100)", hut, Timestamp.from(now));
    }

    private String hutState() {
        return jdbc.queryForObject("SELECT lifecycle_state FROM world_object WHERE id=?", String.class, hut);
    }

    @Test
    void theLiveSentenceDoesNotTakeTheHutDown() {
        ChronicleActionService.ActionResult r = actions.resolve(
            "Build a roof smoke vent in the debris hut, daubing the rim with the reclaimed clay to protect the opening from sparks.");
        assertNotEquals("DISMANTLE", r.intent(), r::perception);
        assertEquals("ACTIVE", hutState(), "the hut stands: " + r.perception());
    }

    @Test
    void reclaimTheClayDoesNotTakeTheLoneHut() {
        ChronicleActionService.ActionResult r = actions.resolve("reclaim the clay");
        assertEquals("ACTIVE", hutState(), "a hut nobody named is not taken: " + r.perception());
        assertTrue(r.perception().contains("name it to take it apart"), r.perception());
    }

    @Test
    void namingTheHutStillTakesItApart() {
        ChronicleActionService.ActionResult r = actions.resolve("dismantle the debris hut");
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertEquals("DESTROYED", hutState());
    }

    @Test
    void dismantleItTakesTheOnlyThingHere() {
        ChronicleActionService.ActionResult r = actions.resolve("dismantle it");
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertEquals("DESTROYED", hutState());
    }
}
