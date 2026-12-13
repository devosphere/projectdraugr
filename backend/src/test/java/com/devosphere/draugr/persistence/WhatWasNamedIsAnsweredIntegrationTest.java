package com.devosphere.draugr.persistence;

import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.routing.ProcessMatcher;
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

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What was named is what is answered (#1125, slice 2), with the AI reader OFF: every sentence here comes from
 * the owner's play log, and each was answered about something it did not name.
 *
 * <pre>
 *   roast the earthworms over the fire          -> nothing (no row for a worm on the fire)
 *   examine my wounds                           -> a survey of the ground
 *   Inspect the animal fat (fat lying here)     -> "there is none here -- not in the pack, not on this ground"
 *   Soften the unfired clay pot ... knead it back into a workable clay lump for daubing the smoke vent
 *                                               -> smoking meat, fish or fowl
 *   Bake the pot ... into a watertight drinking vessel
 *                                               -> DRINK ("no water here fit to drink")
 *   Leave my primitive spear inside the hut     -> the hut assembly ("more than one thing you could build")
 *   carve a stick to stir the fire              -> MARK ("nothing to drive into the ground")
 * </pre>
 *
 * <p>Each is asserted by what the WORLD holds afterwards, not only by the sentence's routing. Skips without Docker.
 */
@SpringBootTest
class WhatWasNamedIsAnsweredIntegrationTest {

    @BeforeAll static void startDatabase() { DraugrDatabase.start(); }
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry r) { DraugrDatabase.register(r); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired ProcessMatcher matcher;
    @Autowired JdbcTemplate jdbc;

    UUID me;

    @BeforeEach
    void aChronicle() {
        if (worldGenesis.current() == null) { worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault()); ecology.seed(); }
        me = chronicles.awaken().id();
        // JUNE, MID-MORNING (reference: clock-dependent tests). Several of these acts are close work, refused in
        // the dark; the shared clock starts at the real date and runs on with every act, so an unpinned run that
        // reached dusk was refused for the light and not for what this test measures. Pinned per test.
        java.sql.Timestamp morning = java.sql.Timestamp.from(java.time.Instant.parse("2031-06-10T09:00:00Z"));
        jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", morning);
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=? WHERE chronicle_id=?", morning, me);
    }

    @Test
    void earthwormsRoastOverTheFireAndAreEaten() {
        carry("earthworm", 2);
        build("STONE_FIRE_PIT", true);
        ChronicleActionService.ActionResult roast = actions.resolve("roast the earthworms over the fire");
        assertEquals("SUCCEEDED", roast.outcome(), roast.perception());
        assertEquals(1, carried("roasted_earthworm"), roast.perception());
        assertEquals(1, carried("earthworm"));
        ChronicleActionService.ActionResult eat = actions.resolve("eat the roasted earthworm");
        assertEquals("SUCCEEDED", eat.outcome(), eat.perception());
        assertEquals(0, carried("roasted_earthworm"));
    }

    @Test
    void myWoundsAreMyBodyNotTheGround() {
        ChronicleActionService.ActionResult r = actions.resolve("examine my wounds");
        assertEquals("SUCCEEDED", r.outcome());
        assertTrue(r.perception().startsWith("You go over yourself"), r.perception());
    }

    @Test
    void whatLiesHereCanBeInspected() {
        lay("animal_fat");
        ChronicleActionService.ActionResult r = actions.resolve("Inspect the animal fat");
        assertEquals("SUCCEEDED", r.outcome(), r.perception());
        assertTrue(r.perception().contains("animal fat"), r.perception());
        // And something nowhere at all is still refused, in the same words as before.
        ChronicleActionService.ActionResult none = actions.resolve("Inspect the beeswax");
        assertEquals("FAILED", none.outcome(), none.perception());
    }

    @Test
    void anUnfiredPotGoesBackToClay() {
        String sentence = "Soften the unfired clay pot with a little spring water and knead it back into a workable "
            + "clay lump for daubing the smoke vent.";
        assertEquals("reclaim_unfired_clay", matcher.match(sentence));
        carry("unfired_vessel", 1);
        build("WELL", false);
        int lumps = carried("clay_lump");
        ChronicleActionService.ActionResult r = actions.resolve(sentence);
        assertEquals("SUCCEEDED", r.outcome(), r.perception());
        assertEquals(0, carried("unfired_vessel"));
        assertEquals(lumps + 1, carried("clay_lump"));
    }

    @Test
    void aDrinkingVesselIsBakedNotDrunk() {
        String sentence = "Bake the pot I am carrying in the hot coals, heating it gradually until the clay is hardened "
            + "into a watertight drinking vessel.";
        carry("unfired_vessel", 1);
        build("STONE_FIRE_PIT", true);
        int pots = carried("clay_pot");
        ChronicleActionService.ActionResult r = actions.resolve(sentence);
        assertEquals("SUCCEEDED", r.outcome(), r.perception());
        assertEquals(0, carried("unfired_vessel"));
        assertEquals(pots + 1, carried("clay_pot"));
    }

    @Test
    void aSpearIsLeftInsideAHutThatStands() {
        carry("primitive_spear", 1);
        ChronicleActionService.ActionResult none = actions.resolve("Leave my primitive spear inside the hut");
        assertEquals("FAILED", none.outcome(), none.perception());
        assertTrue(none.perception().contains("No finished hut"), none.perception());
        assertEquals(1, carried("primitive_spear"));

        build("DEBRIS_HUT", false);
        ChronicleActionService.ActionResult left = actions.resolve("Leave my primitive spear inside the hut");
        assertEquals("SUCCEEDED", left.outcome(), left.perception());
        assertEquals("You leave the primitive spear inside the debris hut.", left.perception());
        assertEquals(0, carried("primitive_spear"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM world_object w JOIN item_instance i ON i.object_id=w.id "
            + "WHERE i.item_key='primitive_spear' AND w.current_location_id=? AND w.current_owner_id IS NULL",
            Integer.class, here()));
    }

    @Test
    void aStickToStirTheFireIsAPoker() {
        assertEquals("make_fire_poker", matcher.match("carve a stick to stir the fire"));
        carry("dry_branch", 1);
        carry("stone_knife", 1);
        ChronicleActionService.ActionResult r = actions.resolve("carve a stick to stir the fire");
        assertEquals("SUCCEEDED", r.outcome(), r.perception());
        assertFalse(r.perception().contains("marker"), r.perception());
        assertEquals(1, carried("fire_poker"));
    }

    private UUID here() {
        return jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
    }

    private void carry(String key, int n) {
        String name = jdbc.queryForObject("SELECT display_name FROM item_definition WHERE item_key=?", String.class, key);
        for (int i = 0; i < n; i++) {
            UUID id = UUID.randomUUID();
            jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM',?,?)", id, name, me);
            jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,?,'SOUND')", id, key);
        }
    }

    private void lay(String key) {
        String name = jdbc.queryForObject("SELECT display_name FROM item_definition WHERE item_key=?", String.class, key);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'ITEM',?,?)", id, name, here());
        jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,?,'SOUND')", id, key);
    }

    private int carried(String key) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM world_object w JOIN item_instance i ON i.object_id=w.id "
            + "WHERE i.item_key=? AND w.current_owner_id=? AND w.lifecycle_state='ACTIVE'", Integer.class, key, me);
    }

    /** A finished structure on this tile, dated from the simulation clock; a fire pit is lit. */
    private void build(String kind, boolean lit) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION',?,?)",
            id, kind.toLowerCase().replace('_', ' '), here());
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,integrity_percent," +
            "last_structural_update,completed_at) VALUES (?,?,'COMPLETED',100,100," +
            "(SELECT simulated_at FROM simulation_clock WHERE id=1),(SELECT simulated_at FROM simulation_clock WHERE id=1))", id, kind);
        if (lit) jdbc.update("INSERT INTO fire_state (construction_id,active,fuel_minutes,last_updated_at) VALUES (?,true,600," +
            "(SELECT simulated_at FROM simulation_clock WHERE id=1))", id);
    }
}
