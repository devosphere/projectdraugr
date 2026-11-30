package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.audit.PersistentStateAuditor;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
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

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Quarrying with a metal pick (EPIC #180 heavy industry / #183 quarrying). A metal pickaxe breaks building stone
 * out of the ground far faster than bare hands prising at it, so the metal a Chronicle smelts earns them stone at
 * scale too — the pick's second use, beside winning finer ore.
 *
 * <p>Proven: gathering stone with a bronze pickaxe to hand yields a markedly bigger load than gathering it
 * bare-handed. Skips gracefully without Docker.
 */
@SpringBootTest
class MetalPickQuarryingIntegrationTest {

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
    @Autowired ChronicleActionService actions;
    @Autowired PhysicalItemService items;
    @Autowired SimulationTickService ticks;
    @Autowired PersistentStateAuditor auditor;
    @Autowired JdbcTemplate jdbc;

    /**
     * NO PICK IN THE PACK, which a test with a BARE-HANDED leg has to make sure of itself (#1056).
     *
     * <p>The suite shares one world and {@code chronicles.awaken()} rejoins the living Chronicle, so a pick
     * another test put in the pack is still there when this one measures "bare hands". Measured: both legs
     * came back 5 and 5, because the bare leg was quarrying with an iron pick left over from
     * {@code IronPickAndHookIntegrationTest}. It passed for as long as the ordering happened to be kind and
     * failed the moment a class was added ahead of it — the fourth shape of order-dependence in
     * docs: a fixture the test did not establish.
     *
     * <p>Every quarrying tool the catalogue knows, asked of the catalogue rather than named, so a new pick
     * cannot quietly reintroduce this.
     */
    private void emptyHandsOfEveryPick(UUID chronicle) {
        jdbc.update("UPDATE world_object SET lifecycle_state='CONSUMED' WHERE id IN (" +
                    "  SELECT w.id FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
                    "   WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' " +
                    "     AND (i.item_key LIKE '%pickaxe%' OR i.item_key LIKE '%pick%' " +
                    "          OR i.item_key LIKE '%mattock%' OR i.item_key LIKE '%quarry%'))", chronicle);
        jdbc.update("DELETE FROM equipment_attachment WHERE chronicle_id=? AND item_id NOT IN " +
                    " (SELECT id FROM world_object WHERE lifecycle_state='ACTIVE')", chronicle);
    }

    private int fieldStones(UUID chronicle) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM item_instance i JOIN world_object w ON w.id=i.object_id " +
                "WHERE i.item_key='field_stone' AND w.current_owner_id=? AND w.lifecycle_state='ACTIVE'", Integer.class, chronicle);
    }

    @Test
    void aMetalPickQuarriesMoreStoneThanBareHands() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        UUID chronicle = summary.id();
        UUID chunk = jdbc.queryForObject("SELECT id FROM world_chunk WHERE biome='TEMPERATE_FOREST' ORDER BY grid_y, grid_x LIMIT 1", UUID.class);
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", chunk, chronicle);
        jdbc.update("UPDATE chronicle_carry_capacity SET sustained_mass_grams=100000000, direct_bulk_ml=100000000, maximum_single_lift_grams=100000000 WHERE chronicle_id=?", chronicle);

        // Bare-handed: prise a few stones loose from the ground.
        emptyHandsOfEveryPick(chronicle);
        int before = fieldStones(chronicle);
        actions.resolve("I gather stones from the ground.");
        int bareHanded = fieldStones(chronicle) - before;
        assertTrue(bareHanded > 0, "gathering stone bare-handed must yield some (else the test proves nothing)");

        // With a bronze pickaxe to hand: the same ground gives up a much bigger load.
        items.createCarriedItem(chronicle, "bronze_pickaxe", "Bronze pickaxe", ticks.current().simulatedAt(), "TEST_SEED");
        int mid = fieldStones(chronicle);
        actions.resolve("I gather stones from the ground.");
        int withPick = fieldStones(chronicle) - mid;

        assertTrue(withPick > bareHanded,
                () -> "a metal pick must quarry more stone than bare hands: withPick=" + withPick + " bare=" + bareHanded + " (#183)");

        assertTrue(auditor.inspect().consistent(), () -> "world must stay Auditor-consistent: " + auditor.inspect().violations());
    }
}
