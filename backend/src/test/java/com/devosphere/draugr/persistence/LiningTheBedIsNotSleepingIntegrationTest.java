package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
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
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * LINING THE BED IS NOT SLEEPING (#1169), through the player's own words.
 *
 * <p>Chronicle 60, ill, with over six hours of banked fire: "Use the fox pelts and animal hide to line my sleeping
 * place..." was an eight-hour SLEEP; the fire burned out under it and the body went hypothermic. Held here: the same
 * words make the bed in minutes, the pelts and hide are laid on it and are still pelts and a hide, on the ground
 * where the bed is and not in the pack; a bed is made from hides alone when there is no plant stock; with nothing
 * at all, nothing happens and no night passes. Skips without Docker.
 */
@SpringBootTest
class LiningTheBedIsNotSleepingIntegrationTest {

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

    private UUID me, chunk;
    private final Instant now = Instant.parse("2031-06-10T12:00:00Z");
    private static final String LIVE = "Use the fox pelts and animal hide to line my sleeping place inside the debris hut, "
        + "keeping the fur between my body and the cold ground.";

    @BeforeEach
    void inTheHut() {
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
        // THE TEST OWNS THE BED: one shared world, so a bed or bedding stock left here by an earlier class is cleared.
        jdbc.update("UPDATE world_object w SET lifecycle_state='DESTROYED', destroyed_at=now(), destroyed_location_id=w.current_location_id, " +
            "destroyed_cause='TEST_TEARDOWN', current_location_id=NULL FROM construction_project cp " +
            "WHERE cp.object_id=w.id AND cp.project_kind='GROUND_BED' AND w.current_location_id=? AND w.lifecycle_state='ACTIVE'", chunk);
        jdbc.update("UPDATE world_object w SET lifecycle_state='DESTROYED', destroyed_at=now(), destroyed_location_id=COALESCE(w.current_location_id, ?), " +
            "destroyed_cause='TEST_TEARDOWN', current_location_id=NULL, current_owner_id=NULL FROM item_instance ii " +
            "WHERE ii.object_id=w.id AND w.lifecycle_state='ACTIVE' AND (w.current_owner_id=? OR w.current_location_id=?) " +
            "AND ii.item_key IN ('straw_bundle','reed_bundle','thatch_bundle','plant_fiber','reed_mat','cattail_stalk','dry_grass_bundle')", chunk, me, chunk);
    }

    private int bedsHere() {
        return jdbc.queryForObject("SELECT count(*) FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "WHERE cp.project_kind='GROUND_BED' AND w.current_location_id=? AND w.lifecycle_state='ACTIVE'", Integer.class, chunk);
    }
    private int carried(String key) {
        return jdbc.queryForObject("SELECT count(*) FROM item_instance ii JOIN world_object w ON w.id=ii.object_id " +
            "WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND ii.item_key=?", Integer.class, me, key);
    }
    private int lyingHere(UUID item) {
        return jdbc.queryForObject("SELECT count(*) FROM world_object WHERE id=? AND current_location_id=? AND current_owner_id IS NULL " +
            "AND lifecycle_state='ACTIVE'", Integer.class, item, chunk);
    }

    @Test
    void theLiveSentenceLinesTheBedWithTheHidesAndNoNightPasses() {
        UUID fox1 = items.createCarriedItem(me, "fox_pelt", "Fox Pelt", now, "TEST_SEED");
        UUID fox2 = items.createCarriedItem(me, "fox_pelt", "Fox Pelt", now, "TEST_SEED");
        UUID hide = items.createCarriedItem(me, "animal_hide", "Animal hide", now, "TEST_SEED");
        items.createCarriedItem(me, "plant_fiber", "Plant fiber", now, "TEST_SEED");

        ChronicleActionService.ActionResult r = actions.resolve(LIVE);
        assertEquals("MAKE_BED", r.intent(), r::perception);
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertTrue(r.durationMinutes() < 60, () -> "minutes of handwork, not a night: " + r.durationMinutes());
        assertFalse(r.perception().toLowerCase().contains("sleep for"), r::perception);
        assertEquals(1, bedsHere());
        assertEquals(2, lyingHere(fox1) + lyingHere(fox2), "both fox pelts lie on the bed");
        assertEquals(1, lyingHere(hide), "and the hide");
        assertEquals(0, carried("fox_pelt") + carried("animal_hide"), "out of the pack");
        assertTrue(r.perception().contains("2 fox pelts") && r.perception().contains("animal hide"), r::perception);
    }

    @Test
    void hidesAloneMakeABed() {
        UUID hide = items.createCarriedItem(me, "animal_hide", "Animal hide", now, "TEST_SEED");
        ChronicleActionService.ActionResult r = actions.resolve("line my bed with the animal hide");
        assertEquals("MAKE_BED", r.intent(), r::perception);
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertEquals(1, bedsHere());
        assertEquals(1, lyingHere(hide), "the hide is still a hide, lying where the bed is");
    }

    @Test
    void withNothingToLayItIsRefusedAndNoNightPasses() {
        ChronicleActionService.ActionResult r = actions.resolve("insulate my sleeping place");
        assertEquals("MAKE_BED", r.intent(), r::perception);
        assertEquals("FAILED", r.outcome(), r::perception);
        assertEquals(0, bedsHere());
        assertTrue(r.durationMinutes() < 60, () -> "no night: " + r.durationMinutes());
    }
}
