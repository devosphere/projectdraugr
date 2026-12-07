package com.devosphere.draugr.persistence;

import com.devosphere.draugr.audit.PersistentStateAuditor;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.chronicle.ChroniclePhysiologyService;
import com.devosphere.draugr.construction.ConstructionService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.simulation.SimulationTickService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Camp-latrine hygiene regression (#127/#218, EPIC #123). Low hygiene already drives an illness pressure and
 * hygiene decays every hour, but a Chronicle had no way to keep a camp clean. A built LATRINE now halves the
 * passive hygiene loss while a Chronicle stands at its chunk — a clean camp is a healthier one. Proven
 * deterministically: over the same span of hours from the same starting hygiene, a Chronicle at a latrine loses
 * strictly less hygiene than one without.
 *
 * <p>Skips gracefully without Docker.
 */
@SpringBootTest
class LatrineHygieneIntegrationTest {

    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @BeforeAll
    static void startDatabase() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker is required for this integration test");
        System.setProperty("java.awt.headless", "true");
        postgres.start();
    }

    @AfterAll
    static void stopDatabase() { if (postgres.isRunning()) postgres.stop(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired com.devosphere.draugr.action.ChronicleActionService actions;
    @Autowired ChroniclePhysiologyService physiology;
    @Autowired ConstructionService construction;
    @Autowired PhysicalItemService items;
    @Autowired SimulationTickService ticks;
    @Autowired PersistentStateAuditor auditor;
    @Autowired JdbcTemplate jdbc;

    /** The name this class's own hearths carry, so they can be found and put out again. */
    private static final String TEST_HEARTH = "Stone fire pit (a test's own warmth)";

    /**
     * A well-fed fire burning at the camp, so the COLD cannot answer a question about HYGIENE.
     *
     * <p>This test measures across a FORTY-HOUR span, and since #1067 stopped thermoregulation saturating
     * on the length of a span, forty hours outdoors in December with nothing on is lethal — which is
     * correct, and is what the old per-tick ceiling had been hiding. The body froze inside the first
     * baseline measurement, and the second call then failed with "No living Chronicle exists", which says
     * nothing about latrines at all.
     *
     * <p>Resetting {@code core_temperature_c=37} in {@code hygieneAfter} only sets where the span STARTS.
     * A camp with a dug latrine has a fire in it, so this one has a fire in it.
     */
    private void aFireAtCamp(UUID chunk) {
        UUID pit = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) " +
                    "VALUES (?,'CONSTRUCTION',?,?)", pit, TEST_HEARTH, chunk);
        jdbc.update("INSERT INTO construction_project " +
                    " (object_id,project_kind,state,progress_percent,completed_at,integrity_percent) " +
                    "VALUES (?,'STONE_FIRE_PIT','COMPLETED',100,now(),100)", pit);
        jdbc.update("INSERT INTO fire_state (construction_id,active,fuel_minutes,last_updated_at) " +
                    "VALUES (?,true,9000,now())", pit);
    }

    /**
     * AND IT GOES OUT AGAIN, which is correctness and not tidiness. This class picks its chunk as the first
     * TEMPERATE_FOREST tile in grid order, which is also where other classes awaken — so a hearth left
     * burning there is inherited by everything that runs afterwards and changes its thermoregulation
     * outright. Left in, it broke three tests in OneEnergyBalanceIntegrationTest two files away.
     *
     * <p>Marked out rather than deleted: the physiology tick asks only for {@code fire_state.active}, and a
     * world object that still exists and has stopped burning is something the Auditor already understands.
     */
    @AfterEach
    void putTestHearthsOut() {
        jdbc.update("UPDATE fire_state SET active=false, fuel_minutes=0 WHERE construction_id IN " +
                    " (SELECT id FROM world_object WHERE display_name=?)", TEST_HEARTH);
    }

    /** From a benign baseline (hygiene 80) at {@code base}, advance {@code hours} and return the hygiene left. */
    private double hygieneAfter(UUID chronicle, Instant base, int hours) {
        jdbc.update("UPDATE chronicle_physiology SET hygiene_level=80, hours_without_food=50, hours_without_water=5, " +
                "energy_level=90, core_temperature_c=37, wetness_level=0, bladder_level=0, bowel_level=0, sleep_debt_hours=0, " +
                "pain_level=0, stress_level=0, injury_severity=0, illness_severity=0, blood_loss_ml=0, last_metabolic_update=? WHERE chronicle_id=?",
                Timestamp.from(base), chronicle);
        physiology.advanceTo(base.plus(Duration.ofHours(hours)));
        return jdbc.queryForObject("SELECT hygiene_level FROM chronicle_physiology WHERE chronicle_id=?", Double.class, chronicle);
    }

    @Test
    void aCampLatrineSlowsHygieneLoss() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        UUID chronicle = summary.id();
        UUID chunk = jdbc.queryForObject(
                "SELECT id FROM world_chunk WHERE biome='TEMPERATE_FOREST' ORDER BY grid_y, grid_x LIMIT 1", UUID.class);
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", chunk, chronicle);
        Instant base = ticks.current().simulatedAt();
        jdbc.update("UPDATE chronicle_carry_capacity SET sustained_mass_grams=100000000, direct_bulk_ml=100000000, maximum_single_lift_grams=100000000 WHERE chronicle_id=?", chronicle);
        aFireAtCamp(chunk);

        int hours = 40;
        // No latrine at camp: the baseline hygiene loss over the span.
        double withoutLatrine = hygieneAfter(chronicle, base, hours);
        assertTrue(withoutLatrine < 80, "hygiene must actually fall over the span (else the test proves nothing)");

        // Dig a latrine from carried tools and screen material — the full acquisition path.
        items.createCarriedItem(chronicle, "digging_stick", "Digging stick", base, "TEST_SEED");
        for (int i = 0; i < 2; i++) items.createCarriedItem(chronicle, "reed_bundle", "Reed bundle", base, "TEST_SEED");
        String[] built = construction.buildLatrine(chronicle, chunk, base);
        assertEquals("SUCCEEDED", built[0], () -> "digging a latrine must succeed: " + built[1]);
        Integer latrines = jdbc.queryForObject(
                "SELECT COUNT(*) FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
                "WHERE w.current_location_id=? AND cp.project_kind='LATRINE' AND cp.state='COMPLETED' AND w.lifecycle_state='ACTIVE'", Integer.class, chunk);
        assertEquals(1, latrines, "the latrine must stand as a persistent construction at the chunk");

        // With the latrine, the same span from the same start loses less hygiene.
        double withLatrine = hygieneAfter(chronicle, base, hours);

        assertTrue(withLatrine > withoutLatrine,
                () -> "a camp latrine must slow hygiene loss (with=" + withLatrine + ", without=" + withoutLatrine + ") (#127/#218)");

        // The BUILD_LATRINE intent also routes and mends an existing latrine (a tick here is harmless — the
        // measurements are done), proving the acquisition path end to end and guarding against a classifier collision.
        items.createCarriedItem(chronicle, "reed_bundle", "Reed bundle", base, "TEST_SEED");
        com.devosphere.draugr.action.ChronicleActionService.ActionResult reBuilt = actions.resolve("I dig a latrine.");
        assertEquals("SUCCEEDED", reBuilt.outcome(), () -> "the BUILD_LATRINE intent must route and mend: " + reBuilt.perception());

        assertTrue(auditor.inspect().consistent(), () -> "world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    /**
     * #905: a fire-hardened digging stick digs a latrine. The game told the player the hardened stick "will bite
     * earth", then refused the latrine for bare hands, because the latrine's tool list held only the plain stick and
     * the shovel. The refusal is asserted first, so the test cannot pass on a digging tool it never gave.
     */
    @Test
    void aFireHardenedDiggingStickDigsALatrine() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        UUID chronicle = summary.id();
        // Ground with no latrine of its own, so the act digs one rather than mending another test's.
        UUID chunk = jdbc.queryForObject(
                "SELECT c.id FROM world_chunk c WHERE c.biome='TEMPERATE_FOREST' AND NOT EXISTS (" +
                "  SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
                "  WHERE w.current_location_id=c.id AND cp.project_kind='LATRINE' AND w.lifecycle_state='ACTIVE') " +
                "ORDER BY c.grid_y DESC, c.grid_x DESC LIMIT 1", UUID.class);
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", chunk, chronicle);
        Instant base = ticks.current().simulatedAt();
        jdbc.update("UPDATE chronicle_carry_capacity SET sustained_mass_grams=100000000, direct_bulk_ml=100000000, maximum_single_lift_grams=100000000 WHERE chronicle_id=?", chronicle);
        for (int i = 0; i < 2; i++) items.createCarriedItem(chronicle, "reed_bundle", "Reed bundle", base, "TEST_SEED");
        // awaken() rejoins the one living Chronicle, which the other test in this class handed a digging stick:
        // set every digging tool it carries, or that lies here, down on other ground.
        UUID elsewhere = jdbc.queryForObject("SELECT id FROM world_chunk WHERE id<>? ORDER BY grid_y, grid_x LIMIT 1", UUID.class, chunk);
        jdbc.update("UPDATE world_object SET current_owner_id=NULL, current_location_id=? WHERE (current_owner_id=? OR current_location_id=?) " +
                "AND id IN (SELECT object_id FROM item_instance WHERE item_key = ANY(?))",
                elsewhere, chronicle, chunk, PhysicalItemService.DIGGING_TOOLS.toArray(new String[0]));

        assertEquals(null, items.diggingTool(chronicle), "the Chronicle must start with nothing to dig with, or this proves nothing");
        String[] bare = construction.buildLatrine(chronicle, chunk, base);
        assertEquals("FAILED", bare[0], () -> "bare hands must not dig a latrine: " + bare[1]);

        items.createCarriedItem(chronicle, "fire_hardened_digging_stick", "Fire-hardened digging stick", base, "TEST_SEED");
        assertEquals("fire_hardened_digging_stick", items.diggingTool(chronicle));
        String[] built = construction.buildLatrine(chronicle, chunk, base);
        assertEquals("SUCCEEDED", built[0], () -> "a fire-hardened digging stick must dig a latrine (#905): " + built[1]);

        assertTrue(auditor.inspect().consistent(), () -> "world must stay Auditor-consistent: " + auditor.inspect().violations());
    }
}
