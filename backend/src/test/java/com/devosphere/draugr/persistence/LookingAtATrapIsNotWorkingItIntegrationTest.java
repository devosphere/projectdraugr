package com.devosphere.draugr.persistence;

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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1026, the two halves of it that were plainly wrong.
 *
 * <p><b>1. The trap was not catching; the CHECKING was.</b> {@code checkTrap} drew its catch roll on
 * {@code action.hashCode()}, and every check is a new action — so each look was an independent roll at a
 * chance that climbs to 70%. A Chronicle standing over an aged snare could check it ten times and have ten
 * chances at it. Whether a trap has caught is a fact about the trap and the hours it has stood, not about
 * how many times someone looked.
 *
 * <p>#1026 permits lazy resolution "if equivalent to elapsed-time simulation and cannot be exploited by
 * repeatedly checking". The old key failed the second half of that sentence.
 *
 * <p><b>2. Looking cost what fishing cost.</b> V309 gave FISH and CHECK_TRAP the same 6 labour-energy while
 * V310 gave them 45 and 10 minutes — so the duration already knew a look is a short act and the effort did
 * not. V490 makes a look cost 1, which is less than working the water and more than nothing.
 *
 * <p>The harvest/reset lifecycle the rest of #1026 describes needs a passive-catch store and is not
 * attempted here. Skips without Docker.
 */
@SpringBootTest
class LookingAtATrapIsNotWorkingItIntegrationTest {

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
    @Autowired JdbcTemplate jdbc;

    private UUID awaken() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        return summary.id();
    }

    private UUID where(UUID chronicle) {
        return jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle);
    }

    /** A snare standing on this ground, set the given number of hours before {@code at}. */
    private String holding(UUID trap) {
        return jdbc.query("SELECT holding_species FROM placed_trap WHERE object_id=?",
            rs -> rs.next() ? rs.getString(1) : null, trap);
    }

    private UUID aSnareSet(UUID chronicle, Instant at, int hoursAgo) {
        UUID chunk = where(chronicle);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), " +
            "destroyed_location_id=current_location_id, destroyed_cause='TEST_TEARDOWN', current_location_id=NULL " +
            "WHERE current_location_id=? AND object_type='TRAP'", chunk);
        // Retire the trap ROW as well as its object: since V493 a set can be left holding a catch, and an
        // unsprung row from an earlier case (or another class) in this chunk is what checkTrap and emptyTrap
        // would otherwise find first — this is how emptying took a vulture another test had caught.
        jdbc.update("UPDATE placed_trap SET sprung=true, holding_species=NULL, held_since=NULL WHERE chunk_id=? AND NOT sprung", chunk);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'TRAP','Snare',?)", id, chunk);
        // set_by is NOT NULL, and rightly: a trap nobody set is nobody's trap, and the trap-line stocktake
        // reads that column to tell a Chronicle where their own sets are standing.
        jdbc.update("INSERT INTO placed_trap (object_id,chunk_id,trap_kind,set_at,sprung,set_by) VALUES (?,?,'SNARE',?,FALSE,?)",
            id, chunk, Timestamp.from(at.minusSeconds(hoursAgo * 3600L)), chronicle);
        return id;
    }

    /**
     * THE EXPLOIT, in the only direction that can be tested cleanly and the only one that matters.
     *
     * <p>A catch SPRINGS the trap and destroys it, so the catching case cannot be looked at twice by
     * construction. The exploitable direction is the other one: an empty trap being looked at until it
     * yields. If the first look found nothing, no amount of looking in that hour may find something.
     *
     * <p>Every look here carries a fresh action id, which is exactly what used to make each one a new roll.
     */
    @Test
    void anEmptyTrapStaysEmptyUntilMoreTimePasses() {
        UUID chronicle = awaken();
        Instant at = Instant.parse("2031-06-10T12:00:00Z");

        // Find an elapsed window this trap reads as empty, then hammer it.
        UUID chunk = where(chronicle);
        for (int hours = 2; hours <= 12; hours++) {
            // Since V493 a catch is RECORDED on the set and a look at either state is PARTIAL, so empty is
            // read from the hold rather than from the outcome.
            UUID trap = aSnareSet(chronicle, at, hours);
            wildlife.checkTrap(chronicle, chunk, UUID.randomUUID(), at);
            if (holding(trap) != null) continue;           // it caught; try a different window
            for (int i = 0; i < 15; i++) {
                wildlife.checkTrap(chronicle, chunk, UUID.randomUUID(), at);
                assertEquals(null, holding(trap),
                    "an empty trap looked at again in the same hour must still be empty (hours out=" + hours + ")");
            }
            return;
        }
        // Every window caught, which is possible but means this test proved nothing — say so rather than pass.
        org.junit.jupiter.api.Assertions.fail("no elapsed window read as empty, so the repeated-look guard was never exercised");
    }

    /** Time still moves the answer: a trap that has stood longer is a different question, not a frozen one. */
    @Test
    void anotherHourIsANewDraw() {
        UUID chronicle = awaken();
        Instant at = Instant.parse("2031-06-10T12:00:00Z");
        UUID chunk = where(chronicle);
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int hours = 2; hours <= 12; hours++) {
            UUID trap = aSnareSet(chronicle, at, hours);
            wildlife.checkTrap(chronicle, chunk, UUID.randomUUID(), at);
            // What the trap holds is the answer, not the outcome code: since V493 a look at a holding set and
            // a look at an empty one are both PARTIAL, because looking is neither a success nor a failure.
            seen.add(holding(trap) == null ? "empty" : "holding");
        }
        assertTrue(seen.size() > 1,
            () -> "across eleven elapsed windows the trap must not give one frozen answer; saw " + seen);
    }

    /** V490: a look costs less than working the water, and is not free. */
    @Test
    void lookingCostsLessThanFishing() {
        Integer look = jdbc.queryForObject(
            "SELECT labor_energy FROM activity_impact WHERE intent_key='CHECK_TRAP'", Integer.class);
        Integer fish = jdbc.queryForObject(
            "SELECT labor_energy FROM activity_impact WHERE intent_key='FISH'", Integer.class);
        assertTrue(look < fish, () -> "a look (" + look + ") must cost less than fishing (" + fish + ")");
        assertTrue(look >= 1, () -> "and no act in this world is free; got " + look);

        // SET_TRAP is real work and keeps its cost: siting, bending, baiting, covering the sign.
        Integer set = jdbc.queryForObject(
            "SELECT labor_energy FROM activity_impact WHERE intent_key='SET_TRAP'", Integer.class);
        // Stated as the relation the message names, not as a pinned number: V509 (#987) regraded SET_TRAP 6 -> 7
        // when a rate model made emptying a trap (now 6) its own grade, and an exact value here broke on that.
        assertTrue(Math.abs(fish - set) < Math.abs(set - look),
            () -> "setting a trap (" + set + ") is nearer to fishing (" + fish + ") than to looking (" + look + ")");
        Integer empty = jdbc.queryForObject(
            "SELECT labor_energy FROM activity_impact WHERE intent_key='EMPTY_TRAP'", Integer.class);
        assertTrue(set > empty,
            () -> "building a trap from nothing (" + set + ") is harder than emptying one (" + empty + ")");
    }
}
