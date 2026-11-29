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

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1009 — THE INSECT YOU NAMED, OR AN HONEST REFUSAL. NEVER A DIFFERENT CREATURE.
 *
 * <p>Chronicle 57 stood on a HIGHLAND tile whose look-around had just listed grasshopper among the life
 * present, said "collect grasshoppers", and was told:
 *
 * <blockquote>You take chitin fragment from the ant colony, and the colony makes you pay for it before you
 * withdraw.</blockquote>
 *
 * <p>It got an ant colony, its chitin and its sting, having asked for none of them.
 *
 * <p>ONE QUESTION, TWO READERS. There are two catalogues of where a small creature lives:
 * {@code wildlife_species.biome_affinity}, which perception reads, and
 * {@code insect_colony_kind.biome_affinity}, which the collecting hands read. The first said
 * GRASSLAND,HIGHLAND and the second said GRASSLAND, so the eyes and the hands disagreed, and the candidate
 * query filtered grasshoppers out before the "prefer the colony the player named" step could see them.
 *
 * <p>Two fixes, because the data fault and the substitution are separate: V487 makes the two catalogues agree
 * (and holds them to it), and {@code theNamedColonyThisGroundLacks} refuses a named-but-absent creature
 * instead of quietly answering about another one. Skips without Docker.
 */
@SpringBootTest
class TheInsectYouNamedIntegrationTest {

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

    /** A chunk of the given biome, which is how this reproduces standing on highland ground. */
    private UUID groundOf(String biome) {
        return jdbc.queryForObject("SELECT id FROM world_chunk WHERE biome=? LIMIT 1", UUID.class, biome);
    }

    /** An autumn moment, which is the season of the report and the one grasshoppers keep. */
    private static final Instant AUTUMN = Instant.parse("2031-10-05T11:00:00Z");

    /**
     * THE TWO CATALOGUES MUST AGREE — the defect itself, asserted as data rather than through prose.
     *
     * <p>A colony may cover MORE ground than perception names (the earthworm is dug in wet ground perception
     * does not name it in) but never less, because less is exactly what sends a player to a creature they did
     * not ask for.
     */
    @Test
    void whatPerceptionNamesTheHandsCanWork() {
        List<String> gaps = jdbc.queryForList(
            "SELECT regexp_replace(ck.colony_kind,'_(colony|swarm|patch|den|nest|bed|shallows|hive)$','') " +
            "       || ': seen in ' || w.biome_affinity || ', collectable in ' || ck.biome_affinity " +
            "  FROM insect_colony_kind ck " +
            "  JOIN wildlife_species w ON w.species_key = regexp_replace(ck.colony_kind,'_(colony|swarm|patch|den|nest|bed|shallows|hive)$','') " +
            " WHERE ck.harvest_intent IS NOT NULL " +
            "   AND EXISTS (SELECT 1 FROM unnest(string_to_array(w.biome_affinity,',')) AS seen(biome) " +
            "                WHERE btrim(seen.biome) <> '' " +
            "                  AND btrim(seen.biome) <> ALL (SELECT btrim(b) FROM unnest(string_to_array(ck.biome_affinity,',')) AS c(b)))",
            String.class);
        assertTrue(gaps.isEmpty(), () -> "the eyes and the hands disagree about: " + gaps);
    }

    /** And specifically the two rows V487 reconciled. */
    @Test
    void grasshoppersAndCricketsLiveOnTheHighland() {
        for (String kind : new String[]{"grasshopper_swarm", "cricket_colony"}) {
            String biomes = jdbc.queryForObject(
                "SELECT biome_affinity FROM insect_colony_kind WHERE colony_kind=?", String.class, kind);
            assertTrue(biomes.contains("HIGHLAND"), () -> kind + " must be workable on the highland: " + biomes);
        }
    }

    /**
     * THE SENTENCE FROM THE REPORT. On highland ground in autumn, asking for grasshoppers must not come back
     * about an ant colony — whatever else it comes back with.
     */
    @Test
    void askingForGrasshoppersNeverAnswersWithAnAntColony() {
        UUID chronicle = awaken();
        UUID highland = groundOf("HIGHLAND");
        Assumptions.assumeTrue(highland != null, "this world generated no highland");

        PhysicalItemService.InsectHarvest got =
            items.collectInsects(chronicle, highland, "collect grasshoppers", AUTUMN);

        String said = got.narration().toLowerCase(java.util.Locale.ROOT);
        assertFalse(said.contains("ant colony"), () -> "the creature it asked for was a grasshopper: " + got.narration());
        assertFalse(said.contains("chitin"), () -> "and chitin is the ant's, not the grasshopper's: " + got.narration());
        assertTrue(said.contains("grasshopper"), () -> "the answer is about what was asked for: " + got.narration());
    }

    /**
     * A NAMED CREATURE THIS GROUND LACKS IS REFUSED, not substituted. Caddis live only on the river bank, so
     * asking for them on the highland must say so rather than work whatever else is there.
     */
    @Test
    void anAbsentCreatureIsRefusedRatherThanSwapped() {
        UUID chronicle = awaken();
        UUID highland = groundOf("HIGHLAND");
        Assumptions.assumeTrue(highland != null, "this world generated no highland");

        PhysicalItemService.InsectHarvest got =
            items.collectInsects(chronicle, highland, "collect caddis larvae", AUTUMN);

        assertEquals("FAILED", got.outcome(), () -> "there are no caddis here: " + got.narration());
        assertTrue(got.narration().contains("none on this ground"), () -> got.narration());
        assertFalse(got.narration().toLowerCase(java.util.Locale.ROOT).contains("ant colony"),
            () -> "and nothing else is worked in their place: " + got.narration());
        assertEquals(0, got.hazardSeverity(), "nor is any sting taken for a creature never touched");
    }

    /** Out of season reads differently from out of country, because they ask different things of the player. */
    @Test
    void theWrongSeasonSaysComeBackNotGoElsewhere() {
        UUID chronicle = awaken();
        UUID highland = groundOf("HIGHLAND");
        Assumptions.assumeTrue(highland != null, "this world generated no highland");

        PhysicalItemService.InsectHarvest winter =
            items.collectInsects(chronicle, highland, "collect grasshoppers", Instant.parse("2031-01-12T11:00:00Z"));

        assertEquals("FAILED", winter.outcome());
        assertTrue(winter.narration().contains("wrong time of year"), () -> winter.narration());
        assertFalse(winter.narration().contains("none on this ground"),
            () -> "they live here; it is January that is the problem: " + winter.narration());
    }

    /**
     * "ANT" IS THREE LETTERS AND IT SITS INSIDE PLANT, WANT AND ANTLER.
     *
     * <p>The name match was a raw {@code contains}, which was a quiet mis-preference while it only chose among
     * colonies already present. Now that the same question can REFUSE, a substring match would refuse the
     * wrong requests — so a sentence about a plant must not be read as a sentence about ants.
     */
    @Test
    void aPlantIsNotAnAnt() {
        UUID chronicle = awaken();
        UUID forest = groundOf("TEMPERATE_FOREST");
        Assumptions.assumeTrue(forest != null, "this world generated no forest");

        // Grubs on a forest floor in autumn: a real request that happens to contain "plant".
        PhysicalItemService.InsectHarvest got =
            items.collectInsects(chronicle, forest, "collect grubs from under the plant", AUTUMN);
        assertFalse(got.narration().contains("none on this ground"),
            () -> "the word 'plant' must not be read as a request for ants: " + got.narration());
    }
}
