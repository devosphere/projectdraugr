package com.devosphere.draugr.persistence;

import com.devosphere.draugr.chronicle.ChroniclePhysiologyService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A FEVER AT REST CAN BE FED (#1162), through the real tick.
 *
 * <p>Chronicle 60's controlled interval, as the issue measured it: two portions of cooked meat in the stomach (1193
 * ml, 1751 kcal), nutrition 66, store empty, starvation 38, illness 68, a fire at its feet, five hours of rest.
 * Before, the store stayed at nothing and illness went from 68 to 69. Held here, on the same body in the same
 * weather by the same fire: it now rebuilds a store and its illness does not climb; a body without the fever
 * rebuilds more; the same span cut in five one-hour ticks agrees with one five-hour tick; a grave fever on the same
 * food still leaves it with nothing; and cooked meat really is in the catalogue at the density this assumes.
 * Skips without Docker.
 */
@SpringBootTest
class AFeverAtRestCanBeFedIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChroniclePhysiologyService physiology;
    @Autowired JdbcTemplate jdbc;

    private static final String TEST_HEARTH = "Stone fire pit (a fever's own warmth)";

    /** The tick is the world's: retire every living Chronicle so this one has it to itself, as OneEnergyBalance does. */
    private UUID chronicle() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        jdbc.update("DELETE FROM equipment_attachment WHERE chronicle_id IN (SELECT id FROM chronicle WHERE life_state='LIVING')");
        jdbc.update("UPDATE chronicle SET life_state='DEAD', died_at=now(), " +
                    " death_cause=COALESCE(death_cause,'retired by a test that needs the tick to itself') WHERE life_state='LIVING'");
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        UUID me = summary.id();
        UUID pit = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) " +
                    "SELECT ?,'CONSTRUCTION',?,current_location_id FROM world_object WHERE id=?", pit, TEST_HEARTH, me);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,integrity_percent,built_by) " +
                    "VALUES (?,'STONE_FIRE_PIT','COMPLETED',100,now(),100,?)", pit, me);
        jdbc.update("INSERT INTO fire_state (construction_id,active,fuel_minutes,last_updated_at) VALUES (?,true,6000,now())", pit);
        return me;
    }

    @AfterEach
    void putTheFireOut() {
        jdbc.update("UPDATE fire_state SET active=false, fuel_minutes=0 WHERE construction_id IN " +
                    " (SELECT id FROM world_object WHERE display_name=?)", TEST_HEARTH);
    }

    /** The live body, with its illness as given, and its metabolic clock set back by {@code hoursAgo}. */
    private void theLiveBody(UUID me, int illness, int hoursAgo) {
        jdbc.update("UPDATE chronicle_physiology SET energy_reserves=0, reserves_carry=0, starvation_severity=38, starvation_carry=0, " +
            " nutrition=66, nutrition_carry=0, stomach_fullness_ml=1193, stomach_kcal=1751, stomach_digest_ml_per_hour=80, " +
            " sleep_debt_hours=0, core_temperature_c=37.0, uncovered_deficit_points=0, asleep_from=NULL, asleep_until=NULL, " +
            " hours_without_food=0, hours_without_water=0, illness_severity=?, illness_carry=0, injury_severity=0, " +
            " blood_loss_ml=0, energy_level=70, wetness_level=0, " +
            " last_metabolic_update=(SELECT simulated_at FROM simulation_clock WHERE id=1) - make_interval(hours => ?) " +
            " WHERE chronicle_id=?", illness, hoursAgo, me);
    }

    private Instant now() {
        return jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1", java.sql.Timestamp.class).toInstant();
    }

    private double num(UUID me, String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM chronicle_physiology WHERE chronicle_id=?", Double.class, me);
    }

    private double store(UUID me) { return num(me, "energy_reserves") + num(me, "reserves_carry"); }

    /** Five hours in one tick, or in five; the store it leaves. */
    private double fiveHours(UUID me, int illness, boolean sliced) {
        if (!sliced) {
            theLiveBody(me, illness, 5);
            physiology.advanceTo(now());
            return store(me);
        }
        theLiveBody(me, illness, 5);
        for (int h = 4; h >= 0; h--) {
            Instant until = now().minusSeconds(h * 3600L);
            physiology.advanceTo(until);
        }
        return store(me);
    }

    @Test
    void theLiveIntervalRebuildsAStoreAndTheIllnessDoesNotClimb() {
        UUID me = chronicle();
        double fed = fiveHours(me, 68, false);
        assertTrue(fed > 0.2, () -> "five hours resting by a fire on a full stomach of meat must leave something in store, found " + fed);
        assertTrue(num(me, "illness_severity") <= 68, () -> "and the illness must not climb while it is fed: " + num(me, "illness_severity"));
        assertTrue(num(me, "starvation_severity") <= 38, () -> "nor the starvation: " + num(me, "starvation_severity"));

        double well = fiveHours(me, 0, false);
        assertTrue(well > fed, () -> "the fever still costs something: well " + well + " vs fevered " + fed);
    }

    @Test
    void theSameFiveHoursInOnePieceOrFiveAgree() {
        UUID me = chronicle();
        double whole = fiveHours(me, 68, false);
        double sliced = fiveHours(me, 68, true);
        assertEquals(whole, sliced, 0.35, "how the span is cut must not decide whether a fever can be fed");
    }

    @Test
    void aGraveFeverOnTheSameFoodStillLeavesNothing() {
        UUID me = chronicle();
        double grave = fiveHours(me, 97, false);
        assertTrue(grave < 0.2, () -> "a grave fever outruns a stomach of meat, found " + grave + " in store");
    }

    @Test
    void cookedMeatIsInTheCatalogueAtTheDensityThisAssumes() {
        Integer kcal = jdbc.queryForObject("SELECT max(kcal_per_100g) FROM food_nourishment WHERE item_key ILIKE 'cooked%meat%'", Integer.class);
        assertNotNull(kcal, "an early-game cooked meat must exist for this diet to be obtainable");
        assertTrue(kcal >= 140, () -> "and it is meat, not broth: " + kcal + " kcal per 100 g");
    }
}
