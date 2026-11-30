package com.devosphere.draugr.persistence;

import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1006 — THE FIBRE IN YOUR HANDS IS A BINDING.
 *
 * <p>Chronicle 57 gathered fibre for the express purpose of tying things together —
 * <i>"gather plant fibres for tying a shelter together"</i>, answered <i>"You gather a milkweed fibre bundle
 * from the milkweed growing here"</i> — and then, holding it, was told:
 *
 * <blockquote>You have nothing to bind it with. A knife wants a stone that will take an edge, and something to
 * lash the two together — FIBRE, retted bast, twisted cordage or sinew.</blockquote>
 *
 * <p>The refusal lists fibre among what would do, to a Chronicle holding a fibre bundle. The prose knew; the
 * check did not.
 *
 * <p>#899 had already fixed the SHAPE of this — five recipes each naming {@code plant_fiber} as a literal
 * became the {@code binding_material} catalogue, so a new binding joins by being inserted. The catalogue was
 * right and the ROWS were short: it held the generic {@code plant_fiber} and five processed bindings, and not
 * one of the NAMED raw fibres the world actually drops.
 *
 * <p>Which is the generic-word defect inverted. Usually the specific entries exist and the family word reaches
 * nothing; here the family word was wired and every specific was invisible. Skips without Docker.
 */
@SpringBootTest
class WhatABindingIsMadeOfIntegrationTest {

    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @BeforeAll
    static void startDatabase() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker is required for this integration test");
        System.setProperty("java.awt.headless", "true");
        postgres.start();
    }

    @AfterAll
    static void stopDatabase() { if (postgres.isRunning()) postgres.stop(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired PhysicalItemService items;
    @Autowired JdbcTemplate jdbc;

    private UUID awaken() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        return summary.id();
    }

    private void give(UUID chronicle, String itemKey, String displayName) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM',?,?)",
            id, displayName, chronicle);
        jdbc.update("INSERT INTO item_instance (object_id,item_key,quality_grade) VALUES (?,?,'SOUND')", id, itemKey);
    }

    /** Nothing carried, so "you have nothing to bind with" means exactly that. */
    private void emptyTheHands(UUID chronicle) {
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), " +
            "destroyed_location_id=(SELECT current_location_id FROM world_object WHERE id=?), " +
            "destroyed_cause='TEST_TEARDOWN', current_owner_id=NULL " +
            "WHERE current_owner_id=? AND object_type='ITEM'", chronicle, chronicle);
    }

    /** THE FIBRE FROM THE REPORT. Holding it, the Chronicle has something to bind with. */
    @Test
    void milkweedFibreIsSomethingToBindWith() {
        UUID chronicle = awaken();
        emptyTheHands(chronicle);
        give(chronicle, "milkweed_fibre", "Milkweed fibre bundle");

        assertEquals("milkweed_fibre", items.aBindingInReach(chronicle),
            "the fibre gathered for tying things together ties things together");
    }

    /** And the other three named raw fibres the world drops, none of which counted either. */
    @Test
    void everyRawFibreTheWorldDropsCanLash() {
        UUID chronicle = awaken();
        for (String fibre : new String[]{"root_fibre_bundle", "nettle_fiber", "long_grass_fibre"}) {
            emptyTheHands(chronicle);
            give(chronicle, fibre, fibre.replace('_', ' '));
            assertEquals(fibre, items.aBindingInReach(chronicle), () -> fibre + " must lash");
        }
    }

    /**
     * THE BEST THING TO HAND IS STILL CHOSEN. The whole point of {@code holds_fast} is that a Chronicle with
     * sinew and loose grass uses the sinew, because that is what a person does — and adding four weaker
     * bindings must not disturb that order.
     */
    @Test
    void theBestBindingToHandIsStillTheOneChosen() {
        UUID chronicle = awaken();
        emptyTheHands(chronicle);
        give(chronicle, "long_grass_fibre", "Long grass fibre");
        give(chronicle, "milkweed_fibre", "Milkweed fibre bundle");
        assertEquals("milkweed_fibre", items.aBindingInReach(chronicle), "milkweed over grass");

        give(chronicle, "animal_sinew", "Animal Sinew");
        assertEquals("animal_sinew", items.aBindingInReach(chronicle), "and sinew over everything");
    }

    /** With nothing in hand the honest answer is still nothing — the fix must not conjure a binding. */
    @Test
    void emptyHandsStillHaveNothingToBindWith() {
        UUID chronicle = awaken();
        emptyTheHands(chronicle);
        assertNull(items.aBindingInReach(chronicle));
    }

    /**
     * A BINDING IS RAW MATERIAL, NEVER A FINISHED THING. The rows a well-meaning later pass at "every fibre
     * item in the catalogue" would add: a tunic, a belt, hand wraps, a bast bowstring, a sinew fishing line.
     * You do not lash a blade with what you are wearing, and spending a bowstring to tie a handle destroys a
     * made good to save a step. V488 refuses a non-MATERIAL row outright; this holds the named ones.
     */
    @Test
    void aGarmentOrAMadeGoodIsNotALashing() {
        List<String> wrong = jdbc.queryForList(
            "SELECT b.item_key || ' (' || d.category || ')' FROM binding_material b " +
            " JOIN item_definition d USING (item_key) WHERE d.category <> 'MATERIAL'", String.class);
        assertTrue(wrong.isEmpty(), () -> "these are not raw material and must not bind: " + wrong);

        for (String made : new String[]{"fibre_belt", "fiber_tunic", "fibre_hand_wrap",
                                        "bowstring_bast", "fishing_line_sinew", "silk_fiber", "snare_wire_fibre"}) {
            Integer rows = jdbc.queryForObject(
                "SELECT count(*) FROM binding_material WHERE item_key=?", Integer.class, made);
            assertEquals(0, rows, () -> made + " is a finished thing or too little of one, and must not be a binding");
        }
    }

    /** Every binding that bound before still binds — the half a data fix like this is likeliest to break. */
    @Test
    void theBindingsThatAlreadyBoundStillBind() {
        for (String had : new String[]{"animal_sinew", "tarred_cordage", "fiber_cordage",
                                       "withy_rope", "soft_bast_strip", "plant_fiber"}) {
            Integer rows = jdbc.queryForObject(
                "SELECT count(*) FROM binding_material WHERE item_key=?", Integer.class, had);
            assertEquals(1, rows, () -> had + " lashed before this migration and must still");
        }
    }
}
