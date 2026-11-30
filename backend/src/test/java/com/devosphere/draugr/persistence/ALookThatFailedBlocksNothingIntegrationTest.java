package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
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

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #988 — A LOOK THAT FAILED BLOCKS NOTHING.
 *
 * <p>Chronicle 53 submitted an eight-paragraph plan with AI enabled: listen, observe nearby surroundings,
 * inspect body and belongings, examine accessible materials, identify potential food, assess terrain, avoid
 * hazards, judge safe gathering. Step three — <i>"Inspect my body, clothing, and any belongings currently in
 * my possession"</i> — was misrouted to EXAMINE, EXAMINE is sight work, and it was refused for darkness.
 *
 * <p><b>The batch then stopped, and the six later steps were set aside with it.</b> Listening wants no light.
 * Neither does feeling over your own kit. Six independent acts were lost to one that could not have blocked
 * any of them.
 *
 * <p>THE STOP IS NOT REMOVED. A plan whose third step is "light the fire" should stop, because the cooking
 * after it turns on that fire, and #892's set-aside-and-resume exists so the player can put the blocker right
 * and carry on. What was wrong was applying it to a failed LOOK — a sensing act produces nothing, so nothing
 * can depend on it. Skips without Docker.
 */
@SpringBootTest
class ALookThatFailedBlocksNothingIntegrationTest {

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
    @Autowired JdbcTemplate jdbc;

    private UUID awaken() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary s = chronicles.awaken();
        assertNotNull(s, "awakening must produce a living Chronicle");
        return s.id();
    }

    private String openRemainder(UUID chronicle) {
        return jdbc.query("SELECT state FROM chronicle_plan_remainder WHERE chronicle_id=? AND state='OPEN'",
            rs -> rs.next() ? rs.getString(1) : null, chronicle);
    }

    private int stepsRun(UUID chronicle) {
        return jdbc.queryForObject("SELECT count(*) FROM chronicle_action WHERE chronicle_id=?", Integer.class, chronicle);
    }

    /**
     * THE SHAPE OF THE REPORT, with a sensing step that cannot succeed sitting in the middle. Everything after
     * it must still have been attempted — which is countable: each step that runs writes a chronicle_action.
     */
    @Test
    void stepsAfterAFailedLookAreStillAttempted() {
        UUID chronicle = awaken();
        jdbc.update("UPDATE chronicle_plan_remainder SET state='REPLACED' WHERE chronicle_id=? AND state='OPEN'", chronicle);
        int before = stepsRun(chronicle);

        // "read the tablet" has nothing to read: a sensing act that refuses. The three after it are sensing
        // acts too, each able to run on its own, and each must get its turn.
        ChronicleActionService.ActionResult plan = actions.resolvePlan(
            "read the stone tablet; listen carefully; look around; smell the air", null);

        int ran = stepsRun(chronicle) - before;
        assertEquals(4, ran, () -> "all four steps must have been attempted, not just the first: " + plan.perception());
        assertTrue(plan.perception().contains("came to nothing"),
            () -> "and the report says how many came to nothing: " + plan.perception());
        assertNull(openRemainder(chronicle),
            () -> "nothing is set aside for a failed look: " + plan.perception());
    }

    /**
     * AND A FAILURE THAT CAN BLOCK STILL STOPS THE PLAN. This is the half the fix is likeliest to break, and
     * the one #892's resume depends on: a step that would have produced something the rest may need stops
     * where it stands and is set aside for a "carry on".
     */
    @Test
    void aFailureThatCouldBlockStillStopsAndIsSetAside() {
        UUID chronicle = awaken();
        jdbc.update("UPDATE chronicle_plan_remainder SET state='REPLACED' WHERE chronicle_id=? AND state='OPEN'", chronicle);

        // Equipping something not carried is a refusal that is NOT a look: it would have changed what the
        // Chronicle holds, and later steps might turn on holding it.
        ChronicleActionService.ActionResult plan = actions.resolvePlan(
            "wear the bronze helmet; look around; listen carefully", null);

        assertTrue(plan.perception().contains("no further"),
            () -> "a blocking failure still stops the plan: " + plan.perception());
        assertNotNull(openRemainder(chronicle),
            () -> "and what was left is set aside to be taken up: " + plan.perception());
    }

    /** A plan whose every step goes through is unchanged — no tally, no remainder. */
    @Test
    void aPlanThatAllWentThroughSaysNothingExtra() {
        UUID chronicle = awaken();
        jdbc.update("UPDATE chronicle_plan_remainder SET state='REPLACED' WHERE chronicle_id=? AND state='OPEN'", chronicle);

        ChronicleActionService.ActionResult plan = actions.resolvePlan("look around; listen carefully", null);
        assertEquals("SUCCEEDED", plan.outcome(), plan::perception);
        assertTrue(!plan.perception().contains("came to nothing"), plan::perception);
        assertNull(openRemainder(chronicle));
    }
}
