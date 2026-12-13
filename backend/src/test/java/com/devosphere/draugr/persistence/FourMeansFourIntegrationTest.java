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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * FOUR MEANS FOUR, WHETHER STORED OR PICKED UP (#1157), through the player's own words.
 *
 * <p>Chronicle 60: "Store four dry branches in the woven basket" moved one and said "the dry branch", leaving seven
 * carried; "pick up 2 dry branches" took one, and the second was still on the ground. Dropping already honoured a
 * count (#1038). Held here: words and digits alike, the shortfall said when there are fewer or no room, items
 * already in the basket never counted twice, and an unnumbered request still moving one. Skips without Docker.
 */
@SpringBootTest
class FourMeansFourIntegrationTest {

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

    private UUID me, ground, basket;
    private final Instant now = Instant.parse("2031-06-10T12:00:00Z");

    @BeforeEach
    void aBasketAndNothingElse() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary s = chronicles.awaken();
        assertNotNull(s, "awakening must produce a living Chronicle");
        me = s.id();
        ground = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        clearAway();
        basket = items.createCarriedItem(me, "woven_basket", "Woven basket", now, "TEST_SEED");
        jdbc.update("INSERT INTO container_properties (object_id,max_mass_grams,max_volume_ml,access_state) VALUES (?,12000,20000,'OPEN')", basket);
        // Standing on the ground in reach, as a camp store does: a 12-litre basket in the pack leaves no room for eight branches.
        jdbc.update("UPDATE world_object SET current_owner_id=NULL, current_location_id=? WHERE id=?", ground, basket);
    }

    /**
     * The suite shares one Chronicle, and pick-up reads the ground: RETIRE what this class carried or left here,
     * so neither this class nor the next finds a branch it did not put down.
     */
    @AfterEach
    void clearAway() {
        jdbc.update("DELETE FROM equipment_attachment WHERE chronicle_id=?", me);
        jdbc.update("WITH RECURSIVE mine(id) AS (SELECT id FROM world_object WHERE lifecycle_state='ACTIVE' AND object_type='ITEM' " +
            "  AND (current_owner_id=? OR (current_owner_id IS NULL AND current_location_id=?)) " +
            "  UNION ALL SELECT ic.item_id FROM item_containment ic JOIN mine m ON m.id=ic.container_id) " +
            "UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), destroyed_cause='TEST_TEARDOWN', " +
            "destroyed_location_id=?, current_owner_id=NULL, current_location_id=NULL WHERE id IN (SELECT id FROM mine)", me, ground, ground);
    }

    private void carry(int n) {
        for (int i = 0; i < n; i++) items.createCarriedItem(me, "dry_branch", "Dry branch", now, "TEST_SEED");
    }

    private void onTheGround(int n) {
        for (int i = 0; i < n; i++) {
            UUID b = items.createCarriedItem(me, "dry_branch", "Dry branch", now, "TEST_SEED");
            jdbc.update("UPDATE world_object SET current_owner_id=NULL, current_location_id=? WHERE id=?", ground, b);
        }
    }

    private int inTheBasket() {
        return jdbc.queryForObject("SELECT count(*) FROM item_containment ic JOIN item_instance i ON i.object_id=ic.item_id " +
            "WHERE ic.container_id=? AND i.item_key='dry_branch'", Integer.class, basket);
    }

    private int loose() {
        return jdbc.queryForObject("SELECT count(*) FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
            "WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND i.item_key='dry_branch'", Integer.class, me);
    }

    private int lying() {
        return jdbc.queryForObject("SELECT count(*) FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
            "WHERE w.current_owner_id IS NULL AND w.current_location_id=? AND w.lifecycle_state='ACTIVE' AND i.item_key='dry_branch'", Integer.class, ground);
    }

    private ChronicleActionService.ActionResult say(String text, String intent) {
        ChronicleActionService.ActionResult r = actions.resolve(text);
        assertEquals(intent, r.intent(), () -> text + " -> " + r.perception());
        return r;
    }

    @Test
    void storeFourMovesFourInWordsAndInDigits() {
        carry(8);
        ChronicleActionService.ActionResult r = say("Store four dry branches in the woven basket", "STORE");
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertEquals(4, inTheBasket(), r::perception);
        assertEquals(4, loose());
        assertTrue(r.perception().contains("4 dry branches"), r::perception);

        // The four already inside are not counted again: two more means six inside, two left loose.
        ChronicleActionService.ActionResult more = say("store 2 dry branches in the woven basket", "STORE");
        assertEquals(6, inTheBasket(), more::perception);
        assertEquals(2, loose());
        assertEquals(6, jdbc.queryForObject("SELECT count(DISTINCT item_id) FROM item_containment WHERE container_id=?", Integer.class, basket),
            "no branch is in the basket twice");
    }

    @Test
    void askingForMoreThanYouHaveStoresWhatThereIsAndSaysSo() {
        carry(2);
        ChronicleActionService.ActionResult r = say("store four dry branches in the woven basket", "STORE");
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertEquals(2, inTheBasket());
        assertTrue(r.perception().contains("You meant to store 4; that is all of them there were."), r::perception);
    }

    @Test
    void aBasketWithRoomForTwoTakesTwoAndSaysWhyNotMore() {
        carry(4);
        jdbc.update("UPDATE container_properties SET max_mass_grams=800 WHERE object_id=?", basket); // two branches at 350 g
        ChronicleActionService.ActionResult r = say("store four dry branches in the woven basket", "STORE");
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertEquals(2, inTheBasket());
        assertEquals(2, loose());
        assertTrue(r.perception().contains("the woven basket has no room for more"), r::perception);

        ChronicleActionService.ActionResult full = say("store a dry branch in the woven basket", "STORE");
        assertEquals("FAILED", full.outcome(), "a full basket does not claim success: " + full.perception());
        assertEquals(2, inTheBasket());
    }

    @Test
    void pickUpTwoTakesTwoAndMoreThanThereAreIsSaid() {
        onTheGround(2);
        ChronicleActionService.ActionResult r = say("pick up 2 dry branches", "PICK_UP");
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertEquals(2, loose(), r::perception);
        assertEquals(0, lying());
        assertTrue(r.perception().contains("2 dry branches"), r::perception);

        onTheGround(2);
        ChronicleActionService.ActionResult three = say("pick up three dry branches", "PICK_UP");
        assertEquals(4, loose(), three::perception);
        assertTrue(three.perception().contains("You meant to take 3; that is all of them there were."), three::perception);
    }

    @Test
    void anUnnumberedRequestStillMovesOne() {
        onTheGround(3);
        ChronicleActionService.ActionResult r = say("pick up the dry branch", "PICK_UP");
        assertEquals(1, loose());
        assertEquals("You take up the dry branch and add it to what you carry.", r.perception());
        ChronicleActionService.ActionResult s = say("store the dry branch in the woven basket", "STORE");
        assertEquals(1, inTheBasket());
        assertEquals("You place the dry branch into the woven basket.", s.perception());
    }
}
