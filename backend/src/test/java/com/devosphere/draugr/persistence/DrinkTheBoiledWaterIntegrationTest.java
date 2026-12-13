package com.devosphere.draugr.persistence;

import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DRINK THE BOILED WATER (#1176), through the player's own words.
 *
 * <p>Chronicle 1 boiled river water in a folded bark cup with heated stones, then said "Drink the boiled water". The
 * boiling rule matched the ADJECTIVE, tried to boil it a second time, found no raw water left to boil and spent twenty
 * minutes failing while the player was collapsing; "drink from the bark cup" drank the same water a moment later.
 * Held here: the sentence drinks, it drinks the boiled water, and it does not pay for a second boiling.
 */
@SpringBootTest
class DrinkTheBoiledWaterIntegrationTest {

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

    private Timestamp clockWas;

    @BeforeEach
    void pinTheClock() {
        clockWas = jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1", Timestamp.class);
        jdbc.update("UPDATE simulation_clock SET simulated_at = TIMESTAMPTZ '2031-06-10T12:00:00Z' WHERE id=1");
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update = (SELECT simulated_at FROM simulation_clock WHERE id=1), " +
            "hours_without_food=0, hours_without_water=0, sleep_debt_hours=0, energy_level=100, energy_reserves=60, " +
            "starvation_severity=0, core_temperature_c=37.0");
    }

    @AfterEach
    void unpinTheClock() {
        if (clockWas != null) jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", clockWas);
    }

    private UUID awaken() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        return summary.id();
    }

    private UUID whereIStand(UUID chronicle) {
        return jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle);
    }

    /**
     * A live fire on this ground, dated off the simulation clock so it is neither burnt out nor unborn. The
     * kind is read from the catalogue rather than named, the same way {@code AFishYouAlreadyCaught} does it.
     */
    private void lightAFire(UUID chronicle) {
        UUID where = whereIStand(chronicle);
        String kind = jdbc.queryForObject(
            "SELECT project_kind FROM construction_kind WHERE holds_fire LIMIT 1", String.class);
        UUID pit = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) " +
                    "VALUES (?,'CONSTRUCTION','Hearth',?)", pit, where);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent," +
                    " integrity_percent,last_structural_update,completed_at) VALUES (?,?,'COMPLETED',100,100," +
                    "(SELECT simulated_at FROM simulation_clock WHERE id=1)," +
                    "(SELECT simulated_at FROM simulation_clock WHERE id=1))", pit, kind);
        jdbc.update("INSERT INTO fire_state (construction_id,active,fuel_minutes,last_updated_at) " +
                    "VALUES (?,true,600,(SELECT simulated_at FROM simulation_clock WHERE id=1))", pit);
    }

    private void give(UUID chronicle, String itemKey, String displayName, int count) {
        for (int i = 0; i < count; i++) {
            UUID id = UUID.randomUUID();
            jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) " +
                        "VALUES (?,'ITEM',?,?)", id, displayName, chronicle);
            jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,?,'SOUND')",
                id, itemKey);
        }
    }

    /** Put down everything of this kind, so a loop of attempts does not fill the pack. */
    private void clear(UUID chronicle, String itemKey) {
        jdbc.update("UPDATE world_object SET lifecycle_state='CONSUMED' WHERE id IN " +
                    " (SELECT object_id FROM item_instance WHERE item_key=?) AND current_owner_id=?",
            itemKey, chronicle);
    }

    private int carried(UUID chronicle, String itemKey) {
        return jdbc.queryForObject(
            "SELECT COUNT(*) FROM item_instance i JOIN world_object w ON w.id=i.object_id " +
            " WHERE i.item_key=? AND w.current_owner_id=? AND w.lifecycle_state='ACTIVE'",
            Integer.class, itemKey, chronicle);
    }

    // ===================================================================================================
    //  THE CANONICAL ACT IS REACHABLE — BY ITS WORDS AND FROM THE STONE A CHRONICLE HAS
    // ===================================================================================================

    /**
     * The catalogue's own account of itself: the act that readies boiling stones takes the stone a Chronicle
     * actually gathers. A guard on the DATA, because that is where the defect was — three cobbles of highland
     * ground, and nothing a forest camp could offer.
     */
    private Instant now() {
        return jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1", Timestamp.class).toInstant();
    }

    @Test
    void theLiveSequenceBoilsOnceAndDrinksWhatWasBoiled() {
        UUID me = awaken();
        lightAFire(me);
        clear(me, "raw_water"); clear(me, "clean_water");
        give(me, "boiling_stone_set", "Boiling stone set", 1);
        give(me, "folded_bark_cup", "Folded bark cup", 1);
        give(me, "raw_water", "Raw water", 1);

        ChronicleActionService.ActionResult boiled = actions.resolve("boil water");
        assertEquals("SUCCEEDED", boiled.outcome(), () -> "SETUP: the first boil is the live one: " + boiled.perception());
        int treated = carried(me, "clean_water");
        assertTrue(treated > 0, () -> "SETUP: the boil leaves treated water to drink: " + boiled.perception());

        jdbc.update("UPDATE chronicle_physiology SET hours_without_water=8 WHERE chronicle_id=?", me);
        Instant before = now();
        ChronicleActionService.ActionResult drank = actions.resolve("Drink the boiled water");
        assertEquals("DRINK", drank.intent(), () -> "the adjective says what the water is: " + drank.perception());
        assertEquals("SUCCEEDED", drank.outcome(), drank::perception);
        assertTrue(carried(me, "clean_water") < treated,
            () -> "and it is the boiled water that is drunk: " + drank.perception());
        long spent = Duration.between(before, now()).toMinutes();
        assertTrue(spent < 20, "a drink is not a second boiling: " + spent + " min");
    }

    @Test
    void boilingWaterToDrinkIsStillABoil() {
        UUID me = awaken();
        lightAFire(me);
        clear(me, "raw_water"); clear(me, "clean_water");
        give(me, "boiling_stone_set", "Boiling stone set", 1);
        give(me, "folded_bark_cup", "Folded bark cup", 1);
        give(me, "raw_water", "Raw water", 1);
        ChronicleActionService.ActionResult r = actions.resolve("boil water to drink");
        assertEquals("BOIL_WATER", r.intent(), r::perception);
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
    }
}
