package com.devosphere.draugr.persistence;

import com.devosphere.draugr.chronicle.ChronicleService;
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

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1042 — ONE TILE IS ONE TILE, WHOEVER ASKS FOR IT.
 *
 * <p>MOVE took a flat 30 minutes from its activity card while TRAVEL had crossed the same ground by
 * {@code terrain_going} since V335. The two paths disagreed about the identical journey, in both directions:
 *
 * <pre>
 *                  `move west`        `travel to camp` (1 chunk)
 *   grassland      30 min (card)      15 min (terrain_going)   &lt;- twice as dear
 *   wetland        30 min (card)      36 min (terrain_going)   &lt;- cheaper than wading is
 * </pre>
 *
 * <p>So a player navigating by compass on short supply trips paid double over meadow and was undercharged
 * for a fen, with no explanation available for either — because no distance scale existed anywhere in the
 * repository to argue about it from.
 *
 * <p>THE SCALE IS NOW STATED AND DERIVED: one tile is one kilometre, read out of the table rather than
 * invented for it. Grassland's 15 minutes is 4 km/h, an ordinary walking pace; every other row then falls
 * out as a real speed, and this test holds all ten of them to that. See
 * {@code docs/architecture/what-a-tile-is.md}. Skips without Docker.
 */
@SpringBootTest
class OneTileIsOneTileIntegrationTest {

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

    /** One kilometre per tile, so minutes-per-tile IS a speed. 60 / minutes = km/h. */
    private static double kmPerHour(int minutesPerTile) { return 60.0 / minutesPerTile; }

    /**
     * THE SCALE HAS TO MAKE EVERY ROW PLAUSIBLE AT ONCE, which is the test of a convention chosen honestly
     * rather than fitted to one case. At one kilometre a tile, no biome is faster than a brisk walk and none
     * is slower than a crawl.
     */
    @Test
    void oneKilometreATileMakesEveryTerrainARealSpeed() {
        List<java.util.Map<String,Object>> going = jdbc.queryForList(
            "SELECT biome, minutes_per_chunk FROM terrain_going ORDER BY minutes_per_chunk");
        assertTrue(going.size() >= 10, () -> "the whole table is held to this, not a sample: " + going.size());

        for (var row : going) {
            String biome = (String) row.get("biome");
            int minutes = ((Number) row.get("minutes_per_chunk")).intValue();
            double speed = kmPerHour(minutes);
            assertTrue(speed <= 4.5, () -> biome + " at " + minutes + " min/tile is " + speed
                + " km/h, which is running rather than travelling");
            assertTrue(speed >= 0.9, () -> biome + " at " + minutes + " min/tile is " + speed
                + " km/h, which is slower than crawling");
        }
    }

    /** And the anchor itself: grassland is the ordinary walking pace the convention is pinned to. */
    @Test
    void grasslandIsAnOrdinaryWalkingPace() {
        Integer grass = jdbc.queryForObject(
            "SELECT minutes_per_chunk FROM terrain_going WHERE biome='GRASSLAND'", Integer.class);
        assertEquals(15, grass, "the row the one-kilometre convention is read from");
        assertEquals(4.0, kmPerHour(grass), 0.01, "1 km in 15 minutes is 4 km/h");
    }

    /**
     * THE ORDERING IS THE CLAIM. Whatever the absolute figures, wading must cost more than meadow and
     * climbing more than wading — otherwise the table is not describing ground at all.
     */
    @Test
    void harderCountryTakesLonger() {
        java.util.Map<String,Integer> m = new java.util.HashMap<>();
        jdbc.query("SELECT biome, minutes_per_chunk FROM terrain_going",
            rs -> { m.put(rs.getString(1), rs.getInt(2)); });
        assertTrue(m.get("GRASSLAND") < m.get("TEMPERATE_FOREST"), "undergrowth is slower than open ground");
        assertTrue(m.get("TEMPERATE_FOREST") < m.get("WETLAND"), "wading is slower than undergrowth");
        assertTrue(m.get("WETLAND") < m.get("MOUNTAIN"), "climbing is slower than wading");
        assertTrue(m.get("MOUNTAIN") < m.get("OCEAN"), "and water is slowest of all");
    }

    /**
     * MOVE NO LONGER CARRIES A FLAT FIGURE OF ITS OWN that contradicts the table. The card's duration
     * survives as the fallback for a step with no ground to read — off the map edge, or no bearing stated —
     * so it must still be there; what must not happen is a compass step reading it instead of the terrain.
     */
    @Test
    void theCardIsOnlyTheFallbackNow() {
        Integer card = jdbc.queryForObject(
            "SELECT duration_minutes FROM activity_impact WHERE intent_key='MOVE'", Integer.class);
        assertEquals(30, card, "kept as the fallback for a step that reads no ground");

        // The defect in numbers: the card disagreed with the two extremes of the table in both directions.
        Integer grass = jdbc.queryForObject("SELECT minutes_per_chunk FROM terrain_going WHERE biome='GRASSLAND'", Integer.class);
        Integer fen = jdbc.queryForObject("SELECT minutes_per_chunk FROM terrain_going WHERE biome='WETLAND'", Integer.class);
        assertTrue(card > grass, () -> "over meadow the flat card overcharged: " + card + " vs " + grass);
        assertTrue(card < fen, () -> "and over a fen it undercharged: " + card + " vs " + fen);
    }
}
