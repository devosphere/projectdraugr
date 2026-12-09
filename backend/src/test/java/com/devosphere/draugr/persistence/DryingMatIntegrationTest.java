package com.devosphere.draugr.persistence;

import com.devosphere.draugr.audit.PersistentStateAuditor;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.item.WorkAssistance;
import com.devosphere.draugr.simulation.SimulationTickService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterAll;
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

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Drying-mat usefulness regression (dead-craft audit #257, EPIC #123). A drying mat was craftable
 * (weave_drying_mat) but read by nothing — food dried out to the same yield whether or not you had a mat to
 * spread it on. executeProcess now biases a food-drying yield toward its high end when a drying mat is carried
 * (never gating the work — a Chronicle can dry food by hand — only improving it): spread so air passes above
 * and below, less spoils and more is preserved. The mat suits the drying processes only (fish, meat,
 * mushrooms, herbs), the same targeted assist a workstation gives.
 *
 * <p>Herbs, because V482 (#962) settled the preserved FOODS (fish, meat, mushrooms) at one unit out, so only the
 * herb drying still has a yield range for the mat to bias.
 *
 * <p><b>WHERE THE BIAS IS PROVEN (#1051).</b> This test used to establish it by drying three hundred times by
 * hand and three hundred times with a mat and comparing the totals -- the only way to measure a distribution
 * from outside, and it cost <b>367 seconds of every CI run</b>, for one test. The rule is now a pure static in
 * {@code WorkAssistance}, where {@code WorkAssistanceTest} settles it with two hundred thousand draws in under
 * four tenths of a second, against the exact closed-form mean rather than against another noisy cohort.
 *
 * <p>What is left here is the half only a database can answer: that the running code FINDS the mat a Chronicle
 * is carrying, that the drying actually runs with it, and that the mat is a real craftable item rather than a
 * catalogue token. The arithmetic and the lookup are each now checked where they can be checked properly.
 *
 * <p>Skips gracefully without Docker.
 */
@SpringBootTest
class DryingMatIntegrationTest {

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
    @Autowired PhysicalItemService items;
    @Autowired SimulationTickService ticks;
    @Autowired PersistentStateAuditor auditor;
    @Autowired JdbcTemplate jdbc;

    private int driedCount(UUID chronicle) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM item_instance i JOIN world_object w ON w.id=i.object_id " +
                "WHERE i.item_key='dried_herb_bundle' AND w.current_owner_id=? AND w.lifecycle_state='ACTIVE'", Integer.class, chronicle);
    }

    /** Dry {@code runs} times, seeding six mint sprigs each time; returns the dried herb bundles produced. */
    private int dry(UUID chronicle, UUID chunk, Instant now, int runs) {
        int before = driedCount(chronicle);
        for (int i = 0; i < runs; i++) {
            for (int m = 0; m < 6; m++) items.createCarriedItem(chronicle, "mint_sprig", "Mint sprig", now, "TEST_SEED");
            items.executeProcess(chronicle, chunk, "dry_herbs", "dry the herbs", now);
        }
        return driedCount(chronicle) - before;
    }

    @Test
    void aDryingMatPreservesMoreDriedFoodThanDryingByHand() {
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
        Instant now = ticks.current().simulatedAt();
        jdbc.update("UPDATE chronicle_carry_capacity SET sustained_mass_grams=100000000, direct_bulk_ml=100000000, maximum_single_lift_grams=100000000 WHERE chronicle_id=?", chronicle);

        // THE RULE ITSELF is settled in WorkAssistanceTest: 1..2 by hand averages 1.5, and the better of two
        // rolls averages 1.75. Repeating that here through the database is what cost 367 seconds a run.
        assertEquals(1.5, WorkAssistance.expectedYield(1, 2, false), 1e-9,
                "drying by hand averages 1.5 from a 1..2 range");
        assertTrue(WorkAssistance.expectedYield(1, 2, true) > WorkAssistance.expectedYield(1, 2, false),
                "and a mat must be worth more than no mat, or #257 bought nothing");

        // THE LOOKUP, which only a real database can answer: with nothing in hand the rule must not fire, and
        // with the mat carried it must. This is the half that would break if the mat stopped being found -- a
        // drying_mat renamed, a reachability change, an item carried but somehow not in reach.
        assertFalse(WorkAssistance.assists("dry_herbs", item -> items.hasAtLeast(chronicle, item, 1)),
                "empty-handed, nothing must assist the drying");

        items.createCarriedItem(chronicle, "drying_mat", "Drying mat", now, "TEST_SEED");
        assertTrue(WorkAssistance.assists("dry_herbs", item -> items.hasAtLeast(chronicle, item, 1)),
                "a carried drying mat must be FOUND by the rule that biases the yield (#257)");

        // And the drying must still run end to end with the mat in hand, yielding inside its declared range.
        int rounds = 20;
        int withMat = dry(chronicle, chunk, now, rounds);
        assertTrue(withMat >= rounds, () -> "every drying must yield at least its floor: " + withMat
                + " bundles from " + rounds + " dryings");
        assertTrue(withMat <= rounds * 2, () -> "and never more than its ceiling: " + withMat
                + " bundles from " + rounds + " dryings");

        assertTrue(auditor.inspect().consistent(), () -> "world must stay Auditor-consistent: " + auditor.inspect().violations());
    }
}
