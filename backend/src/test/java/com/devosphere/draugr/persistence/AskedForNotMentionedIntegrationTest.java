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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * WHAT WAS ASKED FOR, NOT WHAT WAS MENTIONED — #1056 and #1059, from Chronicle 58's playthrough.
 *
 * <p><b>#1056: an explicit quantity was a MINIMUM.</b> Three gather handlers read
 * {@code Math.max(ownYield, asked)}, so `gather one loose field stone` came back with two, was narrated as
 * two, and charged the overexertion of carrying two. The Chronicle wanted a single bearing block for a hearth
 * and got twice the stone and a strain for it. #989 added the asked-for count so a stated target could RAISE
 * what the hands reach for, and raising was all it could do.
 *
 * <p><b>#1059: how a food is taken was read off how wet it is.</b> Two places asked "is this a drink?" and
 * both answered from {@code water_percent}, at two different thresholds — 85 in {@code eatProse} and 80 in
 * {@code aNamedDrinkInReach}. A dandelion leaf is 86% water and a sow thistle leaf 88%, so eating either was
 * answered "You drink it down steadily; it is thin going but it sits easy", reported live twice for raw
 * gathered leaves. Fermented vegetables are 90% water and a bilberry 85%. V496 gives every food a declared
 * {@code physical_form} and both readers now ask it.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class AskedForNotMentionedIntegrationTest {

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

    /** June midday and a sound body, so neither the season nor exhaustion is the variable under test. */
    @BeforeEach
    void pinTheClock() {
        clockWas = jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1", Timestamp.class);
        jdbc.update("UPDATE simulation_clock SET simulated_at = TIMESTAMPTZ '2031-06-10T12:00:00Z' WHERE id=1");
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update = (SELECT simulated_at FROM simulation_clock WHERE id=1), " +
            "hours_without_food=0, hours_without_water=0, sleep_debt_hours=0, injury_severity=0, illness_severity=0, " +
            "blood_loss_ml=0, energy_level=100, energy_reserves=60, starvation_severity=0, core_temperature_c=37.0");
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

    private int carried(UUID chronicle, String itemKey) {
        return jdbc.queryForObject(
            "SELECT COUNT(*) FROM item_instance i JOIN world_object w ON w.id=i.object_id " +
            " WHERE i.item_key=? AND w.current_owner_id=? AND w.lifecycle_state='ACTIVE'",
            Integer.class, itemKey, chronicle);
    }

    // ===================================================================================================
    //  #1056 — A STATED NUMBER IS A TARGET AND A BOUND
    // ===================================================================================================

    /**
     * The rule itself, with no world needed: saying nothing leaves the ground's own yield alone, and saying a
     * number settles it in both directions. This is the one reader all three gather handlers now share.
     */
    @Test void aStatedNumberBoundsAsWellAsRaises() {
        assertEquals(2, PhysicalItemService.howManyToReachFor(2, 0), "said nothing: the ground's own yield");
        assertEquals(1, PhysicalItemService.howManyToReachFor(2, 1), "said one: ONE, which is #1056");
        assertEquals(6, PhysicalItemService.howManyToReachFor(2, 6), "said six: six, which is #989");
        assertEquals(3, PhysicalItemService.howManyToReachFor(5, 3), "a bonus yield does not override a target");
    }

    /** And through the real act: one stone asked for is one stone carried, not the ground's two. */
    @Test void gatheringOneStoneBringsBackOne() {
        UUID me = awaken();
        jdbc.update("DELETE FROM item_containment WHERE item_id IN " +
                    " (SELECT object_id FROM item_instance WHERE item_key='field_stone')");
        jdbc.update("UPDATE world_object SET lifecycle_state='CONSUMED' WHERE id IN " +
                    " (SELECT object_id FROM item_instance WHERE item_key='field_stone') AND current_owner_id=?", me);
        int before = carried(me, "field_stone");

        ChronicleActionService.ActionResult r = actions.resolve("gather one loose field stone");
        assertEquals("GATHER_STONE", r.intent());
        assertEquals("SUCCEEDED", r.outcome(), () -> "the act must work: " + r.perception());
        assertEquals(before + 1, carried(me, "field_stone"),
            () -> "one stone was asked for, so one stone is carried — not the ground's two (#1056): "
                + r.perception());
    }

    /** Unspecified gathering keeps the yield it always had, which is the half of this that must not change. */
    @Test void gatheringUnspecifiedKeepsTheGroundsOwnYield() {
        UUID me = awaken();
        int before = carried(me, "dry_branch");
        ChronicleActionService.ActionResult r = actions.resolve("gather dry branches");
        assertEquals("GATHER_BRANCHES", r.intent());
        assertTrue(carried(me, "dry_branch") - before >= 1,
            () -> "saying nothing still brings back what the ground gives: " + r.perception());
    }

    /** And a stated number above the ground's yield still raises it — #989, which must survive this. */
    @Test void aLargerStatedNumberStillRaisesTheYield() {
        UUID me = awaken();
        int before = carried(me, "plant_fiber");
        ChronicleActionService.ActionResult r = actions.resolve("gather four bundles of plant fibre");
        assertEquals("GATHER_FIBER", r.intent());
        assertTrue(carried(me, "plant_fiber") - before >= 3,
            () -> "four asked for must reach past the ground's two or three: " + r.perception());
    }

    // ===================================================================================================
    //  #1059 — FORM IS DECLARED, NOT INFERRED FROM MOISTURE
    // ===================================================================================================

    /**
     * EVERY FOOD DECLARES HOW IT IS GOT DOWN, and the waters and beverages are the ones that are drunk. A
     * guard on the catalogue rather than on one leaf: the defect was a whole band of rows, not a row.
     */
    @Test void everyFoodDeclaresItsForm() {
        List<String> drunkButNotLiquid = jdbc.queryForList(
            "SELECT item_key FROM food_nourishment " +
            " WHERE food_family IN ('WATER','BEVERAGE') AND physical_form <> 'LIQUID' ORDER BY item_key",
            String.class);
        assertEquals(List.of(), drunkButNotLiquid, () -> "these are drinks and must say so: " + drunkButNotLiquid);

        List<String> chewedButCalledLiquid = jdbc.queryForList(
            "SELECT item_key FROM food_nourishment " +
            " WHERE food_family IN ('GREENS','BERRY','ROOT','NUT','MEAT','FISH','MUSHROOM','FERMENT'," +
            "                       'CURED_MEAT','CURED_FISH','BREAD','FLOUR','EGG','INSECT','SHELLFISH'," +
            "                       'FRUIT','SWEET','FAT','DRIED_PLANT','BAIT') " +
            "   AND physical_form <> 'SOLID' ORDER BY item_key", String.class);
        assertEquals(List.of(), chewedButCalledLiquid,
            () -> "these are chewed and must say so: " + chewedButCalledLiquid);
    }

    /**
     * AND THE WET ONES ARE STILL EATEN. The seventeen GREENS and seventeen BERRY rows that sit above the old
     * 85% threshold are exactly the rows the defect was about, so they are the ones asserted: not one of them
     * may be a drink.
     */
    @Test void aMoistLeafIsStillChewed() {
        List<String> wetSolids = jdbc.queryForList(
            "SELECT item_key FROM food_nourishment WHERE water_percent >= 80 AND physical_form = 'SOLID' " +
            " ORDER BY item_key", String.class);
        assertTrue(wetSolids.size() >= 8,
            () -> "the band the old rule caught has to be populated or this tests nothing: " + wetSolids);
        for (String key : wetSolids)
            assertFalse(items.aNamedDrinkInReach(awaken(), "drink the " + key.replace('_', ' ')) != null,
                () -> key + " is " + "a solid food and must not answer a request for a drink");
    }

    /** Dandelion and sow thistle by name, which is what the ticket reported. */
    @Test void dandelionAndSowThistleAreEatenNotDrunk() {
        for (String key : new String[]{"dandelion_leaf", "sow_thistle_leaf"}) {
            Integer water = jdbc.queryForObject(
                "SELECT water_percent FROM food_nourishment WHERE item_key=?", Integer.class, key);
            assertNotNull(water, () -> key + " must be in the catalogue for this test to mean anything");
            assertTrue(water >= 80,
                () -> key + " is " + water + "% water, which is why the old rule called it a drink");
            assertEquals("SOLID", jdbc.queryForObject(
                "SELECT physical_form FROM food_nourishment WHERE item_key=?", String.class, key),
                () -> key + " is a leaf, however wet it is (#1059)");
        }
    }

    /** And a genuine beverage is still drunk, or the fix would have taken the drinks away. */
    @Test void aGenuineBeverageIsStillDrunk() {
        for (String key : new String[]{"goat_milk", "maple_sap", "herbal_infusion"})
            assertEquals("LIQUID", jdbc.queryForObject(
                "SELECT physical_form FROM food_nourishment WHERE item_key=?", String.class, key),
                () -> key + " is a drink and must stay one");
        // The drink action still reaches them by name, which is what #962 built aNamedDrinkInReach for.
        UUID me = awaken();
        UUID milk = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) " +
                    "VALUES (?,'ITEM','Goat milk',?)", milk, me);
        jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) " +
                    "VALUES (?,'goat_milk','SOUND')", milk);
        assertEquals("goat_milk", items.aNamedDrinkInReach(me, "drink the goat milk"),
            "a beverage in the pack is still what the drink action reaches for");
        jdbc.update("UPDATE world_object SET lifecycle_state='CONSUMED' WHERE id=?", milk);
    }

    /** A stew is supped — neither chewed nor drunk, which is the third form the data now carries. */
    @Test void aStewIsSupped() {
        for (String key : new String[]{"root_vegetable_stew", "grain_porridge", "berry_compote"})
            assertEquals("SPOONED", jdbc.queryForObject(
                "SELECT physical_form FROM food_nourishment WHERE item_key=?", String.class, key),
                () -> key + " is supped, not chewed and not drunk");
    }

    /** Whatever is catalogued next is chewed until it says otherwise, which is the safe default. */
    @Test void aNewFoodIsSolidUntilItSaysOtherwise() {
        assertEquals("SOLID", jdbc.queryForObject(
            "SELECT column_default FROM information_schema.columns " +
            " WHERE table_name='food_nourishment' AND column_name='physical_form'", String.class)
            .replaceAll("'", "").replaceAll("::.*", ""),
            "a food that does not declare a form is chewed, not drunk");
    }
}
