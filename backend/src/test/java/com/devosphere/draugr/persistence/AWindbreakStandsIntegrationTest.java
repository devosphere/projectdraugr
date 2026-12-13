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
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A WINDBREAK STANDS (#1174), through the player's own words.
 *
 * <p>Chronicle 1 built a windbreak and took stock of the camp the next moment: "there is nothing of yours on it". The
 * stocktake inner-joined construction_kind, which had no WINDBREAK row. Held here, on a tile the test owns: the live
 * pair lists the windbreak and says it is no roof; a windbreak beside a hut is listed without that warning; a screen
 * someone else raised is theirs; truly empty ground is still empty; and a kind the catalogue has never heard of is
 * named by its own name rather than dropped. Skips without Docker.
 */
@SpringBootTest
class AWindbreakStandsIntegrationTest {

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
    private UUID chunk;
    private Instant now;

    @BeforeEach
    void bareGround() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary s = chronicles.awaken();
        assertNotNull(s, "awakening must produce a living Chronicle");
        me = s.id();
        now = ticks.current().simulatedAt();
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=?, hours_without_food=0, hours_without_water=0, sleep_debt_hours=0 " +
            "WHERE chronicle_id=?", Timestamp.from(now), me);
        // THE TEST OWNS THE TILE: a chunk where nothing has ever been built, standing or fallen.
        chunk = jdbc.queryForObject("SELECT wc.id FROM world_chunk wc WHERE wc.biome='TEMPERATE_FOREST' AND NOT EXISTS (" +
            "SELECT 1 FROM world_object w JOIN construction_project cp ON cp.object_id=w.id " +
            "WHERE COALESCE(w.current_location_id, w.destroyed_location_id)=wc.id) ORDER BY wc.grid_y, wc.grid_x DESC LIMIT 1", UUID.class);
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", chunk, me);
    }

    private void built(String kind, String name, UUID by) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION',?,?)", id, name, chunk);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,integrity_percent,built_by) VALUES (?,?,'COMPLETED',100,?,100,?)",
            id, kind, Timestamp.from(now), by);
    }

    /** A dead Chronicle that came before, built as WhoseWorkStandsHere builds one (never by awaken(), which rejoins the living). */
    private UUID aPredecessor() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,lifecycle_state,destroyed_at,destroyed_location_id,destroyed_cause) " +
            "VALUES (?,'CHRONICLE','A Chronicle that came before','DESTROYED',now(),?,'TEST_PREDECESSOR')", id, chunk);
        jdbc.update("INSERT INTO chronicle (id,world_id,sequence_number,life_state,arrived_at,died_at) " +
            "SELECT ?, (SELECT world_id FROM world_genesis), (SELECT COALESCE(MAX(sequence_number),0)+1 FROM chronicle), " +
            "       'DEAD', simulated_at, simulated_at FROM simulation_clock WHERE id=1", id);
        return id;
    }

    private String stocktake() {
        ChronicleActionService.ActionResult r = actions.resolve("Take stock of my remaining supplies.");
        assertEquals("TAKE_STOCK_OF_CAMP", r.intent(), r::perception);
        return r.perception();
    }

    @Test
    void theLivePairListsTheWindbreakAndSaysItIsNoRoof() {
        for (int i = 0; i < 3; i++) items.createCarriedItem(me, "dry_branch", "Dry branch", now, "TEST_SEED");
        ChronicleActionService.ActionResult b = actions.resolve("Build a windbreak from the branches and dry grass.");
        assertEquals("SUCCEEDED", b.outcome(), b::perception);
        String said = stocktake();
        assertFalse(said.contains("nothing of yours on it"), said);
        assertTrue(said.contains("You go round what you have raised here: windbreak"), said);
        assertTrue(said.contains("none of it is a roof"), said);
    }

    @Test
    void besideAHutTheWindbreakIsListedWithoutTheWarning() {
        built("WINDBREAK", "Windbreak", me);
        built("WATTLE_AND_DAUB_HUT", "Wattle-and-daub hut", me);
        String said = stocktake();
        assertTrue(said.contains("windbreak"), said);
        assertFalse(said.contains("none of it is a roof"), said);
    }

    @Test
    void aScreenSomeoneElseRaisedIsTheirs() {
        UUID other = aPredecessor();
        built("RAIN_COVER", "Rain cover", other);
        String said = stocktake();
        assertTrue(said.contains("Left by an earlier Chronicle: rain cover"), said);
    }

    @Test
    void emptyGroundIsStillEmpty() {
        assertTrue(stocktake().contains("nothing of yours on it"));
    }

    @Test
    void aKindTheCatalogueHasNeverHeardOfIsNamedNotDropped() {
        built("SOME_UNCATALOGUED_SCREEN", "Wattle screen", me);
        String said = stocktake();
        assertTrue(said.contains("wattle screen"), said);
    }
}
