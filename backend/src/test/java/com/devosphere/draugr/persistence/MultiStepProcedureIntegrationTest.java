package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ActionPlan;
import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.audit.PersistentStateAuditor;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A written procedure must mean what it says (#38). The action composer takes 2,500 characters and the resolver
 * matched exactly one process to the whole of it, so a Chronicle who wrote out four steps had one of them happen
 * and the other three discarded without a word — "the player typed a lot of stuff for nothing", as the issue puts
 * it.
 *
 * <p>Proves a multi-step plan runs every step in the order written, that a step which fails stops the plan and
 * says so while the work already done stands, and that resubmitting a whole procedure does not do it twice.
 * Skips without Docker.
 */
@SpringBootTest
class MultiStepProcedureIntegrationTest {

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
    @Autowired PersistentStateAuditor auditor;
    @Autowired JdbcTemplate jdbc;

    private UUID awaken() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary);
        jdbc.update("UPDATE chronicle_carry_capacity SET sustained_mass_grams=100000000, direct_bulk_ml=100000000, maximum_single_lift_grams=100000000 WHERE chronicle_id=?", summary.id());
        return summary.id();
    }

    private int actionsRecorded(UUID chronicle) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM chronicle_action WHERE chronicle_id=?", Integer.class, chronicle);
        return n == null ? 0 : n;
    }

    @Test
    void everyStepOfAWrittenProcedureIsWorkedThrough() {
        UUID chronicle = awaken();
        int before = actionsRecorded(chronicle);

        // Three plain steps, written the way a person writes a procedure.
        ChronicleActionService.ActionResult plan = actions.resolvePlan(
            "look around at the ground here. Then listen for a while. Finally take a short rest.", null);

        assertNotNull(plan);
        assertEquals(before + 3, actionsRecorded(chronicle),
            "each declared step is a real action with its own history row — one match for the whole paragraph is the bug");
        assertTrue(plan.perception().length() > 80,
            "the report must carry what happened at every step, not just the last: " + plan.perception());
        assertEquals("SUCCEEDED", plan.outcome(), "three workable steps must all be worked: " + plan.perception());
    }

    @Test
    void aStepThatFailsStopsThePlanAndSaysWhatWasLeft() {
        UUID chronicle = awaken();
        int before = actionsRecorded(chronicle);

        // Step one is ordinary. Step two cannot be done — there is no crop sown here to reap — so step three
        // must never happen, and the report must not imply it did.
        jdbc.update("DELETE FROM crop_stand WHERE chunk_id = (SELECT current_location_id FROM world_object WHERE id=?)", chronicle);
        ChronicleActionService.ActionResult plan = actions.resolvePlan(
            "look around at the ground here. Then reap the ripe grain. Then take a short rest.", null);

        assertEquals("PARTIAL", plan.outcome(),
            "work that really happened before the stopping point stands, so this is neither a clean success nor a clean failure");
        assertEquals(before + 2, actionsRecorded(chronicle),
            "the plan must stop at the step that failed — the step after it is never attempted");
        String said = plan.perception().toLowerCase(java.util.Locale.ROOT);
        assertTrue(said.contains("no further") || said.contains("undone"),
            "the player must be told where it stopped rather than left to infer it: " + plan.perception());

        assertTrue(auditor.inspect().consistent(), () -> "the world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    @Test
    void resubmittingAProcedureDoesNotDoItTwice() {
        UUID chronicle = awaken();
        UUID key = UUID.randomUUID();
        String procedure = "look around at the ground here. Then listen for a while.";

        actions.resolvePlan(procedure, key);
        int afterFirst = actionsRecorded(chronicle);
        actions.resolvePlan(procedure, key);
        assertEquals(afterFirst, actionsRecorded(chronicle),
            "a replayed procedure replays step for step — submitting it twice must not do the work twice");
    }

    /** A single action must reach the world exactly as it always did; the parser only ever adds. */
    @Test
    void anOrdinaryActionIsUnaffected() {
        UUID chronicle = awaken();
        int before = actionsRecorded(chronicle);
        ChronicleActionService.ActionResult one = actions.resolvePlan("look around at the ground here", null);
        assertEquals(before + 1, actionsRecorded(chronicle), "one action is still one action");
        assertEquals("OBSERVE", one.intent(), "and routes exactly as it did before the plan parser existed");
    }

    private String openRemainder(UUID chronicle) {
        List<String> open = jdbc.query("SELECT array_to_string(steps, ' | ') FROM chronicle_plan_remainder WHERE chronicle_id=? AND state='OPEN'",
            (rs, n) -> rs.getString(1), chronicle);
        return open.isEmpty() ? null : open.get(0);
    }

    /**
     * #38's remaining acceptance item: restart/resume of a partially-executed plan. The step that stopped the plan
     * and every step after it are kept in the player's words; once what stopped it is put right, "carry on" works
     * through exactly those steps and no others — the step that already happened is not done again.
     */
    @Test
    void aStoppedPlanIsTakenUpAgainWhereItStopped() {
        UUID chronicle = awaken();
        UUID chunk = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle);
        jdbc.update("DELETE FROM crop_stand WHERE chunk_id=?", chunk);
        jdbc.update("UPDATE chronicle_plan_remainder SET state='REPLACED' WHERE chronicle_id=? AND state='OPEN'", chronicle);

        ChronicleActionService.ActionResult stopped = actions.resolvePlan(
            "look around at the ground here. Then reap the ripe grain. Then listen for a while.", null);
        assertEquals("PARTIAL", stopped.outcome(), stopped::perception);
        assertEquals("reap the ripe grain | listen for a while", openRemainder(chronicle),
            "the failed step and the one after it must be kept, in order and in the player's own words");

        // Nothing has been put right yet, so taking it up stops at the same place and keeps the same remainder.
        int before = actionsRecorded(chronicle);
        ChronicleActionService.ActionResult again = actions.resolvePlan("carry on", null);
        assertEquals(before + 1, actionsRecorded(chronicle), "carrying on attempts the stopped step, and stops there again");
        assertTrue(again.perception().startsWith("You take up what you set aside."), again::perception);
        assertEquals("reap the ripe grain | listen for a while", openRemainder(chronicle),
            "a resume that stops again sets the same remainder aside rather than losing it");

        // Replace the failed step by writing a new procedure: the old remainder is let go, not resumed later.
        actions.resolvePlan("listen for a while. Then take a short rest.", null);
        assertEquals(null, openRemainder(chronicle), "a completed new procedure leaves nothing set aside");
        assertTrue(jdbc.queryForObject("SELECT COUNT(*) FROM chronicle_plan_remainder WHERE chronicle_id=? AND state='REPLACED'",
            Integer.class, chronicle) > 0, "the plan it replaced is kept as history, not deleted");

        assertTrue(auditor.inspect().consistent(), () -> "the world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    /** A plan longer than one stretch of effort keeps the steps past the limit, and "carry on" works them. */
    @Test
    void stepsPastTheLimitAreWorkedWhenTheChronicleCarriesOn() {
        UUID chronicle = awaken();
        jdbc.update("UPDATE chronicle_plan_remainder SET state='REPLACED' WHERE chronicle_id=? AND state='OPEN'", chronicle);
        StringBuilder ten = new StringBuilder();
        for (int i = 0; i < ActionPlan.MAX_STEPS + 2; i++) ten.append(i == 0 ? "" : " Then ").append("listen for a while.");

        int before = actionsRecorded(chronicle);
        ChronicleActionService.ActionResult first = actions.resolvePlan(ten.toString(), null);
        assertEquals("PARTIAL", first.outcome(), first::perception);
        assertEquals(before + ActionPlan.MAX_STEPS, actionsRecorded(chronicle));
        assertEquals("listen for a while | listen for a while", openRemainder(chronicle), "the two steps past the limit are kept");

        ChronicleActionService.ActionResult rest = actions.resolvePlan("carry on", null);
        assertEquals("SUCCEEDED", rest.outcome(), rest::perception);
        assertEquals(before + ActionPlan.MAX_STEPS + 2, actionsRecorded(chronicle), "exactly the kept steps are worked — no more, no fewer");
        assertEquals(null, openRemainder(chronicle), "once worked through, nothing is left set aside");
    }

    /** With nothing set aside, the words go where they always went, and a resume replayed with its key does not work twice. */
    @Test
    void carryingOnWithNothingSetAsideChangesNothingAndAReplayedResumeDoesNotWorkTwice() {
        UUID chronicle = awaken();
        jdbc.update("UPDATE chronicle_plan_remainder SET state='REPLACED' WHERE chronicle_id=? AND state='OPEN'", chronicle);
        ChronicleActionService.ActionResult plain = actions.resolvePlan("carry on", null);
        assertEquals(plain.intent(), actions.resolve("carry on", null).intent(),
            "with no plan set aside, 'carry on' must be exactly the ordinary action it was before");

        StringBuilder nine = new StringBuilder();
        for (int i = 0; i < ActionPlan.MAX_STEPS + 1; i++) nine.append(i == 0 ? "" : " Then ").append("listen for a while.");
        actions.resolvePlan(nine.toString(), null);
        UUID key = UUID.randomUUID();
        actions.resolvePlan("carry on", key);
        int afterFirst = actionsRecorded(chronicle);
        actions.resolvePlan("carry on", key);
        assertEquals(afterFirst, actionsRecorded(chronicle), "the same resume submitted twice is one resume");
    }

    /**
     * #892 — THE LEDGER KEEPS THE SENTENCE, NOT ONLY THE PIECES IT WAS CUT INTO.
     *
     * <p>A procedure resolves to one row per step, each holding that step's own words, and nothing held the
     * sentence the player composed. So the live screen showed what was typed (it had just typed it) and a
     * relaunch showed the pieces — the timeline disagreed with itself about the player's own words, and the
     * readers marked the pieces with a leading ellipsis, which reads as the archive having cut them short.
     *
     * <p>Proves the submission is recorded on EVERY step of the plan while each step keeps its own text, and
     * that a remainder set aside for a later "carry on" carries it too — otherwise one submission would come
     * back in two different shapes depending only on where it happened to stop.
     */
    @Test
    void everyStepRemembersTheSentenceItWasCutFrom() {
        UUID chronicle = awaken();
        jdbc.update("UPDATE chronicle_plan_remainder SET state='REPLACED' WHERE chronicle_id=? AND state='OPEN'", chronicle);

        // Distinct from every other procedure in this class, so the assertions below own exactly what they
        // measure in a suite that shares one world.
        String written = "take a short rest. Then listen for a while. Then look around at the ground here.";
        ChronicleActionService.ActionResult plan = actions.resolvePlan(written, null);
        assertEquals("SUCCEEDED", plan.outcome(), plan::perception);

        assertEquals(3, (int) jdbc.queryForObject(
                "SELECT COUNT(*) FROM chronicle_action WHERE chronicle_id=? AND submission_text=?",
                Integer.class, chronicle, written),
            "every step of one submission must record the sentence it was cut from");
        assertEquals(3, (int) jdbc.queryForObject(
                "SELECT COUNT(DISTINCT action_text) FROM chronicle_action WHERE chronicle_id=? AND submission_text=?",
                Integer.class, chronicle, written),
            "and each step must still keep its own words — the sentence is carried beside them, not instead of them");
        assertEquals(1, (int) jdbc.queryForObject(
                "SELECT COUNT(DISTINCT submitted_at) FROM chronicle_action WHERE chronicle_id=? AND submission_text=?",
                Integer.class, chronicle, written),
            "one submission is one group, and submitted_at is the only thing that says so");

        // An action submitted on its own IS its own submission, so a reader never has a row with no words.
        ChronicleActionService.ActionResult alone = actions.resolve("look around at the ground here", null);
        assertEquals("look around at the ground here", jdbc.queryForObject(
                "SELECT submission_text FROM chronicle_action WHERE id=?", String.class, alone.actionId()),
            "a single action's submission is itself");

        // AND THE SET-ASIDE HALF REMEMBERS IT TOO. Without this, a procedure that stopped part-way read back
        // as a sentence up to the break and as pieces after it.
        UUID chunk = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle);
        jdbc.update("DELETE FROM crop_stand WHERE chunk_id=?", chunk);
        jdbc.update("UPDATE chronicle_plan_remainder SET state='REPLACED' WHERE chronicle_id=? AND state='OPEN'", chronicle);
        String stops = "listen for a while. Then reap the ripe grain. Then take a short rest.";
        assertEquals("PARTIAL", actions.resolvePlan(stops, null).outcome());
        assertEquals(stops, jdbc.queryForObject(
                "SELECT submission_text FROM chronicle_plan_remainder WHERE chronicle_id=? AND state='OPEN'",
                String.class, chronicle),
            "the undone steps must remember the sentence they were cut from");

        int saidBeforeTheResume = (int) jdbc.queryForObject(
            "SELECT COUNT(*) FROM chronicle_action WHERE chronicle_id=? AND submission_text=?",
            Integer.class, chronicle, stops);
        actions.resolvePlan("carry on", null);
        assertEquals(saidBeforeTheResume + 1, (int) jdbc.queryForObject(
                "SELECT COUNT(*) FROM chronicle_action WHERE chronicle_id=? AND submission_text=?",
                Integer.class, chronicle, stops),
            "the step a resume attempts must record the same words as the part that already ran, "
                + "not the bare 'carry on' that asked for it");

        assertTrue(auditor.inspect().consistent(), () -> "the world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    /**
     * EVERY THING ASKED FOR IN ONE SENTENCE IS REALLY ASKED OF THE WORLD (#1052).
     *
     * <p>Chronicle 58 wrote <em>gather four fallen dry branches, three loose field stones, and three bundles of
     * usable plant fibre from the immediate surroundings</em> and came back with fibre alone. The branches and
     * the stones did not fail and were not refused: they were never asked for, because a bare comma and a bare
     * "and" are not separators and the whole sentence went to one process. Nothing in the report said they were
     * gone.
     *
     * <p>The player then wrote the same three things with semicolons between them and got all three. That is
     * the whole of the evidence, and it is why the equivalence below is the assertion that matters: the ground
     * had them, the pack would carry them, and the only thing standing between the request and the world was
     * the punctuation it happened to be written in.
     */
    @Test
    void everyThingInACoordinatedListIsReallyAskedOfTheWorld() {
        UUID chronicle = awaken();
        jdbc.update("UPDATE chronicle_plan_remainder SET state='REPLACED' WHERE chronicle_id=? AND state='OPEN'", chronicle);

        // THIS TEST OWNS ITS GROUND, because what it is measuring is the asking and not the yielding. The three
        // gathers draw on a per-chunk stock that any other test in this suite's one shared world may have drawn
        // down, and two biomes yield none of some of it at all — so the ground is chosen by the same rule the
        // gathers themselves use, and the stock is put there rather than hoped for.
        UUID ground = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle);
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, ground);
        if ("OCEAN".equals(biome) || "MOUNTAIN".equals(biome)) {
            ground = jdbc.queryForObject("SELECT id FROM world_chunk WHERE biome NOT IN ('OCEAN','MOUNTAIN') LIMIT 1", UUID.class);
            assertNotNull(ground, "the world must have somewhere that yields wood, stone and fibre");
            jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", ground, chronicle);
        }
        for (String stock : List.of("dry_branch", "field_stone", "plant_fiber"))
            jdbc.update("INSERT INTO world_chunk_resource (chunk_id,resource_key,available_units,capacity_units,last_regenerated_at) "
                      + " VALUES (?,?,40,40,?) ON CONFLICT (chunk_id,resource_key) DO UPDATE SET "
                      + " capacity_units=GREATEST(world_chunk_resource.capacity_units,40::smallint), "
                      + " available_units=GREATEST(world_chunk_resource.capacity_units,40::smallint)",
                ground, stock, java.sql.Timestamp.from(Instant.now()));

        String written = "Gather four fallen dry branches, three loose field stones, and three bundles of usable "
                       + "plant fibre from the immediate surroundings.";
        ChronicleActionService.ActionResult plan = actions.resolvePlan(written, null);
        assertNotNull(plan);

        assertEquals(3, (int) jdbc.queryForObject(
                "SELECT COUNT(*) FROM chronicle_action WHERE chronicle_id=? AND submission_text=?",
                Integer.class, chronicle, written),
            () -> "three things were asked for in one sentence, so three actions must stand in the ledger — one "
                + "match for the whole sentence IS the bug: " + plan.perception());
        assertEquals(List.of("GATHER_BRANCHES", "GATHER_FIBER", "GATHER_STONE"), jdbc.queryForList(
                "SELECT intent_type FROM chronicle_action WHERE chronicle_id=? AND submission_text=? "
              + " ORDER BY intent_type", String.class, chronicle, written),
            () -> "each thing named must reach its own gather, and not one of them three times: " + plan.perception());
        assertEquals("SUCCEEDED", plan.outcome(),
            () -> "the ground was stocked with all three, so all three must come back: " + plan.perception());

        // THE EQUIVALENCE. The same three things, punctuated the way that already worked, must ask the world
        // for the same three things — a player should not have to know which punctuation this parser respects.
        jdbc.update("UPDATE chronicle_plan_remainder SET state='REPLACED' WHERE chronicle_id=? AND state='OPEN'", chronicle);
        String withSemicolons = "Gather four fallen dry branches; gather three loose field stones; "
                              + "gather three bundles of usable plant fibre";
        actions.resolvePlan(withSemicolons, null);
        assertEquals(
            jdbc.queryForList("SELECT intent_type FROM chronicle_action WHERE chronicle_id=? AND submission_text=?"
                            + " ORDER BY intent_type", String.class, chronicle, withSemicolons),
            jdbc.queryForList("SELECT intent_type FROM chronicle_action WHERE chronicle_id=? AND submission_text=?"
                            + " ORDER BY intent_type", String.class, chronicle, written),
            "a list is a list however it is punctuated");

        assertTrue(auditor.inspect().consistent(), () -> "the world must stay Auditor-consistent: " + auditor.inspect().violations());
    }
}
