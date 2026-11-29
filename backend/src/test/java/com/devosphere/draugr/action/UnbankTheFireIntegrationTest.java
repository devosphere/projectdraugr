package com.devosphere.draugr.action;

import com.devosphere.draugr.audit.PersistentStateAuditor;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.construction.FireService;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * "UNBANK THE FIRE" BANKED IT AGAIN (#991).
 *
 * <p>The classifier found "bank" inside "unbank", so a Chronicle with a poker who asked to open their coals
 * was told they had raked them tight and covered them. Nothing could undo a banking except putting wood on.
 *
 * <p>This proves the act, not only the routing: an unbanked fire is an open flame again, it gets back the
 * burn its wood holds and never the ember-minutes banking added, raking the ash on and off cannot make wood,
 * and the three refusals (already open, gone out, no fire) each say what is actually there.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class UnbankTheFireIntegrationTest {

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
    @Autowired FireService fire;
    @Autowired SimulationTickService ticks;
    @Autowired PersistentStateAuditor auditor;
    @Autowired JdbcTemplate jdbc;

    /**
     * Ground of this test's own: forest with nothing built on it, so the pit found by location is the one this
     * test built and no other test's hearth can answer for it.
     */
    private UUID ownGroundWithAPit(UUID chronicle, Instant now) {
        UUID chunk = jdbc.queryForObject(
            "SELECT c.id FROM world_chunk c WHERE c.biome='TEMPERATE_FOREST' AND NOT EXISTS (" +
            " SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=c.id)" +
            " ORDER BY c.grid_x ASC, c.grid_y ASC LIMIT 1", UUID.class);
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", chunk, chronicle);
        jdbc.update("UPDATE chronicle_carry_capacity SET sustained_mass_grams=100000000, direct_bulk_ml=100000000, maximum_single_lift_grams=100000000 WHERE chronicle_id=?", chronicle);
        for (int i = 0; i < 6; i++) items.createCarriedItem(chronicle, "field_stone", "Field stone", now, "TEST_SEED");
        ChronicleActionService.ActionResult built = actions.resolve("build a fire pit");
        assertEquals("SUCCEEDED", built.outcome(), built::perception);
        return chunk;
    }

    private int fuelAt(UUID chunk) {
        return jdbc.queryForObject(
            "SELECT fs.fuel_minutes FROM fire_state fs JOIN world_object w ON w.id=fs.construction_id WHERE w.current_location_id=?",
            Integer.class, chunk);
    }

    private boolean bankedAt(UUID chunk) {
        return jdbc.queryForObject(
            "SELECT fs.banked FROM fire_state fs JOIN world_object w ON w.id=fs.construction_id WHERE w.current_location_id=?",
            Boolean.class, chunk);
    }

    @Test
    void unbankingOpensTheCoalsAndMakesNoWood() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary);
        UUID chronicle = summary.id();
        Instant now = ticks.current().simulatedAt();
        UUID chunk = ownGroundWithAPit(chronicle, now);

        // NO FIRE AT ALL: a pit, never lit.
        ChronicleActionService.ActionResult none = actions.resolve("Unbank the fire.");
        assertEquals("FAILED", none.outcome(), none::perception);
        assertTrue(none.perception().contains("no banked fire"), none::perception);

        // A fire of the test's own, lit through FireService so the ember is not a roll. Fed so it is big enough
        // that the measurements below are not all rounding.
        now = ticks.current().simulatedAt();
        for (String[] kit : new String[][]{{"hearth_board", "Hearth board"}, {"fire_spindle", "Fire spindle"},
                {"fire_bow", "Fire bow"}, {"fire_socket", "Bearing block"}, {"tinder_nest", "Tinder nest"}})
            items.createCarriedItem(chronicle, kit[0], kit[1], now, "TEST_SEED");
        for (int i = 0; i < 4; i++) items.createCarriedItem(chronicle, "dry_branch", "Dry branch", now, "TEST_SEED");
        assertEquals(FireService.LightResult.LIT, fire.light(chronicle, chunk, now, true, "bow_drill"));
        assertEquals(2, fire.feed(chronicle, chunk, now, 2), "a lit fire and two branches in hand");

        // ALREADY OPEN: refused, and nothing changes. In particular no banking bonus.
        int openFuel = fuelAt(chunk);
        ChronicleActionService.ActionResult open = actions.resolve("Unbank the fire.");
        assertEquals("FAILED", open.outcome(), open::perception);
        assertTrue(open.perception().contains("not banked"), open::perception);
        assertFalse(bankedAt(chunk), "asking to unbank an open fire must not bank it");
        assertTrue(fuelAt(chunk) <= openFuel, () -> "an unbank request must never add fuel: " + openFuel + " -> " + fuelAt(chunk));

        // BANK IT, then the sentence from the ticket.
        now = ticks.current().simulatedAt();
        items.createCarriedItem(chronicle, "fire_poker", "Fire poker", now, "TEST_SEED");
        int woodBefore = fuelAt(chunk);
        assertTrue(fire.bank(chronicle, chunk, now));
        assertTrue(bankedAt(chunk));
        int bankedFuel = fuelAt(chunk);
        assertTrue(bankedFuel > woodBefore, "banking stretches the burn");

        ChronicleActionService.ActionResult opened = actions.resolve("Unbank the fire.");
        assertEquals("SUCCEEDED", opened.outcome(), opened::perception);
        assertTrue(opened.perception().contains("rake the ash back"), opened::perception);
        assertFalse(opened.perception().contains("cover them with ash"), () -> "it must not narrate banking: " + opened.perception());
        assertFalse(bankedAt(chunk), "the coals are open again");
        int afterOpen = fuelAt(chunk);
        assertTrue(afterOpen >= 1, "coals that were alive are still alight");
        assertTrue(afterOpen <= woodBefore,
            () -> "opened, the fire has the burn its wood holds and not the ember-minutes: had " + woodBefore
                  + ", banked to " + bankedFuel + ", opened to " + afterOpen);
        String reading = fire.fireReading(chronicle, chunk, ticks.current().simulatedAt(), 0);
        assertFalse(reading.contains("banked"), () -> "the reading must agree the fire is open: " + reading);

        // RAKING THE ASH ON AND OFF CANNOT MAKE WOOD, however many times it is done.
        for (int round = 0; round < 3; round++) {
            int start = fuelAt(chunk);
            assertTrue(fire.bank(chronicle, chunk, ticks.current().simulatedAt()));
            assertTrue(fire.bank(chronicle, chunk, ticks.current().simulatedAt()), "banking twice compounds the stretch");
            FireService.Unbanked u = fire.unbank(chunk, ticks.current().simulatedAt());
            assertEquals(FireService.UnbankResult.OPENED, u.result());
            int end = fuelAt(chunk);
            assertTrue(end <= start, "round " + round + ": bank, bank, unbank went " + start + " -> " + end);
        }

        // ORDINARY WORDING for the same act reaches it, and on open coals is the same honest refusal.
        ChronicleActionService.ActionResult uncover = actions.resolve("uncover the coals");
        assertEquals("FAILED", uncover.outcome(), uncover::perception);
        assertTrue(uncover.perception().contains("not banked"), uncover::perception);

        // GONE OUT UNDER THE ASH: what the tick leaves when a banked fire burns through its fuel.
        assertTrue(fire.bank(chronicle, chunk, ticks.current().simulatedAt()));
        jdbc.update("UPDATE fire_state SET active=false, fuel_minutes=0, banked=false WHERE construction_id IN " +
                    "(SELECT w.id FROM world_object w JOIN fire_state fs ON fs.construction_id=w.id WHERE w.current_location_id=?)", chunk);
        ChronicleActionService.ActionResult dead = actions.resolve("unbank the fire");
        assertEquals("FAILED", dead.outcome(), dead::perception);
        assertTrue(dead.perception().contains("gone out"), dead::perception);
        assertEquals(0, fuelAt(chunk), "dead coals are not given fuel");

        assertTrue(auditor.inspect().consistent(), () -> "the world must stay Auditor-consistent: " + auditor.inspect().violations());
    }
}
