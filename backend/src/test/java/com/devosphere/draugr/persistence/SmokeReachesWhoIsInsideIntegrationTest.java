package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.chronicle.ChroniclePhysiologyService;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE HUT'S SMOKE IS BREATHED UNDER ITS ROOF (#1172), through the player's own words.
 *
 * <p>Chronicle 60 had a debris hut and an unvented fire on one tile and said "Rest outdoors beside the fire for 1 hour
 * in the fresh air." The tick charged the hut's smoke for the hour, because it asked only whether the two shared the
 * tile, and illness pressure stops all mending. Held here: resting outdoors breathes no smoke; resting inside does, and
 * is told so; a vent clears it; and work done in the open breathes none. Skips without Docker.
 */
@SpringBootTest
class SmokeReachesWhoIsInsideIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired ChroniclePhysiologyService physiology;
    @Autowired SimulationTickService ticks;
    @Autowired JdbcTemplate jdbc;

    private UUID me;
    private UUID chunk;

    private void place(String kind, String name, Instant at) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION',?,?)", id, name, chunk);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,integrity_percent) VALUES (?,?,'COMPLETED',100,?,100)", id, kind, Timestamp.from(at));
        if ("STONE_FIRE_PIT".equals(kind))
            jdbc.update("INSERT INTO fire_state (construction_id,active,fuel_minutes,last_updated_at) VALUES (?,true,600,?)", id, Timestamp.from(at));
    }

    @BeforeEach
    void aHutWithASmokingFire() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary s = chronicles.awaken();
        assertNotNull(s, "awakening must produce a living Chronicle");
        me = s.id();
        chunk = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        Instant now = ticks.current().simulatedAt();
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=?, hours_without_food=0, hours_without_water=0, sleep_debt_hours=0, " +
            "illness_severity=40, hygiene_level=80, wetness_level=0, injury_severity=0, core_temperature_c=37 WHERE chronicle_id=?", Timestamp.from(now), me);
        // THE TEST OWNS THE TILE: one shared world, so fires, shelters and vents left here by earlier classes are put
        // out of the reckoning (Auditor-safe: nothing is destroyed), and a hut and an unvented fire are built.
        jdbc.update("UPDATE fire_state SET active=false WHERE construction_id IN (SELECT cp.object_id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=?)", chunk);
        jdbc.update("UPDATE construction_project SET integrity_percent=0 WHERE object_id IN (SELECT id FROM world_object WHERE current_location_id=? AND object_type='CONSTRUCTION' AND lifecycle_state='ACTIVE')", chunk);
        jdbc.update("UPDATE world_object SET current_owner_id=?, current_location_id=NULL WHERE current_location_id=? AND lifecycle_state='ACTIVE' AND id IN (SELECT object_id FROM item_instance WHERE item_key='smoke_hood')", me, chunk);
        jdbc.update("DELETE FROM equipment_attachment WHERE chronicle_id=? AND item_id IN (SELECT object_id FROM item_instance WHERE item_key='smoke_face_wrap')", me);
        place("WATTLE_AND_DAUB_HUT", "Wattle-and-daub hut", now);
        place("STONE_FIRE_PIT", "Stone fire pit", now);
    }

    private boolean breathed() { return physiology.breathedSmoke(me); }

    /** The last reading says smoke, so only THIS act's span can clear it: a stale FALSE never passes a test. */
    private void lastSpanWasSmoky() { jdbc.update("UPDATE chronicle_physiology SET breathed_smoke=true WHERE chronicle_id=?", me); }

    @Test
    void theLiveRestOutdoorsBreathesNoSmoke() {
        lastSpanWasSmoky();
        ChronicleActionService.ActionResult r = actions.resolve("Rest outdoors beside the fire for 1 hour in the fresh air.");
        assertEquals("REST", r.intent(), r::perception);
        assertFalse(breathed(), "out in the fresh air, the hut's smoke is not breathed");
        assertFalse(r.perception().contains("thick with smoke"), r.perception());
    }

    @Test
    void restingInsideBreathesItAndIsTold() {
        jdbc.update("UPDATE chronicle_physiology SET breathed_smoke=false WHERE chronicle_id=?", me);
        ChronicleActionService.ActionResult r = actions.resolve("rest in the hut for an hour");
        assertEquals("REST", r.intent(), r::perception);
        assertTrue(breathed(), "inside with an unvented fire, the smoke is breathed");
        assertTrue(r.perception().contains("thick with smoke from the unvented fire"), r.perception());
    }

    @Test
    void aVentClearsItInside() {
        lastSpanWasSmoky();
        place("SMOKE_VENT", "Smoke vent", ticks.current().simulatedAt());
        ChronicleActionService.ActionResult r = actions.resolve("rest in the hut for an hour");
        assertFalse(breathed(), "a vented hut breathes clean: " + r.perception());
    }

    @Test
    void workInTheOpenBreathesNone() {
        lastSpanWasSmoky();
        ChronicleActionService.ActionResult r = actions.resolve("gather dry branches");
        assertTrue(r.durationMinutes() > 0, "the gather took time: " + r.perception());
        assertFalse(breathed(), "gathering is done out of the hut");
    }
}
