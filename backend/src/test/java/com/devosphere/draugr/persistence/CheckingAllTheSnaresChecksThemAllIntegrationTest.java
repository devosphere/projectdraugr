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
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CHECKING ALL THE SNARES CHECKS THEM ALL (#1161), through the player's own words.
 *
 * <p>Chronicle 60 had three snares standing at its camp, set 16, 4 and 3 hours before. "Check all the snares."
 * looked at the oldest, said "Nothing has come to it yet", and left the two newer sets unread: the check took
 * {@code ORDER BY set_at LIMIT 1} and never read the sentence. Held here, on three mixed-age sets with the oldest
 * empty and a newer one holding a recorded catch: the whole line is looked at and the catch named; looking again
 * changes no set's catch; a plain "check the snare" goes through the sets in turn instead of finding the same old
 * one first; "the newest" means the newest; a kind not standing here is said not to be; and after the catch is
 * emptied the line is looked at again without it. Skips without Docker.
 */
@SpringBootTest
class CheckingAllTheSnaresChecksThemAllIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired JdbcTemplate jdbc;

    private UUID me, chunk, oldest, middle, newest;
    private String caught;
    private final Instant now = Instant.parse("2031-06-10T12:00:00Z");

    @BeforeEach
    void threeSnaresOfMixedAge() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary s = chronicles.awaken();
        assertNotNull(s, "awakening must produce a living Chronicle");
        me = s.id();
        chunk = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", Timestamp.from(now));
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=?, hours_without_food=0, hours_without_water=0, sleep_debt_hours=0 " +
            "WHERE chronicle_id=?", Timestamp.from(now), me);
        noSetsHere();
        oldest = aSnare(16);
        middle = aSnare(4);
        newest = aSnare(3);
        caught = jdbc.queryForObject("SELECT species_key FROM wildlife_species WHERE movement_class='TERRESTRIAL' " +
            "AND size_tier='SMALL' ORDER BY species_key LIMIT 1", String.class);
        // The newer set has caught and the record says so: the case the oldest set used to stand in front of.
        jdbc.update("UPDATE placed_trap SET holding_species=?, held_since=? WHERE object_id=?", caught, Timestamp.from(now.minusSeconds(1800)), middle);
    }

    @AfterEach
    void noSetsHere() {
        if (chunk == null) return;
        jdbc.update("UPDATE placed_trap SET sprung=true, holding_species=NULL, held_since=NULL WHERE chunk_id=? AND NOT sprung", chunk);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), destroyed_location_id=current_location_id, " +
            "destroyed_cause='TEST_TEARDOWN', current_location_id=NULL WHERE current_location_id=? AND object_type='TRAP'", chunk);
    }

    private UUID aSnare(int hoursAgo) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'TRAP','Snare',?)", id, chunk);
        jdbc.update("INSERT INTO placed_trap (object_id,chunk_id,trap_kind,set_at,sprung,set_by) VALUES (?,?,'SNARE',?,FALSE,?)",
            id, chunk, Timestamp.from(now.minusSeconds(hoursAgo * 3600L)), me);
        return id;
    }

    private Timestamp checkedAt(UUID set) {
        return jdbc.queryForObject("SELECT checked_at FROM placed_trap WHERE object_id=?", Timestamp.class, set);
    }

    private String holding(UUID set) {
        return jdbc.queryForObject("SELECT holding_species FROM placed_trap WHERE object_id=?", String.class, set);
    }

    private ChronicleActionService.ActionResult say(String text, String intent) {
        ChronicleActionService.ActionResult r = actions.resolve(text);
        assertEquals(intent, r.intent(), () -> text + " -> " + r.perception());
        return r;
    }

    @Test
    void theLiveSentenceLooksAtEverySetAndNamesTheCatch() {
        ChronicleActionService.ActionResult r = say("Check all the snares.", "CHECK_TRAP");
        assertTrue(r.perception().contains("all 3 of your sets"), r::perception);
        for (UUID set : List.of(oldest, middle, newest))
            assertNotNull(checkedAt(set), () -> "every set is looked at: " + r.perception());
        assertTrue(r.perception().contains(caught.replace('_', ' ')), () -> "the catch the newer set holds is said: " + r.perception());

        // Looked at again, nothing is drawn twice: every set holds what it held.
        List<String> first = new ArrayList<>();
        for (UUID set : List.of(oldest, middle, newest)) first.add(holding(set));
        say("check every snare", "CHECK_TRAP");
        List<String> again = new ArrayList<>();
        for (UUID set : List.of(oldest, middle, newest)) again.add(holding(set));
        assertEquals(first, again, "a second look along the line changes no set's catch");
    }

    @Test
    void aPlainCheckGoesThroughTheSetsInTurn() {
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < 3; i++) {
            say("check the snare", "CHECK_TRAP");
            for (UUID set : List.of(oldest, middle, newest)) if (checkedAt(set) != null) seen.add(set);
        }
        assertEquals(3, seen.size(), "three plain checks reach all three sets, not the oldest three times");
    }

    @Test
    void theNewestMeansTheNewestAndAKindNotHereIsSaidNotToBe() {
        say("check the newest snare", "CHECK_TRAP");
        assertNotNull(checkedAt(newest));
        assertNull(checkedAt(oldest), "only the newest was asked for");
        assertNull(checkedAt(middle));

        ChronicleActionService.ActionResult r = say("check the deadfall", "CHECK_TRAP");
        assertEquals("FAILED", r.outcome(), r::perception);
        assertTrue(r.perception().contains("You have no deadfall standing here"), r::perception);
    }

    @Test
    void emptyingTheCatchThenLookingAgainFindsTheRestOfTheLine() {
        ChronicleActionService.ActionResult emptied = say("empty the snare", "EMPTY_TRAP");
        assertEquals("SUCCEEDED", emptied.outcome(), emptied::perception);
        assertTrue(jdbc.queryForObject("SELECT sprung FROM placed_trap WHERE object_id=?", Boolean.class, middle),
            "the set holding the catch is the one emptied");

        ChronicleActionService.ActionResult r = say("check all the snares", "CHECK_TRAP");
        assertTrue(r.perception().contains("all 2 of your sets"), r::perception);
        assertNull(holding(middle), "the emptied set holds nothing, and nothing is taken from it twice");
    }
}
