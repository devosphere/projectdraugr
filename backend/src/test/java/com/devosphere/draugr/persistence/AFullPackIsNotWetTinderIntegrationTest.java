package com.devosphere.draugr.persistence;

import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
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

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A FULL PACK IS NOT WET TINDER (#1156), through the player's own words.
 *
 * <p>Chronicle 60 carried six plant fibre and seven dry branches, and "craft a tinder bundle" failed twice with
 * "nothing here is dry and fine enough to catch an ember". It set a digging stick and a fox pelt down and the same
 * craft worked. Held here, with a pack filled to the last few grams: fibre still makes a nest (it lightens the
 * load); a stock that would not fit is refused for ROOM, by name, and kept; it is made once something is set down;
 * and having no tinder at all is still said as before. Skips without Docker.
 */
@SpringBootTest
class AFullPackIsNotWetTinderIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired PhysicalItemService items;
    @Autowired JdbcTemplate jdbc;

    private UUID me;
    private final Instant now = Instant.parse("2031-06-10T12:00:00Z");

    @BeforeEach
    void anEmptyPack() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary s = chronicles.awaken();
        assertNotNull(s, "awakening must produce a living Chronicle");
        me = s.id();
        putEverythingDown();
    }

    /**
     * The suite shares one Chronicle: leave it carrying nothing, not a pack of stones. RETIRED, not set down:
     * anything on the ground here is in reach, and tinder takes stock from reach, so a dropped fibre is found by the
     * next case (my first cut did exactly that).
     */
    @AfterEach
    void putEverythingDown() {
        UUID ground = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        jdbc.update("DELETE FROM equipment_attachment WHERE chronicle_id=?", me);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), destroyed_cause='TEST_TEARDOWN', " +
            "destroyed_location_id=?, current_owner_id=NULL, current_location_id=NULL " +
            "WHERE (current_owner_id=? OR current_location_id=?) AND lifecycle_state='ACTIVE' AND object_type='ITEM'", ground, me, ground);
    }

    private void give(String key, String name, int n) {
        for (int i = 0; i < n; i++) items.createCarriedItem(me, key, name, now, "TEST_SEED");
    }

    /** Add one at a time until the next will not go: the carry limit refuses it, and refuses it whole. */
    private int fillWith(String key, String name) {
        int added = 0;
        for (int i = 0; i < 400; i++) {
            try { items.createCarriedItem(me, key, name, now, "TEST_SEED"); added++; }
            catch (IllegalStateException full) { return added; }
        }
        throw new AssertionError("400 " + key + " and still not full");
    }

    /** A pack with no room left for a new tinder nest on its own: stones to the limit, then thorns to the gram. */
    private void aFullPack() {
        assertTrue(fillWith("field_stone", "Field stone") > 0, "stones go in until the pack is near its limit");
        fillWith("hawthorn_thorn", "Hawthorn thorn");
        PhysicalItemService.LoadState load = items.currentLoad(me);
        assertTrue(load.sustainedMassCapacityGrams() - load.massGrams() < 40
                || load.directBulkCapacityMl() - load.bulkMl() < 220,
            () -> "there is no room for a nest out of nothing: " + load);
    }

    private int carried(String key) {
        return jdbc.queryForObject("SELECT count(*) FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
            "WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND i.item_key=?", Integer.class, me, key);
    }

    @Test
    void fibreMakesANestInAFullPackBecauseTheNestWeighsLessThanTheFibre() {
        give("plant_fiber", "Plant fiber bundle", 6);
        aFullPack();
        ChronicleActionService.ActionResult r = actions.resolve("craft a tinder bundle");
        assertEquals("CRAFT_TINDER", r.intent());
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertEquals(5, carried("plant_fiber"));
        assertEquals(1, carried("tinder_nest"));
    }

    @Test
    void aStockThatWillNotFitIsRefusedForRoomAndKeptAndMadeOnceSomethingIsSetDown() {
        give("cattail_fluff", "Cattail fluff", 1);
        aFullPack();
        ChronicleActionService.ActionResult r = actions.resolve("craft a tinder bundle");
        assertEquals("FAILED", r.outcome(), r::perception);
        assertTrue(r.perception().contains("carrying all you can") && r.perception().contains("Set something down"),
            () -> "the refusal is for room: " + r.perception());
        assertTrue(r.perception().contains("cattail"), () -> "and names the stock that is waiting: " + r.perception());
        assertFalse(r.perception().contains("nothing here is dry"), r.perception());
        assertEquals(1, carried("cattail_fluff"), "the stock is kept on a refusal");
        assertEquals(0, carried("tinder_nest"));

        // Set a stone down, as Chronicle 60 set down its digging stick, and the same words make the nest.
        UUID ground = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        jdbc.update("UPDATE world_object SET current_owner_id=NULL, current_location_id=? WHERE id=(SELECT w.id FROM world_object w " +
            "JOIN item_instance i ON i.object_id=w.id WHERE w.current_owner_id=? AND i.item_key='field_stone' LIMIT 1)", ground, me);
        ChronicleActionService.ActionResult again = actions.resolve("craft a tinder bundle");
        assertEquals("SUCCEEDED", again.outcome(), again::perception);
        assertEquals(0, carried("cattail_fluff"));
        assertEquals(1, carried("tinder_nest"));
    }

    @Test
    void fibreLyingOnTheGroundDoesNotLightenThePackSoAFullPackIsRefusedForRoom() {
        UUID ground = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        UUID fibre = items.createCarriedItem(me, "plant_fiber", "Plant fiber bundle", now, "TEST_SEED");
        jdbc.update("UPDATE world_object SET current_owner_id=NULL, current_location_id=? WHERE id=?", ground, fibre);
        aFullPack();
        ChronicleActionService.ActionResult r = actions.resolve("craft a tinder bundle");
        assertEquals("FAILED", r.outcome(), r::perception);
        assertTrue(r.perception().contains("carrying all you can"), r::perception);
        assertEquals(0, carried("tinder_nest"));
    }

    @Test
    void withNoTinderAtAllItIsStillSaidThatNothingIsDryAndFine() {
        ChronicleActionService.ActionResult r = actions.resolve("craft a tinder bundle");
        assertEquals("FAILED", r.outcome(), r::perception);
        assertTrue(r.perception().contains("nothing here is dry and fine enough"), r::perception);
    }
}
