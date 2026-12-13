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
 * LETTING A CATCH GO IS THE OPPOSITE OF SNARING (#1163), through the player's own words.
 *
 * <p>Chronicle 60: "Release the harpy from the snare without harming it." reached SNARE, set nothing it could see,
 * charged twenty-five minutes, and left the harpy in the snare. Held here: a live catch in a cage is let go, the
 * set left sprung for resetting, nothing new set and nothing taken into the pack, in a few minutes; the harpy in a
 * snare is dead by the game's own account of a snare, so it is said so and left exactly as it was; the creature
 * named is the one let go when two sets hold; and setting a snare is still setting a snare. Skips without Docker.
 */
@SpringBootTest
class LettingACatchGoIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired JdbcTemplate jdbc;

    private UUID me, chunk;
    private final Instant now = Instant.parse("2031-06-10T12:00:00Z");

    @BeforeEach
    void atTheLine() {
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
    }

    @AfterEach
    void noSetsHere() {
        if (chunk == null) return;
        jdbc.update("UPDATE placed_trap SET sprung=true, holding_species=NULL, held_since=NULL WHERE chunk_id=? AND NOT sprung", chunk);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), destroyed_location_id=current_location_id, " +
            "destroyed_cause='TEST_TEARDOWN', current_location_id=NULL WHERE current_location_id=? AND object_type='TRAP' AND lifecycle_state='ACTIVE'", chunk);
    }

    private UUID aSetHolding(String kind, String species) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'TRAP',?,?)", id, kind, chunk);
        jdbc.update("INSERT INTO placed_trap (object_id,chunk_id,trap_kind,set_at,sprung,set_by,holding_species,held_since) " +
            "VALUES (?,?,?,?,FALSE,?,?,?)", id, chunk, kind, Timestamp.from(now.minusSeconds(8 * 3600)), me, species,
            Timestamp.from(now.minusSeconds(3600)));
        return id;
    }

    private String holding(UUID set) { return jdbc.queryForObject("SELECT holding_species FROM placed_trap WHERE object_id=?", String.class, set); }
    private boolean sprung(UUID set) { return jdbc.queryForObject("SELECT sprung FROM placed_trap WHERE object_id=?", Boolean.class, set); }
    private int sets() { return jdbc.queryForObject("SELECT count(*) FROM placed_trap WHERE chunk_id=?", Integer.class, chunk); }
    private int carried() { return jdbc.queryForObject("SELECT count(*) FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE'", Integer.class, me); }
    private Instant clock() { return jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1", Timestamp.class).toInstant(); }

    private ChronicleActionService.ActionResult say(String text, String intent) {
        ChronicleActionService.ActionResult r = actions.resolve(text);
        assertEquals(intent, r.intent(), () -> text + " -> " + r.perception());
        return r;
    }

    @Test
    void aLiveCatchInACageIsLetGoAndNothingElseHappens() {
        UUID cage = aSetHolding("CAGE", "red_fox");
        int setsBefore = sets(), carriedBefore = carried();
        Instant before = clock();

        ChronicleActionService.ActionResult r = say("release the fox from the cage without harming it", "RELEASE_CATCH");
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertTrue(r.perception().contains("red fox") && r.perception().contains("gone"), r::perception);
        assertEquals(null, holding(cage), "the fox is no longer in the cage");
        assertTrue(sprung(cage), "and the cage wants resetting, as an emptied set does");
        assertEquals(setsBefore, sets(), "no new set was made");
        assertEquals(carriedBefore, carried(), "nothing was taken into the pack");
        long minutes = Duration.between(before, clock()).toMinutes();
        assertTrue(minutes >= 1 && minutes < 25, "a few minutes' handwork, not snaring's twenty-five: took " + minutes);
    }

    @Test
    void theLiveSentenceSaysTheHarpyIsDeadAndLeavesIt() {
        UUID snare = aSetHolding("SNARE", "harpy");
        int setsBefore = sets();
        ChronicleActionService.ActionResult r = say("Release the harpy from the snare without harming it.", "RELEASE_CATCH");
        assertEquals("FAILED", r.outcome(), r::perception);
        assertTrue(r.perception().contains("harpy") && r.perception().contains("dead"), r::perception);
        assertFalse(r.perception().contains("You set the snare"), () -> "no snare is set in its place: " + r.perception());
        assertEquals("harpy", holding(snare), "the catch is left exactly where it was");
        assertFalse(sprung(snare));
        assertEquals(setsBefore, sets(), "and no new set was made");
    }

    @Test
    void theCreatureNamedIsTheOneLetGo() {
        UUID net = aSetHolding("NET", "rabbit");
        UUID cage = aSetHolding("CAGE", "red_fox");
        ChronicleActionService.ActionResult r = say("let the rabbit go from the net", "RELEASE_CATCH");
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertEquals(null, holding(net), "the rabbit was let go");
        assertEquals("red_fox", holding(cage), "and the fox, which was not named, is still held");
    }

    @Test
    void settingASnareIsStillSettingOne() {
        // Setting is SET_TRAP (building the set), which is what this sentence reached before #1163 too.
        say("set a snare on the rabbit run", "SET_TRAP");
        say("snare a rabbit", "SNARE");
    }
}
