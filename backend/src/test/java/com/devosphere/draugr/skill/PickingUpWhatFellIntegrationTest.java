package com.devosphere.draugr.skill;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.simulation.SimulationTickService;
import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PICKING UP WHAT FELL IS NOT FELLING (#1130).
 *
 * <p>Chronicle 60 reached 4.63% LOGGING over twelve practice events and three hundred minutes, every one of
 * them {@code gather four dry branches} and the like, narrated as picking fuel up off the forest floor. It
 * had never felled a tree — a read-only count of FELL_TREE actions for it returned zero — and Logging was
 * its highest skill.
 *
 * <p>V472 grouped LOGGING as FELL_TREE, COPPICE, GATHER_BRANCHES, CLEAR_LAND: by what the act yields rather
 * than by what the hands do. Every other collecting intent in that table is mapped by method, and
 * GATHER_BRANCHES was the lone outlier.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class PickingUpWhatFellIntegrationTest {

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

    private double proficiency(UUID chronicle, String skill) {
        Double v = jdbc.query("SELECT proficiency FROM chronicle_skill_practice WHERE chronicle_id=? AND skill_key=?",
            rs -> rs.next() ? rs.getDouble(1) : 0.0, chronicle, skill);
        return v == null ? 0.0 : v;
    }

    /** The discipline the practice evidence itself names for one act, which is the record that matters. */
    private String disciplineCreditedFor(UUID chronicle, String intent) {
        return jdbc.query(
            "SELECT e.skill_key FROM chronicle_skill_practice_event e JOIN chronicle_action a ON a.id=e.action_id " +
            "WHERE e.chronicle_id=? AND a.intent_type=? ORDER BY e.occurred_at DESC LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, chronicle, intent);
    }

    @Test
    void gatheringDeadfallTrainsForagingAndFellingStillTrainsLogging() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary);
        UUID chronicle = summary.id();

        // Wooded ground of this test's own, with room to carry what it picks up.
        UUID chunk = jdbc.queryForObject(
            "SELECT id FROM world_chunk WHERE biome='TEMPERATE_FOREST' ORDER BY grid_x ASC, grid_y ASC LIMIT 1",
            UUID.class);
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", chunk, chronicle);
        jdbc.update("UPDATE chronicle_carry_capacity SET sustained_mass_grams=100000000, " +
            "direct_bulk_ml=100000000, maximum_single_lift_grams=100000000 WHERE chronicle_id=?", chronicle);

        double loggingBefore = proficiency(chronicle, "LOGGING");
        double foragingBefore = proficiency(chronicle, "FORAGING");

        // ── STOOPING FOR DEADFALL. The reporter's own sentence.
        ChronicleActionService.ActionResult gathered = actions.resolve("gather four dry branches");
        assertEquals("SUCCEEDED", gathered.outcome(), gathered::perception);

        assertEquals("FORAGING", disciplineCreditedFor(chronicle, "GATHER_BRANCHES"),
            "picking fuel up off the ground is foraging, whatever the fuel is made of");
        assertTrue(proficiency(chronicle, "FORAGING") > foragingBefore,
            "and the foraging sheet is where the gain must land");
        assertEquals(loggingBefore, proficiency(chronicle, "LOGGING"), 1e-9,
            "a Chronicle who has felled nothing must gain no logging at all");

        // ── AND REAL TIMBER WORK KEEPS LOGGING, which is the half of this that must not be broken while
        // fixing the other half: the point was never that logging is wrong, only that deadfall is not it.
        items.createCarriedItem(chronicle, "stone_axe", "Stone axe", ticks.current().simulatedAt(), "TEST_SEED");
        ChronicleActionService.ActionResult felled = actions.resolve("fell a tree with my stone axe");
        if ("SUCCEEDED".equals(felled.outcome())) {
            assertEquals("LOGGING", disciplineCreditedFor(chronicle, "FELL_TREE"),
                "felling a tree is timber work and trains logging");
            assertTrue(proficiency(chronicle, "LOGGING") > loggingBefore,
                "and that gain lands on the logging sheet: " + felled.perception());
        } else {
            // The stand may refuse the act for reasons of its own (no suitable tree in reach, tool wear).
            // The mapping is still assertable from the catalogue, and asserting it beats asserting nothing.
            assertEquals("LOGGING", jdbc.queryForObject(
                "SELECT skill_key FROM activity_impact WHERE intent_key='FELL_TREE'", String.class),
                "felling must remain logging's work: " + felled.perception());
        }

        // ── THE CATALOGUE ITSELF, so the mapping cannot drift back without this failing.
        assertEquals("FORAGING", jdbc.queryForObject(
            "SELECT skill_key FROM activity_impact WHERE intent_key='GATHER_BRANCHES'", String.class));
        assertEquals("LOGGING", jdbc.queryForObject(
            "SELECT skill_key FROM activity_impact WHERE intent_key='COPPICE'", String.class),
            "coppicing is cutting, and keeps logging");
    }
}
