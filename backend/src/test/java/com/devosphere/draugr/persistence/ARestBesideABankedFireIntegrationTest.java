package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.simulation.SimulationTickService;
import com.devosphere.draugr.skill.SkillProgressionService;
import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A REST BESIDE A BANKED FIRE IS A REST (#1154), through {@code resolvePlan()}.
 *
 * <p>Chronicle 60, live: {@code Set a small-game snare; rest for two hours inside the hut beside the banked fire;
 * check the snare.} The middle step was BANK_FIRE / SUCCEEDED for 120 minutes. The fire was raked and covered
 * again, two hours of the clock went to banking, and the rest a sick, exhausted Chronicle asked for never
 * happened. Held here: that step is a REST of two hours, the banked fire is left as it was banked, and the plan
 * goes on to check the snare. And "bank the fire" still banks one.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class ARestBesideABankedFireIntegrationTest {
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

    private Timestamp clockWas;
    private UUID me;

    @BeforeEach
    void aFreshChronicle() {
        clockWas = jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1", Timestamp.class);
        jdbc.update("UPDATE simulation_clock SET simulated_at = TIMESTAMPTZ '2031-06-10T12:00:00Z' WHERE id=1");
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        me = summary.id();
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=(SELECT simulated_at FROM simulation_clock WHERE id=1), " +
            "hours_without_food=0, hours_without_water=0, sleep_debt_hours=0, injury_severity=0, illness_severity=0, " +
            "blood_loss_ml=0, energy_level=60 WHERE chronicle_id=?", me);
    }

    /** EACH TEST OWNS ITS CHRONICLE, and ends its life on the way out, as AHuntToldInDetailIntegrationTest does. */
    @AfterEach
    void endTheLifeAndPutTheClockBack() {
        if (me != null) {
            UUID ground = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
            jdbc.update("UPDATE fire_state SET active=false WHERE construction_id IN (SELECT id FROM world_object " +
                "WHERE current_location_id=? AND display_name='Test hearth')", ground);
            jdbc.update("DELETE FROM equipment_attachment WHERE chronicle_id=?", me);
            jdbc.update("UPDATE world_object SET current_owner_id=NULL, current_location_id=? " +
                "WHERE current_owner_id=? AND lifecycle_state='ACTIVE'", ground, me);
            jdbc.update("UPDATE chronicle SET life_state='DEAD', died_at=(SELECT simulated_at FROM simulation_clock WHERE id=1), " +
                "death_cause='Test: a life ended' WHERE id=? AND life_state='LIVING'", me);
            me = null;
        }
        if (clockWas != null) jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", clockWas);
    }

    /** A hearth burning where the Chronicle stands, banked or not, with a long night's fuel. */
    private UUID aHearth(boolean banked) {
        UUID where = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        jdbc.update("UPDATE fire_state SET active=false WHERE construction_id IN (SELECT w.id FROM world_object w " +
            "WHERE w.current_location_id=? AND w.object_type='CONSTRUCTION')", where);
        String kind = jdbc.queryForObject("SELECT project_kind FROM construction_kind WHERE holds_fire ORDER BY project_kind LIMIT 1", String.class);
        UUID pit = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION','Test hearth',?)", pit, where);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,integrity_percent," +
            "last_structural_update,completed_at) VALUES (?,?,'COMPLETED',100,100," +
            "(SELECT simulated_at FROM simulation_clock WHERE id=1),(SELECT simulated_at FROM simulation_clock WHERE id=1))", pit, kind);
        jdbc.update("INSERT INTO fire_state (construction_id,active,fuel_minutes,last_updated_at,banked) VALUES (?,true,600," +
            "(SELECT simulated_at FROM simulation_clock WHERE id=1),?)", pit, banked);
        return pit;
    }

    private String fireOf(UUID pit) {
        return jdbc.queryForObject("SELECT banked || '/' || open_burn_ratio FROM fire_state WHERE construction_id=?", String.class, pit);
    }

    @Test
    void theRestInThePlanIsARestAndTheBankedFireIsLeftAsItWasBanked() {
        UUID pit = aHearth(true);
        // Fibre for the snare, so the first step stands and the plan reaches the rest. Live it stood too.
        for (int i = 0; i < 2; i++)
            items.createCarriedItem(me, "plant_fiber", "Plant fiber bundle", ticks.current().simulatedAt(), "TEST_SEED");
        String fireBefore = fireOf(pit);
        String plan = "Set a small-game snare; rest for two hours inside the hut beside the banked fire; check the snare.";
        actions.resolvePlan(plan, UUID.randomUUID());
        List<java.util.Map<String, Object>> steps = jdbc.queryForList(
            "SELECT intent_type, outcome, duration_minutes FROM chronicle_action WHERE chronicle_id=? AND submission_text=? " +
            "ORDER BY resolved_at, id", me, plan);
        assertEquals(3, steps.size(), () -> "every step was taken: " + steps);
        assertEquals("REST", steps.get(1).get("intent_type"), () -> "the middle step is the rest it asked for: " + steps);
        assertEquals(120, ((Number) steps.get(1).get("duration_minutes")).intValue(), "for the two hours asked");
        assertEquals(fireBefore, fireOf(pit), "a fire described as banked is not banked again");
        assertEquals("CHECK_TRAP", steps.get(2).get("intent_type"), () -> "and the plan goes on to the snare: " + steps);
    }

    @Test
    void bankingTheFireStillBanksIt() {
        UUID pit = aHearth(false);
        ChronicleActionService.ActionResult r = actions.resolve("bank the fire for the night");
        assertEquals("BANK_FIRE", r.intent(), r::perception);
        assertTrue(fireOf(pit).startsWith("true/"), () -> "the order banks it: " + fireOf(pit));
    }
}
