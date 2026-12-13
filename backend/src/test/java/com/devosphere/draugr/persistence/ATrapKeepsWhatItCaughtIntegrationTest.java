package com.devosphere.draugr.persistence;

import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.ecology.WildlifeEncounterService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1026 — A TRAP KEEPS WHAT IT CAUGHT, AND LOOKING AT IT IS NOT TAKING IT.
 *
 * <p>The whole point of a trap is that it works while the Chronicle does something else, and there was no
 * state for that: {@code checkTrap} resolved the catch, created the carried yield, sprang the trap and
 * destroyed its object all inside the act of CHECKING. You could not look without taking, and you could not
 * take without the looking having conjured it.
 *
 * <p>V493 gives {@code placed_trap} a retained catch ({@code holding_species}, {@code held_since}) and
 * widens {@code trap_kind} to cover every medium — the five it had plus NET and BIRD_NET, because a net
 * staked out was not a settable trap at all and nothing could be set for birds on the wing. V494 gives
 * emptying its own cost.
 *
 * <p>Covers all seven kinds, not land and water only. Skips without Docker.
 */
@SpringBootTest
class ATrapKeepsWhatItCaughtIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired WildlifeEncounterService wildlife;
    @Autowired JdbcTemplate jdbc;

    private static final Instant NOON = Instant.parse("2031-06-10T12:00:00Z");

    private UUID awaken() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary s = chronicles.awaken();
        assertNotNull(s, "awakening must produce a living Chronicle");
        return s.id();
    }

    private UUID where(UUID chronicle) {
        return jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle);
    }

    /** A set of the given kind standing here, placed the given number of hours before NOON. */
    private UUID aSet(UUID chronicle, String kind, int hoursAgo) {
        UUID chunk = where(chronicle);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), " +
            "destroyed_location_id=current_location_id, destroyed_cause='TEST_TEARDOWN', current_location_id=NULL " +
            "WHERE current_location_id=? AND object_type='TRAP'", chunk);
        // Retire the trap ROW as well as its object: since V493 a set can be left holding a catch, and an
        // unsprung row from an earlier case (or another class) in this chunk is what checkTrap and emptyTrap
        // would otherwise find first — this is how emptying took a vulture another test had caught.
        jdbc.update("UPDATE placed_trap SET sprung=true, holding_species=NULL, held_since=NULL WHERE chunk_id=? AND NOT sprung", chunk);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'TRAP',?,?)",
            id, kind, chunk);
        jdbc.update("INSERT INTO placed_trap (object_id,chunk_id,trap_kind,set_at,sprung,set_by) VALUES (?,?,?,?,FALSE,?)",
            id, chunk, kind, Timestamp.from(NOON.minusSeconds(hoursAgo * 3600L)), chronicle);
        return id;
    }

    /**
     * The suite shares ONE Chronicle across every class, and others feed it. An absolute count of carried
     * meat is therefore not a measure of what THIS act did — my first cut asserted zero and read one that
     * another test had put there. Everything here is a delta around the act under test.
     */
    private int carriedFood(UUID chronicle) {
        return jdbc.queryForObject(
            "SELECT count(*) FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
            " WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND i.item_key IN (SELECT item_key FROM item_definition WHERE category='FOOD')",
            Integer.class, chronicle);
    }

    private String holding(UUID trap) {
        return jdbc.query("SELECT holding_species FROM placed_trap WHERE object_id=?",
            rs -> rs.next() ? rs.getString(1) : null, trap);
    }

    private boolean sprung(UUID trap) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT sprung FROM placed_trap WHERE object_id=?", Boolean.class, trap));
    }

    /** EVERY MEDIUM IS A TRAP KIND NOW — the five it had, plus the net and the bird net it lacked. */
    @Test
    void everyTrapKindIsAllowed() {
        for (String kind : new String[]{"SNARE","DEADFALL","PIT","FISH_TRAP","CAGE","NET","BIRD_NET"}) {
            UUID chronicle = awaken();
            UUID trap = aSet(chronicle, kind, 3);
            assertEquals(kind, jdbc.queryForObject(
                "SELECT trap_kind FROM placed_trap WHERE object_id=?", String.class, trap),
                () -> kind + " must be a settable kind");
        }
    }

    /**
     * LOOKING RECORDS, IT DOES NOT TAKE. The trap keeps the catch, stays unsprung, and its object survives —
     * all three of which the old act destroyed in passing.
     */
    @Test
    void checkingRecordsTheCatchAndTakesNothing() {
        UUID chronicle = awaken();
        UUID chunk = where(chronicle);

        // Find an elapsed window this ground actually catches in, then assert what checking does to it.
        for (int hours = 2; hours <= 14; hours++) {
            UUID trap = aSet(chronicle, "SNARE", hours);
            int before = carriedFood(chronicle);
            WildlifeEncounterService.EncounterResult look = wildlife.checkTrap(chronicle, chunk, UUID.randomUUID(), NOON);
            if (holding(trap) == null) continue;            // empty window; try a longer one

            assertEquals("PARTIAL", look.outcome(), () -> "a look is not a success or a failure: " + look.narration());
            assertNotNull(holding(trap), "the catch is written down");
            assertEquals(false, sprung(trap), "and the trap is not sprung by being looked at");
            assertEquals("ACTIVE", jdbc.queryForObject(
                "SELECT lifecycle_state FROM world_object WHERE id=?", String.class, trap),
                "nor is its object destroyed");
            assertEquals(before, carriedFood(chronicle), "and nothing has been harvested by looking");
            return;
        }
        org.junit.jupiter.api.Assertions.fail("no elapsed window caught anything, so the recording was never exercised");
    }

    /**
     * EMPTYING IS THE ACT THAT TAKES, and it is idempotent: the hold is cleared in the same statement that
     * reads it, so a retry collects no second animal. That is the ticket's acceptance line enforced by the
     * write rather than by remembering to check.
     */
    @Test
    void emptyingTakesTheCatchOnceAndOnlyOnce() {
        UUID chronicle = awaken();
        UUID chunk = where(chronicle);

        for (int hours = 2; hours <= 14; hours++) {
            UUID trap = aSet(chronicle, "SNARE", hours);
            wildlife.checkTrap(chronicle, chunk, UUID.randomUUID(), NOON);
            if (holding(trap) == null) continue;
            // WHAT IT IS DECIDES WHETHER IT FEEDS (#1168): a cricket or a vole in the cord is no portion of meat, so
            // only a catch that gives food is expected to put some in the pack. The once-only checks below hold for all.
            boolean feeds = Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM wildlife_drop d JOIN item_definition i " +
                "ON i.item_key=d.item_key WHERE d.species_key=ws.species_key AND i.category='FOOD') OR (ws.size_tier<>'TINY' " +
                "AND ws.kingdom_class NOT IN ('INSECTA','ARACHNIDA','ANNELIDA','GASTROPODA','BIVALVIA') AND NOT ws.toxic) " +
                "FROM wildlife_species ws WHERE ws.species_key=?", Boolean.class, holding(trap)));

            int beforeEmptying = carriedFood(chronicle);
            WildlifeEncounterService.EncounterResult took = wildlife.emptyTrap(chronicle, chunk, NOON);
            assertEquals("SUCCEEDED", took.outcome(), () -> took.narration());
            assertNull(holding(trap), "the hold is cleared");
            assertTrue(sprung(trap), "and the set has given up what it held");

            int after = carriedFood(chronicle);
            assertEquals(feeds, after > beforeEmptying, "food was taken exactly when the catch gives some");

            // THE RETRY. Four more attempts must find nothing and create nothing.
            for (int i = 0; i < 4; i++) {
                WildlifeEncounterService.EncounterResult again = wildlife.emptyTrap(chronicle, chunk, NOON);
                assertEquals("FAILED", again.outcome(), () -> "nothing left to take: " + again.narration());
            }
            assertEquals(after, carriedFood(chronicle), "and four retries collected no second animal");
            return;
        }
        org.junit.jupiter.api.Assertions.fail("no elapsed window caught anything, so emptying was never exercised");
    }

    /** Emptying a set that is holding nothing says so, and is not an excuse to roll for a catch. */
    @Test
    void emptyingAnEmptySetTakesNothing() {
        UUID chronicle = awaken();
        UUID chunk = where(chronicle);
        UUID trap = aSet(chronicle, "SNARE", 3);

        WildlifeEncounterService.EncounterResult took = wildlife.emptyTrap(chronicle, chunk, NOON);
        assertEquals("FAILED", took.outcome());
        assertTrue(took.narration().contains("nothing in it"), () -> took.narration());
        assertEquals(false, sprung(trap), "and the set is left standing");
    }

    /**
     * A BIRD NET TAKES WHAT FLIES. Prey selection asked two questions — water or not-water — so every land
     * set drew from TERRESTRIAL and AERIAL together, which is fair for a snare and would have had a net
     * rigged overhead taking jerboas out of the air.
     */
    @Test
    void aBirdNetTakesOnlyWhatFlies() {
        UUID chronicle = awaken();
        UUID chunk = where(chronicle);

        for (int hours = 2; hours <= 14; hours++) {
            UUID net = aSet(chronicle, "BIRD_NET", hours);
            wildlife.checkTrap(chronicle, chunk, UUID.randomUUID(), NOON);
            String caught = holding(net);
            if (caught == null) continue;
            assertEquals("AERIAL", jdbc.queryForObject(
                "SELECT movement_class FROM wildlife_species WHERE species_key=?", String.class, caught),
                () -> "a net in the air caught " + caught + ", which does not fly");
            return;
        }
        // No catch across thirteen windows is possible on ground with no birds abroad; say so rather than pass.
        List<String> fliers = jdbc.queryForList(
            "SELECT species_key FROM wildlife_species w JOIN world_chunk c ON c.id=? " +
            " WHERE w.movement_class='AERIAL' AND w.biome_affinity ILIKE '%'||c.biome||'%'", String.class, chunk);
        assertTrue(fliers.isEmpty(), () -> "there are fliers here (" + fliers + ") and the net took none of them");
    }

    /** The cost ladder V494 states: a look, then emptying, then setting. */
    @Test
    void emptyingCostsMoreThanLookingAndLessThanSetting() {
        Integer look = jdbc.queryForObject("SELECT labor_energy FROM activity_impact WHERE intent_key='CHECK_TRAP'", Integer.class);
        Integer empty = jdbc.queryForObject("SELECT labor_energy FROM activity_impact WHERE intent_key='EMPTY_TRAP'", Integer.class);
        Integer set = jdbc.queryForObject("SELECT labor_energy FROM activity_impact WHERE intent_key='SET_TRAP'", Integer.class);
        assertTrue(look < empty, () -> "a look (" + look + ") is cheaper than emptying (" + empty + ")");
        assertTrue(empty < set, () -> "emptying (" + empty + ") is cheaper than setting (" + set + ")");
    }
}
