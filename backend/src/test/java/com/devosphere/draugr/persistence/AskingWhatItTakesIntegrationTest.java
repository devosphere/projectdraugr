package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.simulation.SimulationTickService;
import com.devosphere.draugr.skill.SkillProgressionService;
import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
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

import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ASKING WHAT A PIECE OF WORK TAKES IS NOT DOING IT (#1152), through {@code resolve()}.
 *
 * <p>Chronicle 60, live:
 * <pre>
 *   What materials am I missing to set a small-game snare?; check the fire.
 *       -&gt; SET_TRAP / FAILED, 35 minutes, "you do not have what a trap of that kind needs"; the fire check blocked
 *   What materials do I need for a latrine screen?
 *       -&gt; BUILD_LATRINE / FAILED, 40 minutes, "nothing to screen it with", no choices, no count
 * </pre>
 * Held here: the question changes nothing in the world, costs a question's time and not a build's, names the
 * bill and what is short against what is really in reach, and lets the next step of the plan run. And the
 * order is still an order, whose refusal now names the bill too.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class AskingWhatItTakesIntegrationTest {
    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired PhysicalItemService items;

    @Autowired SimulationTickService ticks;
    @Autowired JdbcTemplate jdbc;

    private Timestamp clockWas;
    private UUID me;

    @BeforeEach
    void aFreshChronicle() {
        clockWas = jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1", Timestamp.class);
        jdbc.update("UPDATE simulation_clock SET simulated_at = TIMESTAMPTZ '2031-06-10T12:00:00Z' WHERE id=1");
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        me = summary.id();
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=(SELECT simulated_at FROM simulation_clock WHERE id=1), " +
            "hours_without_food=0, hours_without_water=0, sleep_debt_hours=0, injury_severity=0, illness_severity=0, " +
            "blood_loss_ml=0, energy_level=100 WHERE chronicle_id=?", me);
    }

    /** EACH TEST OWNS ITS CHRONICLE, and ends its life on the way out, as AHuntToldInDetailIntegrationTest does. */
    @AfterEach
    void endTheLifeAndPutTheClockBack() {
        if (me != null) {
            UUID ground = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
            jdbc.update("DELETE FROM equipment_attachment WHERE chronicle_id=?", me);
            jdbc.update("UPDATE world_object SET current_owner_id=NULL, current_location_id=? " +
                "WHERE current_owner_id=? AND lifecycle_state='ACTIVE'", ground, me);
            jdbc.update("UPDATE chronicle SET life_state='DEAD', died_at=(SELECT simulated_at FROM simulation_clock WHERE id=1), " +
                "death_cause='Test: a life ended' WHERE id=? AND life_state='LIVING'", me);
            me = null;
        }
        if (clockWas != null) jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", clockWas);
    }

    private void give(String key, int n) {
        String name = jdbc.queryForObject("SELECT display_name FROM item_definition WHERE item_key=?", String.class, key);
        for (int i = 0; i < n; i++) items.createCarriedItem(me, key, name, ticks.current().simulatedAt(), "TEST_SEED");
    }

    /** Everything of this Chronicle's that the world could change: what it reaches, what it set, what it raised. */
    private String theWorldAsItStands() {
        return jdbc.queryForObject(
            "SELECT (SELECT COUNT(*) FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE') || '/' || " +
            "       (SELECT COUNT(*) FROM placed_trap WHERE set_by=?) || '/' || " +
            "       (SELECT COUNT(*) FROM construction_project WHERE built_by=?)", String.class, me, me, me);
    }

    private ChronicleActionService.ActionResult asked(String question) {
        String before = theWorldAsItStands();
        ChronicleActionService.ActionResult r = actions.resolve(question);
        assertEquals("JUDGE_MAKING", r.intent(), () -> question + " -> " + r.perception());
        assertEquals("SUCCEEDED", r.outcome(), () -> "a question answered succeeds: " + r.perception());
        assertTrue(r.durationMinutes() <= 5, () -> "a question costs a question's time, not a build's: " + r.durationMinutes());
        assertEquals(before, theWorldAsItStands(), "asking changes nothing: no item spent, no trap set, nothing raised");
        return r;
    }

    @Test
    void theSnareQuestionNamesTheBillAndWhatIsShort() {
        boolean enough = items.howManyInReach(me, "plant_fiber") >= 2 || items.howManyInReach(me, "snare_loop") >= 1
            || (items.howManyInReach(me, "snare_wire_fibre") >= 1 && items.howManyInReach(me, "snare_trigger_stick") >= 1);
        String said = asked("What materials am I missing to set a small-game snare?").perception();
        assertTrue(said.startsWith("A snare takes either two plant fiber bundles"), said);
        assertTrue(said.contains("snare running loop"), "every way of making one is named: " + said);
        if (enough) assertTrue(said.endsWith("You have all of it to hand."), said);
        else assertTrue(said.contains("You are still short of"), "and what is short is named: " + said);

        give("plant_fiber", 2);
        assertTrue(asked("what do I need to set a snare").perception().endsWith("You have all of it to hand."),
            "with the fibre in hand, the same question says so");
    }

    @Test
    void theLatrineQuestionNamesTheChoicesAndTheCount() {
        String said = asked("What materials do I need for a latrine screen?").perception();
        assertTrue(said.startsWith("A camp latrine takes a tool to dig with and two, all of one kind, of reed bundles"), said);
        assertTrue(said.contains("or dry grass bundles"), said);
        boolean screen = false;
        for (String k : new String[]{"reed_bundle", "thatch_bundle", "dry_grass_bundle"}) screen |= items.howManyInReach(me, k) >= 2;
        if (!screen) assertTrue(said.contains("and two, all of one kind, of reed bundles, thatch bundles or dry grass bundles (you have"), "what is short is named with what is in hand: " + said);
    }

    @Test
    void aQuestionInAPlanLetsTheNextStepRun() {
        String plan = "What materials am I missing to set a small-game snare?; check the fire.";
        actions.resolvePlan(plan, UUID.randomUUID());
        List<String> steps = jdbc.queryForList(
            "SELECT intent_type || ' ' || outcome FROM chronicle_action WHERE chronicle_id=? AND submission_text=? ORDER BY resolved_at, id",
            String.class, me, plan);
        assertEquals(2, steps.size(), "both steps were taken: " + steps);
        assertEquals("JUDGE_MAKING SUCCEEDED", steps.get(0));
    }

    @Test
    void theOrderIsStillAnOrderAndItsRefusalNamesTheBill() {
        Assumptions.assumeTrue(items.howManyInReach(me, "plant_fiber") < 2 && items.howManyInReach(me, "snare_loop") == 0
            && items.howManyInReach(me, "snare_wire_fibre") == 0, "this ground already holds snare stuff");
        ChronicleActionService.ActionResult r = actions.resolve("set a snare");
        assertEquals("SET_TRAP", r.intent());
        assertEquals("FAILED", r.outcome());
        assertTrue(r.perception().contains("A snare takes either two plant fiber bundles"), "the refusal names the bill: " + r.perception());
    }
}
