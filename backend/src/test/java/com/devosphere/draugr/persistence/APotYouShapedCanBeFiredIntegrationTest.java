package com.devosphere.draugr.persistence;

import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.ai.LanguageModel;
import com.devosphere.draugr.ai.RuntimeAuthoringService;
import com.devosphere.draugr.audit.PersistentStateAuditor;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.simulation.SimulationTickService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A POT YOU SHAPED CAN BE FIRED (#1158): clay, shaped by an authored recipe, fired as that same thing, into a pot
 * that holds water.
 *
 * <p>Chronicle 60 improvised pottery and was handed unfired_clay_pot_cf8f0cf00, a key made for it alone. The
 * catalogue's own firing, fire_vessel, takes unfired_vessel, so "fire the unfired clay pot" was refused, and told
 * the Chronicle that the vessel "lies wherever you last set it down". Held here, with the same STUB language model
 * RuntimeAuthorPipelineIntegrationTest uses (a dummy key, no network; no AI runs): a draft whose output the
 * catalogue already makes is written as the catalogue's item, so the next stage takes it, and the fired pot is a
 * water vessel; a draft too light to make that item keeps its own key, so no recipe creates matter. Skips without
 * Docker.
 */
@SpringBootTest
@TestPropertySource(properties = {"draugr.ai.enabled=true", "draugr.ai.api-key=test-stub-key-not-real"})
class APotYouShapedCanBeFiredIntegrationTest {

    /** The Interpreter declines and QA passes; the Architect shapes a full pot of two lumps, or a little one of one. */
    @TestConfiguration
    static class StubAiConfig {
        @Bean
        @Primary
        LanguageModel stubLanguageModel() {
            String full = "{\"processKey\":\"shape_clay_pot\",\"category\":\"CRAFT\","
                + "\"keywords\":\"shape the clay into a pot,shape\",\"subjects\":\"clay,pot\","
                + "\"toolClass\":null,\"inputs\":[{\"itemKey\":\"clay_lump\",\"quantity\":2}],"
                + "\"outputItemKey\":\"unfired_clay_pot\",\"outputQty\":1,"
                + "\"narration\":\"You coil and pinch the clay into a pot and smooth its walls.\","
                + "\"newItems\":[{\"itemKey\":\"unfired_clay_pot\",\"displayName\":\"Unfired clay pot\","
                + "\"category\":\"MATERIAL\",\"unitMassGrams\":1400,\"unitVolumeMl\":1500}]}";
            String little = "{\"processKey\":\"shape_little_clay_pot\",\"category\":\"CRAFT\","
                + "\"keywords\":\"shape a little pot,shape\",\"subjects\":\"clay,pot\","
                + "\"toolClass\":null,\"inputs\":[{\"itemKey\":\"clay_lump_surface\",\"quantity\":1}],"
                + "\"outputItemKey\":\"unfired_clay_pot\",\"outputQty\":1,"
                + "\"narration\":\"You pinch a little pot from the clay.\","
                + "\"newItems\":[{\"itemKey\":\"unfired_clay_pot\",\"displayName\":\"Unfired clay pot\","
                + "\"category\":\"MATERIAL\",\"unitMassGrams\":800,\"unitVolumeMl\":800}]}";
            return (model, system, user) -> {
                if (system == null) return Optional.empty();
                if (system.contains("a sequence of EXISTING")) return Optional.empty();
                if (system.contains("author ONE primitive-survival"))
                    return Optional.of(user != null && user.contains("little") ? little : full);
                if (system.contains("review a proposed primitive-survival")) return Optional.of("PASS");
                return Optional.empty();
            };
        }
    }

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired RuntimeAuthoringService authoring;
    @Autowired ChronicleActionService actions;
    @Autowired PhysicalItemService items;
    @Autowired SimulationTickService ticks;
    @Autowired PersistentStateAuditor auditor;
    @Autowired JdbcTemplate jdbc;

    private UUID me, here, hearth;

    @BeforeEach
    void aChronicleAtAFire() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary s = chronicles.awaken();
        assertNotNull(s, "awakening must produce a living Chronicle");
        me = s.id();
        here = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        jdbc.update("UPDATE chronicle_carry_capacity SET sustained_mass_grams=100000000, direct_bulk_ml=100000000, " +
            "maximum_single_lift_grams=100000000 WHERE chronicle_id=?", me);
        String kind = jdbc.queryForObject("SELECT project_kind FROM construction_kind WHERE holds_fire ORDER BY project_kind LIMIT 1", String.class);
        hearth = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION','Test hearth',?)", hearth, here);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,integrity_percent," +
            "last_structural_update,completed_at) VALUES (?,?,'COMPLETED',100,100," +
            "(SELECT simulated_at FROM simulation_clock WHERE id=1),(SELECT simulated_at FROM simulation_clock WHERE id=1))", hearth, kind);
        jdbc.update("INSERT INTO fire_state (construction_id,active,fuel_minutes,last_updated_at,banked) VALUES (?,true,600," +
            "(SELECT simulated_at FROM simulation_clock WHERE id=1),false)", hearth);
    }

    @AfterEach
    void putTheFireOut() {
        jdbc.update("UPDATE fire_state SET active=false WHERE construction_id=?", hearth);
    }

    private int carried(String key) {
        return jdbc.queryForObject("SELECT count(*) FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
            "WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND i.item_key=?", Integer.class, me, key);
    }

    @Test
    void clayShapedIntoAPotIsTheCataloguesUnfiredVesselAndFiresIntoAPotThatHoldsWater() {
        Instant now = ticks.current().simulatedAt();
        for (int i = 0; i < 2; i++) items.createCarriedItem(me, "clay_lump", "Clay lump", now, "TEST_SEED");
        int vesselsBefore = carried("unfired_vessel"), potsBefore = carried("clay_pot");

        Optional<String[]> shaped = authoring.attempt(me, here, "coil the clay up into a cooking pot with my hands", now);
        assertTrue(shaped.isPresent(), "the authored recipe resolves");
        assertEquals("SUCCEEDED", shaped.get()[0], () -> shaped.get()[1]);
        assertEquals(vesselsBefore + 1, carried("unfired_vessel"), "what was shaped is the catalogue's unfired vessel");
        assertEquals(0, (int) jdbc.queryForObject("SELECT count(*) FROM item_definition WHERE discovered_by_chronicle_id=? " +
            "AND item_key LIKE 'unfired_clay_pot%'", Integer.class, me), "and no key of its own was made for it");
        assertEquals("unfired_vessel", jdbc.queryForObject("SELECT output_item_key FROM material_process " +
            "WHERE discovered_by_chronicle_id=? AND process_key LIKE 'shape_clay_pot%'", String.class, me));

        // The next stage takes the very thing just made, through the words Chronicle 60 used.
        ChronicleActionService.ActionResult fired = actions.resolve("fire the unfired clay pot");
        assertEquals("SUCCEEDED", fired.outcome(), fired::perception);
        assertEquals(potsBefore + 1, carried("clay_pot"), fired::perception);
        assertEquals(vesselsBefore, carried("unfired_vessel"), "the same pot went into the fire");
        assertTrue(items.hasWaterVessel(me), "and what came out holds water to fill and boil");
        assertTrue(auditor.inspect().consistent(), () -> auditor.inspect().violations().toString());
    }

    @Test
    void aDraftTooLightToMakeTheCataloguesPotKeepsItsOwnKeySoNothingIsMadeFromNothing() {
        Instant now = ticks.current().simulatedAt();
        items.createCarriedItem(me, "clay_lump_surface", "Surface clay", now, "TEST_SEED");
        Optional<String[]> shaped = authoring.attempt(me, here, "pinch a little pot out of the surface clay", now);
        assertTrue(shaped.isPresent(), "the authored recipe resolves");
        assertEquals("SUCCEEDED", shaped.get()[0], () -> shaped.get()[1]);
        String out = jdbc.queryForObject("SELECT output_item_key FROM material_process " +
            "WHERE discovered_by_chronicle_id=? AND process_key LIKE 'shape_little_clay_pot%'", String.class, me);
        assertTrue(out.startsWith("unfired_clay_pot_c"), () -> "900 g of clay is not the catalogue's 1400 g vessel: " + out);
        assertTrue(auditor.inspect().consistent(), () -> auditor.inspect().violations().toString());
    }
}
