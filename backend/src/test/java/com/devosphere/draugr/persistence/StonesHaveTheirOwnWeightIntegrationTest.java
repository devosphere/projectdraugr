package com.devosphere.draugr.persistence;

import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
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

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #916 (V504) — A STONE'S OWN WEIGHT IS THE WEIGHT THE PACK FEELS.
 *
 * <p>Every field stone was one item definition at 750 g, so a player could not look for a bigger one. They
 * have their own size now — and a size nothing weighs is a number in a table, not a property of a stone.
 *
 * <p>The thing most likely to go wrong here is not the stones; it is that mass is asked for in six
 * different queries — the carried load, a container's headroom, a container's contents, one item's own
 * dimensions — and every one of them took {@code unit_mass_grams} off the definition. Giving a stone its
 * own mass without giving all six the same answer is this codebase's oldest defect wearing a new hat: a
 * stone heavy to the pack and light to the basket it is put in. {@code object_mass_grams()} is the single
 * authority, and this proves the readers go through it.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class StonesHaveTheirOwnWeightIntegrationTest {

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
    @Autowired JdbcTemplate jdbc;

    private static final Instant NOON = Instant.parse("2031-06-10T12:00:00Z");

    private UUID awaken() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary s = chronicles.awaken();
        assertNotNull(s);
        jdbc.update("UPDATE simulation_clock SET simulated_at=?", Timestamp.from(NOON));
        jdbc.update("UPDATE chronicle_carry_capacity SET sustained_mass_grams=100000000, " +
            " direct_bulk_ml=100000000, maximum_single_lift_grams=100000000 WHERE chronicle_id=?", s.id());
        return s.id();
    }

    /** This test owns its stock: the chunk's stone is put there rather than hoped for. */
    private UUID groundWithStone(UUID chronicle) {
        UUID chunk = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle);
        jdbc.update("INSERT INTO world_chunk_resource (chunk_id,resource_key,available_units,capacity_units,last_regenerated_at) "
            + " VALUES (?,'field_stone',60,60,?) ON CONFLICT (chunk_id,resource_key) DO UPDATE SET "
            + " capacity_units=GREATEST(world_chunk_resource.capacity_units,60::smallint), "
            + " available_units=GREATEST(world_chunk_resource.capacity_units,60::smallint)",
            chunk, Timestamp.from(NOON));
        return chunk;
    }

    /** Stones the Chronicle is carrying that have a recorded size of their own. */
    private int describedStonesCarried(UUID chronicle) {
        return jdbc.queryForObject(
            "SELECT count(*) FROM stone_properties sp JOIN world_object w ON w.id=sp.object_id "
          + " WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE'", Integer.class, chronicle);
    }

    /**
     * THE GROUND GIVES DIFFERENT STONES, and some of them are worth hollowing — which is the whole point of
     * the ticket. Asserted as a spread rather than as particular numbers, because which stone a Chronicle
     * happens to pick up is the world's business.
     */
    @Test
    void theGroundGivesStonesThatDifferFromOneAnother() {
        UUID me = awaken();
        UUID chunk = groundWithStone(me);
        int before = describedStonesCarried(me);

        for (int i = 0; i < 8; i++) items.gatherFieldStones(me, chunk, NOON, 0, 3);
        int gathered = describedStonesCarried(me) - before;
        assertTrue(gathered >= 6, "the fixture must actually gather stones; got " + gathered);

        java.util.Map<String, Object> spread = jdbc.queryForMap(
            "SELECT count(DISTINCT sp.mass_grams) AS sizes, count(DISTINCT sp.shape) AS shapes, "
          + "       min(sp.mass_grams) AS lightest, max(sp.mass_grams) AS heaviest "
          + "FROM stone_properties sp JOIN world_object w ON w.id=sp.object_id "
          + "WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE'", me);
        assertTrue(((Number) spread.get("sizes")).intValue() > 1,
            () -> "every field stone used to be 750 g; they must not all be one size again: " + spread);
        assertTrue(((Number) spread.get("heaviest")).intValue() > ((Number) spread.get("lightest")).intValue(),
            () -> "and the heaviest must outweigh the lightest: " + spread);
    }

    /**
     * AND THE PACK FEELS IT. The reason this matters: a stone twice the size has to cost twice the carrying,
     * or its size is decoration.
     */
    @Test
    void whatTheStoneWeighsIsWhatTheCarryingCosts() {
        UUID me = awaken();
        UUID chunk = groundWithStone(me);
        for (int i = 0; i < 8; i++) items.gatherFieldStones(me, chunk, NOON, 0, 3);

        Integer definitional = jdbc.queryForObject(
            "SELECT COALESCE(SUM(d.unit_mass_grams),0) FROM world_object w JOIN item_instance i ON i.object_id=w.id "
          + " JOIN item_definition d ON d.item_key=i.item_key JOIN stone_properties sp ON sp.object_id=w.id "
          + " WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE'", Integer.class, me);
        Integer actual = jdbc.queryForObject(
            "SELECT COALESCE(SUM(object_mass_grams(w.id)),0) FROM world_object w JOIN stone_properties sp ON sp.object_id=w.id "
          + " WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE'", Integer.class, me);

        assertTrue(definitional > 0, "the fixture must be carrying described stones");
        assertTrue(!actual.equals(definitional),
            () -> "the carried weight must come from the stones themselves, not from one figure on the "
                + "definition: " + actual + " against the flat " + definitional);

        // And the load the game itself reads must be the same number, not a second opinion.
        PhysicalItemService.LoadState load = items.state().load();
        Integer everything = jdbc.queryForObject(
            "SELECT COALESCE(SUM(object_mass_grams(w.id)),0) FROM world_object w JOIN item_instance i ON i.object_id=w.id "
          + " WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE'", Integer.class, me);
        assertEquals(everything.intValue(), load.massGrams(),
            "the carried load and object_mass_grams must be one answer, not two");
    }

    /**
     * COMPATIBILITY, WHICH THE TICKET ASKS FOR BY NAME: a stone with no recorded size weighs exactly what
     * every field stone weighed before #916, and the absence of a row is what guarantees it.
     */
    @Test
    void aStoneWithNoSizeOfItsOwnWeighsWhatItAlwaysDid() {
        UUID me = awaken();
        UUID plain = items.createCarriedItem(me, "field_stone", "Field stone", NOON, "TEST_FIXTURE");
        assertNotNull(plain);
        jdbc.update("DELETE FROM stone_properties WHERE object_id=?", plain);

        java.util.Map<String, Object> asked = jdbc.queryForMap(
            "SELECT object_mass_grams(?) AS grams, object_volume_ml(?) AS ml, "
          + "       (SELECT unit_mass_grams FROM item_definition WHERE item_key='field_stone') AS defined_grams, "
          + "       (SELECT unit_volume_ml  FROM item_definition WHERE item_key='field_stone') AS defined_ml",
            plain, plain);
        assertEquals(asked.get("defined_grams"), asked.get("grams"),
            "a stone with nothing recorded about it must weigh what its kind weighs");
        assertEquals(asked.get("defined_ml"), asked.get("ml"),
            "and take up what its kind takes up");
    }
}
