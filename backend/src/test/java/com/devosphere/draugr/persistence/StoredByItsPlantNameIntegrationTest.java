package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1004, the half that was left — AND #1028's enabling step.
 *
 * <p>#1032 taught {@code namedFoodInReach} that a bramble berry yields blackberries. That reader serves
 * EATING only. Storing, dropping, equipping and refining all come through {@code rowsNamedIn} →
 * {@code howWellNamed}, which knew nothing of it — so {@code eat the bramble berries} worked and
 * {@code drop the bramble berries} did not. One question, two readers, and only one of them had been told.
 *
 * <p>I closed #1004 claiming the two shared a reader, which was wrong: they never did. The concurrent sweep
 * session caught it in the shared memory index before I noticed myself.
 *
 * <p>The alias is scored at the WEAKEST reading, so a sentence that names an item outright is never answered
 * about a plant instead. Skips without Docker.
 */
@SpringBootTest
class StoredByItsPlantNameIntegrationTest {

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

    private void emptyTheHands(UUID chronicle) {
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), " +
            "destroyed_location_id=(SELECT current_location_id FROM world_object WHERE id=?), " +
            "destroyed_cause='TEST_TEARDOWN', current_owner_id=NULL " +
            "WHERE current_owner_id=? AND object_type='ITEM'", chronicle, chronicle);
    }

    /** THE READER THAT WAS NEVER TOLD. Dropping is not eating, and it has its own scorer. */
    @Test
    void droppingSomethingByItsPlantNameFindsIt() {
        UUID chronicle = awaken();
        emptyTheHands(chronicle);
        give(chronicle, "blackberry", "Blackberry");

        ChronicleActionService.ActionResult dropped = actions.resolve("drop the bramble berries");
        assertEquals("DROP", dropped.intent(), () -> "the plant it came from names it: " + dropped.perception());
        assertTrue(dropped.perception().toLowerCase(java.util.Locale.ROOT).contains("blackberry"),
            () -> "and the thing it set down is the blackberry: " + dropped.perception());
    }

    /** The alias lookup itself, which is the one place the plant-to-item link is read for naming. */
    @Test
    void thePlantNamesAreReadFromTheCatalogue() {
        assertEquals(List.of("bramble berry"),
            items.plantNamesFor(List.of("blackberry")).getOrDefault("blackberry", List.of())
                .stream().filter(n -> n.equals("bramble berry")).toList(),
            "flora_drop says a bramble berry yields blackberries");
        assertTrue(items.plantNamesFor(List.of()).isEmpty(), "nothing asked, nothing fetched");
        assertTrue(items.plantNamesFor(List.of("stone_knife")).isEmpty(), "a knife grows on no plant");
    }

    /**
     * THE ITEM'S OWN NAME STILL WINS, which is the half a fix like this is likeliest to break. The alias is
     * the weakest reading on purpose.
     */
    @Test
    void anItemNamedOutrightIsNeverAnsweredAboutAPlant() {
        assertEquals(3, PhysicalItemService.howWellNamed("drop the blackberry", "Blackberry", "blackberry",
            List.of("bramble berry")), "named in full: the strongest reading");
        assertEquals(1, PhysicalItemService.howWellNamed("drop the bramble berries", "Blackberry", "blackberry",
            List.of("bramble berry")), "named by its plant: the weakest");
        assertEquals(0, PhysicalItemService.howWellNamed("drop the hazel rod", "Blackberry", "blackberry",
            List.of("bramble berry")), "and a sentence about something else names it not at all");
    }

    /** With no aliases supplied the scorer behaves exactly as it always did. */
    @Test
    void theScorerIsUnchangedWithoutAliases() {
        assertEquals(3, PhysicalItemService.howWellNamed("drop the stone knife", "Stone knife", "stone_knife"));
        assertEquals(1, PhysicalItemService.howWellNamed("drop the knife", "Stone knife", "stone_knife"));
        assertEquals(0, PhysicalItemService.howWellNamed("drop the hide", "Stone knife", "stone_knife"));
    }

    /**
     * #1028's enabling step: {@code namedInTheCatalogue} is reachable now, and the assembly's own
     * missing-input message uses it. That sentence is how a half-built structure says what it still wants,
     * and it was naming its materials by their database keys.
     */
    @Test
    void theAssemblyNamesItsMaterialsAsTheCatalogueDoes() {
        assertEquals("processed fiber cordage", items.namedInTheCatalogue("fiber_cordage"),
            "the catalogue's word, which the prettified key does not match");
        assertEquals("weir panel", items.namedInTheCatalogue("weir_net_panel"));
        // No row: the prettified key is the honest fallback rather than a blank.
        assertEquals("not a real item", items.namedInTheCatalogue("not_a_real_item"));
    }
}
