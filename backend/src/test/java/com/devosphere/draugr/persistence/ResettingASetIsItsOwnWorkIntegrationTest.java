package com.devosphere.draugr.persistence;

import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.ecology.WildlifeEncounterService;
import com.devosphere.draugr.item.PhysicalItemService;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1026 item 5 (V502) — RESETTING A SET IS ITS OWN WORK, AND A PIT IS DUG GROUND.
 *
 * <p>The last act on the ticket: "apply modest, separate costs when actually resetting or rebaiting. Preserve
 * reusable traps and fixed weirs. Do not charge full construction again to reuse an existing trap."
 *
 * <p>Two things had to be true before that act could exist at all. <b>Something has to survive being
 * emptied</b> — every set was destroyed when its catch was taken, which is right for a snare whose cord is
 * spent and wrong for a hole in the ground. And <b>bait had to mean something</b> — {@code baited_with} was
 * written by the setting, selected by the check, and read by nothing, so a trapper spent a real item on a
 * word in a sentence.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class ResettingASetIsItsOwnWorkIntegrationTest {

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
    @Autowired PhysicalItemService items;
    @Autowired JdbcTemplate jdbc;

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

    private UUID where(UUID chronicle) {
        return jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle);
    }

    /**
     * A pit standing on this ground, set the given number of hours before NOON, baited or bare.
     *
     * <p>This test owns its ground: every other set here is retired first, because the reset, the look and
     * the emptying all answer about whichever set is standing, and a row another class left behind is what
     * they would find. Its sibling learned that the hard way when an emptying took a vulture.
     */
    private UUID aPit(UUID chronicle, int hoursAgo, String bait) {
        UUID chunk = where(chronicle);
        jdbc.update("UPDATE placed_trap SET sprung=true, holding_species=NULL, held_since=NULL WHERE chunk_id=?", chunk);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), " +
            "destroyed_location_id=current_location_id, destroyed_cause='TEST_TEARDOWN', current_location_id=NULL " +
            "WHERE current_location_id=? AND object_type='TRAP'", chunk);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'TRAP','Covered pit',?)", id, chunk);
        jdbc.update("INSERT INTO placed_trap (object_id,chunk_id,trap_kind,set_at,sprung,set_by,baited_with) " +
            " VALUES (?,?,'PIT',?,FALSE,?,?)", id, chunk, Timestamp.from(NOON.minusSeconds(hoursAgo * 3600L)), chronicle, bait);
        return id;
    }

    private String baitIn(UUID pit) {
        return jdbc.query("SELECT baited_with FROM placed_trap WHERE object_id=?", rs -> rs.next() ? rs.getString(1) : null, pit);
    }

    private boolean sprung(UUID pit) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT sprung FROM placed_trap WHERE object_id=?", Boolean.class, pit));
    }

    private boolean standing(UUID pit) {
        return "ACTIVE".equals(jdbc.queryForObject("SELECT lifecycle_state FROM world_object WHERE id=?", String.class, pit));
    }

    private String holding(UUID pit) {
        return jdbc.query("SELECT holding_species FROM placed_trap WHERE object_id=?", rs -> rs.next() ? rs.getString(1) : null, pit);
    }

    /**
     * A pit baited twenty hours ago that HAS caught, so the test owns the catch it goes on to empty.
     *
     * <p>Whether a set has caught is drawn from its own id and the hours it has stood — 85% for a baited pit at
     * twenty hours — and the id is random, so a single pit left this test red about one run in seven
     * (development went red on 7f697d37 that way). A fresh pit each try, as ATrapKeepsWhatItCaught does for
     * its snares; twelve misses running is about one in 10^10.
     */
    private UUID aBaitedPitThatHasCaught(UUID chronicle, UUID chunk) {
        String last = null;
        for (int attempt = 0; attempt < 12; attempt++) {
            UUID pit = aPit(chronicle, 20, "raw_game_meat");
            last = wildlife.checkTrap(chronicle, chunk, UUID.randomUUID(), NOON).narration();
            if (holding(pit) != null) return pit;
        }
        throw new AssertionError("twelve baited pits out for twenty hours took nothing at all: " + last);
    }

    /** Bait on the Chronicle, counted through the reader the acts themselves ask. */
    private int meatCarried(UUID chronicle) {
        int n = 0;
        while (items.hasAtLeast(chronicle, "raw_game_meat", n + 1)) n++;
        return n;
    }

    /**
     * THE WHOLE LOOP, which is the only way to prove any of it: a pit catches, keeps what it caught, is
     * emptied WITHOUT ceasing to exist, and is then set over again with fresh bait at a fraction of what
     * digging a new one costs.
     */
    @Test
    void aPitIsDugGroundAndSurvivesBeingEmptied() {
        UUID me = awaken();
        UUID chunk = where(me);

        // It has stood twenty hours with meat in it, so it has taken something.
        UUID pit = aBaitedPitThatHasCaught(me, chunk);
        var looked = wildlife.checkTrap(me, chunk, UUID.randomUUID(), NOON);
        assertNotNull(holding(pit), () -> "a second look the same hour must see the same catch: " + looked.narration());
        // AND THE BAIT WENT WITH IT. Whatever came ate it or carried it off, which is what gives rebaiting
        // something to do rather than a cost card with nothing behind it.
        assertNull(baitIn(pit), () -> "the bait must go off with the catch: " + looked.narration());

        var emptied = wildlife.emptyTrap(me, chunk, NOON);
        assertEquals("SUCCEEDED", emptied.outcome(), () -> "the catch is there to be taken: " + emptied.narration());
        // THE HALF THAT WAS WRONG: this destroyed the pit.
        assertTrue(standing(pit), () -> "a hole in the ground is not consumed by catching something: " + emptied.narration());
        assertTrue(sprung(pit), "but its cover is spoiled, so it wants arming before it will take another");
        assertNull(holding(pit), "and it is empty now");

        var reset = wildlife.resetTrap(me, chunk, NOON);
        assertNotNull(reset, "a set stands here, so the reset must answer about it");
        assertEquals("SUCCEEDED", reset.outcome(), () -> "a standing sprung pit is exactly what resetting is for: " + reset.narration());
        assertTrue(!sprung(pit), () -> "and it is armed again afterwards: " + reset.narration());
    }

    /** Resetting lays fresh bait and spends it, and says so only when it really did. */
    @Test
    void rebaitingLaysFreshBaitAndSpendsIt() {
        UUID me = awaken();
        UUID pit = aPit(me, 1, null);
        UUID chunk = where(me);
        jdbc.update("UPDATE placed_trap SET sprung=true WHERE object_id=?", pit);

        items.createCarriedItem(me, "raw_game_meat", "Raw game meat", NOON, "TEST_FIXTURE");
        int before = meatCarried(me);
        assertTrue(before > 0, "the fixture must put bait on the Chronicle for this to measure anything");

        var reset = wildlife.resetTrap(me, chunk, NOON);
        assertEquals("SUCCEEDED", reset.outcome(), () -> reset.narration());
        assertEquals("raw_game_meat", baitIn(pit), () -> "fresh bait must be in the pit: " + reset.narration());
        assertEquals(before - 1, meatCarried(me), () -> "and spent off the Chronicle, not conjured: " + reset.narration());
    }

    /**
     * The three refusals, each saying a different thing, because "no" that does not say why is the half of an
     * answer this project keeps finding.
     */
    @Test
    void theRefusalsEachSayWhichSituationItIs() {
        UUID me = awaken();
        UUID chunk = where(me);

        // Armed and baited: nothing to do.
        UUID pit = aPit(me, 1, "raw_game_meat");
        var nothingToDo = wildlife.resetTrap(me, chunk, NOON);
        assertEquals("FAILED", nothingToDo.outcome());
        assertTrue(nothingToDo.narration().contains("nothing to do to it but wait"),
            () -> "an armed, baited set wants nothing: " + nothingToDo.narration());

        // Holding something: empty it first, or re-arming would throw the catch away.
        jdbc.update("UPDATE placed_trap SET holding_species=(SELECT species_key FROM wildlife_species LIMIT 1), " +
            " held_since=? WHERE object_id=?", Timestamp.from(NOON), pit);
        var takeItOut = wildlife.resetTrap(me, chunk, NOON);
        assertEquals("FAILED", takeItOut.outcome());
        assertTrue(takeItOut.narration().contains("Take that out"),
            () -> "a set with something in it is emptied, not reset: " + takeItOut.narration());

        // NOTHING STANDING AT ALL is not this act's question, so it declines rather than refusing — which is
        // what lets `bait the trap` on bare ground still mean putting bait out, as #37 decided it did.
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), " +
            "destroyed_location_id=current_location_id, destroyed_cause='TEST_TEARDOWN', current_location_id=NULL " +
            "WHERE current_location_id=? AND object_type='TRAP'", chunk);
        assertNull(wildlife.resetTrap(me, chunk, NOON),
            "with no set standing the reset must decline, so the caller can fall back to the lure");
    }

    /** V502's claim, read from the cards themselves: reusing a set must never cost what building one costs. */
    @Test
    void reusingASetIsCheaperThanBuildingOne() {
        awaken();
        java.util.Map<String,Integer> energy = new java.util.HashMap<>();
        java.util.Map<String,Integer> minutes = new java.util.HashMap<>();
        for (java.util.Map<String,Object> row : jdbc.queryForList(
                "SELECT intent_key, labor_energy, duration_minutes FROM activity_impact " +
                " WHERE intent_key IN ('CHECK_TRAP','RESET_TRAP','EMPTY_TRAP','SET_TRAP')")) {
            energy.put((String) row.get("intent_key"), ((Number) row.get("labor_energy")).intValue());
            minutes.put((String) row.get("intent_key"), ((Number) row.get("duration_minutes")).intValue());
        }
        assertEquals(4, energy.size(), "all four acts of a trap line must be priced: " + energy);
        assertTrue(energy.get("CHECK_TRAP") < energy.get("RESET_TRAP"), () -> "a look is the cheapest: " + energy);
        assertTrue(energy.get("RESET_TRAP") < energy.get("EMPTY_TRAP"),
            () -> "re-arming is handling without dead weight; emptying is handling with it: " + energy);
        assertTrue(energy.get("EMPTY_TRAP") < energy.get("SET_TRAP"), () -> "building from nothing is dearest: " + energy);
        assertTrue(minutes.get("RESET_TRAP") < minutes.get("SET_TRAP"),
            () -> "the ticket's own words: do not charge full construction again to reuse a set: " + minutes);
    }
}
