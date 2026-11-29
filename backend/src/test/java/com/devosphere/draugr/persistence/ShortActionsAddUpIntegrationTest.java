package com.devosphere.draugr.persistence;

import com.devosphere.draugr.chronicle.ChroniclePhysiologyService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.simulation.SimulationTickService;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #997 / #998 / #999 — THE BODY THROUGH THE REAL TICK.
 *
 * <p>{@link com.devosphere.draugr.chronicle.TheBodyKeepsTheRemainderTest} holds the arithmetic; this holds
 * the plumbing: that the carries are read, written and round-tripped through the database, and that sleep
 * no longer hands a body energy the next update takes straight back off it.
 *
 * <p>Skips without Docker. Every assertion here was also taken live against a booted stack.
 */
@SpringBootTest
class ShortActionsAddUpIntegrationTest {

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
    @Autowired ChroniclePhysiologyService physiology;
    @Autowired SimulationTickService ticks;
    @Autowired JdbcTemplate jdbc;

    /** The only living body in the world, because this class ticks — see #960's note on advanceTo. */
    private UUID chronicle() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        jdbc.update("DELETE FROM equipment_attachment WHERE chronicle_id IN " +
                    " (SELECT id FROM chronicle WHERE life_state='LIVING')");
        jdbc.update("UPDATE chronicle SET life_state='DEAD', died_at=now(), " +
                    " death_cause=COALESCE(death_cause,'retired by a test') WHERE life_state='LIVING'");
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary);
        return summary.id();
    }

    private void retire(UUID me) {
        jdbc.update("DELETE FROM equipment_attachment WHERE chronicle_id=?", me);
        jdbc.update("UPDATE chronicle SET life_state='DEAD', died_at=now(), " +
                    " death_cause=COALESCE(death_cause,'test') WHERE id=?", me);
    }

    private int guts(UUID me, String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM chronicle_physiology WHERE chronicle_id=?",
            Integer.class, me);
    }

    /** Anchor the metabolic clock at the simulated now, so advanceBy(n) spans exactly n. */
    private void readyToTick(UUID me) {
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update = " +
                    " (SELECT simulated_at FROM simulation_clock WHERE id=1) WHERE chronicle_id=?", me);
    }

    /**
     * A warm, fed, watered, rested body with a known starvation deficit — everything the mend needs, so the
     * only variable left is how the elapsed time is cut up.
     */
    private void fedAndRested(UUID me, int starvation) {
        jdbc.update("UPDATE chronicle_physiology SET starvation_severity=?, starvation_carry=0, " +
                    " energy_reserves=60, reserves_carry=0, nutrition=60, nutrition_carry=0, " +
                    " hours_without_water=0, sleep_debt_hours=0, illness_severity=0, injury_severity=0, " +
                    " blood_loss_ml=0, stomach_fullness_ml=0, stomach_kcal=0 WHERE chronicle_id=?",
            starvation, me);
        physiology.eatOneOf(me, "pemmican", null);
        physiology.eatOneOf(me, "pemmican", null);
        physiology.eatOneOf(me, "pemmican", null);
    }

    /**
     * THE HEADLINE, through the real tick. Sixteen fed hours in one action and sixteen fed hours in four
     * must leave the body in the same place. Before #997 the four-hour cut mended nothing at all.
     */
    @Test void sixteenFedHoursMendTheSameWhetherTakenInOnePieceOrFour() {
        UUID longAction = chronicle();
        fedAndRested(longAction, 16);
        readyToTick(longAction);
        ticks.advanceBy(java.time.Duration.ofHours(16));
        int afterOne = guts(longAction, "starvation_severity");
        retire(longAction);

        UUID shortActions = chronicle();
        fedAndRested(shortActions, 16);
        for (int i = 0; i < 4; i++) {
            // Keep every condition identical across the four — only the cut differs.
            jdbc.update("UPDATE chronicle_physiology SET hours_without_water=0, sleep_debt_hours=0 " +
                        " WHERE chronicle_id=?", shortActions);
            readyToTick(shortActions);
            ticks.advanceBy(java.time.Duration.ofHours(4));
        }
        int afterFour = guts(shortActions, "starvation_severity");
        retire(shortActions);

        assertTrue(afterOne < 16, "sixteen fed hours must mend something: " + afterOne);
        assertTrue(Math.abs(afterOne - afterFour) <= 1,
            "the same sixteen hours cut into four must land within a point: one piece=" + afterOne
                + " four pieces=" + afterFour);
    }

    /** And the carry is really persisted, not merely computed and dropped. */
    @Test void theRemainderSurvivesInTheDatabase() {
        UUID me = chronicle();
        fedAndRested(me, 16);
        readyToTick(me);
        ticks.advanceBy(java.time.Duration.ofHours(2));

        double carried = jdbc.queryForObject(
            "SELECT starvation_carry FROM chronicle_physiology WHERE chronicle_id=?", Double.class, me);
        retire(me);

        assertTrue(carried > 0 && carried < 1,
            "two fed hours earn a fraction of a point and the body must still be holding it: " + carried);
    }

    /**
     * #999 — SLEEP CANNOT GRANT WHAT THE TICK WILL TAKE BACK. With an empty store, four hours on a good bed
     * used to add 89 energy and the next update clamped it to 20.
     */
    @Test void sleepDoesNotHandOverEnergyTheStoreCannotHold() {
        UUID me = chronicle();
        jdbc.update("UPDATE chronicle_physiology SET energy_reserves=0, reserves_carry=0, energy_level=15, " +
                    " starvation_severity=0, sleep_debt_hours=40, hours_without_water=0, " +
                    " illness_severity=0, injury_severity=0, blood_loss_ml=0 WHERE chronicle_id=?", me);

        ChroniclePhysiologyService.Slept slept = physiology.sleep(me, 240);
        int rightAfterSleeping = guts(me, "energy_level");

        // The smallest possible follow-on: whatever the tick does next must not undo what sleep just said.
        readyToTick(me);
        ticks.advanceBy(java.time.Duration.ofMinutes(5));
        int aMomentLater = guts(me, "energy_level");
        retire(me);

        assertTrue(rightAfterSleeping <= 20,
            "an empty store cannot support more than the floor, even straight out of bed: " + rightAfterSleeping);
        assertTrue(rightAfterSleeping - aMomentLater <= 2,
            "and the next tick must not take back what sleeping just gave: " + rightAfterSleeping
                + " -> " + aMomentLater);
        assertTrue(slept.heldBackByHunger(),
            "sleep must report that the store, not the night, is what limited the rest");
    }

    /** With a sound store the same sleep genuinely restores, so the ceiling is a limit and not a wall. */
    @Test void aFedBodyStillWakesRested() {
        UUID me = chronicle();
        jdbc.update("UPDATE chronicle_physiology SET energy_reserves=90, reserves_carry=0, energy_level=20, " +
                    " starvation_severity=0, sleep_debt_hours=40, hours_without_water=0, " +
                    " illness_severity=0, injury_severity=0, blood_loss_ml=0 WHERE chronicle_id=?", me);

        ChroniclePhysiologyService.Slept slept = physiology.sleep(me, 240);
        int woke = guts(me, "energy_level");
        retire(me);

        // Four hours at the bare-ground recovery rate of 0.7 is 4 x 12 x 0.7 = 34 energy, and with reserves
        // at 90 the ceiling is 20 + 72 = 92 — so the whole gain lands. 20 -> 54 is the uncapped answer.
        assertTrue(woke - 20 >= 30, "a body with a full store must get the whole night's rest: 20 -> " + woke);
        assertEquals(false, slept.heldBackByHunger(),
            "and nothing held it back, so the words must not say hunger did");
    }

    /** Sleeping never COSTS energy — the ceiling caps the gain, it does not cut what was already there. */
    @Test void sleepingNeverTakesEnergyAway() {
        UUID me = chronicle();
        jdbc.update("UPDATE chronicle_physiology SET energy_reserves=0, reserves_carry=0, energy_level=70, " +
                    " starvation_severity=0, sleep_debt_hours=10, hours_without_water=0, " +
                    " illness_severity=0, injury_severity=0, blood_loss_ml=0 WHERE chronicle_id=?", me);

        physiology.sleep(me, 240);
        int after = guts(me, "energy_level");
        retire(me);

        assertEquals(70, after, "a body above the ceiling is left where it is; cutting it is the tick's job");
    }
}
