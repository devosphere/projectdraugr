package com.devosphere.draugr.persistence;

import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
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

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Water you carried washes, when you say so (#1205). On a dry camp, a folded bark cup filled at the river:
 *
 * <pre>
 *   Wash my hands with water from the cup  -> WASH FAILED "there is no water here"
 *   boil water                             -> BOIL_WATER SUCCEEDED, from that same cup
 * </pre>
 *
 * The wash asked the ground and never the pack. Carried water is drinking water, so it is spent only when the
 * sentence names it, one measure at a time; a plain wash keeps it. Skips without Docker.
 */
@SpringBootTest
class WaterYouCarriedWashesIntegrationTest {

    @BeforeAll static void startDatabase() { DraugrDatabase.start(); }
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry r) { DraugrDatabase.register(r); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired PhysicalItemService items;
    @Autowired JdbcTemplate jdbc;

    UUID me;

    @BeforeEach
    void aChronicleOnDryGround() {
        if (worldGenesis.current() == null) { worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault()); ecology.seed(); }
        me = chronicles.awaken().id();
        // THE TEST OWNS THE PACK. The class's tests share one world, and a vessel or a measure another test left
        // carried would be washed with here. Water, vessels and soap are taken out of the world before each.
        jdbc.update("WITH RECURSIVE carried(id) AS (SELECT id FROM world_object WHERE current_owner_id=? " +
            "  UNION ALL SELECT ic.item_id FROM item_containment ic JOIN carried c ON c.id=ic.container_id) " +
            "UPDATE world_object w SET lifecycle_state='DESTROYED', current_owner_id=NULL, current_location_id=NULL " +
            "FROM carried c JOIN item_instance i ON i.object_id=c.id WHERE w.id=c.id " +
            "AND i.item_key IN ('raw_water','filtered_water','clean_water','folded_bark_cup','waterskin','soap')", me);
        UUID here = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        // Dry ground, owned by this test: no stream, spring or pool on the tile, and not a wet biome.
        jdbc.update("UPDATE world_chunk SET biome='GRASSLAND' WHERE id=? AND biome IN ('WETLAND','RIVER_BANK')", here);
        jdbc.update("DELETE FROM ecology_site WHERE chunk_id=? AND site_category='WATER'", here);
        ChronicleActionService.ActionResult dry = actions.resolve("wash my hands");
        assertEquals("FAILED", dry.outcome(), () -> "the fixture is dry ground: " + dry.perception());
        jdbc.update("UPDATE chronicle_physiology SET hygiene_level=10 WHERE chronicle_id=?", me);
    }

    @Test
    void aFilledCupWashesHandsOnceAndIsThenEmpty() {
        carry("folded_bark_cup");
        assertEquals(1, items.fillWaterVessels(me, "raw_water", "Raw water", 1, Instant.now()).measures());

        ChronicleActionService.ActionResult r = actions.resolve("Wash my hands with water from the cup");
        assertEquals("SUCCEEDED", r.outcome(), r.perception());
        assertTrue(r.perception().contains("folded bark cup"), r.perception());
        assertEquals(0, measures("raw_water"), "the measure is spent");
        assertEquals(22, hygiene(), "a hand wash lifts 12, less than a stream's 28");

        ChronicleActionService.ActionResult again = actions.resolve("Wash my hands with water from the cup");
        assertEquals("FAILED", again.outcome(), again.perception());
        assertEquals(22, hygiene(), "and the same water cannot wash twice");
        ChronicleActionService.ActionResult boil = actions.resolve("boil water");
        assertEquals(0, measures("clean_water"), () -> "nor be boiled after it was washed with: " + boil.perception());
    }

    @Test
    void aPlainWashKeepsTheDrinkingWater() {
        carry("folded_bark_cup");
        items.fillWaterVessels(me, "raw_water", "Raw water", 1, Instant.now());
        ChronicleActionService.ActionResult r = actions.resolve("wash my hands");
        assertEquals("FAILED", r.outcome(), r.perception());
        assertTrue(r.perception().contains("You do carry water"), r.perception());
        assertEquals(1, measures("raw_water"));
        assertEquals(10, hygiene());
    }

    @Test
    void theUnboiledWaterGoesFirstAndTheVesselNamedIsTheOneUsed() {
        carry("waterskin");
        assertEquals("waterskin", items.fillWaterVessels(me, "clean_water", "Boiled water", 1, Instant.now()).vessel());
        carry("folded_bark_cup");
        assertEquals("folded bark cup", items.fillWaterVessels(me, "raw_water", "Raw water", 1, Instant.now()).vessel());
        assertEquals(1, measures("clean_water"));
        assertEquals(1, measures("raw_water"));

        ChronicleActionService.ActionResult r = actions.resolve("wash my face with my water");
        assertEquals("SUCCEEDED", r.outcome(), r.perception());
        assertEquals(0, measures("raw_water"), "unboiled water goes first: a wash needs none of what boiling bought");
        assertEquals(1, measures("clean_water"));

        ChronicleActionService.ActionResult skin = actions.resolve("wash my hands with water from the waterskin");
        assertEquals("SUCCEEDED", skin.outcome(), skin.perception());
        assertTrue(skin.perception().contains("waterskin"), skin.perception());
        assertEquals(0, measures("clean_water"));
    }

    @Test
    void aNamedVesselThatIsDryIsSaidToBeDryAndTheOtherIsKept() {
        carry("folded_bark_cup");
        items.fillWaterVessels(me, "raw_water", "Raw water", 1, Instant.now());
        carry("waterskin");
        ChronicleActionService.ActionResult r = actions.resolve("wash my hands with water from the waterskin");
        assertEquals("FAILED", r.outcome(), r.perception());
        assertTrue(r.perception().startsWith("The waterskin is empty"), r.perception());
        assertEquals(1, measures("raw_water"), "the cup's water is not poured instead");
        assertEquals(10, hygiene());
    }

    @Test
    void anEmptyCupIsSaidToBeEmpty() {
        carry("folded_bark_cup");
        ChronicleActionService.ActionResult r = actions.resolve("Wash my hands with water from the cup");
        assertEquals("FAILED", r.outcome(), r.perception());
        assertTrue(r.perception().startsWith("The folded bark cup is empty"), r.perception());
        assertEquals(10, hygiene());
    }

    private void carry(String key) {
        String name = jdbc.queryForObject("SELECT display_name FROM item_definition WHERE item_key=?", String.class, key);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM',?,?)", id, name, me);
        jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,?,'SOUND')", id, key);
    }

    private int measures(String key) {
        return jdbc.queryForObject(
            "WITH RECURSIVE carried(id) AS (SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE' " +
            "  UNION ALL SELECT ic.item_id FROM item_containment ic JOIN carried c ON c.id=ic.container_id " +
            "  JOIN world_object o ON o.id=ic.item_id WHERE o.lifecycle_state='ACTIVE') " +
            "SELECT COUNT(*) FROM carried c JOIN item_instance i ON i.object_id=c.id WHERE i.item_key=?", Integer.class, me, key);
    }

    private int hygiene() {
        return jdbc.queryForObject("SELECT hygiene_level FROM chronicle_physiology WHERE chronicle_id=?", Integer.class, me);
    }
}
