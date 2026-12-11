package com.devosphere.draugr.chronicle;

import com.devosphere.draugr.chronicle.ChronicleDiscoveryService.Discovery;
import com.devosphere.draugr.testsupport.DraugrDatabase;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE KNOWLEDGE PANE READS THE CATALOGUE (#1129), end to end through the service the pane fetches.
 *
 * <p>Chronicle 60's sheet showed {@code ASSEMBLY:debris_hut} and {@code PROCESS:twist_cordage} beside a
 * correctly named "Stone fire pit" — the one entry the pane happened to carry a literal exception for.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class TheKnowledgePaneReadsTheCatalogueIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleDiscoveryService discoveries;
    @Autowired JdbcTemplate jdbc;

    @Test
    void everyDiscoveryTheWorldCanRecordArrivesWithWordsOnIt() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary);
        UUID chronicle = summary.id();
        Instant now = Instant.now();

        // The reporter's own three entries, recorded the way play records them.
        discoveries.record(chronicle, "ASSEMBLY:debris_hut", null, now);
        discoveries.record(chronicle, "STONE_FIRE_PIT", null, now.plusSeconds(1));
        discoveries.record(chronicle, "PROCESS:twist_cordage", null, now.plusSeconds(2));

        Map<String, Discovery> held = Map.copyOf(discoveries.activeContext().discoveries().stream()
            .collect(java.util.stream.Collectors.toMap(Discovery::key, d -> d, (a, b) -> a)));

        assertEquals("Debris hut", held.get("ASSEMBLY:debris_hut").name(),
            "the assembly catalogue has a display_name and the pane must use it");
        assertEquals("Twist fiber cordage", held.get("PROCESS:twist_cordage").name(),
            "so does the process catalogue");
        assertEquals("Stone fire pit", held.get("STONE_FIRE_PIT").name(),
            "and the entry that was already right must stay right");
        assertEquals("ASSEMBLY", held.get("ASSEMBLY:debris_hut").kind());
        assertEquals("PROCESS", held.get("PROCESS:twist_cordage").kind());
        assertEquals("PRACTICE", held.get("STONE_FIRE_PIT").kind());

        // ── AND NOW THE WHOLE CATALOGUE, not three hand-picked rows. Every assembly and every process this
        // world holds, learned at once: if any one of them has no name, this says which.
        List<String> everyKey = jdbc.queryForList(
            "SELECT 'ASSEMBLY:' || assembly_key FROM assembly_definition " +
            "UNION ALL SELECT 'PROCESS:' || process_key FROM material_process", String.class);
        assertTrue(everyKey.size() > 100, "this world should hold hundreds of techniques, not " + everyKey.size());
        for (String key : everyKey) discoveries.record(chronicle, key, null, now.plusSeconds(3));

        List<Discovery> all = discoveries.activeContext().discoveries();
        assertEquals(everyKey.size() + 1, all.size(), "every recorded discovery must come back exactly once");
        for (Discovery d : all) {
            assertFalse(d.name().contains(":"),
                () -> "a storage prefix reached the screen for " + d.key() + ": " + d.name());
            assertFalse(d.name().contains("_"),
                () -> "an identifier's underscore reached the screen for " + d.key() + ": " + d.name());
            assertFalse(d.name().isBlank(), () -> "a blank title for " + d.key());
            assertTrue(Character.isUpperCase(d.name().charAt(0)),
                () -> "an entry on a sheet starts like a sentence: " + d.key() + " -> " + d.name());
            assertFalse(d.note().isBlank(), () -> "a discovery with no subtitle: " + d.key());
        }

        // The retired label is reachable from real data rather than only from a unit test's fiction: this
        // world has rejected processes in it, and a Chronicle may have learned one before it was rejected.
        List<Discovery> rejected = all.stream()
            .filter(d -> "Learned, but no longer practised".equals(d.note())).toList();
        List<String> rejectedInTheWorld = jdbc.queryForList(
            "SELECT 'PROCESS:' || process_key FROM material_process WHERE review_state='REJECTED'", String.class);
        assertEquals(rejectedInTheWorld.size(), rejected.size(),
            () -> "every rejected technique must say so, and nothing else may: " + rejected);
    }
}
