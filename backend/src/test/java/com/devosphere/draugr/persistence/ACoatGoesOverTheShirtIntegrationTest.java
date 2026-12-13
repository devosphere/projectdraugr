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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A COAT GOES OVER THE SHIRT, AND OFF THE ARMS (#1170), through the player's own words.
 *
 * <p>Chronicle 60 sewed a hide coat and said "Wear the hide coat". The Equipment panel showed it beside the shirt in
 * the inner layer (a panel defect, held by frontend/src/equipment.test.ts), and the Load panel still counted it as
 * carried directly, filling the bulk the next wood trip needed. Held here: the coat is worn on the OUTER layer the
 * catalogue gives it, and once worn it takes no direct bulk, while its weight is still carried. Skips without Docker.
 */
@SpringBootTest
class ACoatGoesOverTheShirtIntegrationTest {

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
    void awake() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary s = chronicles.awaken();
        assertNotNull(s, "awakening must produce a living Chronicle");
        me = s.id();
        jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", Timestamp.from(now));
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=?, hours_without_food=0, hours_without_water=0, sleep_debt_hours=0 " +
            "WHERE chronicle_id=?", Timestamp.from(now), me);
    }

    @Test
    void theLiveCoatIsWornOuterAndLeavesTheArmsFree() {
        UUID coat = items.createCarriedItem(me, "hide_coat", "Hide coat", now, "TEST_SEED");
        int coatMl = jdbc.queryForObject("SELECT object_volume_ml(?)", Integer.class, coat);
        int coatG = jdbc.queryForObject("SELECT object_mass_grams(?)", Integer.class, coat);
        assertTrue(coatMl > 0, "the catalogue gives a hide coat some bulk to lose");
        PhysicalItemService.LoadState carried = items.currentLoad(me);

        ChronicleActionService.ActionResult r = actions.resolve("Wear the hide coat");
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertEquals("OUTER", jdbc.queryForObject("SELECT layer FROM equipment_attachment WHERE item_id=?", String.class, coat),
            "a coat goes over what is under it");

        PhysicalItemService.LoadState worn = items.currentLoad(me);
        assertEquals(carried.bulkMl() - coatMl, worn.bulkMl(), "worn, it is out of the arms");
        assertEquals(carried.massGrams(), worn.massGrams(), "and its weight is still carried");
        assertEquals(coatG > 0, worn.massGrams() >= coatG);
    }

    @Test
    void aThingHeldIsStillInTheArms() {
        UUID knife = items.createCarriedItem(me, "stone_knife", "Stone knife", now, "TEST_SEED");
        int knifeMl = jdbc.queryForObject("SELECT object_volume_ml(?)", Integer.class, knife);
        int before = items.currentLoad(me).bulkMl();
        String[] held = jdbc.queryForObject("SELECT body_position, layer FROM item_equipment_compatibility WHERE item_key='stone_knife' " +
            "AND layer IN ('CARRIED','ATTACHED') ORDER BY layer LIMIT 1", (rs, i) -> new String[]{rs.getString(1), rs.getString(2)});
        items.equip(knife, held[0], held[1]);
        assertEquals(before, items.currentLoad(me).bulkMl(), "held is not worn: " + knifeMl + " ml still counts");
    }
}
