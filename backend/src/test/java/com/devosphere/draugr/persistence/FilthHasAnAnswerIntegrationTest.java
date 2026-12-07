package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.audit.PersistentStateAuditor;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.ecology.FreshWater;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1079 — THE FILTH HAS AN ANSWER, AND THE GAME CAN NAME IT.
 *
 * <p>Chronicle 58's first evening: <i>"The character had no known reachable water for washing."</i> Hygiene had
 * reached Hazardous after a day's work, which is working as designed, and the filth was feeding a real illness
 * pressure. #1060 made that pressure survivable; it did nothing about the situation, and the situation was the
 * complaint. The simulation named a cause, priced it, warned about it, and offered nothing to do about it.
 *
 * <p><b>The water was never the problem.</b> Measured over the canonical world: every chunk a Chronicle can wake
 * on is at most two chunks from water it could wash in, the mean is 0.70, and 43% of viable starts have water on
 * the ground itself. The operative word in that note is <em>known</em>.
 *
 * <p>Two things were wrong, and the first is a plain contradiction. {@code waterInReach} counts a freshwater site
 * standing on a chunk as water; the question that FINDS water read biomes alone. So a Chronicle at a spring on
 * grassland could wash in water that the finder, one action later, said was not there. The second is that the
 * body reading named the filth and never the remedy — the half of a counterplay that was missing.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class FilthHasAnAnswerIntegrationTest {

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
    @Autowired PersistentStateAuditor auditor;
    @Autowired JdbcTemplate jdbc;

    /**
     * June midday, because the reading of the next ground over is daylight-only and the season is noise here.
     * The shared clock is seeded from the real now(), so an unpinned test of a sight rule fails by the hour.
     */
    private static final Instant NOON = Instant.parse("2026-06-18T12:00:00Z");

    /**
     * A filthy Chronicle standing on named ground, owning everything the assertions turn on: the hour, the
     * filth, and what it remembers of the country. The visit history is CLEARED rather than inherited — a
     * Chronicle that woke beside water would otherwise be reminded of it, and 43% of starts do.
     */
    private UUID awakenFilthyAt(UUID chunk) {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary);
        UUID me = summary.id();
        jdbc.update("UPDATE simulation_clock SET simulated_at=?", Timestamp.from(NOON));
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", chunk, me);
        jdbc.update("DELETE FROM chronicle_chunk_visit WHERE chronicle_id=?", me);
        beFilthy(me);
        return me;
    }

    /** Hazardous filth and a body with nothing else pressing, set immediately before the reading that asks. */
    private void beFilthy(UUID me) {
        jdbc.update("UPDATE chronicle_physiology SET hygiene_level=5, last_metabolic_update=?, hours_without_food=0, "
                  + " hours_without_water=0, sleep_debt_hours=0, illness_severity=0, injury_severity=0, blood_loss_ml=0, "
                  + " core_temperature_c=37.0, wetness_level=0 WHERE chronicle_id=?", Timestamp.from(NOON), me);
    }

    /** Ground whose BIOME is dry but which carries fresh water of its own — the contradiction's home. */
    private UUID dryGroundCarryingWater() {
        return jdbc.queryForObject(
            "SELECT c.id FROM world_chunk c WHERE c.biome NOT IN ('WETLAND','RIVER_BANK','OCEAN','COAST') "
          + " AND EXISTS(SELECT 1 FROM ecology_site e WHERE e.chunk_id=c.id AND " + FreshWater.sites("e") + ") "
          + " ORDER BY c.grid_y, c.grid_x LIMIT 1", UUID.class);
    }

    /**
     * Ground with no water of its own and none built on it, chosen by query rather than made by deletion.
     * The built-structure clause matters in a shared world: a rainwater catchment another test raised here
     * would be water in reach, and this fixture would then be measuring something else.
     *
     * @param waterNextDoor whether the ground one step over should hold water, or none within sight at all
     */
    private UUID waterlessGround(boolean waterNextDoor) {
        String adjacent =
            "EXISTS(SELECT 1 FROM world_chunk n WHERE n.world_id=c.world_id "
          + "  AND abs(n.grid_x-c.grid_x)+abs(n.grid_y-c.grid_y)=1 "
          + "  AND (n.biome IN ('WETLAND','RIVER_BANK','OCEAN','COAST') "
          + "    OR EXISTS(SELECT 1 FROM ecology_site e WHERE e.chunk_id=n.id AND " + FreshWater.sites("e") + ")))";
        return jdbc.queryForObject(
            "SELECT c.id FROM world_chunk c "
          + "WHERE c.biome NOT IN ('WETLAND','RIVER_BANK','OCEAN','COAST','CAVE_INTERIOR') "
          + " AND NOT EXISTS(SELECT 1 FROM ecology_site e WHERE e.chunk_id=c.id AND " + FreshWater.sites("e") + ") "
          + " AND NOT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id "
          + "                 WHERE w.current_location_id=c.id) "
          + " AND " + (waterNextDoor ? "" : "NOT ") + adjacent
          + " ORDER BY c.grid_y, c.grid_x LIMIT 1", UUID.class);
    }

    private UUID someChunkWith(String siteKindLike) {
        return jdbc.queryForObject(
            "SELECT c.id FROM world_chunk c WHERE EXISTS(SELECT 1 FROM ecology_site e WHERE e.chunk_id=c.id "
          + " AND e.site_kind ILIKE ?) ORDER BY c.grid_y, c.grid_x LIMIT 1", UUID.class, siteKindLike);
    }

    private int hygiene(UUID me) {
        return jdbc.queryForObject("SELECT hygiene_level FROM chronicle_physiology WHERE chronicle_id=?", Integer.class, me);
    }

    /**
     * THE CONTRADICTION, held as a PAIR (#1079).
     *
     * <p>Neither assertion means much alone: the interesting thing is that both are about the same water on the
     * same ground one action apart. Before the fix the wash succeeded and the finder said there was nothing
     * there — two readers of one question, disagreeing in consecutive breaths, which is this project's
     * signature defect.
     */
    @Test
    void waterTheGroundCarriesCanBeFoundByAskingForIt() {
        UUID ground = dryGroundCarryingWater();
        assertNotNull(ground, "the approved world must stand fresh water on at least one chunk of dry biome");
        UUID me = awakenFilthyAt(ground);

        var asked = actions.resolve("which way is the water");
        assertTrue(asked.perception().contains("standing at it"),
            () -> "a Chronicle at a spring must be told the water is underfoot: " + asked.perception());
        assertFalse(asked.perception().contains("see nothing of it"),
            () -> "and must never be told there is no water in sight while standing in it: " + asked.perception());

        var washed = actions.resolve("wash myself");
        assertEquals("SUCCEEDED", washed.outcome(),
            () -> "the same water the finder just named must be the water the wash uses: " + washed.perception());
        assertTrue(hygiene(me) > 5, () -> "and it must actually take the dirt off (hygiene " + hygiene(me) + ")");

        assertTrue(auditor.inspect().consistent(), () -> "the world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    /** Water on this ground is named where the filth is named, whatever the hour — it needs no daylight to find. */
    @Test
    void theFilthNamesTheWaterItCouldBeAnsweredWith() {
        UUID marsh = jdbc.queryForObject(
            "SELECT id FROM world_chunk WHERE biome='WETLAND' ORDER BY grid_y, grid_x LIMIT 1", UUID.class);
        assertNotNull(marsh, "the approved world must contain a wetland");
        awakenFilthyAt(marsh);

        var said = actions.resolve("check myself");
        assertTrue(said.perception().contains("filthy"),
            () -> "the cause must still be named: " + said.perception());
        assertTrue(said.perception().contains("washing in it"),
            () -> "and the remedy with it, which is the half that was missing: " + said.perception());
    }

    /** The next ground over, which is as far as anyone can see — and only in the light. */
    @Test
    void theFilthNamesTheWaterOnTheNextGroundOver() {
        UUID ground = waterlessGround(true);
        assertNotNull(ground, "the approved world must have dry ground with water one step off it");
        awakenFilthyAt(ground);

        var said = actions.resolve("check myself");
        assertTrue(said.perception().contains("no water on this ground"),
            () -> "it must say plainly that this ground has none: " + said.perception());
        assertTrue(said.perception().contains("lies") && said.perception().contains("wash, and be back"),
            () -> "and name which way the nearest is, and that it is close enough to use: " + said.perception());
    }

    /**
     * WATER ALREADY STOOD AT IS WATER THE CHRONICLE KNOWS OF.
     *
     * <p>Beyond sight, the only honest source is ground already walked, and {@code chronicle_chunk_visit} has
     * counted every arrival since the table existed. Not a map of the world — only water they have been to.
     */
    @Test
    void waterAlreadyStoodAtIsWaterTheChronicleKnowsOf() {
        UUID ground = waterlessGround(false);
        Assumptions.assumeTrue(ground != null, "this world has no ground with nothing in sight; the clause is proved by the next test");
        UUID me = awakenFilthyAt(ground);
        UUID pond = jdbc.queryForObject(
            "SELECT id FROM world_chunk WHERE biome='WETLAND' ORDER BY grid_y, grid_x LIMIT 1", UUID.class);
        jdbc.update("INSERT INTO chronicle_chunk_visit (chronicle_id, chunk_id, visit_count, last_visited_at) "
                  + " VALUES (?,?,2,?) ON CONFLICT (chronicle_id, chunk_id) DO UPDATE SET visit_count=2",
            me, pond, Timestamp.from(NOON));

        var said = actions.resolve("check myself");
        assertTrue(said.perception().contains("you have stood at"),
            () -> "water already walked to is water the Chronicle knows of: " + said.perception());
        assertTrue(said.perception().contains("know the way back"),
            () -> "and knowing the way back is what makes it an answer: " + said.perception());
    }

    /**
     * AND WHEN THERE IS GENUINELY NOTHING, IT SAYS SO.
     *
     * <p>"You know of no water" is an answer a player acts on. Silence is not, and silence is what the reading
     * gave for the whole of Chronicle 58's first evening.
     */
    @Test
    void withNoWaterKnownTheFilthStillSaysSomethingAPlayerCanActOn() {
        UUID ground = waterlessGround(false);
        Assumptions.assumeTrue(ground != null, "this world has no ground with no water within sight of it");
        UUID me = awakenFilthyAt(ground);
        jdbc.update("DELETE FROM chronicle_chunk_visit WHERE chronicle_id=?", me);
        beFilthy(me);

        var said = actions.resolve("check myself");
        assertTrue(said.perception().contains("worth looking for"),
            () -> "with nothing known the reading must still hand the player something to do: " + said.perception());
    }

    /** #911 covered the sea. The same wash must reach a spring, a pond and a stream — the ticket's third question. */
    @Test
    void aBodyWashesAtASpringAPondAndAStreamAndNotOnlyInTheSea() {
        for (String kind : new String[]{"%spring%", "%pond%", "%stream%"}) {
            UUID water = someChunkWith(kind);
            assertNotNull(water, "the approved world must place a site matching " + kind);
            UUID me = awakenFilthyAt(water);
            var washed = actions.resolve("wash myself");
            assertEquals("SUCCEEDED", washed.outcome(),
                () -> "a body standing at " + kind + " must be able to wash in it: " + washed.perception());
            assertTrue(hygiene(me) > 5,
                () -> "and the wash must tell on the body at " + kind + " (hygiene " + hygiene(me) + ")");
        }
    }

    /** The answer never arrives without its question: a body that is not filthy is told nothing about water. */
    @Test
    void aCleanBodyIsToldNothingAboutWashing() {
        UUID marsh = jdbc.queryForObject(
            "SELECT id FROM world_chunk WHERE biome='WETLAND' ORDER BY grid_y, grid_x LIMIT 1", UUID.class);
        UUID me = awakenFilthyAt(marsh);
        jdbc.update("UPDATE chronicle_physiology SET hygiene_level=95 WHERE chronicle_id=?", me);

        var said = actions.resolve("check myself");
        assertFalse(said.perception().contains("washing in it"),
            () -> "a clean body must not be offered a wash it does not need: " + said.perception());
    }
}
