package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.world.TravelPace;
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
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A load slows the walk, and the journey says how far it was (#1042, requirements 3 and 6) — real PostgreSQL.
 *
 * <p>#1103 closed requirement 4 by making the clock and the charge read one span for one journey. What neither
 * read was the body: {@code applyLabor} has scaled energy by the load since #77, and the clock never asked, so
 * forty kilos across a fen arrived at the same minute as empty hands and paid double for it.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class ALoadSlowsTheWalkIntegrationTest {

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
    @Autowired JdbcTemplate jdbc;

    private UUID me;

    private void aLivingChronicle() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        assertNotNull(chronicles.active() != null ? chronicles.active() : chronicles.awaken(), "a Chronicle is needed");
        me = jdbc.queryForObject("SELECT id FROM chronicle WHERE life_state='LIVING' LIMIT 1", UUID.class);
        // THE CATCH-UP DWARFS EVERYTHING IF IT IS NOT PAID FIRST (#1103's own lesson, written into that
        // ticket's fixtures). A stale last_metabolic_update makes the next action's physiology swamp the step
        // being measured. Brought up to the clock before anything is measured.
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=" +
                    "(SELECT simulated_at FROM simulation_clock ORDER BY id LIMIT 1) WHERE chronicle_id=?", me);
    }

    private Instant now() {
        return jdbc.queryForObject("SELECT simulated_at FROM simulation_clock ORDER BY id LIMIT 1",
            java.sql.Timestamp.class).toInstant();
    }

    /**
     * BY DAYLIGHT, because the shared clock is seeded from the real wall clock.
     *
     * <p>whichWay refuses in the dark -- "you would be going on memory and guesswork" -- and rightly: the
     * shape of the country beyond this ground is a thing you see. So a test that asks it a question fails by
     * the HOUR THE SUITE IS RUN unless the clock is pinned, which is this project's standing clock trap.
     *
     * <p><b>AND THE PIN ITSELF HAS A TIMEZONE FACE, which cost the second run.</b> isDark reads the hour in
     * UTC. simulated_at is a timestamptz, and date_trunc('day', ...) on a timestamptz truncates in the
     * CONNECTION's timezone -- the JVM's, not the server's. On this machine that is UTC+8, so a plain
     * date_trunc + 12 hours pinned the clock to 04:00Z and the test went on being refused for darkness while
     * the fixture believed it had set noon. Pinned in UTC explicitly, the zone isDark actually reads.
     */
    private void atMidday() {
        jdbc.update("UPDATE simulation_clock SET simulated_at = " +
                    "(date_trunc('day', simulated_at AT TIME ZONE 'UTC') + interval '12 hours') AT TIME ZONE 'UTC'");
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=" +
                    "(SELECT simulated_at FROM simulation_clock ORDER BY id LIMIT 1) WHERE chronicle_id=?", me);
    }

    /** Put the body at a known strength, since the walk now reads it. */
    private void strengthOf(int energy) {
        jdbc.update("UPDATE chronicle_physiology SET energy_level=? WHERE chronicle_id=?", energy, me);
    }

    /** Everything carried put aside, so the ladenness is the fixture's and not the world's. */
    private void emptyHanded() {
        jdbc.update("UPDATE world_object SET current_owner_id=NULL, current_location_id=" +
                    "(SELECT current_location_id FROM world_object WHERE id=?) " +
                    " WHERE current_owner_id=? AND object_type='ITEM'", me, me);
        jdbc.update("DELETE FROM item_containment WHERE container_id IN " +
                    "(SELECT id FROM world_object WHERE current_owner_id=?)", me);
    }

    private double ladennessNow() {
        var load = items.currentLoad(me);
        return TravelPace.ladenness(load.massGrams(), load.sustainedMassCapacityGrams());
    }

    /** Load the Chronicle up with field stones until they are at least this laden. Returns what was reached. */
    private double ladenTo(double wanted) {
        for (int tries = 0; tries < 200 && ladennessNow() < wanted; tries++)
            items.createCarriedItem(me, "field_stone", "Field stone", now(), "GATHERED");
        return ladennessNow();
    }

    /**
     * The minutes the action itself was charged, read off the result rather than diffed off the clock.
     *
     * <p>ActionResult.durationMinutes is the span the dispatcher computed and advanced the clock by, which is
     * the figure under test. Diffing the clock would measure the same thing with a catch-up tick's worth of
     * noise in it.
     */
    private int minutesSpentOn(String say) {
        return actions.resolve(say).durationMinutes();
    }

    /**
     * THE DEFECT, THROUGH THE WHOLE STACK: the same step, empty-handed and under a pack.
     *
     * <p>Requirement 3 asks that time be calculated from carried mass among the rest. It was not. The step is
     * resolved twice over the same ground — the Chronicle is put back where it started between the two, so the
     * country is identical and the only thing that changed is the back.
     */
    @Test
    void theSameStepTakesLongerUnderAPack() {
        aLivingChronicle();
        emptyHanded();
        strengthOf(100);

        UUID from = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        String bearing = aBearingThatLeads(from);
        Assumptions.assumeTrue(bearing != null, "a step off this chunk is needed");

        int empty = minutesSpentOn("move " + bearing);
        putMeBack(from);

        double laden = ladenTo(0.9);
        Assumptions.assumeTrue(laden >= 0.5, "a real load is needed; reached " + laden);
        int loaded = minutesSpentOn("move " + bearing);

        assertTrue(loaded > empty,
            "the same kilometre took " + loaded + " minutes laden and " + empty + " empty-handed — "
            + "the load must reach the clock, not only the energy");
        // And by about the figure the arithmetic says, not by some other amount a second model invented.
        assertEquals(TravelPace.minutesFor(empty, laden, 100), loaded, 2,
            "the stack must agree with TravelPace, which is the only reader of this question");
        emptyHanded();
    }

    /**
     * AND THE SAME JOURNEY, which is the other way of asking for it. #1103's requirement was that the two
     * agree; they must go on agreeing now that the body is read, or the segmentation exploit comes back under
     * a pack.
     */
    @Test
    void travellingUnderAPackIsSlowerTooAndByTheSameRule() {
        aLivingChronicle();
        emptyHanded();
        strengthOf(100);
        UUID home = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);

        // A NAMED, LOCATABLE DESTINATION, so this measures TRAVEL and not another MOVE. The first cut of this
        // test resolved "move <bearing>" twice while claiming to test travelling -- caught by deliberately
        // removing the pace from the TRAVEL branch and finding that NOTHING failed. A guard that cannot fail
        // is a guard that lies, and this one was lying about which code path it covered.
        jdbc.update("INSERT INTO chronicle_named_location (chronicle_id,chunk_id,name,designated_at,memorized,last_visited_at) " +
            "VALUES (?,?,'Stonewell',?,TRUE,?) ON CONFLICT (chronicle_id,chunk_id,name) DO UPDATE " +
            "SET memorized=TRUE, last_visited_at=EXCLUDED.last_visited_at",
            me, home, java.sql.Timestamp.from(now()), java.sql.Timestamp.from(now()));

        String bearing = aBearingThatLeads(home);
        Assumptions.assumeTrue(bearing != null, "a step off this chunk is needed");
        actions.resolve("move " + bearing);
        UUID away = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        Assumptions.assumeTrue(!away.equals(home), "the step must have moved the Chronicle");
        putMeBack(away);

        var emptyRun = actions.resolve("travel to Stonewell");
        Assumptions.assumeTrue("TRAVEL".equals(emptyRun.intent()) && "SUCCEEDED".equals(emptyRun.outcome()),
            "the journey must have run: " + emptyRun.intent() + " / " + emptyRun.perception());
        int emptyJourney = emptyRun.durationMinutes();

        // Back to where the journey started, and now under a pack.
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", away, me);
        putMeBack(away);
        double laden = ladenTo(0.9);
        Assumptions.assumeTrue(laden >= 0.5, "a real load is needed; reached " + laden);

        var ladenRun = actions.resolve("travel to Stonewell");
        Assumptions.assumeTrue("TRAVEL".equals(ladenRun.intent()) && "SUCCEEDED".equals(ladenRun.outcome()),
            "the laden journey must have run too: " + ladenRun.perception());
        int ladenJourney = ladenRun.durationMinutes();

        assertTrue(ladenJourney > emptyJourney,
            "the same journey took " + ladenJourney + " minutes laden and " + emptyJourney + " empty-handed");
        assertEquals(TravelPace.minutesFor(emptyJourney, laden, 100), ladenJourney, 2,
            "and by TravelPace's figure, not a second model's — this is the half #1103 made agree");
        emptyHanded();
    }


    /**
     * THE JOURNEY SAYS HOW FAR IT WAS AND HOW LONG IT TOOK (requirement 6).
     *
     * <p>Before this, a Chronicle who had just lost hours to a long wade was told only what the country was
     * like. The scale — one tile, one kilometre — had been stated in the code since the going was unified and
     * never once said to the player.
     */
    @Test
    void theJourneyReportsTheDistanceAndTheTimeInWords() {
        aLivingChronicle();
        emptyHanded();
        strengthOf(100);
        UUID home = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);

        // A PLACE TRAVEL CAN FIND. planTravel wants a NAMED location that is also locatable -- on a map, or
        // marked and memorized, or a routine, or memorized and recently seen. "leave a cairn of stones here"
        // makes a marker and no NAME, so the first cut of this test was answered "you cannot call the way to
        // mind clearly enough to set out" and skipped itself. Named and memorized directly, which is the
        // fixture TheGoingOfTheGroundIntegrationTest already uses for the same reason.
        jdbc.update("INSERT INTO chronicle_named_location (chronicle_id,chunk_id,name,designated_at,memorized,last_visited_at) " +
            "VALUES (?,?,'Stonewell',?,TRUE,?) ON CONFLICT (chronicle_id,chunk_id,name) DO UPDATE " +
            "SET memorized=TRUE, last_visited_at=EXCLUDED.last_visited_at",
            me, home, java.sql.Timestamp.from(now()), java.sql.Timestamp.from(now()));

        String bearing = aBearingThatLeads(home);
        Assumptions.assumeTrue(bearing != null, "a step off this chunk is needed");
        actions.resolve("move " + bearing);

        String said = narrationOf(actions.resolve("travel to Stonewell"));
        assertNotNull(said);
        assertTrue(said.contains("come at last to the place you meant to reach"),
            "the journey must have run, or this test measures nothing: " + said);

        assertTrue(said.contains("It was "), "the distance must be reported: " + said);
        assertTrue(said.contains("kilometre"), "and in kilometres, which is what a tile is: " + said);
        assertTrue(said.contains("it took you "), "and the time with it: " + said);
        assertFalse(said.matches(".*\\b\\d+\\b.*"), "in words, never in figures: " + said);
        emptyHanded();
    }

    /**
     * AND IT NAMES THE PACK WHEN THE PACK IS WHAT DID IT, and says nothing when nothing did — because walking
     * is not a failure and a rested empty-handed step needs no excuse made for it.
     */
    @Test
    void theLoadIsNamedOnlyWhenItWasTheLoad() {
        aLivingChronicle();
        emptyHanded();
        strengthOf(100);
        UUID home = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        String bearing = aBearingThatLeads(home);
        Assumptions.assumeTrue(bearing != null, "a step off this chunk is needed");

        String unladen = narrationOf(actions.resolve("move " + bearing));
        assertNotNull(unladen);
        assertFalse(unladen.contains("What you were carrying told on you"), unladen);
        assertFalse(unladen.contains("pack was the whole journey"), unladen);
        putMeBack(home);

        double laden = ladenTo(0.9);
        Assumptions.assumeTrue(laden >= 0.85, "a heavy load is needed; reached " + laden);
        String loaded = narrationOf(actions.resolve("move " + bearing));
        assertNotNull(loaded);
        assertTrue(loaded.contains("pack was the whole journey"),
            "a nearly-full pack must be named: " + loaded);
        emptyHanded();
    }

    /**
     * "HOW FAR IS THE MARSH" IS ANSWERED WITH A DISTANCE (requirement 6).
     *
     * <p>It was answered with a bearing. The comment on that rule already recorded that the question had been
     * taken off MEASURE because MEASURE announced a reckoning and gave no figure — and then gave none itself.
     * "which way" still wants only the bearing, which is the half this must not break.
     */
    @Test
    void howFarIsAnsweredWithADistanceAndWhichWayIsNot() {
        aLivingChronicle();
        emptyHanded();
        strengthOf(100);
        atMidday();

        // A kind of ground that really does lie next door, so the question has an answer to give.
        UUID here = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        List<String> neighbours = jdbc.queryForList(
            "SELECT n.biome FROM world_chunk c JOIN world_chunk n ON n.world_id=c.world_id " +
            " AND abs(n.grid_x-c.grid_x)+abs(n.grid_y-c.grid_y)=1 WHERE c.id=?", String.class, here);
        Assumptions.assumeTrue(!neighbours.isEmpty(), "a neighbouring chunk is needed");

        // NOT THE GROUND UNDERFOOT. whichWay answers "you are standing on it" first, and rightly -- so the
        // first cut of this test asked for open ground while standing on grassland and skipped itself. The
        // ground asked for has to be a DIFFERENT kind from the one being stood on.
        String standingOn = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, here);
        String asked = null;
        for (String biome : neighbours) {
            if (biome.equals(standingOn)) continue;
            String word = switch (biome) {
                case "WETLAND" -> "marsh";
                case "TEMPERATE_FOREST" -> "forest";
                case "GRASSLAND" -> "open ground";
                case "MOUNTAIN" -> "mountain";
                case "HIGHLAND" -> "highland";
                case "COAST" -> "coast";
                case "RIVER_BANK" -> "river";
                default -> null;
            };
            if (word != null) { asked = word; break; }
        }
        // The canonical world's start is not guaranteed to border a nameable different ground, so move the
        // Chronicle to a chunk that does rather than skip: a test must own what it measures.
        if (asked == null) {
            var elsewhere = jdbc.queryForList(
                "SELECT c.id, n.biome FROM world_chunk c JOIN world_chunk n ON n.world_id=c.world_id " +
                "  AND abs(n.grid_x-c.grid_x)+abs(n.grid_y-c.grid_y)=1 AND n.biome <> c.biome " +
                " WHERE n.biome IN ('WETLAND','TEMPERATE_FOREST','GRASSLAND','MOUNTAIN','HIGHLAND','COAST','RIVER_BANK') " +
                " LIMIT 1");
            Assumptions.assumeTrue(!elsewhere.isEmpty(), "the world must hold two kinds of ground side by side");
            here = (UUID) elsewhere.get(0).get("id");
            jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", here, me);
            jdbc.update("UPDATE chronicle SET current_zone=NULL WHERE id=?", me);
            asked = switch ((String) elsewhere.get(0).get("biome")) {
                case "WETLAND" -> "marsh"; case "TEMPERATE_FOREST" -> "forest";
                case "GRASSLAND" -> "open ground"; case "MOUNTAIN" -> "mountain";
                case "HIGHLAND" -> "highland"; case "COAST" -> "coast"; default -> "river";
            };
        }


        String howFar = narrationOf(actions.resolve("how far is the " + asked));
        assertNotNull(howFar);
        assertTrue(howFar.contains(" lies "),
            "the ground was found next door, so it must be in sight: " + howFar);
        assertTrue(howFar.contains("a kilometre off"), "the distance its own words asked for: " + howFar);
        assertTrue(howFar.contains("to cross"), "and what crossing it costs: " + howFar);
        assertFalse(howFar.matches(".*\\b\\d+\\b.*"), "in words: " + howFar);

        String whichWay = narrationOf(actions.resolve("which way is the " + asked));
        assertNotNull(whichWay);
        assertTrue(whichWay.contains(" lies "), whichWay);
        assertFalse(whichWay.contains("a kilometre off"),
            "\"which way\" asked for a bearing and must still get only a bearing: " + whichWay);
        emptyHanded();
    }

    /**
     * LADENNESS IS ONE DEFINITION, held against the physiology that charges by it.
     *
     * <p>{@code applyLabor}'s private {@code loadFraction} now calls {@code TravelPace.ladenness} rather than
     * dividing the same two numbers again. <b>Be clear about what this test can and cannot hold:</b> it holds
     * that the live row produces the VALUE the walk is slowed by, over the real carry capacity the world
     * grants this body. It cannot catch someone re-duplicating the division, because a second copy would
     * compute the same answer until one of them was edited. What holds the single reader is that there is one
     * call site, and saying so plainly is better than a test whose name claims more than it proves.
     */
    @Test
    void theFigureThatSlowsYouIsTheFigureThatCostsYou() {
        aLivingChronicle();
        emptyHanded();
        double loaded = ladenTo(0.6);
        Assumptions.assumeTrue(loaded > 0, "a load is needed");

        var load = items.currentLoad(me);
        assertEquals(TravelPace.ladenness(load.massGrams(), load.sustainedMassCapacityGrams()), loaded, 1e-9);
        assertTrue(loaded > 0 && loaded <= 1.0, "bounded: " + loaded);
        // The capacity is the SUSTAINED one, so a carry pole, a pack frame or a beast on a travois all lighten
        // the walk they were made to lighten, without this class knowing any of them exist.
        assertTrue(load.sustainedMassCapacityGrams() > 0, "the world grants this body a capacity");
        emptyHanded();
    }

    // ---- fixture helpers -------------------------------------------------------------------------------

    /** A compass word whose next chunk exists, so the step is a step and not a refusal at the map's edge. */
    private String aBearingThatLeads(UUID from) {
        for (String[] way : new String[][]{{"north", "0", "-1"}, {"south", "0", "1"},
                                           {"east", "1", "0"}, {"west", "-1", "0"}}) {
            Integer found = jdbc.queryForObject(
                "SELECT count(*) FROM world_chunk c JOIN world_chunk n ON n.world_id=c.world_id " +
                " AND n.grid_x=c.grid_x+? AND n.grid_y=c.grid_y+? WHERE c.id=?",
                Integer.class, Integer.valueOf(way[1]), Integer.valueOf(way[2]), from);
            if (found != null && found > 0) return way[0];
        }
        return null;
    }

    private void putMeBack(UUID where) {
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", where, me);
        jdbc.update("UPDATE chronicle SET current_zone=NULL WHERE id=?", me);
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=" +
                    "(SELECT simulated_at FROM simulation_clock ORDER BY id LIMIT 1) WHERE chronicle_id=?", me);
    }

    private String narrationOf(ChronicleActionService.ActionResult result) {
        return result == null ? null : result.perception();
    }
}
