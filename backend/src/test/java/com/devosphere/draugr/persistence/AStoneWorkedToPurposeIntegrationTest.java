package com.devosphere.draugr.persistence;

import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.item.StoneShaping;
import com.devosphere.draugr.item.StoneShapingTest;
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
 * A stone worked to a purpose (#916, V512) — against real PostgreSQL.
 *
 * <p>V510 made eighteen processes read a stone's own properties and refuse the wrong stone, naming the one
 * thing most wrong with it. This is the answer to that refusal. A Chronicle told "too blunt" could do nothing
 * but walk uphill and look for another stone; every real stone tool ever made was made the other way round.
 *
 * <p>THE TICKET'S OWN ACCEPTANCE TEST is {@link #anUnsuitableBlankBecomesEligibleOnceItIsWorked}: "Verify that
 * an initially unsuitable blank can become eligible after a supported shaping action, and that the updated
 * properties persist through inspection and use." It asks {@code stone_suits} — the live SQL function the gate
 * and the spend both call — before and after, so nothing here can pass by agreeing with a copy of itself.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class AStoneWorkedToPurposeIntegrationTest {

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

    private UUID me;
    private UUID here;

    private void aLivingChronicle() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        assertNotNull(chronicles.active() != null ? chronicles.active() : chronicles.awaken(), "a Chronicle is needed");
        me = jdbc.queryForObject("SELECT id FROM chronicle WHERE life_state='LIVING' LIMIT 1", UUID.class);
        here = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
    }

    private Instant now() {
        return jdbc.queryForObject("SELECT simulated_at FROM simulation_clock ORDER BY id LIMIT 1",
            java.sql.Timestamp.class).toInstant();
    }

    /**
     * A stone of EXACTLY these properties, carried, and nothing else of the kind in reach.
     *
     * <p>Made rather than gathered. The derivation is deterministic on the object's own id, so a gathered
     * stone is whatever that id makes it — fine for a sweep, useless for asserting that a particular blunt
     * stone becomes a sharp one. The shared world is left as it was: the stones are put in the Chronicle's
     * own hands and taken out again.
     */
    private UUID aStoneOfMyOwn(int grams, String shape, int sharpness, int smoothness) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) " +
                    "VALUES (?,'ITEM','Field stone',?)", id, me);
        jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,'field_stone','SOUND')", id);
        jdbc.update("INSERT INTO stone_properties (object_id,mass_grams,volume_ml,shape,sharpness,smoothness) " +
                    "VALUES (?,?,?,?,?,?)", id, grams, Math.max(20, Math.round(grams / 2.5f)), shape, sharpness, smoothness);
        return id;
    }

    /**
     * Every stone AND every shaping tool in reach put out of reach, so each case starts from a known hand.
     *
     * <p><b>It emptied only the stones at first, and that was order-dependence of the exact shape this suite
     * has been bitten by before.</b> The sweep below arms the Chronicle with an antler flaker and a sandstone
     * piece; those stayed in the pack, so oneStoneIsNotEnoughBecauseTheToolIsAnotherStone ran its work happily
     * on a single stone -- passing the refusal it was written to prove, for a reason that had nothing to do
     * with the refusal. The sweep itself then failed outright on carried weight. A test must own what it
     * measures, and that includes what an earlier test left lying about.
     */
    private void emptyMyHandsOfStone() {
        java.util.Set<String> mine = new java.util.HashSet<>(List.of("field_stone", "stone_flake"));
        for (StoneShaping.Op op : items.everyShapingOperation()) mine.addAll(op.toolItems());
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED' WHERE id IN (" +
                    "SELECT i.object_id FROM item_instance i JOIN world_object o ON o.id=i.object_id " +
                    " WHERE i.item_key = ANY(?) AND o.lifecycle_state='ACTIVE' " +
                    "   AND (o.current_owner_id=? OR o.current_location_id=?))",
                    mine.toArray(String[]::new), me, here);
    }

    private PhysicalItemService.Stoneness read(UUID stone) {
        return jdbc.queryForObject(
            "SELECT mass_grams, volume_ml, shape, sharpness, smoothness FROM stone_properties WHERE object_id=?",
            (rs, n) -> new PhysicalItemService.Stoneness(rs.getInt(1), rs.getInt(2), rs.getString(3),
                                                         rs.getInt(4), rs.getInt(5)), stone);
    }

    private boolean suits(UUID stone, String process) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT stone_suits(?,?)", Boolean.class, stone, process));
    }

    private int flakesInReach() {
        return jdbc.queryForObject(
            "SELECT count(*) FROM item_instance i JOIN world_object o ON o.id=i.object_id " +
            " WHERE i.item_key='stone_flake' AND o.lifecycle_state='ACTIVE' AND o.current_owner_id=?",
            Integer.class, me);
    }

    /**
     * THE TICKET'S ACCEPTANCE TEST, through the live {@code stone_suits} function.
     *
     * <p>A 1,200 g irregular cobble with almost no edge is refused by {@code knap_tool_stone}, which V510 says
     * wants 600 g and an edge of 50. One working with a hammerstone and it is not refused any more — and the
     * row the recipes read is the row that changed, which is the clause the ticket is most specific about:
     * "Shaping should update the actual stone that subsequent recipes inspect and consume."
     */
    @Test
    void anUnsuitableBlankBecomesEligibleOnceItIsWorked() {
        aLivingChronicle();
        emptyMyHandsOfStone();
        UUID blank = aStoneOfMyOwn(1200, "IRREGULAR", 30, 25);
        UUID hammer = aStoneOfMyOwn(900, "ROUNDED", 5, 70);   // the tool: a second stone, and no good for knapping itself

        assertFalse(suits(blank, "knap_tool_stone"), "a blunt cobble must not pass the edge rule");
        String refusal = items.whyNoStoneSuits(me, here, "knap_tool_stone");
        assertNotNull(refusal, "and the player must be told why before spending anything");
        assertTrue(refusal.contains("blunt"), refusal);

        String[] worked = items.shapeStone(me, here, "put an edge on the stone", now());
        assertNotNull(worked, "the words must reach the work");
        assertEquals("SUCCEEDED", worked[0], worked[1]);

        PhysicalItemService.Stoneness now = read(blank);
        assertEquals(58, now.sharpness(), "30 + 28, as the table says");
        assertEquals(7, now.smoothness(), "25 - 18: the face it opened is raw");
        assertEquals(1092, now.grams(), "9% came off");
        assertEquals("IRREGULAR", now.shape(), "edge work does not change the shape");
        assertTrue(suits(blank, "knap_tool_stone"),
            "THE TICKET'S OWN REQUIREMENT: the blank is eligible now, judged by the live function");
        assertEquals(1, flakesInReach(), "108 g came off as one whole 90 g flake, and it was picked up");

        // And the hammerstone is untouched — the work went into the stone that was being worked.
        PhysicalItemService.Stoneness tool = read(hammer);
        assertEquals(900, tool.grams(), "the hammerstone is not consumed");
        assertEquals(5, tool.sharpness());
        emptyMyHandsOfStone();
    }

    /** The heaviest workable stone is the one worked, and the refusal reads off the same one. */
    @Test
    void theStoneWorkedIsTheBestOneInReach() {
        aLivingChronicle();
        emptyMyHandsOfStone();
        UUID small = aStoneOfMyOwn(500, "IRREGULAR", 10, 20);
        UUID big = aStoneOfMyOwn(3000, "BLOCKY", 10, 20);
        aStoneOfMyOwn(800, "FLAT", 10, 20);   // the hammerstone, and a middling stone besides

        assertEquals("SUCCEEDED", items.shapeStone(me, here, "put an edge on the stone", now())[0]);
        assertEquals(2730, read(big).grams(), "the big stone took the work");
        assertEquals(500, read(small).grams(), "and the small one was left alone");
        assertEquals(10, read(small).sharpness());
        emptyMyHandsOfStone();
    }

    /**
     * YOU CANNOT KNAP A STONE WITH ITSELF, and a Chronicle carrying exactly one is told so rather than being
     * refused for a reason they cannot see.
     */
    @Test
    void oneStoneIsNotEnoughBecauseTheToolIsAnotherStone() {
        aLivingChronicle();
        emptyMyHandsOfStone();
        UUID only = aStoneOfMyOwn(1500, "IRREGULAR", 20, 20);

        String[] refused = items.shapeStone(me, here, "put an edge on the stone", now());
        assertNotNull(refused);
        assertEquals("FAILED", refused[0]);
        assertTrue(refused[1].contains("another stone to strike with"), refused[1]);
        assertEquals(1500, read(only).grams(), "and nothing was spent learning it");

        aStoneOfMyOwn(900, "ROUNDED", 5, 70);
        assertEquals("SUCCEEDED", items.shapeStone(me, here, "put an edge on the stone", now())[0],
            "a second stone is all it wanted");
        emptyMyHandsOfStone();
    }

    /**
     * A PLAYER ON A BEACH STILL CANNOT MAKE A KNIFE THERE. V510 concluded that, and shaping is the obvious way
     * to undo it — a water-rolled cobble has no fresh face to strike a flake from, and now the game says so
     * instead of only saying the stone was blunt.
     */
    @Test
    void aWaterRolledCobbleWillNotTakeAnEdgeThroughTheRealStack() {
        aLivingChronicle();
        emptyMyHandsOfStone();
        aStoneOfMyOwn(2000, "ROUNDED", 4, 85);
        aStoneOfMyOwn(1800, "ROUNDED", 6, 90);

        String[] refused = items.shapeStone(me, here, "put an edge on the stone", now());
        assertNotNull(refused);
        assertEquals("FAILED", refused[0]);
        assertTrue(refused[1].contains("too smooth to strike"), refused[1]);
        assertTrue(refused[1].contains("broken off high ground"), "and it says where to go instead: " + refused[1]);

        // But the same beach cobble takes a polish perfectly well, which is what a beach cobble is for.
        assertEquals("SUCCEEDED", items.shapeStone(me, here, "smooth the stone", now())[0]);
        emptyMyHandsOfStone();
    }

    /** Each operation moves what its row says it moves, read back out of the table the recipes read. */
    @Test
    void everyOperationChangesTheStoneTheRecipesRead() {
        aLivingChronicle();
        for (StoneShaping.Op op : items.everyShapingOperation()) {
            emptyMyHandsOfStone();
            // A heavy, raw, awkward stone: above every floor, under every polish gate, and no shape already.
            UUID blank = aStoneOfMyOwn(4000, "IRREGULAR", 40, 30);
            aStoneOfMyOwn(1000, "ROUNDED", 5, 75);
            for (String tool : op.toolItems())
                if (!"field_stone".equals(tool))
                    items.createCarriedItem(me, tool, tool, now(), "MADE");

            // Some keywords are fragments on purpose -- "put an edge on" needs an object after it, and
            // the gate wants a stone named as well as an operation, which is the whole point of it.
            String first = op.keywordList().get(0);
            String said = StoneShaping.namesAStone(first) ? first : first + " the stone";
            String[] ran = items.shapeStone(me, here, said, now());
            assertNotNull(ran, () -> op.key() + " was not reached by its own first keyword: " + said);
            assertEquals("SUCCEEDED", ran[0], () -> op.key() + ": " + ran[1]);
            assertEquals("SHAPING:" + op.key(), ran[2], "and the right operation ran");

            PhysicalItemService.Stoneness now = read(blank);
            PhysicalItemService.Stoneness expected =
                StoneShaping.after(new PhysicalItemService.Stoneness(4000, 1600, "IRREGULAR", 40, 30), op);
            assertEquals(expected, now, () -> op.key() + " wrote something other than its own arithmetic");
            assertTrue(ran[1].contains("It is "), "the player is told what they are holding: " + ran[1]);
            assertFalse(ran[1].matches(".*\\b\\d+ ?g\\b.*"), "and never in figures: " + ran[1]);
        }
        emptyMyHandsOfStone();
    }

    /**
     * NOT ONE SHAPING PHRASE MAY BE A CATALOGUE PROCESS'S WORD.
     *
     * <p>{@code shapeStone} is tried BEFORE the process matcher, and that is only safe if none of its phrases
     * is a phrase a recipe already answers to. The bare verbs are all taken — {@code knap} by knap_tool_stone
     * and knap_arrowheads, {@code grind} by three grindings, {@code dress} by four dressings, {@code shape} by
     * six — which is why every keyword in V512 names the PROPERTY instead. This is that measurement, kept.
     */
    @Test
    void noShapingPhraseTakesAWordFromTheCatalogue() {
        aLivingChronicle();
        List<String> stolen = new java.util.ArrayList<>();
        for (StoneShaping.Op op : items.everyShapingOperation())
            for (String phrase : op.keywordList()) {
                List<String> claimed = jdbc.queryForList(
                    "SELECT DISTINCT mp.process_key FROM material_process mp, " +
                    "     unnest(string_to_array(mp.keywords, ',')) k " +
                    " WHERE mp.review_state='VERIFIED' " +
                    "   AND (' ' || ? || ' ') LIKE ('% ' || lower(btrim(k)) || ' %')", String.class, phrase);
                if (!claimed.isEmpty()) stolen.add(phrase + " -> " + claimed);
            }
        assertEquals(List.of(), stolen, "a shaping phrase that a recipe already owns would steal that recipe");
    }

    /**
     * THE TABLE SAYS WHAT THE UNIT TEST ASSUMES.
     *
     * <p>{@link StoneShapingTest} mirrors V512's five rows so the interesting properties can be swept over
     * seventy thousand stones in microseconds. It is a copy, and copies drift. This is the other side of it:
     * every field of every row, read live and compared, so a migration that changes a delta cannot leave the
     * unit test quietly asserting the old one.
     */
    @Test
    void theTableSaysWhatTheUnitTestAssumes() {
        aLivingChronicle();
        List<StoneShaping.Op> live = items.everyShapingOperation().stream()
            .sorted(java.util.Comparator.comparing(StoneShaping.Op::key)).toList();
        List<StoneShaping.Op> mirrored = StoneShapingTest.ALL.stream()
            // the unit fixture does not carry the narration, which is prose and not arithmetic
            .map(o -> new StoneShaping.Op(o.key(), o.displayName(), o.keywords(), o.becomesShape(),
                o.sharpnessDelta(), o.smoothnessDelta(), o.massRemovedPct(), o.minMassAfter(),
                o.maxSmoothnessIn(), o.toolItems(), o.toolAsks(), o.minutes(), o.yieldsItem(), "n"))
            .sorted(java.util.Comparator.comparing(StoneShaping.Op::key)).toList();

        assertEquals(mirrored.size(), live.size(), "a row was added or removed without the mirror moving");
        for (int i = 0; i < live.size(); i++) {
            StoneShaping.Op l = live.get(i);
            StoneShaping.Op m = mirrored.get(i);
            assertEquals(m.key(), l.key());
            assertEquals(m.keywords(), l.keywords(), l.key() + ": keywords");
            assertEquals(m.becomesShape(), l.becomesShape(), l.key() + ": shape");
            assertEquals(m.sharpnessDelta(), l.sharpnessDelta(), l.key() + ": sharpness");
            assertEquals(m.smoothnessDelta(), l.smoothnessDelta(), l.key() + ": smoothness");
            assertEquals(m.massRemovedPct(), l.massRemovedPct(), l.key() + ": mass removed");
            assertEquals(m.minMassAfter(), l.minMassAfter(), l.key() + ": floor");
            assertEquals(m.maxSmoothnessIn(), l.maxSmoothnessIn(), l.key() + ": polish gate");
            assertEquals(m.toolItems(), l.toolItems(), l.key() + ": tools");
            assertEquals(m.minutes(), l.minutes(), l.key() + ": duration");
            assertEquals(m.yieldsItem(), l.yieldsItem(), l.key() + ": what comes off");
            assertTrue(l.toolAsks().length() >= 20, l.key() + " must say what to find");
            assertTrue(l.narration().length() > 120, l.key() + " must say what the work was like");
        }
    }

    /** Every tool and yield a row names must be a real item, or the work can never be reached. */
    @Test
    void everyToolAndYieldIsSomethingTheWorldHas() {
        aLivingChronicle();
        for (StoneShaping.Op op : items.everyShapingOperation()) {
            for (String tool : op.toolItems())
                assertEquals(1, (int) jdbc.queryForObject(
                    "SELECT count(*) FROM item_definition WHERE item_key=?", Integer.class, tool),
                    op.key() + " wants " + tool + ", which the catalogue does not have");
            if (op.yieldsItem() != null)
                assertTrue(jdbc.queryForObject("SELECT count(*) FROM item_source WHERE item_key=?",
                    Integer.class, op.yieldsItem()) > 0,
                    op.yieldsItem() + " is yielded by " + op.key() + " and sourced by nothing (V51)");
        }
    }

    /** A sentence that names no stone, or no operation, reaches none of this and the matcher gets it whole. */
    @Test
    void wordsThatMeantSomethingElseFallStraightThrough() {
        aLivingChronicle();
        emptyMyHandsOfStone();
        aStoneOfMyOwn(3000, "IRREGULAR", 30, 20);
        aStoneOfMyOwn(1000, "IRREGULAR", 30, 20);
        for (String elsewhere : new String[]{"put an edge on the axe", "smooth the hide", "flatten the dough",
                                             "sharpen the knife", "gather some stones", "knap a tool stone"})
            assertEquals(null, items.shapeStone(me, here, elsewhere, now()),
                elsewhere + " must fall through to the process matcher untouched");
        emptyMyHandsOfStone();
    }
}
