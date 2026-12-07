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

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The iron pickaxe and the iron fish hook (#134, V317).
 *
 * <p>Mining and angling code read 'iron_pickaxe' and 'iron_fish_hook' beside their bronze siblings, and neither key
 * existed. These tests prove the iron pick now does what that code always offered, and that both tools are forged
 * from the iron bloom and reforge back into one.
 *
 * <p>Skips gracefully without Docker.
 */
@SpringBootTest
class IronPickAndHookIntegrationTest {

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

    /** An iron pick, like a bronze one, quarries more stone than bare hands — the read was always there. */
    @Test
    void anIronPickQuarriesMoreStoneThanBareHands() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary);
        UUID chronicle = summary.id();
        UUID chunk = jdbc.queryForObject("SELECT id FROM world_chunk WHERE biome='TEMPERATE_FOREST' ORDER BY grid_y DESC, grid_x LIMIT 1", UUID.class);
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", chunk, chronicle);
        jdbc.update("UPDATE chronicle_carry_capacity SET sustained_mass_grams=100000000, direct_bulk_ml=100000000, maximum_single_lift_grams=100000000 WHERE chronicle_id=?", chronicle);

        emptyHandsOfEveryPick(chronicle);
        int before = fieldStones(chronicle);
        actions.resolve("I gather stones from the ground.");
        int bareHanded = fieldStones(chronicle) - before;
        assertTrue(bareHanded > 0, "gathering stone bare-handed must yield some (else the test proves nothing)");

        items.createCarriedItem(chronicle, "iron_pickaxe", "Iron pickaxe", ticks.current().simulatedAt(), "TEST_SEED");
        int mid = fieldStones(chronicle);
        actions.resolve("I gather stones from the ground.");
        int withPick = fieldStones(chronicle) - mid;
        assertTrue(withPick > bareHanded, () -> "an iron pick must quarry more stone than bare hands: withPick=" + withPick + " bare=" + bareHanded);

        assertTrue(auditor.inspect().consistent(), () -> "world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    /** Both are forged from the iron bloom, and both reforge back into it: neither is a phantom nor a dead end. */
    @Test
    void bothAreForgedFromTheBloomAndReforgeBackIntoIt() {
        for (String tool : new String[]{"iron_pickaxe", "iron_fish_hook"}) {
            assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM material_process mp JOIN material_process_input i ON i.process_key=mp.process_key " +
                "WHERE mp.output_item_key=? AND i.item_key='iron_bloom'", Integer.class, tool), tool + " must be forged from the iron bloom");
            assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM material_process_input_group WHERE process_key='reforge_iron_scrap' AND item_key=?", Integer.class, tool),
                tool + " must reforge back to a bloom");
        }
        assertEquals(0, jdbc.queryForObject(
            "SELECT COUNT(*) FROM process_mass_balance WHERE process_key IN ('forge_iron_pickaxe','forge_iron_fish_hook','reforge_iron_scrap') " +
            "AND max_output_grams > min_input_grams", Integer.class), "no iron forge or reforge may make matter");
    }
}
