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
 * A HUNT TOLD IN DETAIL IS STILL A HUNT (#1151), through {@code resolve()}.
 *
 * <p>Chronicle 60, Primitive spear already in hand:
 * <ul>
 *   <li>{@code hunt an ibex with my equipped spear, approaching from downwind and using its reach to stay clear of
 *       the horns} answered EQUIP / FAILED, "You have nothing by that name to put on or take up";</li>
 *   <li>{@code Hunt an ibex with the spear, approaching quietly from downwind and keeping clear of its horns}
 *       answered TAME / PARTIAL and cost thirty minutes;</li>
 *   <li>{@code Hunt an ibex with my spear.} hunted, the positive control.</li>
 * </ul>
 * The routing half is held in the no-database lane (IntentClassificationRegressionTest). This holds the rest:
 * the act finds the spear in the hand from "my equipped spear", fights with it, and the detailed sentences are
 * charged a hunt's time, not a taming's.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class AHuntToldInDetailIntegrationTest {
    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired PhysicalItemService items;
    @Autowired SkillProgressionService skills;
    @Autowired SimulationTickService ticks;
    @Autowired JdbcTemplate jdbc;

    private Timestamp clockWas;

    @BeforeEach
    void pinTheClock() {
        clockWas = jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1", Timestamp.class);
        // Midday in June, so a diurnal quarry is abroad and the test is not about the hour.
        jdbc.update("UPDATE simulation_clock SET simulated_at = TIMESTAMPTZ '2031-06-10T12:00:00Z' WHERE id=1");
    }

    /** The Chronicle this test awakened, whose life it ends on the way out. */
    private UUID hunter;

    /**
     * EACH TEST OWNS ITS HUNTER. {@code awaken()} returns the Chronicle already living if there is one, so without
     * this every method shared one body and the spears and knives each one created piled up in a single pack.
     * The first local run failed exactly so: the hunt took up the spear an earlier method had made, and the
     * assertion about this method's spear read an empty hand. The life is ended the way the game ends one
     * (as ALongLifeBesideAPeopleIntegrationTest does): nothing stays worn, and what was carried is laid down.
     */
    @AfterEach
    void endTheLifeAndPutTheClockBack() {
        if (hunter != null) {
            UUID ground = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, hunter);
            jdbc.update("DELETE FROM equipment_attachment WHERE chronicle_id=?", hunter);
            jdbc.update("UPDATE world_object SET current_owner_id=NULL, current_location_id=? " +
                "WHERE current_owner_id=? AND lifecycle_state='ACTIVE'", ground, hunter);
            jdbc.update("UPDATE chronicle SET life_state='DEAD', died_at=(SELECT simulated_at FROM simulation_clock WHERE id=1), " +
                "death_cause='Test: a life ended' WHERE id=? AND life_state='LIVING'", hunter);
            hunter = null;
        }
        if (clockWas != null) jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", clockWas);
    }

    /** A rested Chronicle on ground of its own with a herd of a plain herbivore that is out at midday. */
    private String[] aHunterOnGroundWithQuarry() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        UUID me = summary.id();
        hunter = me;
        assertEquals(0, (int) jdbc.queryForObject("SELECT COUNT(*) FROM world_object WHERE current_owner_id=? " +
            "AND id IN (SELECT object_id FROM item_instance WHERE item_key IN ('primitive_spear','stone_knife'))", Integer.class, me),
            "a fresh hunter carries no spear or knife this test did not give them");
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=(SELECT simulated_at FROM simulation_clock WHERE id=1), " +
            "hours_without_food=0, hours_without_water=0, sleep_debt_hours=0, injury_severity=0, illness_severity=0, " +
            "blood_loss_ml=0, energy_level=100 WHERE chronicle_id=?", me);
        jdbc.update("UPDATE chronicle_carry_capacity SET sustained_mass_grams=100000000, " +
            "direct_bulk_ml=100000000, maximum_single_lift_grams=100000000 WHERE chronicle_id=?", me);

        String quarry = jdbc.query(
            "SELECT species_key FROM wildlife_species WHERE ecological_role='HERBIVORE' AND kingdom_class <> 'MONSTRUM' " +
            "  AND movement_class <> 'AQUATIC' AND wildlife_abroad(species_key) ORDER BY species_key LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null);
        Assumptions.assumeTrue(quarry != null, "this catalogue needs a plain herbivore abroad at midday");
        UUID chunk = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        UUID world = jdbc.queryForObject("SELECT world_id FROM world_chunk WHERE id=?", UUID.class, chunk);
        Timestamp now = jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1", Timestamp.class);
        UUID site = UUID.randomUUID(), pop = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id,lifecycle_state) " +
            "VALUES (?,'ECOLOGY_SITE',?,?,'ACTIVE')", site, quarry.replace('_', ' ') + " ground", chunk);
        jdbc.update("INSERT INTO ecology_site (id,world_id,chunk_id,site_category,site_kind,baseline_abundance) " +
            "VALUES (?,?,?,'WILDLIFE',?,400)", site, world, chunk, quarry.replace('_', ' ') + " ground");
        jdbc.update("INSERT INTO wildlife_population (id,site_id,species_key,ecological_role,activity_cycle," +
            "population_count,carrying_capacity,behavior_state,last_simulated_at) " +
            "SELECT ?,?,?,ws.ecological_role,ws.activity_cycle,12,24,'FORAGING',? FROM wildlife_species ws " +
            "WHERE ws.species_key=?", pop, site, quarry, now, quarry);
        String spoken = quarry.replace('_', ' ');
        int cut = spoken.lastIndexOf(' ');
        return new String[]{me.toString(), cut > 0 ? spoken.substring(cut + 1) : spoken};
    }

    private UUID carried(UUID chronicle, String key, String name) {
        return items.createCarriedItem(chronicle, key, name, ticks.current().simulatedAt(), "TEST_SEED");
    }

    /** Where in the hands a thing is, or null when it is not in a hand. */
    private String heldAt(UUID item) {
        return jdbc.query("SELECT body_position FROM equipment_attachment WHERE item_id=? " +
                "AND body_position IN ('HAND_LEFT','HAND_RIGHT')", rs -> rs.next() ? rs.getString(1) : null, item);
    }

    private String practisedOn(UUID action) {
        return jdbc.query("SELECT skill_key FROM chronicle_skill_practice_event WHERE action_id=?",
            rs -> rs.next() ? rs.getString(1) : null, action);
    }


    @Test
    void theDetailedSentencesHuntWithTheSpearInHandAndCostAHuntsTime() {
        String[] ground = aHunterOnGroundWithQuarry();
        UUID me = UUID.fromString(ground[0]);
        String quarry = ground[1];
        UUID spear = carried(me, "primitive_spear", "Primitive spear");
        items.equip(spear, "HAND_RIGHT", "ATTACHED");

        ChronicleActionService.ActionResult control = actions.resolve("Hunt a " + quarry + " with my spear.");
        assertEquals("CONFRONT_WILDLIFE", control.intent(), control::perception);
        int aHunt = control.durationMinutes();

        for (String sentence : new String[]{
                "hunt a " + quarry + " with my equipped spear, approaching from downwind and using its reach to stay clear of the horns",
                "Hunt a " + quarry + " with the spear, approaching quietly from downwind and keeping clear of its horns"}) {
            // A rested body for each, so the hunt is not refused for reasons of its own.
            jdbc.update("UPDATE chronicle_physiology SET energy_level=100, injury_severity=0, blood_loss_ml=0 WHERE chronicle_id=?", me);
            ChronicleActionService.ActionResult hunt = actions.resolve(sentence);
            assertEquals("CONFRONT_WILDLIFE", hunt.intent(), () -> sentence + " -> " + hunt.perception());
            assertFalse(hunt.perception().contains("nothing by that name"),
                () -> "the spear in the hand answers to \"my equipped spear\": " + hunt.perception());
            assertFalse(hunt.perception().startsWith("You feel through your pack"),
                () -> "nor is the hunt refused for want of a spear that is in the hand: " + hunt.perception());
            assertEquals(aHunt, hunt.durationMinutes(),
                () -> "a hunt told in detail costs a hunt's time, not a taming's: " + sentence);
            assertEquals("HAND_RIGHT", heldAt(spear), "the spear stays in the hand it was in");
            if ("SUCCEEDED".equals(hunt.outcome()))
                assertEquals("SPEAR_COMBAT", practisedOn(hunt.actionId()), "and a hunt won with it trains the spear");
        }
    }
}
