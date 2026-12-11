package com.devosphere.draugr.persistence;

import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.audit.PersistentStateAuditor;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.BeforeAll;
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

/** Story #126 - the new early-defence/concealment/escape items complete the catalogue. */
@SpringBootTest
class DefenceCompletionIntegrationTest {

    @BeforeAll static void startDatabase() { DraugrDatabase.start(); }
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired PhysicalItemService items;
    @Autowired PersistentStateAuditor auditor;
    @Autowired JdbcTemplate jdbc;

    @Test
    void defensiveGearIsMadeAndCatalogueComplete() {
        if (worldGenesis.current() == null) { worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault()); ecology.seed(); }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary);
        UUID chronicle = summary.id();
        jdbc.update("UPDATE chronicle_carry_capacity SET sustained_mass_grams=100000000, direct_bulk_ml=100000000, maximum_single_lift_grams=100000000 WHERE chronicle_id=?", chronicle);

        Instant now = Instant.now();
        items.createCarriedItem(chronicle, "dry_branch", "Dry branch", now, "TEST_FIXTURE");
        var made = actions.resolve("make a walking staff");
        assertEquals("SUCCEEDED", made.outcome(), () -> "making a walking staff must succeed: " + made.perception());
        assertTrue(items.hasAtLeast(chronicle, "walking_staff", 1), "a walking staff must now be in hand");

        assertEquals(14, (int) jdbc.queryForObject(
            "SELECT COUNT(*) FROM item_definition WHERE item_key IN ('brush_screen','reed_screen','noise_dampening_wrap','firebrand','stone_lantern_cover'," +
            "'warning_rattle','whistle','smoke_signal_bundle','fire_poker','walking_staff','climbing_rope','simple_grapnel','emergency_cache_bundle','waterproof_fire_cache')", Integer.class));
        // Mapped equivalents for the rest of #126 exist too (spot-check).
        assertEquals(6, (int) jdbc.queryForObject(
            "SELECT COUNT(*) FROM item_definition WHERE item_key IN ('rawhide_shield','camouflage_cloak','hide_screen','resin_torch','tracking_marker_bundle','leather_wound_wrap')", Integer.class));

        assertTrue(auditor.inspect().consistent(), () -> "Auditor: " + auditor.inspect().violations());
    }
}
