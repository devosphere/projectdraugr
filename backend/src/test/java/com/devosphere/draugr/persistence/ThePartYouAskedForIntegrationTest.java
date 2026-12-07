package com.devosphere.draugr.persistence;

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
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE PART YOU ASKED FOR — #1057 and #1058, from Chronicle 58's playthrough.
 *
 * <p><b>#1057: asked for hawthorn berries in winter, given hawthorn thorns.</b> Two faults in a row. The
 * plural rule inside {@code gatherPlant} was its own poorer copy of {@code pluralOf} and lacked the one rule
 * the catalogue needs most — a consonant and a y turn to IES — so "hawthorn berries" matched the drop name
 * "hawthorn berry" not at all. The match fell back to the shorter "hawthorn", which is the FLORA and names
 * no drop, and the drop preference then took whatever the plant carries that bears its name: in winter, with
 * the autumn berry out of season, that is the THORN. "You gather 2 hawthorn thorn from the hawthorn growing
 * here", SUCCEEDED. The eating step behind it failed for want of berries and three further steps were lost.
 * An honest out-of-season refusal would have been fine; replacing food with thorns is the defect.
 *
 * <p><b>#1058: asked for winter food, given dry twigs.</b> {@code forageGround} checks a chain of scavenge
 * keywords and otherwise DEFAULTS by biome — forest to dry twig. A search for "edible roots, fallen sound
 * nuts, and food that remains available in winter" matched none of them, took the default, and answered "You
 * comb the ground and gather up dry twig — 3 to hand", SUCCEEDED, to a Chronicle that was weak and urgently
 * needed nutrition.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class ThePartYouAskedForIntegrationTest {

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

    /** Winter, which is when this happened and when the berry is out of season. */
    private static final Instant WINTER = Instant.parse("2031-12-20T11:00:00Z");
    /** And autumn, when the hawthorn actually carries fruit. */
    private static final Instant AUTUMN = Instant.parse("2031-10-05T11:00:00Z");

    private Timestamp clockWas;

    @BeforeEach
    void pinTheClock() {
        clockWas = jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1", Timestamp.class);
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update = (SELECT simulated_at FROM simulation_clock WHERE id=1), " +
            "hours_without_food=0, hours_without_water=0, sleep_debt_hours=0, energy_level=100, energy_reserves=60");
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
     * Put a stand of this flora on the ground the Chronicle is on, so the test is not at the mercy of what
     * genesis happened to plant. {@code chunk_flora} carries no unique constraint on (chunk, flora) — it has
     * its own id — so this replaces rather than upserting.
     */
    private void plant(UUID location, String floraKey, int quantity) {
        jdbc.update("DELETE FROM chunk_flora WHERE chunk_id=? AND flora_key=?", location, floraKey);
        jdbc.update("INSERT INTO chunk_flora (chunk_id, flora_key, quantity, capacity) VALUES (?,?,?,?)",
            location, floraKey, quantity, quantity);
    }

    private int carried(UUID chronicle, String itemKey) {
        return jdbc.queryForObject(
            "SELECT COUNT(*) FROM item_instance i JOIN world_object w ON w.id=i.object_id " +
            " WHERE i.item_key=? AND w.current_owner_id=? AND w.lifecycle_state='ACTIVE'",
            Integer.class, itemKey, chronicle);
    }

    // ===================================================================================================
    //  #1057 — THE REQUESTED PART, OR AN HONEST REFUSAL
    // ===================================================================================================

    /**
     * THE PLURAL THE CATALOGUE NEEDS MOST. Thirteen of the fourteen y-ending item names are berries, which is
     * the food a player gathers by the handful and so almost always names in the plural. Held against
     * {@code pluralOf}, which is now the one reader of this question for both the species matcher and the
     * flora matcher.
     */
    @Test void everyBerryInTheCatalogueCanBeAskedForInThePlural() {
        List<String> berries = jdbc.queryForList(
            "SELECT item_key FROM item_definition WHERE item_key LIKE '%y' " +
            "  AND item_key IN (SELECT item_key FROM flora_drop) ORDER BY item_key", String.class);
        assertTrue(berries.size() >= 5,
            () -> "the catalogue has to hold y-ending flora drops or this tests nothing: " + berries);
        for (String key : berries) {
            String spoken = key.replace('_', ' ');
            assertEquals(spoken.substring(0, spoken.length() - 1) + "ies", PhysicalItemService.pluralOf(spoken),
                () -> "a player asking for " + spoken + " says it this way");
        }
    }

    /**
     * ASKED FOR BERRIES IN WINTER: a refusal that says so, and NOT a thorn. The exact sentence from the
     * playthrough.
     */
    @Test void berriesOutOfSeasonAreRefusedRatherThanSubstituted() {
        UUID me = awaken();
        UUID here = whereIStand(me);
        plant(here, "hawthorn", 8);
        int thornsBefore = carried(me, "hawthorn_thorn");

        String[] r = items.gatherPlant(me, here, "gather ripe hawthorn berries", WINTER);

        assertEquals("FAILED", r[0], () -> "winter has no hawthorn berries, and that is the answer: " + r[1]);
        assertTrue(r[1].toLowerCase().contains("berr"),
            () -> "and the refusal names what was asked for: " + r[1]);
        assertEquals(thornsBefore, carried(me, "hawthorn_thorn"),
            () -> "above all it must not hand over thorns instead: " + r[1]);
    }

    /** And in autumn the same sentence brings back berries, or the refusal would be the new defect. */
    @Test void berriesInSeasonAreGathered() {
        UUID me = awaken();
        UUID here = whereIStand(me);
        plant(here, "hawthorn", 8);
        int before = carried(me, "hawthorn_berry");

        String[] r = items.gatherPlant(me, here, "gather ripe hawthorn berries", AUTUMN);

        assertEquals("SUCCEEDED", r[0], () -> "autumn is when the hawthorn carries fruit: " + r[1]);
        assertTrue(carried(me, "hawthorn_berry") > before,
            () -> "and it is the berry that is carried: " + r[1]);
    }

    /** A thorn asked for outright is still a thorn: the fix is about the REQUESTED part, either way. */
    @Test void thornsAskedForAreStillGathered() {
        UUID me = awaken();
        UUID here = whereIStand(me);
        plant(here, "hawthorn", 8);
        int before = carried(me, "hawthorn_thorn");

        String[] r = items.gatherPlant(me, here, "gather hawthorn thorns", WINTER);

        assertEquals("SUCCEEDED", r[0], () -> "the thorns are there all year: " + r[1]);
        assertTrue(carried(me, "hawthorn_thorn") > before, () -> "and they are what is taken: " + r[1]);
    }

    // ===================================================================================================
    //  #1058 — A SEARCH FOR FOOD IS NOT ANSWERED WITH FUEL
    // ===================================================================================================

    /**
     * The exact sentence from the playthrough. Either there is something edible on this ground in winter and
     * it is gathered, or there is not and the answer says so — but it is never three dry twigs reported as a
     * success.
     */
    @Test void aSearchForWinterFoodNeverComesBackWithKindling() {
        UUID me = awaken();
        UUID here = whereIStand(me);
        int twigsBefore = carried(me, "dry_twig");
        int grassBefore = carried(me, "dry_grass_bundle");

        String[] r = items.forageGround(me, here,
            "search the forest floor for edible roots, fallen sound nuts, and food that remains available "
            + "in winter, avoiding the death cap mushrooms", WINTER);

        assertEquals(twigsBefore, carried(me, "dry_twig"),
            () -> "a request for food must not be answered with kindling: " + r[1]);
        assertEquals(grassBefore, carried(me, "dry_grass_bundle"),
            () -> "nor with the grassland's own default: " + r[1]);
        if ("FAILED".equals(r[0]))
            assertTrue(r[1].toLowerCase().contains("eaten") || r[1].toLowerCase().contains("food"),
                () -> "an empty-handed search says what it was looking for: " + r[1]);
        else
            assertTrue(somethingEdibleAppeared(me),
                () -> "a success has to mean food actually came back: " + r[1]);
    }

    /** A plain "forage for something to eat" is the same question in fewer words. */
    @Test void aPlainSearchForFoodIsTreatedTheSameWay() {
        UUID me = awaken();
        UUID here = whereIStand(me);
        int twigsBefore = carried(me, "dry_twig");

        String[] r = items.forageGround(me, here, "search the ground for anything to eat", WINTER);
        assertEquals(twigsBefore, carried(me, "dry_twig"),
            () -> "still not kindling: " + r[1]);
    }

    /**
     * AND A SCAVENGE REQUEST IS UNTOUCHED, which is the half that must not change: the ground search is how a
     * Chronicle gets tinder, bark, feathers and bone, and a sentence that names one of those is answered by
     * it even when a word about food happens to be in the sentence too.
     */
    @Test void aSearchForTinderIsStillAnsweredWithTinder() {
        UUID me = awaken();
        UUID here = whereIStand(me);
        int before = carried(me, "fallen_leaf_litter");

        String[] r = items.forageGround(me, here, "comb the ground for leaf litter and tinder", WINTER);
        assertEquals("SUCCEEDED", r[0], () -> "tinder is there to be found: " + r[1]);
        assertTrue(carried(me, "fallen_leaf_litter") > before, () -> "and it is what comes back: " + r[1]);
    }

    /** Including when it names its object alongside a word about food. */
    @Test void aScavengeRequestThatMentionsFoodIsStillAScavenge() {
        UUID me = awaken();
        UUID here = whereIStand(me);
        int before = carried(me, "loose_bark_strip");

        String[] r = items.forageGround(me, here, "gather loose bark, and any edible fungus on it", WINTER);
        assertEquals("SUCCEEDED", r[0], () -> "bark is named outright: " + r[1]);
        assertTrue(carried(me, "loose_bark_strip") > before,
            () -> "so bark is what the search is for: " + r[1]);
    }

    /** Nothing a food search brings back may be poisonous — the ticket's own exclusion. */
    @Test void aFoodSearchNeverTakesAPoisonousYield() {
        UUID me = awaken();
        UUID here = whereIStand(me);
        plant(here, "death_cap", 6);

        items.forageGround(me, here, "search the ground for edible mushrooms, avoiding the death caps", AUTUMN);
        List<String> poisonous = jdbc.queryForList(
            "SELECT i.item_key FROM item_instance i JOIN world_object w ON w.id=i.object_id " +
            " WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' " +
            "   AND i.item_key IN (SELECT d.item_key FROM flora_drop d JOIN flora_definition f " +
            "                        ON f.flora_key=d.flora_key WHERE f.is_poisonous)", String.class, me);
        assertEquals(List.of(), poisonous,
            () -> "a food search must never hand over a poisonous yield: " + poisonous);
    }

    private boolean somethingEdibleAppeared(UUID chronicle) {
        return jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM item_instance i JOIN world_object w ON w.id=i.object_id " +
            "  JOIN item_definition d ON d.item_key=i.item_key " +
            " WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND d.category='FOOD')",
            Boolean.class, chronicle);
    }
}
