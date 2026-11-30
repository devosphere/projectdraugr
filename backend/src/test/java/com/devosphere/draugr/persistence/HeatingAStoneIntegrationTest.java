package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HEATING A STONE AT A FIRE — #1063, with #1065 beside it.
 *
 * <p>Chronicle 59, cold and weak, with a live fire and carried field stones, tried three ways to heat a stone
 * and got none of them. `heat the stones in the fire` resolved UNKNOWN. `make a fire-heated stone by placing
 * a field stone among the hot coals` resolved LIGHT_FIRE and was answered with an ember fading for want of
 * dry fuel. Both blocked the boiling and drinking steps behind them. The third attempt is the worse outcome:
 * the world paid for an AI call to invent {@code heat_stones_in_fire_ca9e42cbf}, which then demanded a green
 * branch nobody could obtain (#1062, #1064) — and it invented it because the canonical act could not be
 * reached by the words a person uses for it.
 *
 * <p>Two reasons, and V497 is both of them. The WORDS: {@code make_boiling_stones} has existed since V122
 * and every one of its five keywords contains "boiling", so "heat the stones" reached nothing. The STONES:
 * its inputs were granite and basalt cobbles, which are minerals of highland, mountain, river-bank, coast
 * and cave-mouth ground — so a Chronicle camped in forest or grassland, carrying a dozen field stones, could
 * never boil water. V122's own header calls the stone set "the day-one path".
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class HeatingAStoneIntegrationTest {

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
    @Autowired ChronicleActionService actions;
    @Autowired PhysicalItemService items;
    @Autowired JdbcTemplate jdbc;

    private Timestamp clockWas;

    @BeforeEach
    void pinTheClock() {
        clockWas = jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1", Timestamp.class);
        jdbc.update("UPDATE simulation_clock SET simulated_at = TIMESTAMPTZ '2031-06-10T12:00:00Z' WHERE id=1");
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update = (SELECT simulated_at FROM simulation_clock WHERE id=1), " +
            "hours_without_food=0, hours_without_water=0, sleep_debt_hours=0, energy_level=100, energy_reserves=60, " +
            "starvation_severity=0, core_temperature_c=37.0");
    }

    @AfterEach
    void unpinTheClock() {
        if (clockWas != null) jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", clockWas);
    }

    private UUID awaken() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        return summary.id();
    }

    private UUID whereIStand(UUID chronicle) {
        return jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle);
    }

    /**
     * A live fire on this ground, dated off the simulation clock so it is neither burnt out nor unborn. The
     * kind is read from the catalogue rather than named, the same way {@code AFishYouAlreadyCaught} does it.
     */
    private void lightAFire(UUID chronicle) {
        UUID where = whereIStand(chronicle);
        String kind = jdbc.queryForObject(
            "SELECT project_kind FROM construction_kind WHERE holds_fire LIMIT 1", String.class);
        UUID pit = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) " +
                    "VALUES (?,'CONSTRUCTION','Hearth',?)", pit, where);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent," +
                    " integrity_percent,last_structural_update,completed_at) VALUES (?,?,'COMPLETED',100,100," +
                    "(SELECT simulated_at FROM simulation_clock WHERE id=1)," +
                    "(SELECT simulated_at FROM simulation_clock WHERE id=1))", pit, kind);
        jdbc.update("INSERT INTO fire_state (construction_id,active,fuel_minutes,last_updated_at) " +
                    "VALUES (?,true,600,(SELECT simulated_at FROM simulation_clock WHERE id=1))", pit);
    }

    private void give(UUID chronicle, String itemKey, String displayName, int count) {
        for (int i = 0; i < count; i++) {
            UUID id = UUID.randomUUID();
            jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) " +
                        "VALUES (?,'ITEM',?,?)", id, displayName, chronicle);
            jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,?,'SOUND')",
                id, itemKey);
        }
    }

    /** Put down everything of this kind, so a loop of attempts does not fill the pack. */
    private void clear(UUID chronicle, String itemKey) {
        jdbc.update("UPDATE world_object SET lifecycle_state='CONSUMED' WHERE id IN " +
                    " (SELECT object_id FROM item_instance WHERE item_key=?) AND current_owner_id=?",
            itemKey, chronicle);
    }

    private int carried(UUID chronicle, String itemKey) {
        return jdbc.queryForObject(
            "SELECT COUNT(*) FROM item_instance i JOIN world_object w ON w.id=i.object_id " +
            " WHERE i.item_key=? AND w.current_owner_id=? AND w.lifecycle_state='ACTIVE'",
            Integer.class, itemKey, chronicle);
    }

    // ===================================================================================================
    //  THE CANONICAL ACT IS REACHABLE — BY ITS WORDS AND FROM THE STONE A CHRONICLE HAS
    // ===================================================================================================

    /**
     * The catalogue's own account of itself: the act that readies boiling stones takes the stone a Chronicle
     * actually gathers. A guard on the DATA, because that is where the defect was — three cobbles of highland
     * ground, and nothing a forest camp could offer.
     */
    @Test void boilingStonesCanBeMadeFromTheStoneAChronicleGathers() {
        List<String> routes = jdbc.queryForList(
            "SELECT item_key FROM material_process_input_group " +
            " WHERE process_key='make_boiling_stones' ORDER BY item_key", String.class);
        assertTrue(routes.contains("field_stone"),
            () -> "field stone is the universal gatherable and must be one of the routes: " + routes);
        assertTrue(routes.size() >= 3, () -> "the cobbles keep their routes too: " + routes);
    }

    /** And it cannot make matter: the cheapest route must still cover the set it yields. */
    @Test void heatingStonesDoesNotMakeMatter() {
        Integer in = jdbc.queryForObject(
            "SELECT min_input_grams FROM process_mass_balance WHERE process_key='make_boiling_stones'", Integer.class);
        Integer out = jdbc.queryForObject(
            "SELECT max_output_grams FROM process_mass_balance WHERE process_key='make_boiling_stones'", Integer.class);
        assertNotNull(in); assertNotNull(out);
        assertTrue(out <= in * 1.05,
            () -> "the Auditor's own gate: " + out + " g out of " + in + " g in");
    }

    /** It wants a heat source, which is what #1062 asks be enforced and what the player is asking for. */
    @Test void heatingStonesWantsAFire() {
        assertEquals(Boolean.TRUE, jdbc.queryForObject(
            "SELECT requires_fire FROM material_process WHERE process_key='make_boiling_stones'", Boolean.class),
            "heating a stone has to want a heat source");
    }

    /**
     * THE EXACT SENTENCES, through the real pipeline. Neither may resolve UNKNOWN and neither may resolve
     * LIGHT_FIRE at a fire that is already lit.
     */
    @Test void theSentencesAChronicleActuallyUsedReachTheAct() {
        UUID me = awaken();
        lightAFire(me);
        for (String said : new String[]{
                "heat the stones in the fire",
                "heat stones",
                "make a fire-heated stone by placing a field stone among the hot coals"}) {
            clear(me, "field_stone"); clear(me, "boiling_stone_set");
            give(me, "field_stone", "Field stone", 5);
            ChronicleActionService.ActionResult r = actions.resolve(said);
            assertNotEquals("UNKNOWN", r.intent(),
                () -> "\"" + said + "\" must reach the act: " + r.intent() + " / " + r.perception());
            assertNotEquals("LIGHT_FIRE", r.intent(),
                () -> "\"" + said + "\" is heating a stone at a fire that is already burning, not lighting "
                    + "one: " + r.perception());
        }
    }

    /** And it actually produces the thing, from field stone, at a fire. */
    @Test void heatingStonesAtAFireYieldsABoilingStoneSet() {
        UUID me = awaken();
        lightAFire(me);
        clear(me, "field_stone");
        give(me, "field_stone", "Field stone", 5);
        int before = carried(me, "boiling_stone_set");

        ChronicleActionService.ActionResult r = actions.resolve("heat the stones in the fire");
        assertEquals("SUCCEEDED", r.outcome(), () -> "a fire and eight field stones is everything it needs: "
            + r.intent() + " / " + r.perception());
        assertTrue(carried(me, "boiling_stone_set") > before,
            () -> "and the set is what comes of it: " + r.perception());
    }

    /** With no fire it refuses, and says that, rather than quietly setting stones aside. */
    @Test void withNoFireItSaysSo() {
        UUID me = awaken();
        jdbc.update("UPDATE fire_state SET active=false WHERE construction_id IN " +
                    " (SELECT id FROM world_object WHERE current_location_id = " +
                    "   (SELECT current_location_id FROM world_object WHERE id=?))", me);
        clear(me, "field_stone");
        give(me, "field_stone", "Field stone", 5);

        ChronicleActionService.ActionResult r = actions.resolve("heat the stones in the fire");
        assertEquals("FAILED", r.outcome(),
            () -> "there is no fire to heat them in: " + r.intent() + " / " + r.perception());
    }

    /** And lighting a fire still lights one, which the ignition guard must not have cost. */
    @Test void askingForAFireStillLightsOne() {
        UUID me = awaken();
        ChronicleActionService.ActionResult r = actions.resolve("make a fire");
        assertEquals("LIGHT_FIRE", r.intent(),
            () -> "asking for a fire is still asking for a fire: " + r.intent() + " / " + r.perception());
    }

    // ===================================================================================================
    //  #1065 — AND THE WATER YOU COLLECTED CAN BE BOILED
    // ===================================================================================================

    /**
     * `boil the collected water` resolved UNKNOWN while `boil water` reached the handler. The prerequisite
     * refusal is NOT what this is about and is not bypassed: with a fire and a boiling stone set and a vessel
     * of raw water, both phrasings do the same thing, and without them both refuse for the same reason.
     */
    @Test void theCollectedWaterCanBeBoiled() {
        UUID me = awaken();
        lightAFire(me);
        give(me, "boiling_stone_set", "Boiling stone set", 1);
        give(me, "folded_bark_cup", "Folded bark cup", 1);
        give(me, "raw_water", "Raw water", 2);

        ChronicleActionService.ActionResult qualified = actions.resolve("boil the collected water");
        assertEquals("BOIL_WATER", qualified.intent(),
            () -> "an ordinary adjective must not lose the sentence: " + qualified.perception());

        clear(me, "raw_water"); clear(me, "clean_water");
        give(me, "raw_water", "Raw water", 2);
        ChronicleActionService.ActionResult plain = actions.resolve("boil water");
        assertEquals(plain.intent(), qualified.intent(),
            "the qualified and the plain form are the same request");
        assertEquals(plain.outcome(), qualified.outcome(),
            () -> "and under the same state they come to the same end: plain " + plain.perception()
                + " / qualified " + qualified.perception());
    }

    /** Every modifier the ticket names, held to the same intent. */
    @Test void everyOrdinaryModifierOnTheWaterIsUnderstood() {
        UUID me = awaken();
        lightAFire(me);
        give(me, "boiling_stone_set", "Boiling stone set", 1);
        for (String said : new String[]{
                "boil the collected water", "boil the raw water", "boil the river water",
                "boil the stored water", "boil the water in my cup", "boil it after collection"}) {
            clear(me, "raw_water"); clear(me, "clean_water");
            give(me, "raw_water", "Raw water", 2);
            ChronicleActionService.ActionResult r = actions.resolve(said);
            assertEquals("BOIL_WATER", r.intent(),
                () -> "\"" + said + "\" is a request to boil water: " + r.intent() + " / " + r.perception());
        }
    }
}
