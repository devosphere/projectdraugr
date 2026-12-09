package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.audit.PersistentStateAuditor;
import com.devosphere.draugr.chronicle.ChronicleService;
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

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The going of the ground (#77/#155, V335).
 *
 * <p>A journey used to cost eighteen minutes a chunk whatever it crossed: a meadow, a fen and a mountainside were
 * the same walk, and no laid way could ever make a route quicker because there was nothing to make quicker.
 *
 * <p>The same Chronicle walks the same three chunks twice, to the same named place, and the only thing that changes
 * between the two journeys is what the ground is made of. Every biome is put back afterwards, because the other
 * journeys in this suite share the world.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class TheGoingOfTheGroundIntegrationTest {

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
    @Autowired SimulationTickService ticks;
    @Autowired PersistentStateAuditor auditor;
    @Autowired JdbcTemplate jdbc;

    @Test
    void aMountainIsNotWalkedAsQuicklyAsAMeadow() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        UUID chronicle = summary.id();

        // A straight line of four chunks — where the Chronicle stands and three more due east — so the distance is
        // three and every chunk on the way is one this test controls.
        Map<String,Object> here = jdbc.queryForMap(
            "SELECT c.id, c.world_id, c.grid_x, c.grid_y FROM world_chunk c " +
            "WHERE EXISTS (SELECT 1 FROM world_chunk e WHERE e.world_id=c.world_id AND e.grid_y=c.grid_y AND e.grid_x=c.grid_x+3) " +
            "ORDER BY c.grid_y, c.grid_x LIMIT 1");
        UUID origin = (UUID) here.get("id");
        UUID world = (UUID) here.get("world_id");
        int x = (int) here.get("grid_x"), y = (int) here.get("grid_y");
        List<Map<String,Object>> line = jdbc.queryForList(
            "SELECT id, biome FROM world_chunk WHERE world_id=? AND grid_y=? AND grid_x BETWEEN ? AND ? ORDER BY grid_x",
            world, y, x, x + 3);
        assertEquals(4, line.size(), "the fixture needs four chunks in a row to walk along");
        UUID destination = (UUID) line.get(3).get("id");

        jdbc.update("INSERT INTO chronicle_named_location (chronicle_id,chunk_id,name,designated_at,memorized,last_visited_at) " +
            "VALUES (?,?,'Stonewell',?,TRUE,?) ON CONFLICT (chronicle_id,chunk_id,name) DO UPDATE " +
            "SET memorized=TRUE, last_visited_at=EXCLUDED.last_visited_at",
            chronicle, destination, Timestamp.from(ticks.current().simulatedAt()), Timestamp.from(ticks.current().simulatedAt()));

        try {
            long overMeadow = journey(chronicle, origin, destination, line, "GRASSLAND");
            long overMountain = journey(chronicle, origin, destination, line, "MOUNTAIN");

            assertTrue(overMountain > overMeadow,
                () -> "three chunks of mountain must take longer than three chunks of meadow — this is the defect: "
                    + "every kind of ground cost the same eighteen minutes (meadow " + overMeadow + " min, mountain "
                    + overMountain + " min)");
            // 3 x 15 and 3 x 40, with a floor of fifteen minutes on any journey. Asserted as bands rather than to
            // the minute, so tuning the table is not a test failure, but tight enough that a flat rate cannot pass.
            assertTrue(overMeadow <= 60, () -> "open grass must be quicker than the old flat rate allowed: " + overMeadow);
            assertTrue(overMountain >= 100, () -> "a mountainside must cost hours, not the flat rate: " + overMountain);
        } finally {
            for (Map<String,Object> chunk : line)
                jdbc.update("UPDATE world_chunk SET biome=? WHERE id=?", chunk.get("biome"), chunk.get("id"));
        }

        assertTrue(auditor.inspect().consistent(), () -> "the world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    /**
     * A laid way is quicker to walk (#77, V336) — and never quicker than open grass.
     *
     * <p>The same three chunks of woodland, walked twice: once as the wood is, and once with a path laid along it.
     * The labour of building a road is repaid every time anybody walks it, which is the only reason roads have ever
     * been built; until this, nothing a Chronicle laid could make any journey shorter.
     */
    @Test
    void aPathLaidAlongTheWayShortensIt() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        UUID chronicle = summary.id();

        Map<String,Object> here = jdbc.queryForMap(
            "SELECT c.id, c.world_id, c.grid_x, c.grid_y FROM world_chunk c " +
            "WHERE EXISTS (SELECT 1 FROM world_chunk e WHERE e.world_id=c.world_id AND e.grid_y=c.grid_y AND e.grid_x=c.grid_x+3) " +
            "ORDER BY c.grid_y, c.grid_x LIMIT 1");
        UUID origin = (UUID) here.get("id");
        UUID world = (UUID) here.get("world_id");
        int x = (int) here.get("grid_x"), y = (int) here.get("grid_y");
        List<Map<String,Object>> line = jdbc.queryForList(
            "SELECT id, biome FROM world_chunk WHERE world_id=? AND grid_y=? AND grid_x BETWEEN ? AND ? ORDER BY grid_x",
            world, y, x, x + 3);
        assertEquals(4, line.size(), "the fixture needs four chunks in a row to walk along");
        UUID destination = (UUID) line.get(3).get("id");
        jdbc.update("INSERT INTO chronicle_named_location (chronicle_id,chunk_id,name,designated_at,memorized,last_visited_at) " +
            "VALUES (?,?,'Stonewell',?,TRUE,?) ON CONFLICT (chronicle_id,chunk_id,name) DO UPDATE " +
            "SET memorized=TRUE, last_visited_at=EXCLUDED.last_visited_at",
            chronicle, destination, Timestamp.from(ticks.current().simulatedAt()), Timestamp.from(ticks.current().simulatedAt()));

        List<UUID> paths = new java.util.ArrayList<>();
        try {
            long throughTheWood = journey(chronicle, origin, destination, line, "TEMPERATE_FOREST");

            for (Map<String,Object> chunk : line) paths.add(layPath((UUID) chunk.get("id")));
            long alongThePath = journey(chronicle, origin, destination, line, "TEMPERATE_FOREST");

            assertTrue(alongThePath < throughTheWood,
                () -> "a path laid along the way must shorten the journey, or the labour of laying it buys nothing "
                    + "(through the wood " + throughTheWood + " min, along the path " + alongThePath + " min)");

            // And the floor holds: the same path over open grass changes nothing, because a laid way makes hard
            // country walkable and never better than a meadow.
            long overMeadow = journey(chronicle, origin, destination, line, "GRASSLAND");
            for (UUID path : paths) jdbc.update("UPDATE construction_project SET integrity_percent=0 WHERE object_id=?", path);
            long overBareMeadow = journey(chronicle, origin, destination, line, "GRASSLAND");
            assertEquals(overBareMeadow, overMeadow,
                "open grass is already as quick as walking gets: a path over it must change nothing");
        } finally {
            // Take the paths up rather than deleting them. A completed construction writes its own history, and
            // `object_transition` holds a foreign key to the object — history in this world is immutable, so a
            // fixture must clean up the way the world does: the way is dismantled, and the record that it once
            // stood remains. (CI caught the delete. The constraint was right and the fixture was wrong.)
            for (UUID path : paths)
                jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=?, " +
                    "destroyed_location_id=current_location_id, destroyed_cause='DISMANTLED', current_location_id=NULL " +
                    "WHERE id=?", Timestamp.from(ticks.current().simulatedAt()), path);
            for (Map<String,Object> chunk : line)
                jdbc.update("UPDATE world_chunk SET biome=? WHERE id=?", chunk.get("biome"), chunk.get("id"));
        }

        assertTrue(auditor.inspect().consistent(), () -> "the world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    /**
     * The causeway is worth walking as well as worth crossing (#77, V337).
     *
     * <p>V333 gave it its first effect — a laden walker gets over soft ground that would otherwise turn them back.
     * That is a question about whether you can go at all. This is the other one: a fen is a wade, and a pegged
     * timber way through it is not. A Chronicle who could always have crossed the bog unladen still lost the day to
     * it, and building the road bought them nothing at all.
     *
     * <p>Both effects are asserted together, because the risk with a second effect is that it quietly replaces the
     * first: the crossing must still be the causeway's, and the pace must be new.
     */
    @Test
    void aCausewayIsWorthWalkingAsWellAsWorthCrossing() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        UUID chronicle = summary.id();
        // Two fen wades back to back are survivable in June and fatal in December ("the cold takes the last of you"),
        // and the shared clock follows the real calendar. This test measures pace, not exposure: pin June noon.
        jdbc.update("UPDATE simulation_clock SET simulated_at=?", Timestamp.from(Instant.parse("2026-06-18T12:00:00Z")));
        // Unladen enough that the fen never refuses the journey outright (#626): this is about the pace of the
        // crossing, and a Chronicle turned back at the water would be testing the load rule instead.
        jdbc.update("UPDATE chronicle_carry_capacity SET sustained_mass_grams=100000000, direct_bulk_ml=100000000, " +
            "maximum_single_lift_grams=100000000 WHERE chronicle_id=?", chronicle);

        Map<String,Object> here = jdbc.queryForMap(
            "SELECT c.id, c.world_id, c.grid_x, c.grid_y FROM world_chunk c " +
            "WHERE EXISTS (SELECT 1 FROM world_chunk e WHERE e.world_id=c.world_id AND e.grid_y=c.grid_y AND e.grid_x=c.grid_x+3) " +
            "ORDER BY c.grid_y, c.grid_x LIMIT 1");
        UUID origin = (UUID) here.get("id");
        List<Map<String,Object>> line = jdbc.queryForList(
            "SELECT id, biome FROM world_chunk WHERE world_id=? AND grid_y=? AND grid_x BETWEEN ? AND ? ORDER BY grid_x",
            here.get("world_id"), here.get("grid_y"), here.get("grid_x"), (int) here.get("grid_x") + 3);
        assertEquals(4, line.size(), "the fixture needs four chunks in a row to walk along");
        UUID destination = (UUID) line.get(3).get("id");
        jdbc.update("INSERT INTO chronicle_named_location (chronicle_id,chunk_id,name,designated_at,memorized,last_visited_at) " +
            "VALUES (?,?,'Stonewell',?,TRUE,?) ON CONFLICT (chronicle_id,chunk_id,name) DO UPDATE " +
            "SET memorized=TRUE, last_visited_at=EXCLUDED.last_visited_at",
            chronicle, destination, Timestamp.from(ticks.current().simulatedAt()), Timestamp.from(ticks.current().simulatedAt()));

        List<UUID> ways = new java.util.ArrayList<>();
        try {
            for (Map<String,Object> chunk : line)
                jdbc.update("DELETE FROM ecology_site WHERE chunk_id=? AND site_kind ILIKE '%ford%'", chunk.get("id"));
            long throughTheFen = journey(chronicle, origin, destination, line, "WETLAND");

            for (Map<String,Object> chunk : line) ways.add(layCauseway((UUID) chunk.get("id")));
            long overTheCauseway = journey(chronicle, origin, destination, line, "WETLAND");

            assertTrue(overTheCauseway < throughTheFen,
                () -> "a causeway through a fen must be quicker to walk than the fen, or its whole second worth is "
                    + "missing (fen " + throughTheFen + " min, causeway " + overTheCauseway + " min)");
            // 3 x 36 against 3 x (36 - 14). Bands, so tuning either number is not a failure, but far enough apart
            // that an un-eased causeway cannot pass.
            assertTrue(throughTheFen >= 95, () -> "a fen is a wade and must cost like one: " + throughTheFen);
            assertTrue(overTheCauseway <= 80, () -> "over a laid way it must not still cost a wade: " + overTheCauseway);
            assertTrue(overTheCauseway >= 45,
                () -> "and never quicker than open grass — a plank road over peat is not a meadow: " + overTheCauseway);
        } finally {
            for (UUID way : ways)
                jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=?, " +
                    "destroyed_location_id=current_location_id, destroyed_cause='DISMANTLED', current_location_id=NULL " +
                    "WHERE id=?", Timestamp.from(ticks.current().simulatedAt()), way);
            for (Map<String,Object> chunk : line)
                jdbc.update("UPDATE world_chunk SET biome=? WHERE id=?", chunk.get("biome"), chunk.get("id"));
        }

        assertTrue(auditor.inspect().consistent(), () -> "the world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    /** A sound fen causeway standing on this ground. */
    private UUID layCauseway(UUID chunk) {
        UUID way = UUID.randomUUID();
        Timestamp at = Timestamp.from(ticks.current().simulatedAt());
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,lifecycle_state,current_location_id) " +
            "VALUES (?,'CONSTRUCTION','Fen causeway','ACTIVE',?)", way, chunk);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,integrity_percent,last_structural_update) " +
            "VALUES (?,'FEN_CAUSEWAY','COMPLETED',100,?,90,?)", way, at, at);
        return way;
    }

    /** A sound laid path standing on this ground. */
    private UUID layPath(UUID chunk) {
        UUID path = UUID.randomUUID();
        Timestamp at = Timestamp.from(ticks.current().simulatedAt());
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,lifecycle_state,current_location_id) " +
            "VALUES (?,'CONSTRUCTION','Laid path','ACTIVE',?)", path, chunk);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,integrity_percent,last_structural_update) " +
            "VALUES (?,'LAID_PATH','COMPLETED',100,?,90,?)", path, at, at);
        return path;
    }

    /** Lay the whole line down as one kind of country, walk it, and answer how many simulated minutes it took. */
    private long journey(UUID chronicle, UUID origin, UUID destination, List<Map<String,Object>> line, String biome) {
        for (Map<String,Object> chunk : line) jdbc.update("UPDATE world_chunk SET biome=? WHERE id=?", biome, chunk.get("id"));
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", origin, chronicle);
        // Rested before every leg (#1042): a spent body now walks slower (TravelPace), and the fen wade before
        // the causeway leg can leave the shared Chronicle tired enough to bite. This test measures the GROUND,
        // so each journey starts from the same full strength and differs only in what it crosses.
        jdbc.update("UPDATE chronicle_physiology SET energy_level=100, last_metabolic_update=" +
            "(SELECT simulated_at FROM simulation_clock ORDER BY id LIMIT 1) WHERE chronicle_id=?", chronicle);

        Instant before = ticks.current().simulatedAt();
        var travelled = actions.resolve("travel to Stonewell");
        assertEquals("SUCCEEDED", travelled.outcome(), () -> "the journey must be made: " + travelled.perception());
        assertEquals(destination, jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle),
            "and it must end where it was aimed");
        return Duration.between(before, ticks.current().simulatedAt()).toMinutes();
    }
}
