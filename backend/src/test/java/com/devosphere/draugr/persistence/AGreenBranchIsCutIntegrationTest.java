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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1064 — A GREEN BRANCH IS CUT FROM SOMETHING GROWING.
 *
 * <p>Chronicle 59 asked three ways and got three wrong answers: `Gather a green branch from the low growth`
 * handed over DRY branches, `cut a green branch from a sapling` gathered a whole sapling instead of cutting a
 * part from one, and `Cut the straight sapling into short green branches with my knife` — which was
 * PROCESSING a sapling already in the pack — was read as gathering another and failed on carry capacity.
 *
 * <p>Underneath all three: there was no green branch in this catalogue at all, which is why the Architect
 * was asked to invent one (#1062). And {@code straight_sapling} was a DEAD END — it has dropped from the
 * sapling flora since the flora system went in and nothing in the world consumed it, not a process and not
 * a structure stage. The sapling had no use and the green branch had no source, and each is the answer to
 * the other:
 *
 * <pre>sapling flora -&gt; straight sapling -&gt; green branches -&gt; withy rope</pre>
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class AGreenBranchIsCutIntegrationTest {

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

    @BeforeEach
    void pinTheClock() {
        clockWas = jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1", Timestamp.class);
        jdbc.update("UPDATE simulation_clock SET simulated_at = TIMESTAMPTZ '2031-06-10T12:00:00Z' WHERE id=1");
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update = (SELECT simulated_at FROM simulation_clock WHERE id=1), " +
            "hours_without_food=0, hours_without_water=0, sleep_debt_hours=0, energy_level=100, energy_reserves=60, " +
            "starvation_severity=0, core_temperature_c=37.0");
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
        UUID id = summary.id();
        jdbc.update("UPDATE chronicle_carry_capacity SET sustained_mass_grams=100000000, " +
                    "direct_bulk_ml=100000000, maximum_single_lift_grams=100000000 WHERE chronicle_id=?", id);
        return id;
    }

    private void give(UUID chronicle, String itemKey, String displayName, int count) {
        for (int i = 0; i < count; i++) {
            UUID id = UUID.randomUUID();
            jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) " +
                        "VALUES (?,'ITEM',?,?)", id, displayName, chronicle);
            jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,?,'SOUND')",
                id, itemKey);
        }
    }

    private int carried(UUID chronicle, String itemKey) {
        return jdbc.queryForObject(
            "SELECT COUNT(*) FROM item_instance i JOIN world_object w ON w.id=i.object_id " +
            " WHERE i.item_key=? AND w.current_owner_id=? AND w.lifecycle_state='ACTIVE'",
            Integer.class, itemKey, chronicle);
    }

    // ===================================================================================================
    //  THE CATALOGUE: NEITHER END OF THE CHAIN IS A TOKEN
    // ===================================================================================================

    /** A green branch exists, and it can be got — the thing the Architect had to invent because it could not. */
    @Test void aGreenBranchExistsAndCanBeGot() {
        assertEquals(1, (int) jdbc.queryForObject(
            "SELECT count(*) FROM item_definition WHERE item_key='green_branch'", Integer.class),
            "the catalogue holds a green branch");
        assertTrue(jdbc.queryForObject(
            "SELECT count(*) FROM item_source WHERE item_key='green_branch'", Integer.class) > 0,
            "and declares how it is got, which is what #1062 is about");
        assertEquals(List.of("straight_sapling"), jdbc.queryForList(
            "SELECT item_key FROM material_process_input WHERE process_key='cut_green_branches'", String.class),
            "cut from a standing sapling");
        assertEquals("CUTTING", jdbc.queryForObject(
            "SELECT tool_class FROM material_process WHERE process_key='cut_green_branches'", String.class),
            "with a blade");
    }

    /** AND THE SAPLING IS NO LONGER A DEAD END, which is the other half of the same gap. */
    @Test void aStraightSaplingFinallyHasAUse() {
        assertTrue(jdbc.queryForObject(
            "SELECT count(*) FROM material_process_input WHERE item_key='straight_sapling'", Integer.class) > 0,
            "a sapling the world cannot use is a token, and it was one");
    }

    /** And the branch has somewhere to go, or it would be a token in its turn. */
    @Test void aGreenBranchHasSomewhereToGo() {
        assertTrue(jdbc.queryForObject(
            "SELECT count(*) FROM material_process_input_group WHERE item_key='green_branch'", Integer.class) > 0,
            "green branches plait into withy rope");
        // And the willow route the recipe always had is untouched.
        assertTrue(jdbc.queryForObject(
            "SELECT count(*) FROM material_process_input_group " +
            " WHERE process_key='plait_withy_rope' AND item_key='willow_branch'", Integer.class) > 0,
            "willow still plaits, exactly as it did");
    }

    /** Neither route may make matter — the gate that fails ~300 tests if it is wrong. */
    @Test void neitherStepMakesMatter() {
        for (String process : new String[]{"cut_green_branches", "plait_withy_rope"}) {
            Integer in = jdbc.queryForObject(
                "SELECT min_input_grams FROM process_mass_balance WHERE process_key=?", Integer.class, process);
            Integer out = jdbc.queryForObject(
                "SELECT max_output_grams FROM process_mass_balance WHERE process_key=?", Integer.class, process);
            assertNotNull(in, process); assertNotNull(out, process);
            assertTrue(out <= in * 1.05,
                () -> process + ": " + out + " g out of " + in + " g in");
        }
    }

    // ===================================================================================================
    //  THE THREE SENTENCES
    // ===================================================================================================

    /**
     * `Cut the straight sapling into short green branches with my knife` — the one that was processing a
     * carried sapling and was read as gathering another.
     */
    @Test void cuttingACarriedSaplingYieldsGreenBranches() {
        UUID me = awaken();
        give(me, "straight_sapling", "Straight sapling", 2);
        give(me, "chert_knife", "Chert knife", 1);
        int before = carried(me, "green_branch");

        ChronicleActionService.ActionResult r =
            actions.resolve("cut the straight sapling into short green branches with my knife");
        assertEquals("SUCCEEDED", r.outcome(),
            () -> "a sapling in the pack and a blade in hand is everything it needs: " + r.intent()
                + " / " + r.perception());
        assertTrue(carried(me, "green_branch") > before,
            () -> "and green branches are what come of it: " + r.perception());
    }

    /** `cut a green branch from a sapling` — the one that gathered a whole sapling instead. */
    @Test void cuttingAGreenBranchFromASaplingIsNotGatheringTheSapling() {
        UUID me = awaken();
        give(me, "straight_sapling", "Straight sapling", 2);
        give(me, "chert_knife", "Chert knife", 1);
        int saplings = carried(me, "straight_sapling");
        int before = carried(me, "green_branch");

        ChronicleActionService.ActionResult r = actions.resolve("cut a green branch from a sapling");
        assertEquals("SUCCEEDED", r.outcome(), () -> r.intent() + " / " + r.perception());
        assertTrue(carried(me, "green_branch") > before,
            () -> "the part was cut from the whole: " + r.perception());
        assertTrue(carried(me, "straight_sapling") < saplings,
            () -> "and the sapling it came off was spent, not collected: " + r.perception());
    }

    /**
     * `Gather a green branch from the low growth` — the one answered with dry branches. Dead wood is never
     * handed over for fresh: either the catalogue has a better reading or the Chronicle is told so, but the
     * answer is not two dry sticks reported as a success.
     */
    @Test void askingForFreshWoodIsNeverAnsweredWithDeadWood() {
        UUID me = awaken();
        int dryBefore = carried(me, "dry_branch");

        ChronicleActionService.ActionResult r = actions.resolve("gather a green branch from the low growth");
        assertNotEquals("GATHER_BRANCHES", r.intent(),
            () -> "the dry-wood gather must not claim a request for fresh wood: " + r.perception());
        assertEquals(dryBefore, carried(me, "dry_branch"),
            () -> "and no dry branch may change hands over it: " + r.intent() + " / " + r.perception());
    }

    /** Every way of saying fresh wood, held to the same rule. */
    @Test void everyWayOfSayingFreshWoodIsHeldApartFromDeadWood() {
        UUID me = awaken();
        for (String said : new String[]{
                "gather a green branch", "gather fresh branches", "collect some green wood",
                "gather living branches", "cut some sappy branches", "gather fresh wood"}) {
            int dryBefore = carried(me, "dry_branch");
            ChronicleActionService.ActionResult r = actions.resolve(said);
            assertEquals(dryBefore, carried(me, "dry_branch"),
                () -> "\"" + said + "\" must not come back with dead wood: " + r.intent() + " / "
                    + r.perception());
        }
    }

    /** AND THE DRY-WOOD GATHER IS UNTOUCHED, which is the half that must not change. */
    @Test void gatheringFirewoodStillGathersFirewood() {
        UUID me = awaken();
        for (String said : new String[]{
                "gather dry branches", "collect firewood", "gather wood for the fire",
                "gather kindling"}) {
            int before = carried(me, "dry_branch");
            ChronicleActionService.ActionResult r = actions.resolve(said);
            assertEquals("GATHER_BRANCHES", r.intent(),
                () -> "\"" + said + "\" is the firewood gather: " + r.intent() + " / " + r.perception());
            assertTrue(carried(me, "dry_branch") >= before, "and it still brings wood back");
        }
    }

    /** The whole chain, end to end: a sapling becomes branches, and the branches become rope. */
    @Test void theChainRunsFromSaplingToRope() {
        UUID me = awaken();
        give(me, "straight_sapling", "Straight sapling", 2);
        give(me, "chert_knife", "Chert knife", 1);

        ChronicleActionService.ActionResult cut = actions.resolve("cut green branches from the sapling");
        assertEquals("SUCCEEDED", cut.outcome(), () -> cut.intent() + " / " + cut.perception());
        assertTrue(carried(me, "green_branch") >= 2,
            () -> "two branches are what the rope wants: " + cut.perception());

        int ropeBefore = carried(me, "withy_rope");
        ChronicleActionService.ActionResult plait = actions.resolve("plait a withy rope");
        assertEquals("SUCCEEDED", plait.outcome(),
            () -> "green branches plait as willow does: " + plait.intent() + " / " + plait.perception());
        assertTrue(carried(me, "withy_rope") > ropeBefore,
            () -> "and a rope comes of it: " + plait.perception());
    }
}
