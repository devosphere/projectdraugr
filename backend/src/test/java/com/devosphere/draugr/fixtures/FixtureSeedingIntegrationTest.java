package com.devosphere.draugr.fixtures;

import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.world.genesis.CanonicalWorldBootstrap;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1116 — A SEEDED ENVIRONMENT IS PLAYABLE, AND SEEDING IT TWICE CHANGES NOTHING.
 *
 * <p>The world already arrives complete: {@code CanonicalWorldBootstrap} generates it from the pinned seed on
 * every startup. What a development or staging environment lacks after that is a body — every API that matters
 * answers "No living Chronicle exists." until one is awakened. This proves the switch closes that gap and that
 * a restart does not open a second life.
 *
 * <p>The second half is the one worth having. Immutable history forbids deleting a Chronicle's influence, so a
 * fixture that awakened a fresh Chronicle on every boot would accumulate dead predecessors in a long-lived
 * staging environment and quietly change what the world looks like.
 */
@SpringBootTest
@TestPropertySource(properties = {
    "draugr.fixtures.enabled=true",
    "draugr.fixtures.environment=development"
})
class FixtureSeedingIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired FixtureSeeding seeding;
    @Autowired ChronicleService chronicles;
    @Autowired JdbcTemplate jdbc;
    @Autowired List<ApplicationRunner> runners;

    @Test
    @DisplayName("a seeded environment comes up with a world and a body in it")
    void seedingLeavesTheEnvironmentPlayable() {
        // The runner has already run as part of bringing this context up.
        assertEquals(1, livingCount(), "exactly one living Chronicle, awakened by the fixture");
        assertNotNull(chronicles.active(), "and the service agrees one is living");

        Integer chunks = jdbc.queryForObject("SELECT count(*) FROM world_chunk", Integer.class);
        assertEquals(560, chunks, "the canonical 28x20 world is there to stand in — this is the bootstrap, "
            + "not the fixture, and the fixture depends on it having run first");

        UUID where = jdbc.queryForObject(
            "SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicles.active().id());
        assertNotNull(where, "a seeded Chronicle stands somewhere real, or nothing can be played from here");
    }

    @Test
    @DisplayName("seeding again does not start a second life")
    void seedingIsIdempotent() {
        UUID before = chronicles.active().id();
        int livesBefore = jdbc.queryForObject("SELECT count(*) FROM chronicle", Integer.class);

        seeding.run(new DefaultApplicationArguments());
        seeding.run(new DefaultApplicationArguments());

        assertEquals(before, chronicles.active().id(), "the same body, not a new one");
        assertEquals(1, livingCount(), "still exactly one living Chronicle");
        assertEquals(livesBefore, (int) jdbc.queryForObject("SELECT count(*) FROM chronicle", Integer.class),
            "and no dead predecessor was left behind — immutable history means a needless awakening is "
            + "permanent");
    }

    @Test
    @DisplayName("the world is built before a body is asked for, by declared order and not by luck")
    void theWorldRunsFirst() {
        // THE BUG THIS CLASS CAUGHT. Both runners declared no order, so Spring fell back to bean-definition
        // order: it put the world first on a developer machine and second in CI, where the two tests above
        // failed with "World Genesis must exist before a Chronicle can awaken." A deployment would have
        // refused to start the same way. Asserted through Spring's own comparator — the one callRunners uses —
        // so this measures what startup will actually do rather than what the annotations say.
        List<ApplicationRunner> sorted = new java.util.ArrayList<>(runners);
        AnnotationAwareOrderComparator.sort(sorted);
        int world = indexOf(sorted, CanonicalWorldBootstrap.class);
        int fixture = indexOf(sorted, FixtureSeeding.class);
        assertTrue(world < fixture,
            "CanonicalWorldBootstrap must run before FixtureSeeding, and ran at " + world + " against "
            + fixture + ". A Chronicle cannot awaken before Genesis exists.");
    }

    private static int indexOf(List<ApplicationRunner> sorted, Class<?> type) {
        for (int i = 0; i < sorted.size(); i++) {
            if (type.isInstance(sorted.get(i))) return i;
        }
        throw new IllegalStateException(type.getSimpleName() + " is not a startup runner any more; this test "
            + "is about the order of the two, so it cannot answer with one of them missing");
    }

    private int livingCount() {
        return jdbc.queryForObject("SELECT count(*) FROM chronicle WHERE life_state='LIVING'", Integer.class);
    }
}
