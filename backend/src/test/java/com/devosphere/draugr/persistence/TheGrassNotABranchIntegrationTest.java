package com.devosphere.draugr.persistence;

import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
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
 * The grass, not a branch (#1206). At a cold pit with only a dry grass bundle, "feed the dry grass to the fire"
 * was answered "You handle the branch near the cold stones, then take it back." -- a branch the Chronicle did not
 * have, at a fire that was not burning. Feeding burned dry branches whatever was named and had one line for every
 * refusal. Skips without Docker.
 */
@SpringBootTest
class TheGrassNotABranchIntegrationTest {

    @BeforeAll static void startDatabase() { DraugrDatabase.start(); }
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry r) { DraugrDatabase.register(r); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired JdbcTemplate jdbc;

    UUID me;

    @BeforeEach
    void aChronicleWithNoFuelAndNoFire() {
        if (worldGenesis.current() == null) { worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault()); ecology.seed(); }
        me = chronicles.awaken().id();
        // THE TEST OWNS THE PACK AND THE GROUND: the class's tests share one world.
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', current_owner_id=NULL WHERE current_owner_id=? " +
            "AND id IN (SELECT object_id FROM item_instance WHERE item_key IN ('dry_branch','dry_grass_bundle'))", me);
        jdbc.update("UPDATE fire_state SET active=false, fuel_minutes=0 WHERE construction_id IN (SELECT w.id FROM world_object w " +
            "WHERE w.current_location_id=?)", here());
    }

    @Test
    void aColdPitWithOnlyGrassSaysTheFireIsNotBurningAndNamesNoBranch() {
        pit(false);
        carry("dry_grass_bundle", 1);
        ChronicleActionService.ActionResult r = actions.resolve("feed the dry grass to the fire");
        assertEquals("FEED_FIRE", r.intent());
        assertEquals("FAILED", r.outcome(), r.perception());
        assertTrue(r.perception().startsWith("There is no fire burning here"), r.perception());
        assertFalse(r.perception().toLowerCase().contains("branch"), () -> "no branch was carried: " + r.perception());
        assertEquals(1, carried("dry_grass_bundle"), "nothing is spent on a cold pit");
    }

    @Test
    void grassAskedForIsGrassSpentAndTheBranchesAreKept() {
        UUID fire = pit(true);
        carry("dry_grass_bundle", 2);
        carry("dry_branch", 3);
        int before = fuel(fire);
        ChronicleActionService.ActionResult r = actions.resolve("feed the dry grass to the fire");
        assertEquals("SUCCEEDED", r.outcome(), r.perception());
        assertTrue(r.perception().contains("dry grass"), r.perception());
        assertEquals(1, carried("dry_grass_bundle"), "one bundle went on");
        assertEquals(3, carried("dry_branch"), "and no branch kept back for the night was spent");
        // The act itself takes minutes the fire burns through, so the gain is read as a range, not to the minute.
        int afterGrass = fuel(fire);
        assertTrue(afterGrass - before <= 5, () -> "grass flares: at most five minutes, not a branch's forty-five; gained " + (afterGrass - before));

        ChronicleActionService.ActionResult wood = actions.resolve("feed the fire");
        assertEquals("SUCCEEDED", wood.outcome(), wood.perception());
        assertEquals(2, carried("dry_branch"), "a plain feeding is still a dry branch");
        assertEquals(1, carried("dry_grass_bundle"));
        int gained = fuel(fire) - afterGrass;
        assertTrue(gained > 30 && gained <= 45, () -> "a branch keeps it about forty-five minutes; gained " + gained);
    }

    @Test
    void aLitFireWithOnlyGrassRefusesTheWoodItHasNotGotAndSaysSo() {
        pit(true);
        carry("dry_grass_bundle", 1);
        ChronicleActionService.ActionResult r = actions.resolve("feed the fire");
        assertEquals("FAILED", r.outcome(), r.perception());
        assertTrue(r.perception().startsWith("You have no dry wood"), r.perception());
        assertTrue(r.perception().contains("dry grass"), r.perception());
        assertEquals(1, carried("dry_grass_bundle"), "grass not asked for is not spent");
    }

    @Test
    void noGrassAtALitFireIsSaidPlainly() {
        pit(true);
        carry("dry_branch", 1);
        ChronicleActionService.ActionResult r = actions.resolve("feed the dry grass to the fire");
        assertEquals("FAILED", r.outcome(), r.perception());
        assertEquals("You have no dry grass to put on the fire.", r.perception().split("(?<=\\.) ")[0]);
        assertEquals(1, carried("dry_branch"));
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

    private int carried(String key) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM world_object w JOIN item_instance i ON i.object_id=w.id "
            + "WHERE i.item_key=? AND w.current_owner_id=? AND w.lifecycle_state='ACTIVE'", Integer.class, key, me);
    }

    private int fuel(UUID pit) {
        return jdbc.queryForObject("SELECT fuel_minutes FROM fire_state WHERE construction_id=?", Integer.class, pit);
    }

    /** A finished stone fire pit on this tile, lit with an hour of fuel or cold and empty. */
    private UUID pit(boolean lit) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION','Stone fire pit',?)", id, here());
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,integrity_percent," +
            "last_structural_update,completed_at) VALUES (?,'STONE_FIRE_PIT','COMPLETED',100,100," +
            "(SELECT simulated_at FROM simulation_clock WHERE id=1),(SELECT simulated_at FROM simulation_clock WHERE id=1))", id);
        if (lit) jdbc.update("INSERT INTO fire_state (construction_id,active,fuel_minutes,last_updated_at) VALUES (?,true,60," +
            "(SELECT simulated_at FROM simulation_clock WHERE id=1))", id);
        return id;
    }
}
