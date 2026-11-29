package com.devosphere.draugr.persistence;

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

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1001 — A NET PACKS DOWN TO THE STRING IT IS MADE OF (V485).
 *
 * <p>The woven fishing net was catalogued at 5000 ml — 28% of everything a Chronicle can carry — for 700 g of
 * knotted string. Chronicle 56 kept reaching the direct-bulk limit while trying to get food, and in early
 * survival the net <em>is</em> the food supply, so the cost fell exactly where it could do the most harm.
 *
 * <p>The answer was in the catalogue, not in an estimate of fibre density. {@code craftFishingNet} consumes six
 * {@code fiber_cordage} at 300 ml each: 1800 ml in, 5000 ml out. The net claimed nearly three times the bulk of
 * the cordage it is tied from, because 5000 ml was its SPREAD-OUT working footprint recorded as though that
 * were how it rides in a pack.
 *
 * <p>Reference data only — it comes from migrations, so no world genesis is needed. Skips without Docker.
 */
@SpringBootTest
class ANetPacksDownIntegrationTest {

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

    @Autowired JdbcTemplate jdbc;

    private int ml(String key) {
        return jdbc.queryForObject("SELECT unit_volume_ml FROM item_definition WHERE item_key=?", Integer.class, key);
    }

    private int grams(String key) {
        return jdbc.queryForObject("SELECT unit_mass_grams FROM item_definition WHERE item_key=?", Integer.class, key);
    }

    /** The whole claim, stated as the catalogue states it: six cordage in, and no more than that out. */
    @Test
    void theNetIsNoBulkierThanTheCordageItIsTiedFrom() {
        // The count is craftFishingNet's, for the drag net. If that recipe changes, V485's own DO-block fails
        // first, which is the point of asserting it in both places.
        int sixCordage = 6 * ml("fiber_cordage");
        assertEquals(sixCordage, ml("fishing_net"),
            "a net may not be bulkier than the string it is tied from");
        assertEquals(1800, ml("fishing_net"), "and that is 1800 ml");
        assertTrue(ml("fishing_net") < 5000, "which is well under the deployed footprint it used to carry");
    }

    /** Folding changes bulk and never mass. 660 g of cordage went in and 700 g of net came out, as before. */
    @Test
    void foldingDoesNotMakeTheNetLighter() {
        assertEquals(700, grams("fishing_net"), "the mass was never the thing that was wrong");
        assertTrue(grams("fishing_net") >= 6 * grams("fiber_cordage"),
            "and it is still at least the mass of its own material: nothing is conjured away by folding");
    }

    /**
     * THE HOOP NET IS NOT SWEPT ALONG, which #1001 asked for by name. V71 catalogued the two variants as a drag
     * net of MESH ONLY and a landing net of MESH ON A BENT FRAME, and a rigid hoop sets a minimum footprint
     * however the mesh is folded. The arithmetic shows it is already honest: 3 cordage + 2 dry branches is
     * 2700 ml of inputs against 2600 ml catalogued, so it sits AT its own material and needs no reduction.
     */
    @Test
    void theFramedNetsKeepTheirBulk() {
        assertEquals(2600, ml("landing_net"), "the hoop net is framed on two branches and keeps its volume");
        int itsInputs = 3 * ml("fiber_cordage") + 2 * ml("dry_branch");
        assertTrue(ml("landing_net") <= itsInputs,
            () -> "and it was already no bulkier than its inputs (" + itsInputs + " ml), which is why it needed nothing");

        // Woven from two HAZEL RODS, not cordage — withies, rigid once woven, and out of this ticket's reach.
        assertEquals(4000, ml("weir_net_panel"), "the weir panel is woven withies and keeps its volume too");
    }

    /**
     * #1001's last acceptance line: early-game carrying feasibility with the knife, the fire kit, a water
     * vessel, food and the folded net. This is the kit a Chronicle actually leaves camp with, and the point is
     * not merely that it fits — it fitted before — but that it leaves room to bring something home.
     */
    @Test
    void theEarlyGameKitLeavesRoomToCarrySomethingHome() {
        int capacity = jdbc.queryForObject(
            "SELECT column_default::int FROM information_schema.columns " +
            " WHERE table_name='chronicle_carry_capacity' AND column_name='direct_bulk_ml'", Integer.class);
        assertEquals(18000, capacity, "the direct-bulk capacity this is measured against");

        List<String> kit = List.of("stone_knife", "fire_bow", "fire_spindle", "hearth_board", "tinder_nest",
                                   "clay_pot", "cooked_fish", "cooked_fish", "cooked_fish", "fishing_net");
        int carried = kit.stream().mapToInt(this::ml).sum();

        assertTrue(carried <= capacity / 2,
            () -> "the whole working kit must leave half the pack free, and it is " + carried + " of " + capacity + " ml");
        // Before V485 the same kit was 10,860 ml — 60% of the pack spent before anything was gathered.
        assertTrue(carried < 9000, () -> "and it is far short of where it was: " + carried + " ml");
    }
}
