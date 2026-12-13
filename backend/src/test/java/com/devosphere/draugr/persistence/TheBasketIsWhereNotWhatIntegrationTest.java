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
 * THE BASKET IS WHERE, NOT WHAT (#1159), through the player's own words.
 *
 * <p>Chronicle 60: "Take the dry branch from the woven basket" was refused with "You cannot carry the woven basket":
 * pick-up took the longest name anywhere in the sentence, and the place outranked the thing. Held here: the thing is
 * what is named before "from"/"out of"/"in", and it is taken from the container named after it; a count still
 * counts; asking a basket for what it does not hold says so; and asking for the basket itself still takes the basket.
 * Skips without Docker.
 */
@SpringBootTest
class TheBasketIsWhereNotWhatIntegrationTest {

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

    private boolean basketCarried() {
        return me.equals(jdbc.queryForObject("SELECT current_owner_id FROM world_object WHERE id=?", UUID.class, basket));
    }

    /** Two branches in the basket, one lying beside it on the ground. */
    private void twoInTheBasketOneBeside() {
        carry(2);
        assertEquals("SUCCEEDED", say("store 2 dry branches in the woven basket", "STORE").outcome());
        assertEquals(2, inTheBasket());
        onTheGround(1);
    }

    @Test
    void theLiveSentenceTakesTheBranchAndLeavesTheBasket() {
        twoInTheBasketOneBeside();
        ChronicleActionService.ActionResult r = say("Take the dry branch from the woven basket", "PICK_UP");
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertTrue(!r.perception().contains("woven basket — your load"), r::perception);
        assertTrue(r.perception().contains("dry branch"), r::perception);
        assertEquals(1, loose(), "the branch is in hand: " + r.perception());
        assertEquals(1, inTheBasket(), "and it came out of the basket");
        assertEquals(1, lying(), "the branch beside the basket is not the one named");
        assertTrue(!basketCarried(), "the basket is where it was taken from, not what was taken");
    }

    @Test
    void aCountTakesThatManyOutOfTheBasketOnly() {
        twoInTheBasketOneBeside();
        ChronicleActionService.ActionResult r = say("take 2 dry branches out of the woven basket", "PICK_UP");
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertEquals(2, loose(), r::perception);
        assertEquals(0, inTheBasket());
        assertEquals(1, lying(), "only the basket was asked, so the one beside it stays");
        assertTrue(!basketCarried());
    }

    @Test
    void askingTheBasketForWhatItDoesNotHoldSaysSo() {
        onTheGround(1);
        ChronicleActionService.ActionResult r = say("take the dry branch from the woven basket", "PICK_UP");
        assertEquals("FAILED", r.outcome(), r::perception);
        assertTrue(r.perception().contains("You look in the woven basket"), r::perception);
        assertEquals(1, lying(), "the branch on the ground was not what was asked for");
        assertTrue(!basketCarried());
    }

    @Test
    void askingForTheBasketStillTakesTheBasket() {
        twoInTheBasketOneBeside();
        ChronicleActionService.ActionResult r = say("pick up the woven basket", "PICK_UP");
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertTrue(basketCarried(), r::perception);
        assertEquals(2, inTheBasket(), "what was in it goes with it");
    }
}
