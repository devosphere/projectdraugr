package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A WATER READ FOR A TRAP IS NOT A TRAP CHECKED, AND IS NOT FISHED (#1160), through the player's own words.
 *
 * <p>Chronicle 60 at a spring outflow, choosing a site before spending materials:
 * {@code inspect the spring outflow for fish and a shallow flowing channel where a fish trap could be set} was
 * CHECK_TRAP, "There is nothing of yours standing here to check, and nothing of yours standing anywhere else
 * either." Without the trap clause the same sentence was FISH, and fished. Held here: it is read, from what the
 * world records about this water; nothing is fished, set, checked or taken; it costs a reading's few minutes and
 * not fishing's three quarters of an hour; a trap is called the Chronicle's only when one of theirs stands there;
 * and water that holds no fish is said to hold none. Skips without Docker.
 */
@SpringBootTest
class AWaterReadForATrapIsNotFishedIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    private static final String LIVE =
        "inspect the spring outflow for fish and a shallow flowing channel where a fish trap could be set";

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired JdbcTemplate jdbc;

    private UUID me, chunk;
    private String biomeBefore;

    @BeforeEach
    void atTheWater() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary s = chronicles.awaken();
        assertNotNull(s, "awakening must produce a living Chronicle");
        me = s.id();
        chunk = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        biomeBefore = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, chunk);
        jdbc.update("UPDATE world_chunk SET biome='RIVER_BANK' WHERE id=?", chunk);
        jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", Timestamp.from(Instant.parse("2031-06-10T12:00:00Z")));
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=(SELECT simulated_at FROM simulation_clock WHERE id=1), " +
            "hours_without_food=0, hours_without_water=0, sleep_debt_hours=0 WHERE chronicle_id=?", me);
        noTrapsHere();
    }

    /** The suite shares one world: give the ground back as it was, with no set of this class left standing on it. */
    @AfterEach
    void putTheGroundBack() {
        noTrapsHere();
        if (biomeBefore != null) jdbc.update("UPDATE world_chunk SET biome=? WHERE id=?", biomeBefore, chunk);
    }

    private void noTrapsHere() {
        jdbc.update("UPDATE placed_trap SET sprung=true, holding_species=NULL, held_since=NULL WHERE chunk_id=? AND NOT sprung", chunk);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), destroyed_location_id=current_location_id, " +
            "destroyed_cause='TEST_TEARDOWN', current_location_id=NULL WHERE current_location_id=? AND object_type='TRAP'", chunk);
    }

    private int count(String sql, Object... args) { return jdbc.queryForObject(sql, Integer.class, args); }

    private Instant clock() { return jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1", Timestamp.class).toInstant(); }

    @Test
    void theLiveSentenceReadsTheWaterAndTouchesNothing() {
        String fish = jdbc.queryForObject("SELECT replace(species_key,'_',' ') FROM wildlife_species WHERE movement_class='AQUATIC' " +
            "AND biome_affinity ILIKE '%RIVER_BANK%' ORDER BY species_key LIMIT 1", String.class);
        assertNotNull(fish, "a river bank must hold some fish, or this test says nothing");
        int attempts = count("SELECT count(*) FROM fishing_attempt WHERE chronicle_id=?", me);
        int sets = count("SELECT count(*) FROM placed_trap WHERE chunk_id=?", chunk);
        int carried = count("SELECT count(*) FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE'", me);
        Instant before = clock();

        ChronicleActionService.ActionResult r = actions.resolve(LIVE);
        assertEquals("JUDGE_FISHING_WATER", r.intent(), r::perception);
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertFalse(r.perception().contains("nothing of yours standing"), () -> "no trap was claimed: " + r.perception());
        assertTrue(r.perception().contains("This water holds") && r.perception().contains(fish),
            () -> "what the water holds is read from the world: " + r.perception());
        assertTrue(r.perception().contains("You have nothing set in it."), r::perception);

        assertEquals(attempts, count("SELECT count(*) FROM fishing_attempt WHERE chronicle_id=?", me), "nothing was fished");
        assertEquals(sets, count("SELECT count(*) FROM placed_trap WHERE chunk_id=?", chunk), "nothing was set or checked");
        assertEquals(carried, count("SELECT count(*) FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE'", me),
            "nothing was taken");
        long minutes = Duration.between(before, clock()).toMinutes();
        assertTrue(minutes >= 5 && minutes < 45, "a reading's few minutes, not fishing's 45: took " + minutes);
    }

    @Test
    void theInspectionWithoutTheTrapIsReadToo() {
        int attempts = count("SELECT count(*) FROM fishing_attempt WHERE chronicle_id=?", me);
        ChronicleActionService.ActionResult r = actions.resolve("inspect the spring outflow for fish");
        assertEquals("JUDGE_FISHING_WATER", r.intent(), () -> "an inspection is not fishing (#1026): " + r.perception());
        assertEquals(attempts, count("SELECT count(*) FROM fishing_attempt WHERE chronicle_id=?", me), "nothing was fished");
    }

    @Test
    void aTrapOfYoursStandingThereIsNamedAndAGenuineCheckStillChecks() {
        UUID trap = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'TRAP','Fish trap',?)", trap, chunk);
        jdbc.update("INSERT INTO placed_trap (object_id,chunk_id,trap_kind,set_at,sprung,set_by) VALUES (?,?,'FISH_TRAP',?,FALSE,?)",
            trap, chunk, Timestamp.from(clock().minusSeconds(3600)), me);

        ChronicleActionService.ActionResult r = actions.resolve("examine the stream for a good place to set a fish trap");
        assertEquals("JUDGE_FISHING_WATER", r.intent(), r::perception);
        assertTrue(r.perception().contains("You have a fish trap set in it already."), r::perception);

        ChronicleActionService.ActionResult check = actions.resolve("check my fish trap");
        assertEquals("CHECK_TRAP", check.intent(), () -> "a trap that stands is still checked: " + check.perception());
    }

    @Test
    void waterThatHoldsNoFishIsSaidToHoldNone() {
        jdbc.update("UPDATE world_chunk SET biome='GRASSLAND' WHERE id=?", chunk);
        ChronicleActionService.ActionResult r = actions.resolve("look at the channel to see if a fish trap would work here");
        assertEquals("JUDGE_FISHING_WATER", r.intent(), r::perception);
        assertTrue(r.perception().contains("There is none here that holds fish"),
            () -> "a fishable channel is not invented because one is named: " + r.perception());
    }
}
