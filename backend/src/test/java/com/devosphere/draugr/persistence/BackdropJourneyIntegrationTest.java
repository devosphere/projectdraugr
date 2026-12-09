package com.devosphere.draugr.persistence;

import com.devosphere.draugr.audit.PersistentStateAuditor;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.simulation.SimulationTickService;
import com.devosphere.draugr.world.BackdropResolver;
import com.devosphere.draugr.world.VisualContextController;
import com.devosphere.draugr.world.VisualContextService;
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

import java.sql.Timestamp;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #242 — a journey through the scenery, on real PostgreSQL.
 *
 * <p>The endpoint tests prove one place at a time. A journey proves the thing a player actually does: stand on one
 * kind of ground after another and get the right scene every time. At every stop the chain database → visual
 * context → resolver → served backdrop must agree, a refresh must answer identically, and nothing standing on other
 * ground may leak into what this ground shows. Every failure names the stop, the ground and both answers, so a red
 * run says where the chain broke rather than only that it did.
 *
 * <p>Save and resume are covered by the same property: the server caches nothing about a place, so a Chronicle
 * reloaded onto the same unchanged ground reads exactly what they read before, fingerprint and all.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class BackdropJourneyIntegrationTest {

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
    @Autowired VisualContextController controller;
    @Autowired VisualContextService visual;
    @Autowired SimulationTickService ticks;
    @Autowired PersistentStateAuditor auditor;
    @Autowired JdbcTemplate jdbc;

    private void world() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
    }

    private UUID living() {
        var summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        return summary.id();
    }

    private void standOn(UUID chronicle, UUID chunk) {
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", chunk, chronicle);
    }

    /** One stop on every kind of ground the world places, and at each the whole chain agrees with itself. */
    @Test
    void aJourneyAcrossEveryKindOfGroundKeepsTheChainInStep() {
        world();
        UUID chronicle = living();

        List<Map<String, Object>> stops = jdbc.queryForList(
            "SELECT DISTINCT ON (biome) id, biome FROM world_chunk ORDER BY biome, grid_y, grid_x");
        assertTrue(stops.size() >= 6, () -> "a journey needs varied ground; the world placed only " + stops.size() + " kinds");

        Set<String> keysSeen = new HashSet<>();
        for (Map<String, Object> stop : stops) {
            UUID chunk = (UUID) stop.get("id");
            String biome = (String) stop.get("biome");
            String where = "stop on " + biome + " (" + chunk + ")";
            standOn(chronicle, chunk);

            VisualContextService.VisualContext here = visual.active(ticks.current().simulatedAt());
            assertNotNull(here, () -> where + ": a living Chronicle standing somewhere must see it");
            assertEquals(biome, here.biome(), () -> where + ": the context must report the ground the database holds");

            // Hidden knowledge: every site this place shows stands on this ground, and no other.
            Set<String> sitesHere = new HashSet<>(jdbc.queryForList(
                "SELECT site_kind FROM ecology_site WHERE chunk_id=?", String.class, chunk));
            for (VisualContextService.Feature feature : here.features()) {
                if (feature.kind() != null && feature.kind().startsWith("SITE:")) {
                    assertTrue(sitesHere.contains(feature.name()),
                        () -> where + ": a site from other ground leaked into this place: " + feature.name());
                }
            }

            // Hidden knowledge, the other half (#233): what the place says about the country around it must be
            // country that is actually there. A claim about ground two chunks away, or about a kind of country that
            // is nowhere next door, would be the Overseer's map leaking through the horizon.
            Set<String> neighbours = new HashSet<>(jdbc.queryForList(
                "SELECT DISTINCT n.biome FROM world_chunk c JOIN world_chunk n ON n.world_id=c.world_id " +
                "AND abs(n.grid_x-c.grid_x)+abs(n.grid_y-c.grid_y)=1 WHERE c.id=?", String.class, chunk));
            for (String around : here.surroundings()) {
                assertTrue(neighbours.contains(around),
                    () -> where + ": the place claims " + around + " lies next door, and it does not: " + neighbours);
            }
            assertEquals(here.surroundings().stream().distinct().toList(), here.surroundings(),
                () -> where + ": the same country must not be claimed twice: " + here.surroundings());
            assertTrue(here.surroundings().size() <= 4, () -> where + ": a chunk has four neighbours: " + here.surroundings());
            if (!here.lit()) assertTrue(here.surroundings().isEmpty(),
                () -> where + ": nothing beyond this ground can be seen in the dark: " + here.surroundings());

            BackdropResolver.Choice direct = BackdropResolver.resolve(here);
            VisualContextController.Backdrop served = controller.backdrop();
            assertEquals(direct.key(), served.key(),
                () -> where + ": database → context → resolver → served key drifted (resolver " + direct.key()
                    + ", served " + served.key() + ")");
            assertEquals(direct.candidates(), served.candidates(), () -> where + ": the eligibility chain drifted on the wire");
            assertEquals(here.fingerprint(), served.fingerprint(), () -> where + ": the served fingerprint is not this place's");
            // The chain holds its key and bottoms out on the ground (#229). It used to be asserted to END in the
            // key, which let a tier nothing answers — every `built.*`, and three site kinds — run out of
            // candidates and fall to the registry root, showing a forest wherever you had built something.
            assertTrue(served.candidates().contains(served.key()),
                () -> where + ": the chain must hold the key it is a chain for: " + served.candidates());
            String lastOffered = served.candidates().get(served.candidates().size() - 1);
            assertTrue(lastOffered.equals(served.key()) || lastOffered.startsWith("biome.")
                    || lastOffered.startsWith("interior."),
                () -> where + ": a chain ends on its own key or on the ground: " + served.candidates());

            // A refresh — or a reload onto the same unchanged ground after save and resume — answers identically.
            VisualContextController.Backdrop again = controller.backdrop();
            assertEquals(served, again, () -> where + ": reading an unchanged place twice gave two answers: " + served + " / " + again);

            keysSeen.add(served.key());
        }

        assertTrue(keysSeen.size() >= 3,
            () -> "a journey over different ground must not show one scene everywhere: " + keysSeen);
        assertTrue(auditor.inspect().consistent(), () -> "the world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    /** A site that leaves this ground stops deciding the scene at once, and its return restores the same scene. */
    @Test
    void aSiteThatLeavesStopsDecidingTheScene() {
        world();
        UUID chronicle = living();

        Map<String, Object> site = jdbc.queryForMap(
            "SELECT es.id, es.chunk_id, es.site_kind FROM ecology_site es " +
            "WHERE (SELECT COUNT(*) FROM ecology_site other WHERE other.chunk_id = es.chunk_id) = 1 " +
            "  AND NOT EXISTS (SELECT 1 FROM construction_project cp JOIN world_object w ON w.id = cp.object_id " +
            "                   WHERE w.current_location_id = es.chunk_id AND cp.state = 'COMPLETED' AND w.lifecycle_state = 'ACTIVE') " +
            "ORDER BY es.site_kind LIMIT 1");
        UUID siteId = (UUID) site.get("id");
        UUID home = (UUID) site.get("chunk_id");
        String where = "site " + site.get("site_kind") + " on " + home;
        standOn(chronicle, home);

        VisualContextController.Backdrop withSite = controller.backdrop();
        assertEquals("SITE_HERE", withSite.reason(), () -> where + ": a site underfoot must decide the scene: " + withSite);

        UUID elsewhere = jdbc.queryForObject(
            "SELECT id FROM world_chunk WHERE id <> ? ORDER BY grid_y DESC, grid_x DESC LIMIT 1", UUID.class, home);
        jdbc.update("UPDATE ecology_site SET chunk_id=? WHERE id=?", elsewhere, siteId);
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", elsewhere, siteId);
        try {
            VisualContextController.Backdrop without = controller.backdrop();
            assertNotEquals("SITE_HERE", without.reason(), () -> where + ": a site that has gone must stop deciding the scene: " + without);
            assertNotEquals(withSite.key(), without.key(), () -> where + ": the scene must change when its site goes");
            assertNotEquals(withSite.fingerprint(), without.fingerprint(), () -> where + ": the caching fingerprint must move with the site");
        } finally {
            jdbc.update("UPDATE ecology_site SET chunk_id=? WHERE id=?", home, siteId);
            jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", home, siteId);
        }

        assertEquals(withSite, controller.backdrop(), () -> where + ": the site's return must restore exactly the scene it had");
        assertTrue(auditor.inspect().consistent(), () -> "the world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    /** With nobody alive to see anything, the scene is the world's default — an answer, never an error. */
    @Test
    void aJourneyThatEndsInDeathEndsInTheDefault() {
        world();
        UUID chronicle = living();
        UUID ground = jdbc.queryForObject("SELECT id FROM world_chunk ORDER BY grid_y, grid_x LIMIT 1", UUID.class);
        standOn(chronicle, ground);
        assertNotEquals("NO_CONTEXT", controller.backdrop().reason(), "a living Chronicle has a place to see");

        jdbc.update("UPDATE chronicle SET life_state='DEAD', died_at=?, death_cause='Test journey end' WHERE id=?",
            Timestamp.from(ticks.current().simulatedAt()), chronicle);
        try {
            VisualContextController.Backdrop after = controller.backdrop();
            assertEquals(BackdropResolver.FALLBACK_KEY, after.key(), "with no one alive the scene is the world's default");
            assertEquals("NO_CONTEXT", after.reason(), "and it says why");
            assertEquals(List.of(BackdropResolver.FALLBACK_KEY), after.candidates(), "and offers nothing that could name a place");
            assertNull(after.fingerprint(), "and fingerprints no place, because it reads none");
        } finally {
            // The other journeys in this class share the database and run in any order: a dead Chronicle left with
            // its starting gear attached is an Auditor violation none of them caused. Put the life back.
            jdbc.update("UPDATE chronicle SET life_state='LIVING', died_at=NULL, death_cause=NULL WHERE id=?", chronicle);
        }
    }
    /**
     * EVERY KIND OF CONTEXT THIS WORLD PLACES, NOT JUST EVERY KIND OF GROUND (#242).
     *
     * <p>{@link #aJourneyAcrossEveryKindOfGroundKeepsTheChainInStep} is led by {@code DISTINCT ON (biome)}: one
     * chunk per biome, chosen by row order. Measured against a world built from nothing, that journey reaches
     * <strong>10 of the 75 backdrop keys the world actually places</strong>. The 65 it never visits include every
     * {@code settlement.*} key and 63 of the 66 site kinds — the water, coast, karst, resource, geology, ruin and
     * habitat-evidence contexts this ticket asks for by name. Which three site kinds it did reach was decided by
     * which chunk happened to sort first in its biome, so the coverage was accidental as well as thin.
     *
     * <p>This journey is led by WHAT IS THERE instead: one stop on every distinct site kind, and one on every
     * community's home ground. At each stop the same chain must agree with itself, end to end — and the eligibility
     * chain must bottom out on the ground, which is the promise the whole fallback design rests on.
     */
    @Test
    void aJourneyLedByWhatIsThereReachesEveryKindOfContext() {
        world();
        UUID chronicle = living();

        List<Map<String, Object>> stops = new java.util.ArrayList<>(jdbc.queryForList(
            "SELECT DISTINCT ON (site_kind) chunk_id AS id, site_kind AS what FROM ecology_site ORDER BY site_kind, chunk_id"));
        stops.addAll(jdbc.queryForList(
            "SELECT DISTINCT ON (species_key) home_chunk_id AS id, 'community of '||species_key AS what " +
            "FROM native_community WHERE home_chunk_id IS NOT NULL ORDER BY species_key, home_chunk_id"));
        assertTrue(stops.size() >= 40,
            () -> "this world places many kinds of context; the journey found only " + stops.size());

        Set<String> keysSeen = new HashSet<>();
        for (Map<String, Object> stop : stops) {
            UUID chunk = (UUID) stop.get("id");
            String what = String.valueOf(stop.get("what"));
            String where = "stop at " + what + " (" + chunk + ")";
            standOn(chronicle, chunk);

            VisualContextService.VisualContext here = visual.active(ticks.current().simulatedAt());
            assertNotNull(here, () -> where + ": a living Chronicle standing somewhere must see it");

            BackdropResolver.Choice direct = BackdropResolver.resolve(here);
            VisualContextController.Backdrop served = controller.backdrop();
            assertEquals(direct.key(), served.key(),
                () -> where + ": database → context → resolver → served key drifted (resolver " + direct.key()
                    + ", served " + served.key() + ")");
            assertEquals(direct.candidates(), served.candidates(), () -> where + ": the eligibility chain drifted on the wire");
            assertEquals(here.fingerprint(), served.fingerprint(), () -> where + ": the served fingerprint is not this place's");
            assertTrue(served.candidates().contains(served.key()),
                () -> where + ": the chain must hold the key it is a chain for: " + served.candidates());

            // The promise the fallback design rests on: whatever tier answers, the chain ends on ground that is
            // answered. A tier nothing answers used to run the chain out and fall to the registry root — a forest
            // shown wherever you had built something.
            String lastOffered = served.candidates().get(served.candidates().size() - 1);
            assertTrue(lastOffered.equals(served.key()) || lastOffered.startsWith("biome.")
                    || lastOffered.startsWith("interior."),
                () -> where + ": a chain ends on its own key or on the ground: " + served.candidates());

            // No hidden state leaks: anything this place names as a site must stand on THIS ground.
            Set<String> sitesHere = new HashSet<>(jdbc.queryForList(
                "SELECT site_kind FROM ecology_site WHERE chunk_id=?", String.class, chunk));
            for (VisualContextService.Feature feature : here.features()) {
                if (feature.kind() != null && feature.kind().startsWith("SITE:")) {
                    assertTrue(sitesHere.contains(feature.name()),
                        () -> where + ": a site from other ground leaked into this place: " + feature.name());
                }
            }

            keysSeen.add(served.key());
        }

        // The point of the change: a context-led journey must reach far more than a biome-led one. The biome-led
        // journey reached 10 keys against a measured 75 reachable; anything near 10 means this is led by ordering
        // again rather than by what the world placed.
        assertTrue(keysSeen.size() >= 40,
            () -> "a journey led by what is there must reach many kinds of scene, not a handful: " + keysSeen.size()
                + " keys " + new java.util.TreeSet<>(keysSeen));
        assertTrue(keysSeen.stream().anyMatch(k -> k.startsWith("settlement.")),
            () -> "a community's home ground must show as a settlement, not as bare country: " + new java.util.TreeSet<>(keysSeen));
        assertTrue(keysSeen.stream().anyMatch(k -> k.startsWith("site.")),
            () -> "the site tier must answer somewhere: " + new java.util.TreeSet<>(keysSeen));
        assertTrue(auditor.inspect().consistent(), () -> "the world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    /**
     * THE BARE GROUND IS ANSWERED, AND NOT ONLY WHATEVER HAPPENS TO STAND ON IT (#242).
     *
     * <p>Measured: the biome-led journey visits a TEMPERATE_FOREST chunk and a HIGHLAND chunk that each carry a
     * site, so it serves {@code site.forest-edge} and {@code site.ancient-observatory} and never exercises
     * {@code biome.temperate-forest} or {@code biome.highland} at all. Two of the ten grounds a test named "every
     * kind of ground" claims to cover were decided by whether a site sorted onto the same chunk.
     *
     * <p>Every biome in this world has siteless chunks (measured: 3 to 125 of them), so the bare tier can always be
     * reached deliberately. It must be, because the bare biome key is the last thing every other chain falls back
     * to: if it goes unanswered the player is shown a forest wherever they are.
     */
    @Test
    void theBareGroundIsAnsweredAndNotOnlyWhateverStandsOnIt() {
        world();
        UUID chronicle = living();

        List<Map<String, Object>> bare = jdbc.queryForList(
            "SELECT DISTINCT ON (c.biome) c.id, c.biome FROM world_chunk c " +
            " LEFT JOIN (SELECT DISTINCT chunk_id FROM ecology_site) s ON s.chunk_id = c.id " +
            " WHERE s.chunk_id IS NULL ORDER BY c.biome, c.grid_y, c.grid_x");
        Set<String> allBiomes = new HashSet<>(jdbc.queryForList("SELECT DISTINCT biome FROM world_chunk", String.class));
        assertEquals(allBiomes.size(), bare.size(),
            () -> "every ground must have somewhere with nothing on it, or its bare key can never be tested: "
                + bare.size() + " of " + allBiomes.size());

        Set<String> groundKeys = new HashSet<>();
        for (Map<String, Object> stop : bare) {
            UUID chunk = (UUID) stop.get("id");
            String biome = (String) stop.get("biome");
            String where = "bare " + biome + " (" + chunk + ")";
            standOn(chronicle, chunk);

            VisualContextService.VisualContext here = visual.active(ticks.current().simulatedAt());
            assertNotNull(here, () -> where + ": empty ground is still somewhere to stand");
            assertEquals(biome, here.biome(), () -> where + ": the context must report the ground the database holds");

            VisualContextController.Backdrop served = controller.backdrop();
            assertEquals(BackdropResolver.resolve(here).key(), served.key(), () -> where + ": the chain drifted on the wire");
            // THE ASSERTION THAT ACTUALLY BITES. "Not the world default" looked like the right guard and was
            // measured to be useless: the resolver happily emits biome.salt-flat for a ground invented in the
            // database, so renaming every GRASSLAND chunk to an unknown biome left this test green. What this stop
            // can hold to account is that a deliberately empty place is named by its GROUND and not by something
            // standing on it — which is the whole reason for coming here instead of taking whichever chunk sorted
            // first. Whether a key is answered by a picture is the other side of the promise, and
            // groundIsAnswered.test.ts holds that one.
            assertTrue(served.key().startsWith("biome.") || served.key().startsWith("interior."),
                () -> where + ": empty ground must be named by its ground, and this stop was named by something "
                    + "standing on it instead: " + served.key());
            groundKeys.add(served.key());
        }

        // CAVE_INTERIOR is answered by the interior tier rather than a biome key (groundKeyOf returns null inside
        // the rock), so the assertion is that each ground is answered — not that each answer is spelled "biome.".
        assertEquals(bare.size(), groundKeys.size(),
            () -> "each ground must answer with its own scene, not share one: " + new java.util.TreeSet<>(groundKeys));
    }

    /**
     * GROUND THAT IS NOT THERE CANNOT BE STOOD ON (#242's "unavailable topology").
     *
     * <p>Measured rather than assumed, and the answer is better than a graceful degradation: both faces are refused
     * by the schema. A living thing with nowhere to be violates {@code world_object_check}, and a location that is
     * not a chunk violates {@code fk_world_object_location}. So there is no code path that can serve a scene for
     * ground that is not there, and the blank screen this ticket guards against is impossible by construction.
     *
     * <p>Which is exactly why it is worth a test. A guarantee that rests on two constraints and is checked nowhere
     * is one migration away from being lost quietly, and the failure would surface as a blank playthrough screen
     * rather than as a broken build.
     */
    @Test
    void groundThatIsNotThereCannotBeStoodOn() {
        world();
        UUID chronicle = living();
        UUID ground = jdbc.queryForObject("SELECT id FROM world_chunk ORDER BY grid_y, grid_x LIMIT 1", UUID.class);
        standOn(chronicle, ground);

        Exception nowhere = org.junit.jupiter.api.Assertions.assertThrows(
            org.springframework.dao.DataIntegrityViolationException.class,
            () -> jdbc.update("UPDATE world_object SET current_location_id=NULL WHERE id=?", chronicle),
            "a living Chronicle must not be allowed to stand nowhere");
        assertTrue(String.valueOf(nowhere.getMessage()).contains("world_object_check"),
            () -> "the refusal must come from the constraint that says a thing in the world is somewhere: " + nowhere.getMessage());

        Exception elsewhere = org.junit.jupiter.api.Assertions.assertThrows(
            org.springframework.dao.DataIntegrityViolationException.class,
            () -> jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", UUID.randomUUID(), chronicle),
            "a Chronicle must not be allowed to stand on a chunk that does not exist");
        assertTrue(String.valueOf(elsewhere.getMessage()).contains("fk_world_object_location"),
            () -> "the refusal must come from the constraint that says a location is a real chunk: " + elsewhere.getMessage());

        // And the ground it was really on is untouched by either refusal, so the scene still answers.
        assertEquals(ground, jdbc.queryForObject(
            "SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle),
            "a refused move must leave the Chronicle where it was");
        assertNotEquals("NO_CONTEXT", controller.backdrop().reason(), "and it can still see where that is");
    }
}
