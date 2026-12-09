package com.devosphere.draugr.persistence;

import com.devosphere.draugr.audit.PersistentStateAuditor;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.simulation.SimulationTickService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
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
 * #916 — a stone fit for the work, on real PostgreSQL.
 *
 * <p>Two things can only be checked here. First, that {@code stone_suits} — the single definition both the
 * refusal and the spend call — reaches the verdicts the pure statics say it does, so the two halves of the
 * fix have not drifted. Second, and this is the one that matters: that the gate and the spend AGREE. A gate
 * that passes because a fit stone is in reach, followed by a spend that takes an ordinary one, is the exact
 * shape of defect that cost a player their good fibre twice over when {@code worstGradeAmong} and the consume
 * order disagreed.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class AStoneFitForTheWorkIntegrationTest {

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
        var s = chronicles.awaken();
        assertNotNull(s, "awakening must produce a living Chronicle");
        return s.id();
    }

    /** A stone of exactly the described kind, carried by this Chronicle. Owns what it measures (#916). */
    private UUID aStoneLike(UUID chronicle, int grams, String shape, int sharpness, int smoothness) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM','Field stone',?)", id, chronicle);
        jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,'field_stone','SOUND')", id);
        jdbc.update("INSERT INTO stone_properties (object_id,mass_grams,volume_ml,shape,sharpness,smoothness) VALUES (?,?,?,?,?,?)",
            id, grams, Math.max(20, grams / 3), shape, sharpness, smoothness);
        return id;
    }

    /** A stone from before V504: no properties row at all. */
    private UUID anOldSavesStone(UUID chronicle) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM','Field stone',?)", id, chronicle);
        jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,'field_stone','SOUND')", id);
        return id;
    }

    private boolean suits(UUID stone, String process) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT stone_suits(?,?)", Boolean.class, stone, process));
    }

    private void putAway(UUID... stones) {
        for (UUID s : stones) jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), " +
            "destroyed_cause='TEST_TEARDOWN', current_owner_id=NULL WHERE id=?", s);
    }

    // ---------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("every rule in the table judges an input its process actually takes")
    void everyRuleJudgesARealInput() {
        world();
        List<String> orphans = jdbc.queryForList(
            "SELECT r.process_key||' judges '||r.item_key FROM process_stone_requirement r " +
            " WHERE NOT EXISTS (SELECT 1 FROM material_process_input i WHERE i.process_key=r.process_key AND i.item_key=r.item_key) " +
            "   AND NOT EXISTS (SELECT 1 FROM material_process_input_group g WHERE g.process_key=r.process_key AND g.item_key=r.item_key)",
            String.class);
        assertTrue(orphans.isEmpty(), () -> "a rule about an input the recipe does not take could never fire: " + orphans);
        Integer rules = jdbc.queryForObject("SELECT count(*) FROM process_stone_requirement", Integer.class);
        assertEquals(13, rules, "the thirteen rules V510 ships; a change here must be a deliberate one");
    }

    @Test
    @DisplayName("stone_suits reaches the same verdicts the pure statics do")
    void theDatabaseAndTheStaticsAgree() {
        world();
        UUID me = living();
        UUID blunt   = aStoneLike(me, 4000, "ROUNDED", 0, 95);
        UUID sharp   = aStoneLike(me,  900, "ELONGATED", 70, 10);
        UUID pebble  = aStoneLike(me,  400, "BLOCKY", 60, 10);
        UUID boulder = aStoneLike(me, 3200, "BLOCKY", 10, 20);
        try {
            // A knife wants an edge. Size alone will not do it, however large.
            assertTrue(!suits(blunt, "knap_tool_stone"), "a rolled cobble has no edge, whatever it weighs");
            assertTrue(suits(sharp, "knap_tool_stone"), "a broken angular stone with an edge is the thing");
            assertTrue(!suits(pebble, "knap_tool_stone"), "and it must be big enough to hold");

            // A bowl wants size and does not care about the edge.
            assertTrue(suits(boulder, "peck_field_stone_bowl"), "a big stone is what a bowl comes out of");
            assertTrue(!suits(pebble, "peck_field_stone_bowl"), "a pebble has no middle to hollow");

            // A sling stone wants to be SMALL, which is a rule in the other direction.
            assertTrue(!suits(blunt, "shape_sling_stone"), "a 4 kg stone is not going to fly");

            // And a work with no rule at all accepts any of them.
            for (UUID s : List.of(blunt, sharp, pebble, boulder))
                assertTrue(suits(s, "haft_hoe"), "a hoe handle does not care what the stone is like");
        } finally {
            putAway(blunt, sharp, pebble, boulder);
        }
    }

    @Test
    @DisplayName("a stone from before V504 is an ordinary cobble to every rule")
    void anOldSavesStoneStillWorks() {
        world();
        UUID me = living();
        UUID old = anOldSavesStone(me);
        try {
            // Compatibility is the ABSENCE of a row, and V504 already decided such a stone is 750 g. It must
            // read as that ordinary stone — so it keeps the work an ordinary stone can do...
            assertTrue(suits(old, "haft_hoe"), "an old stone must still serve where any stone serves");
            assertTrue(suits(old, "shape_fishing_weight"), "750 g is under the 1200 g ceiling, so this still works");
            // ...and loses only the work that genuinely needs a stone somebody went looking for.
            assertTrue(!suits(old, "peck_field_stone_bowl"), "an ordinary cobble is too small to hollow");
            assertTrue(!suits(old, "knap_tool_stone"), "and it has no edge on it");
        } finally {
            putAway(old);
        }
    }

    @Test
    @DisplayName("the refusal names the property that is missing, and what to go and look for")
    void theRefusalSaysWhatIsMissing() {
        world();
        UUID me = living();
        UUID where = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        UUID pebble = aStoneLike(me, 420, "ROUNDED", 0, 80);
        try {
            String why = items.whyNoStoneSuits(me, where, "peck_field_stone_bowl");
            assertNotNull(why, "with only a pebble in reach, hollowing a bowl must be refused");
            assertTrue(why.contains("too small"), () -> "it must say WHICH property is missing: " + why);
            assertTrue(why.contains("hollow"), () -> "and what to look for instead: " + why);
            assertTrue(!why.contains("field_stone"), () -> "never a database key in a sentence: " + why);

            // The same stone, a work that does not care: no refusal at all.
            assertNull(items.whyNoStoneSuits(me, where, "haft_hoe"), "a work with no stone rule must never refuse");

            // And a fit stone in reach silences it, which is the gate the spend has to agree with.
            UUID big = aStoneLike(me, 3400, "BLOCKY", 10, 20);
            try {
                assertNull(items.whyNoStoneSuits(me, where, "peck_field_stone_bowl"),
                    "with a stone big enough in reach the work must not be refused");
            } finally { putAway(big); }
        } finally {
            putAway(pebble);
        }
    }

    @Test
    @DisplayName("THE GATE AND THE SPEND AGREE: the fit stone is the one that gets used")
    void theFitStoneIsTheOneSpent() {
        world();
        UUID me = living();
        UUID where = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);

        // Three ordinary stones and one that will do. The old consume order was poorest-grade, then carried,
        // then by id — none of which knows anything about a stone — so which one got spent was effectively
        // arbitrary, and three times in four it would have been one the gate did not pass on.
        UUID a = aStoneLike(me, 500, "ROUNDED", 0, 70);
        UUID b = aStoneLike(me, 600, "FLAT", 0, 60);
        UUID c = aStoneLike(me, 700, "IRREGULAR", 0, 30);
        UUID fit = aStoneLike(me, 3400, "BLOCKY", 10, 20);
        try {
            assertNull(items.whyNoStoneSuits(me, where, "peck_field_stone_bowl"), "the gate must pass: a fit stone is in reach");

            boolean spent = items.consumeOneHere(me, where, "field_stone", ticks.current().simulatedAt(), "peck_field_stone_bowl");
            assertTrue(spent, "a stone must have been spent");

            // DESTROYED with cause CONSUMED, which is what retire() records -- and distinguishes a real
            // spend from this test own teardown, which destroys with TEST_TEARDOWN.
            String fitState = jdbc.queryForObject(
                "SELECT lifecycle_state||'/'||COALESCE(destroyed_cause,'-') FROM world_object WHERE id=?", String.class, fit);
            assertEquals("DESTROYED/CONSUMED", fitState,
                "the stone the gate passed on is the stone that must be spent, or the gate and the spend "
                    + "have answered two different questions about the same work");
            for (UUID untouched : List.of(a, b, c))
                assertEquals("ACTIVE", jdbc.queryForObject("SELECT lifecycle_state FROM world_object WHERE id=?", String.class, untouched),
                    "an ordinary stone must be left alone while a fit one is there");
        } finally {
            putAway(a, b, c, fit);
        }
        assertTrue(auditor.inspect().consistent(), () -> "the world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    @Test
    @DisplayName("with no rule in play the spend order is exactly what it always was")
    void nothingChangesWhereThereIsNoRule() {
        world();
        UUID me = living();
        UUID where = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        UUID first = aStoneLike(me, 500, "ROUNDED", 0, 70);
        UUID second = aStoneLike(me, 3400, "BLOCKY", 10, 20);
        // The suite shares one living Chronicle, which may already carry SOUND field stones another test left
        // in its pack. Grading ours DEFECTIVE puts them ahead of any such stranger on the policy's FIRST
        // tie-break, so the spend is decided between the two stones this test owns.
        jdbc.update("UPDATE item_instance SET quality_grade='DEFECTIVE' WHERE object_id IN (?,?)", first, second);
        try {
            // haft_hoe has no stone rule, so stone_suits is TRUE for both and the tie-break is the old one:
            // poorest grade, then carried, then by id. Both are DEFECTIVE and both carried, so the lower id wins.
            boolean spent = items.consumeOneHere(me, where, "field_stone", ticks.current().simulatedAt(), "haft_hoe");
            assertTrue(spent, "a stone must have been spent");
            // "Lower" is PostgreSQL's order, not Java's: UUID.compareTo compares two SIGNED longs while Postgres
            // compares unsigned bytes, so the two disagree whenever exactly one id has its top bit set.
            UUID expected = jdbc.queryForObject(
                "SELECT id FROM (VALUES (?::uuid),(?::uuid)) v(id) ORDER BY id LIMIT 1", UUID.class, first, second);
            assertEquals("DESTROYED/CONSUMED", jdbc.queryForObject(
                "SELECT lifecycle_state||'/'||COALESCE(destroyed_cause,'-') FROM world_object WHERE id=?", String.class, expected),
                "where no rule applies, the order must be the one it has always been");
        } finally {
            putAway(first, second);
        }
    }
}
