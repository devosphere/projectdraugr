package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A CRICKET IS NOT A MEAL (#1168), through the player's own words.
 *
 * <p>Chronicle 60 emptied a pit trap holding a cricket and was given raw game meat -- the 650 g portion a hare
 * gives -- and a snare's orb weaver did the same. Held here: the cricket and the spider give no food at all and are
 * said to be too small to dress; a wood pigeon gives its one portion of fowl and not game meat on top; a hare
 * still gives its game meat and its pelt. Skips without Docker.
 */
@SpringBootTest
class ACricketIsNotAMealIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired JdbcTemplate jdbc;

    private UUID me, chunk;
    private final Instant now = Instant.parse("2031-06-10T12:00:00Z");

    @BeforeEach
    void atTheSets() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary s = chronicles.awaken();
        assertNotNull(s, "awakening must produce a living Chronicle");
        me = s.id();
        chunk = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", Timestamp.from(now));
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=?, hours_without_food=0, hours_without_water=0, sleep_debt_hours=0 " +
            "WHERE chronicle_id=?", Timestamp.from(now), me);
        noSetsHere();
    }

    @AfterEach
    void noSetsHere() {
        if (chunk == null) return;
        jdbc.update("UPDATE placed_trap SET sprung=true, holding_species=NULL, held_since=NULL WHERE chunk_id=? AND NOT sprung", chunk);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), destroyed_location_id=current_location_id, " +
            "destroyed_cause='TEST_TEARDOWN', current_location_id=NULL WHERE current_location_id=? AND object_type='TRAP' AND lifecycle_state='ACTIVE'", chunk);
    }

    private void aSetHolding(String kind, String species) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'TRAP',?,?)", id, kind, chunk);
        jdbc.update("INSERT INTO placed_trap (object_id,chunk_id,trap_kind,set_at,sprung,set_by,holding_species,held_since) " +
            "VALUES (?,?,?,?,FALSE,?,?,?)", id, chunk, kind, Timestamp.from(now.minusSeconds(8 * 3600)), me, species,
            Timestamp.from(now.minusSeconds(3600)));
    }

    private int carried(String key) {
        return jdbc.queryForObject("SELECT count(*) FROM item_instance ii JOIN world_object w ON w.id=ii.object_id " +
            "WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND ii.item_key=?", Integer.class, me, key);
    }
    private int food() {
        return jdbc.queryForObject("SELECT count(*) FROM item_instance ii JOIN world_object w ON w.id=ii.object_id " +
            "JOIN item_definition d ON d.item_key=ii.item_key WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND d.category='FOOD'",
            Integer.class, me);
    }

    private String empty(String text) {
        ChronicleActionService.ActionResult r = actions.resolve(text);
        assertEquals("EMPTY_TRAP", r.intent(), r::perception);
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        return r.perception();
    }

    @Test
    void theLiveCricketInThePitGivesNoMeal() {
        aSetHolding("PIT", "cricket");
        int before = food();
        String p = empty("Empty the pit trap");
        assertEquals(before, food(), () -> "a cricket is no meal: " + p);
        assertFalse(p.contains("raw game meat"), p);
        assertTrue(p.contains("cricket") && p.contains("nothing on it to dress"), p);
    }

    @Test
    void anOrbWeaverInASnareGivesNoMealEither() {
        aSetHolding("SNARE", "orb_weaver_spider");
        int before = food();
        String p = empty("empty the snare");
        assertEquals(before, food(), p);
    }

    @Test
    void aPigeonIsOnePortionOfFowlAndNotGameMeatToo() {
        aSetHolding("SNARE", "wood_pigeon");
        int game = carried("raw_game_meat"), fowl = carried("raw_fowl_meat");
        String p = empty("empty the snare");
        assertEquals(game, carried("raw_game_meat"), () -> "no game meat from a pigeon: " + p);
        assertEquals(fowl + 1, carried("raw_fowl_meat"), () -> "one portion of fowl, from its own drops: " + p);
    }

    @Test
    void aHareStillGivesItsMeat() {
        aSetHolding("SNARE", "rabbit");
        int game = carried("raw_game_meat");
        String p = empty("empty the snare");
        assertEquals(game + 1, carried("raw_game_meat"), p);
    }
}
