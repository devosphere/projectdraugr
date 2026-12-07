package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.ecology.WildlifeEncounterService;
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
 * #1026 (V501) — THE WEIR KEEPS WHAT IT CATCHES, AND LOOKING INTO IT IS NOT FISHING.
 *
 * <p>The last functional item on the ticket, and the one the playthrough actually complained about: a
 * Chronicle who had BUILT a fishing weir still had to perform an ordinary active FISH action to get anything
 * out of it — 45 minutes and six energy paid to a fence that is supposed to do the catching while they sleep.
 * The narration described infrastructure working unattended; the mechanics had a fishing rod with better odds.
 *
 * <p>V493 gave the placed traps a retained catch and said plainly that the weir needed the same on its own
 * table, because a weir is a {@code construction_project} and not a {@code placed_trap}. This proves that
 * table: the weir fills itself from elapsed time, a look reports it without changing it, repeated looking
 * neither conjures a fish nor prevents one, emptying takes the recorded catch exactly once, and deliberate
 * active fishing survives as the distinct choice item 6 asks for.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class TheWeirKeepsWhatItCatchesIntegrationTest {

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
    @Autowired WildlifeEncounterService wildlife;
    @Autowired ChronicleActionService actions;
    @Autowired JdbcTemplate jdbc;

    /** June midday, pinned: the shared clock is seeded from the real now() and every span here is reckoned from it. */
    private static final Instant NOON = Instant.parse("2031-06-10T12:00:00Z");

    private UUID awaken() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary s = chronicles.awaken();
        assertNotNull(s, "awakening must produce a living Chronicle");
        jdbc.update("UPDATE simulation_clock SET simulated_at=?", Timestamp.from(NOON));
        return s.id();
    }

    /**
     * A sound weir standing in stocked water for the given span, with the Chronicle beside it.
     *
     * <p>THIS TEST OWNS ITS GROUND, and the trap half of #1026 is why. Its sibling learned the hard way that
     * an unsprung row another class left in the same chunk is what the look and the harvest find FIRST — that
     * is how an emptying once took a vulture another test had caught. So every other weir and every standing
     * set on this ground is retired before the one under test is raised, and the routing precedence below is
     * then measured deliberately rather than inherited by accident.
     */
    private UUID aWeirStandingFor(UUID chronicle, int hoursAgo) {
        UUID chunk = jdbc.queryForObject(
            "SELECT id FROM world_chunk WHERE biome='RIVER_BANK' ORDER BY grid_y, grid_x LIMIT 1", UUID.class);
        assertNotNull(chunk, "the approved world must contain a river bank for a weir to stand in");
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", chunk, chronicle);

        // Other weirs on this ground, with their rows, so weirHere cannot pick one of them.
        jdbc.update("DELETE FROM weir_catch WHERE construction_id IN (SELECT cp.object_id FROM construction_project cp "
                  + " JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind='FISHING_WEIR')", chunk);
        jdbc.update("DELETE FROM weir_state WHERE construction_id IN (SELECT cp.object_id FROM construction_project cp "
                  + " JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind='FISHING_WEIR')", chunk);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), "
                  + " destroyed_location_id=current_location_id, destroyed_cause='TEST_TEARDOWN', current_location_id=NULL "
                  + "WHERE current_location_id=? AND id IN (SELECT object_id FROM construction_project WHERE project_kind='FISHING_WEIR')", chunk);
        // And any standing set, because a placed trap is answered before the weir and would mask it.
        noSetStandsHere(chunk);

        UUID weir = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,lifecycle_state,current_location_id) "
                  + " VALUES (?,'CONSTRUCTION','Fishing weir','ACTIVE',?)", weir, chunk);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,integrity_percent) "
                  + " VALUES (?,'FISHING_WEIR','COMPLETED',100,?,100)", weir, Timestamp.from(NOON.minusSeconds(hoursAgo * 3600L)));
        return weir;
    }

    private void noSetStandsHere(UUID chunk) {
        jdbc.update("UPDATE placed_trap SET sprung=true, holding_species=NULL, held_since=NULL WHERE chunk_id=? AND NOT sprung", chunk);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), "
                  + " destroyed_location_id=current_location_id, destroyed_cause='TEST_TEARDOWN', current_location_id=NULL "
                  + "WHERE current_location_id=? AND object_type='TRAP'", chunk);
    }

    private int held(UUID weir) {
        return jdbc.queryForObject("SELECT count(*) FROM weir_catch WHERE construction_id=?", Integer.class, weir);
    }

    /** The suite shares one Chronicle and other classes feed it, so carried fish is only ever read as a DELTA. */
    private int carriedFish(UUID chronicle) {
        return jdbc.queryForObject(
            "SELECT count(*) FROM world_object w JOIN item_instance i ON i.object_id=w.id "
          + " WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND i.item_key='raw_fish'", Integer.class, chronicle);
    }

    /** A weir left standing gathers fish from the time it stood, and an empty one says so plainly. */
    @Test
    void aWeirLeftStandingFillsItselfFromTheTimeItStood() {
        UUID me = awaken();

        UUID fresh = aWeirStandingFor(me, 0);
        var tooSoon = wildlife.lookIntoTheWeir(jdbc.queryForObject(
            "SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me), NOON);
        assertNotNull(tooSoon, "a weir stands here, so the look must answer about it");
        assertEquals(0, held(fresh), () -> "a weir finished this minute has caught nothing: " + tooSoon.narration());
        assertTrue(tooSoon.narration().contains("nothing in the throat"),
            () -> "and must say so rather than report a catch: " + tooSoon.narration());

        // THIRTEEN HOURS IS TWO FISH AND AN HOUR LEFT OVER, at one fish per six hours. The remainder matters:
        // it is what makes repeated looking harmless in the test below.
        UUID stood = aWeirStandingFor(me, 13);
        var looked = wildlife.lookIntoTheWeir(jdbc.queryForObject(
            "SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me), NOON);
        assertEquals(2, held(stood), () -> "thirteen hours at six hours a fish is two fish: " + looked.narration());
        assertTrue(looked.narration().contains("holding"),
            () -> "and the look must name what is in it: " + looked.narration());
    }

    /**
     * LOOKING TWICE SEES THE SAME FISH, which is the acceptance criterion #1026 states most plainly:
     * "repeated empty checks do not generate independent immediate catch rolls".
     *
     * <p>Both directions are asserted, because the obvious fix breaks the other one. Advancing the mark to
     * the moment of looking would stop a tenth look conjuring a tenth fish and ALSO stop a patient Chronicle
     * ever catching anything, which is the same exploit wearing the other face.
     */
    @Test
    void lookingIntoTheWeirAgainAndAgainNeitherConjuresAFishNorPreventsOne() {
        UUID me = awaken();
        UUID weir = aWeirStandingFor(me, 7);
        UUID chunk = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);

        wildlife.lookIntoTheWeir(chunk, NOON);
        int afterTheFirstLook = held(weir);
        assertEquals(1, afterTheFirstLook, "seven hours is one fish");
        java.util.List<String> firstSight = jdbc.queryForList(
            "SELECT species_key FROM weir_catch WHERE construction_id=? ORDER BY held_since, id", String.class, weir);

        for (int i = 0; i < 5; i++) wildlife.lookIntoTheWeir(chunk, NOON);
        assertEquals(afterTheFirstLook, held(weir), "five more looks in the same hour must not add a fish");
        assertEquals(firstSight, jdbc.queryForList(
                "SELECT species_key FROM weir_catch WHERE construction_id=? ORDER BY held_since, id", String.class, weir),
            "nor change WHAT is in it: what swam in is a fact about the weir, not about the looking");

        // AND THE STANDING TIME WAS NOT RESET BY ANY OF THAT. Six hours on from the first look, the second
        // fish is due — which it would never be if looking had moved the mark to the present.
        wildlife.lookIntoTheWeir(chunk, NOON.plusSeconds(6 * 3600L));
        assertEquals(2, held(weir),
            "six hours after the first fish the second is due: looking must not have reset the weir's clock");
    }

    /** A throat holds only so many, and a full weir says so — the capacity #1026 asks to be accounted for. */
    @Test
    void theWeirHoldsOnlySoManyAndSaysWhenItIsFull() {
        UUID me = awaken();
        UUID weir = aWeirStandingFor(me, 240);
        UUID chunk = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);

        var looked = wildlife.lookIntoTheWeir(chunk, NOON);
        assertEquals(WildlifeEncounterService.WEIR_HOLDS, held(weir),
            () -> "ten days of standing fills the throat and no more: " + looked.narration());
        assertTrue(looked.narration().contains("no more until it is emptied"),
            () -> "and a full weir must say that what comes now goes through: " + looked.narration());
    }

    /** Emptying takes what was recorded, once, and the fence stands to fill again. */
    @Test
    void emptyingTheWeirTakesTheCatchAndOnlyOnce() {
        UUID me = awaken();
        UUID weir = aWeirStandingFor(me, 13);
        UUID chunk = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);

        wildlife.lookIntoTheWeir(chunk, NOON);
        int waiting = held(weir);
        assertTrue(waiting > 0, "the weir must be holding something for this to measure anything");

        // WHAT A HELD FISH YIELDS IS THE CATALOGUE'S WORD, not a fixed one: a catfish's drops are "raw_fish,
        // one or two", so the pack gains at least one per fish held and at most what the drops allow, and
        // never the drops PLUS another, which is the double count this once shipped with.
        int most = jdbc.queryForObject(
            "SELECT COALESCE(SUM(GREATEST(1, COALESCE((SELECT SUM(d.yield_max) FROM wildlife_drop d "
          + "  WHERE d.species_key=c.species_key AND d.item_key='raw_fish' AND in_season(d.available_months)),0))),0)::int "
          + "FROM weir_catch c WHERE c.construction_id=?", Integer.class, weir);

        int before = carriedFish(me);
        var emptied = wildlife.emptyTheWeir(me, chunk, NOON);
        assertEquals("SUCCEEDED", emptied.outcome(), () -> "the catch is there to be taken: " + emptied.narration());
        int gained = carriedFish(me) - before;
        assertTrue(gained >= waiting,
            () -> "every fish the weir held must come away in the pack (" + gained + " for " + waiting + "): " + emptied.narration());
        assertTrue(gained <= most,
            () -> "and no fish may be counted twice (" + gained + ", the catalogue allows " + most + "): " + emptied.narration());
        assertEquals(0, held(weir), "and the throat is clear afterwards");

        // IDEMPOTENT, which the acceptance criteria ask for by name: a catch is a ROW, and the row is gone.
        var again = wildlife.emptyTheWeir(me, chunk, NOON);
        assertEquals("FAILED", again.outcome(), () -> "there is nothing left to take: " + again.narration());
        assertEquals(before + gained, carriedFish(me), "and a retry must not produce a second catch");

        // THE WEIR IS NOT SPENT. A trap is built from materials and giving up its catch ends it; a weir is a
        // fence across a channel and emptying it is a morning's errand.
        assertEquals("ACTIVE", jdbc.queryForObject(
            "SELECT lifecycle_state FROM world_object WHERE id=?", String.class, weir),
            "emptying a weir must not destroy it");
    }

    /** A set of your own on the same ground is what "check the trap" means; the weir answers when none is. */
    @Test
    void aStandingSetBesideTheWeirIsAnsweredBeforeIt() {
        UUID me = awaken();
        UUID weir = aWeirStandingFor(me, 13);
        UUID chunk = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);

        UUID snare = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'TRAP','SNARE',?)", snare, chunk);
        jdbc.update("INSERT INTO placed_trap (object_id,chunk_id,trap_kind,set_at,sprung,set_by) VALUES (?,?,'SNARE',?,FALSE,?)",
            snare, chunk, Timestamp.from(NOON.minusSeconds(4 * 3600L)), me);

        var said = actions.resolve("check the trap");
        assertEquals("CHECK_TRAP", said.intent(), () -> "still a check: " + said.perception());
        assertFalse(said.perception().contains("weir"),
            () -> "a Chronicle who set a snare this morning and says 'check the trap' means the snare: " + said.perception());
        assertEquals(0, held(weir), "and the weir must not have been resolved by an act that was not about it");
    }

    /**
     * DELIBERATE ACTIVE FISHING SURVIVES (#1026 item 6), and is a different thing from the weir's own catch.
     *
     * <p>The two must not be one system wearing two names: fishing at a weir is a Chronicle standing in the
     * water working, and what the weir has gathered against its throat is there whether they do or not.
     */
    @Test
    void fishingAtTheWeirIsStillItsOwnChoiceAndLeavesTheHeldCatchAlone() {
        UUID me = awaken();
        UUID weir = aWeirStandingFor(me, 13);
        UUID chunk = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);

        wildlife.lookIntoTheWeir(chunk, NOON);
        int waiting = held(weir);
        assertTrue(waiting > 0, "the weir must be holding something for this to measure anything");

        var fished = actions.resolve("fish at the weir");
        assertEquals("FISH", fished.intent(),
            () -> "deliberate fishing beside a weir is still fishing, not an inspection: " + fished.perception());
        assertEquals(waiting, held(weir),
            () -> "and an active fishing attempt must not take what the weir was holding: " + fished.perception());
    }
}
