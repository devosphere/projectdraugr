package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.testsupport.DraugrDatabase;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THREE SNARES ARE THREE SNARES (#1166), through the player's own words.
 *
 * <p>Chronicle 60: "set 3 small-game snares" with seven bundles of fibre in hand set one snare, spent two bundles,
 * and succeeded without a word about the other two. Held here: three are set and six bundles spent, in three sets'
 * time; with fibre for two, two are set, the act is PARTIAL and says two of three and why, in two sets' time; with
 * none, nothing is set; and one snare asked for is one snare. Skips without Docker.
 */
@SpringBootTest
class ThreeSnaresAreThreeSnaresIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired PhysicalItemService items;
    @Autowired JdbcTemplate jdbc;

    private UUID me, chunk;
    private final Instant now = Instant.parse("2031-06-10T12:00:00Z");

    @BeforeEach
    void atTheRuns() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary s = chronicles.awaken();
        assertNotNull(s, "awakening must produce a living Chronicle");
        me = s.id();
        chunk = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", Timestamp.from(now));
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=?, hours_without_food=0, hours_without_water=0, sleep_debt_hours=0, " +
            "energy_level=100 WHERE chronicle_id=?", Timestamp.from(now), me);
        noSetsHere();
        nothingToBuildASnareFromInReach();
    }

    @AfterEach
    void noSetsHere() {
        if (chunk == null) return;
        jdbc.update("UPDATE placed_trap SET sprung=true, holding_species=NULL, held_since=NULL WHERE chunk_id=? AND NOT sprung", chunk);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), destroyed_location_id=current_location_id, " +
            "destroyed_cause='TEST_TEARDOWN', current_location_id=NULL WHERE current_location_id=? AND object_type='TRAP' AND lifecycle_state='ACTIVE'", chunk);
    }

    // THE TEST OWNS WHAT IT COUNTS: one shared world, so fibre an earlier class left on this ground would be built from.
    private void nothingToBuildASnareFromInReach() {
        jdbc.update("UPDATE world_object w SET lifecycle_state='DESTROYED', destroyed_at=now(), destroyed_cause='TEST_TEARDOWN', " +
            "destroyed_location_id=COALESCE(w.current_location_id, ?), current_location_id=NULL, current_owner_id=NULL " +
            "FROM item_instance ii WHERE ii.object_id=w.id AND w.lifecycle_state='ACTIVE' " +
            "AND ii.item_key IN ('plant_fiber','snare_loop','snare_wire_fibre','snare_trigger_stick') " +
            "AND (w.current_owner_id=? OR w.current_location_id=?)", chunk, me, chunk);
        assertEquals(0, fibreLeft(), "nothing to build a snare from is in reach before the test gives it");
    }

    private void fibre(int bundles) {
        for (int i = 0; i < bundles; i++) items.createCarriedItem(me, "plant_fiber", "Plant fiber", now, "GATHERED");
    }
    private int snares() {
        return jdbc.queryForObject("SELECT count(*) FROM placed_trap pt JOIN world_object w ON w.id=pt.object_id " +
            "WHERE pt.chunk_id=? AND pt.trap_kind='SNARE' AND w.lifecycle_state='ACTIVE' AND NOT pt.sprung", Integer.class, chunk);
    }
    private int fibreLeft() { return items.howManyInReach(me, "plant_fiber"); }
    private int card() { return jdbc.queryForObject("SELECT duration_minutes FROM activity_impact WHERE intent_key='SET_TRAP'", Integer.class); }

    @Test
    void theLiveSentenceSetsAllThree() {
        fibre(7);
        int before = fibreLeft();
        ChronicleActionService.ActionResult r = actions.resolve("set 3 small-game snares");
        assertEquals("SET_TRAP", r.intent(), r::perception);
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertEquals(3, snares(), r::perception);
        assertEquals(before - 6, fibreLeft(), "two bundles to a snare, three times");
        assertTrue(r.perception().contains("three snares"), r::perception);
        assertEquals(3 * card(), r.durationMinutes(), "three sets' work");
    }

    @Test
    void fibreForTwoSetsTwoAndSaysSo() {
        fibre(5);
        ChronicleActionService.ActionResult r = actions.resolve("set three snares");
        assertEquals("PARTIAL", r.outcome(), r::perception);
        assertEquals(2, snares(), r::perception);
        assertEquals(1, fibreLeft(), "the odd bundle is left over, not spent on nothing");
        assertTrue(r.perception().contains("two snares of the three"), r::perception);
        assertEquals(2 * card(), r.durationMinutes(), "two sets' work, not three");
    }

    @Test
    void withNothingToBuildFromNothingIsSet() {
        ChronicleActionService.ActionResult r = actions.resolve("set 3 snares");
        assertEquals("FAILED", r.outcome(), r::perception);
        assertEquals(0, snares());
    }

    @Test
    void oneSnareIsStillOne() {
        fibre(7);
        ChronicleActionService.ActionResult r = actions.resolve("set a snare");
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertEquals(1, snares());
        assertEquals(card(), r.durationMinutes());
    }
}
