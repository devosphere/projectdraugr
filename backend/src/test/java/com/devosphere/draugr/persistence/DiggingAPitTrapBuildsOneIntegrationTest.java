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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * DIGGING A PIT TRAP BUILDS ONE (#1165), through the player's own words.
 *
 * <p>Chronicle 60: "dig a small-game pit trap" reached SNARE, and a snare already holding a wildcat was emptied in
 * its place: raw meat, and no pit. Held here: the same words build a pit trap with the same checks building one has
 * (two dry branches, spent), the snare that holds a catch is left holding it, and nothing is taken into the pack
 * but what building leaves; with nothing to build from, it is refused as building is, not turned into a catch.
 * Skips without Docker.
 */
@SpringBootTest
class DiggingAPitTrapBuildsOneIntegrationTest {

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

    private UUID me, chunk, snare;
    private final Instant now = Instant.parse("2031-06-10T12:00:00Z");

    @BeforeEach
    void atTheRun() {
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
        // The live scene: a snare of the player's already holding a wildcat.
        snare = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'TRAP','Set snare',?)", snare, chunk);
        jdbc.update("INSERT INTO placed_trap (object_id,chunk_id,trap_kind,set_at,sprung,set_by,holding_species,held_since) " +
            "VALUES (?,?,'SNARE',?,FALSE,?,'european_wildcat',?)", snare, chunk, Timestamp.from(now.minusSeconds(8 * 3600)), me,
            Timestamp.from(now.minusSeconds(3600)));
    }

    @AfterEach
    void noSetsHere() {
        if (chunk == null) return;
        jdbc.update("UPDATE placed_trap SET sprung=true, holding_species=NULL, held_since=NULL WHERE chunk_id=? AND NOT sprung", chunk);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), destroyed_location_id=current_location_id, " +
            "destroyed_cause='TEST_TEARDOWN', current_location_id=NULL WHERE current_location_id=? AND object_type='TRAP' AND lifecycle_state='ACTIVE'", chunk);
    }

    private int pits() {
        return jdbc.queryForObject("SELECT count(*) FROM placed_trap pt JOIN world_object w ON w.id=pt.object_id " +
            "WHERE pt.chunk_id=? AND pt.trap_kind='PIT' AND w.lifecycle_state='ACTIVE'", Integer.class, chunk);
    }
    private String snareHolds() { return jdbc.queryForObject("SELECT holding_species FROM placed_trap WHERE object_id=?", String.class, snare); }
    private int carried(String key) {
        return jdbc.queryForObject("SELECT count(*) FROM item_instance ii JOIN world_object w ON w.id=ii.object_id WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND ii.item_key=?", Integer.class, me, key);
    }

    @Test
    void theLiveSentenceDigsAPitAndLeavesTheSnareAlone() {
        items.createCarriedItem(me, "fire_hardened_digging_stick", "Fire-hardened digging stick", now, "TEST_SEED");
        items.createCarriedItem(me, "dry_branch", "Dry branch", now, "TEST_SEED");
        items.createCarriedItem(me, "dry_branch", "Dry branch", now, "TEST_SEED");
        int meatBefore = carried("raw_game_meat");

        ChronicleActionService.ActionResult r = actions.resolve("dig a small-game pit trap");
        assertEquals("SET_TRAP", r.intent(), r::perception);
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertEquals(1, pits(), () -> "a pit trap stands now: " + r.perception());
        assertEquals("european_wildcat", snareHolds(), "the snare that held the wildcat still holds it");
        assertEquals(meatBefore, carried("raw_game_meat"), "and no meat came of digging");
        assertEquals(0, carried("dry_branch"), "the branches went into the cover, as building spends them");
    }

    @Test
    void withNothingToCoverItItIsRefusedAsBuildingIsAndNothingIsCaught() {
        int meatBefore = carried("raw_game_meat");
        ChronicleActionService.ActionResult r = actions.resolve("dig a pit trap");
        assertEquals("SET_TRAP", r.intent(), r::perception);
        assertFalse("SUCCEEDED".equals(r.outcome()), r::perception);
        assertEquals(0, pits());
        assertEquals("european_wildcat", snareHolds());
        assertEquals(meatBefore, carried("raw_game_meat"));
    }

    @Test
    void snareWordsStillReachTheSnare() {
        assertEquals("SNARE", actions.resolve("snare a rabbit").intent());
        assertEquals("SET_TRAP", actions.resolve("build a pit trap").intent());
    }
}
