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

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1004 — A FOOD NAMED IN THE PLURAL, AND NAMED BY THE PLANT IT CAME FROM.
 *
 * <p>Chronicle 57 submitted both halves in one breath:
 * <pre>
 *   Gather ripe bramble berries within easy reach  -> SUCCEEDED
 *       "You gather 6 blackberry from the bramble berry growing here."
 *   eat the ripe bramble berries                   -> FAILED
 *       "You go looking for berries and there is none within reach — not in the pack, not put by here."
 * </pre>
 *
 * <p>Six blackberries were in the pack. The game had just named both the plant and the item IN ONE SENTENCE,
 * and then denied the connection.
 *
 * <p>TWO FAULTS, and the second is the more interesting:
 * <ol>
 *   <li>every rung of {@code namedFoodInReach} matched the SINGULAR only, while the refusal path beside it
 *       understood plurals perfectly — so the reach said "no blackberry" and the refusal said "no berries",
 *       and between them a full pack read as an empty one. A family word has two sides and only one of them
 *       had learned to count;</li>
 *   <li>nothing knew that a bramble berry yields blackberries, though {@code flora_drop} has said so all
 *       along — 123 plant-to-item pairs where the plant's name differs from what it drops.</li>
 * </ol>
 *
 * <p>And {@code eat blackberries}, which the ticket records as SUCCEEDING, is the same defect with a luckier
 * ending: no standalone word "berries" in that sentence either, so the refusal did not fire, and the generic
 * fallback ate a blackberry BY CHANCE. It looked like it worked. Skips without Docker.
 */
@SpringBootTest
class NamedByItsPlantAndInThePluralIntegrationTest {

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

    /** Put one of an item into the Chronicle's own hands, so "in reach" is not in doubt. */
    private void give(UUID chronicle, String itemKey, String displayName) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM',?,?)",
            id, displayName, chronicle);
        jdbc.update("INSERT INTO item_instance (object_id,item_key,quality_grade) VALUES (?,?,'SOUND')", id, itemKey);
    }

    /** Take everything out of reach, so a neighbour's leftovers cannot answer these questions. */
    private void emptyTheHands(UUID chronicle) {
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), " +
            "destroyed_location_id=(SELECT current_location_id FROM world_object WHERE id=?), " +
            "destroyed_cause='TEST_TEARDOWN', current_owner_id=NULL, current_location_id=NULL " +
            "WHERE current_owner_id=? AND object_type='ITEM'", chronicle, chronicle);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), " +
            "destroyed_location_id=current_location_id, destroyed_cause='TEST_TEARDOWN', " +
            "current_location_id=NULL, current_owner_id=NULL " +
            "WHERE current_location_id=(SELECT current_location_id FROM world_object WHERE id=?) AND object_type='ITEM'",
            chronicle);
    }

    /** THE SENTENCE FROM THE REPORT, with the pack in the state the report describes. */
    @Test
    void theBrambleBerriesInThePackAreFound() {
        UUID chronicle = awaken();
        emptyTheHands(chronicle);
        give(chronicle, "blackberry", "Blackberry");

        assertEquals("blackberry", items.namedFoodInReach(chronicle, "eat the ripe bramble berries"),
            "the plant it came from names it");
        assertEquals("blackberry", items.namedFoodInReach(chronicle, "eat the bramble berry"),
            "and so does the plant in the singular");
    }

    /** THE PLURAL, which every rung of the ladder used to miss. */
    @Test
    void aFoodNamedInThePluralIsFound() {
        UUID chronicle = awaken();
        emptyTheHands(chronicle);
        give(chronicle, "blackberry", "Blackberry");

        assertEquals("blackberry", items.namedFoodInReach(chronicle, "eat blackberries"),
            "the sentence the ticket recorded as working — it was the fallback eating by chance");
        assertEquals("blackberry", items.namedFoodInReach(chronicle, "eat the blackberries i just gathered"));
        assertEquals("blackberry", items.namedFoodInReach(chronicle, "eat a blackberry"), "and the singular still");
    }

    /**
     * THE y THAT TURNS TO ies. Thirteen of the fourteen consonant-y item names in this catalogue are berries,
     * which is the one food a player gathers by the handful and so names in the plural almost every time.
     */
    @Test
    void theBerryPluralsAreSpelledTheWayEnglishSpellsThem() {
        assertEquals("blackberries", PhysicalItemService.pluralOf("blackberry"));
        assertEquals("cranberries", PhysicalItemService.pluralOf("cranberry"));
        assertEquals("wild cherries", PhysicalItemService.pluralOf("wild cherry"));
        assertEquals("bramble berries", PhysicalItemService.pluralOf("bramble berry"));
        // A VOWEL BEFORE THE y TAKES A PLAIN s, or the fix is a new defect in a fix's clothes.
        assertEquals("surface clays", PhysicalItemService.pluralOf("surface clay"));
        assertEquals("raw honeys", PhysicalItemService.pluralOf("raw honey"));
        // And the rules that were already right are untouched.
        assertEquals("knives", PhysicalItemService.pluralOf("knife"));
        assertEquals("nettle leaves", PhysicalItemService.pluralOf("nettle leaf"));
        assertEquals("oxen", PhysicalItemService.pluralOf("ox"));
        assertEquals("fish", PhysicalItemService.pluralOf("fish"));
        assertEquals("foxes", PhysicalItemService.pluralOf("fox"));
    }

    /**
     * NOT A SPECIAL CASE FOR BRAMBLES. The catalogue holds 123 plant-to-item pairs whose plant is named
     * differently from what it drops; this asserts the seam is wide rather than a single alias.
     */
    @Test
    void thePlantToItemSeamIsWide() {
        Integer pairs = jdbc.queryForObject(
            "SELECT count(*) FROM (SELECT DISTINCT fd.flora_key, fd.item_key FROM flora_drop fd " +
            " WHERE fd.flora_key <> fd.item_key) x", Integer.class);
        assertTrue(pairs != null && pairs > 100,
            () -> "a plant is named differently from its yield in " + pairs + " pairs");
        Integer brambles = jdbc.queryForObject(
            "SELECT count(*) FROM flora_drop WHERE flora_key='bramble_berry' AND item_key='blackberry'", Integer.class);
        assertEquals(1, brambles, "and the one from the report is among them");
    }

    /**
     * THE ITEM'S OWN NAME STILL WINS. The plant rung is last on purpose: a sentence that names the food
     * outright must never be answered about a plant instead.
     */
    @Test
    void theFoodsOwnNameOutranksThePlant() {
        UUID chronicle = awaken();
        emptyTheHands(chronicle);
        give(chronicle, "blackberry", "Blackberry");
        give(chronicle, "cooked_fish", "Cooked fish");

        assertEquals("cooked_fish", items.namedFoodInReach(chronicle, "eat the cooked fish"),
            "named outright, and answered about itself");
        assertEquals("blackberry", items.namedFoodInReach(chronicle, "eat the blackberries"));
    }

    /**
     * AND A FOOD THAT IS NOT THERE IS STILL NOT THERE. The whole point of the refusal path is that naming a
     * food the Chronicle cannot reach is answered honestly rather than by feeding them something else, and a
     * fix that loosens matching until everything matches would quietly destroy that.
     */
    @Test
    void nothingIsConjuredByTheNewRungs() {
        UUID chronicle = awaken();
        emptyTheHands(chronicle);
        give(chronicle, "blackberry", "Blackberry");

        assertNull(items.namedFoodInReach(chronicle, "eat the cooked fish"), "no fish in reach, and none invented");
        assertNull(items.namedFoodInReach(chronicle, "eat the acorns"), "nor an acorn from an oak that is not here");
        assertNull(items.namedFoodInReach(chronicle, "eat the mushrooms"));
    }
}
