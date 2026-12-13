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
 * A LOOK AT FOOD TELLS THE TRUTH (#1164), through the player's own words.
 *
 * <p>Chronicle 60, ill at 68 and recovering: "inspect my raw game meat" was told "It is a meal on its own, and
 * would fill you", "most of a day's strength" and "The workmanship is sound and honest" -- of snared meat, against
 * a day priced at 2,244 kcal that the body no longer spends. Held here: that meal is not most of a day for that
 * body, the fever is named as the reason, raw meat is said to want a fire and its freshness is not called safety,
 * cooked meat is not called raw, and a handful of berries is a few hours at most. Skips without Docker.
 */
@SpringBootTest
class LookingAtFoodTellsTheTruthIntegrationTest {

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
        body(100, 0);
    }

    private void body(int nutrition, int illness) {
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=?, nutrition=?, illness_severity=?, core_temperature_c=37.0, " +
            "hours_without_food=0, hours_without_water=0, sleep_debt_hours=0 WHERE chronicle_id=?", Timestamp.from(now), nutrition, illness, me);
    }

    private String inspect(String text) {
        ChronicleActionService.ActionResult r = actions.resolve(text);
        assertEquals("EXAMINE", r.intent(), () -> text + " -> " + r.perception());
        return r.perception();
    }

    @Test
    void theLiveLookAtRawMeatWhileIll() {
        items.createCarriedItem(me, "raw_game_meat", "Raw game meat", now, "TAKEN_FROM_SNARE");
        body(66, 68);
        String p = inspect("inspect my raw game meat");
        assertFalse(p.contains("most of a day"), p);
        assertFalse(p.contains("would fill you"), () -> "a full stomach is not a restored body: " + p);
        assertTrue(p.contains("fever"), () -> "the fever is why it goes less far, and is said: " + p);
        assertTrue(p.contains("It is raw") && p.contains("fire"), () -> "raw meat wants a fire, and says so: " + p);
        assertTrue(p.contains("does not tell you it is safe"), () -> "fresh is not called safe: " + p);
        assertFalse(p.toLowerCase().contains("workmanship"), p);
    }

    @Test
    void cookedMeatIsNotCalledRawAndAWellBodyIsToldNoFever() {
        items.createCarriedItem(me, "cooked_game_meat", "Cooked game meat", now, "COOKED_AT_FIRE");
        String p = inspect("inspect my cooked game meat");
        assertFalse(p.contains("It is raw"), p);
        assertFalse(p.contains("fever") || p.contains("poorly fed"), p);
        assertTrue(p.contains("at rest"), p);
    }

    @Test
    void aHandfulOfBerriesIsAFewHoursAtMost() {
        items.createCarriedItem(me, "wild_berries", "Wild berries", now, "GATHERED");
        String p = inspect("inspect my wild berries");
        assertFalse(p.contains("day of living"), p);
        assertFalse(p.contains("It is raw"), () -> "berries are not cooked food: " + p);
        assertFalse(p.toLowerCase().contains("workmanship"), p);
    }
}
