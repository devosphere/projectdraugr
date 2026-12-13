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
 * A FEVER IS NOT A WOUND (#1171), through the player's own words with AI off.
 *
 * <p>Chronicle 60, illness 96 and injury 57 (strain, nothing open), said "treat my fever using any suitable medicinal
 * supplies available in camp". It came back TREAT_WOUND / SUCCEEDED, "You press and bind the wounded place". Held here:
 * the sentence is nursing a sickness; with nothing to dose with it says so and fails, binding nothing; with an
 * infusion carried it is drunk; and a body with no fever is told there is none. Skips without Docker.
 */
@SpringBootTest
class AFeverIsNotAWoundIntegrationTest {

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

    private static final String LIVE = "treat my fever using any suitable medicinal supplies available in camp";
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

    /** Chronicle 60's body: gravely sick, strained but nothing open, clean and dry so nothing else is feeding it. */
    private void gravelySick() {
        jdbc.update("UPDATE chronicle_physiology SET illness_severity=96, injury_severity=57, blood_loss_ml=0, " +
            "hygiene_level=80, wetness_level=0, core_temperature_c=37.0 WHERE chronicle_id=?", me);
    }

    private int illness() {
        return jdbc.queryForObject("SELECT illness_severity FROM chronicle_physiology WHERE chronicle_id=?", Integer.class, me);
    }

    @Test
    void theLiveSentenceNursesTheFeverAndBindsNothing() {
        gravelySick();
        int injuryBefore = jdbc.queryForObject("SELECT injury_severity FROM chronicle_physiology WHERE chronicle_id=?", Integer.class, me);
        ChronicleActionService.ActionResult r = actions.resolve(LIVE);
        assertEquals("TREAT_ILLNESS", r.intent(), r::perception);
        assertEquals("FAILED", r.outcome(), "nothing to dose with is not a success: " + r.perception());
        assertTrue(r.perception().contains("nothing steeped or ready that treats a fever"), r.perception());
        assertFalse(r.perception().toLowerCase().contains("bind the wounded place"), r.perception());
        assertEquals(injuryBefore, jdbc.queryForObject("SELECT injury_severity FROM chronicle_physiology WHERE chronicle_id=?", Integer.class, me),
            "no wound was dressed");
        assertTrue(illness() >= 90, "and no cure was pretended: " + illness());
    }

    @Test
    void anInfusionInHandIsDrunk() {
        gravelySick();
        items.createCarriedItem(me, "herbal_infusion", "Herbal infusion", now, "TEST_SEED");
        ChronicleActionService.ActionResult r = actions.resolve(LIVE);
        assertEquals("TREAT_ILLNESS", r.intent(), r::perception);
        assertEquals("SUCCEEDED", r.outcome(), r::perception);
        assertTrue(r.perception().contains("does not break the fever"), r.perception());
        assertFalse(items.hasAtLeast(me, "herbal_infusion", 1), "the infusion was drunk");
    }

    @Test
    void noFeverIsSaidPlainly() {
        jdbc.update("UPDATE chronicle_physiology SET illness_severity=0 WHERE chronicle_id=?", me);
        ChronicleActionService.ActionResult r = actions.resolve("treat my fever");
        assertEquals("TREAT_ILLNESS", r.intent(), r::perception);
        assertTrue(r.perception().contains("do not find it"), r.perception());
    }
}
