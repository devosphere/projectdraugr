package com.devosphere.draugr.persistence;

import com.devosphere.draugr.audit.PersistentStateAuditor;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.chronicle.ChroniclePhysiologyService;
import com.devosphere.draugr.chronicle.Exertion;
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

import static org.junit.jupiter.api.Assertions.*;

/**
 * #1042 requirement 5 — A DAY OF HAULING COSTS MORE THAN A DAY OF SITTING.
 *
 * <p>Requirement 5 asks for the early-game supply trip to be reassessed "together with recovery, cold
 * exposure and food consumption rather than on its own". Food consumption turned out not to be in the
 * balance: {@code applyLabor} wrote energy_level, labour_carry, hygiene_level, wetness_level and
 * hours_without_water, and never energy_reserves, stomach_kcal or hours_without_food. Work cost WATER and
 * never FOOD — visible four lines apart in one method, where heavy work made a Chronicle sweat and thirst
 * sooner and not one calorie hungrier.
 *
 * <p>These are the assertions no SQL guard in V515 could have made, which is why V515 carries none: they
 * need the real stack to move a real store. Skips gracefully without Docker.
 */
@SpringBootTest
class ADayOfHaulingIntegrationTest {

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
    @Autowired ChronicleService chronicles;
    @Autowired ChroniclePhysiologyService physiology;
    @Autowired com.devosphere.draugr.item.PhysicalItemService items;
    @Autowired PersistentStateAuditor auditor;
    @Autowired JdbcTemplate jdbc;

    private UUID aLivingChronicle() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        return summary.id();
    }

    /** A rested, fed body with an empty pack, so the figures below are the labour's and nothing else's. */
    private void restedAndFed(UUID chronicle) {
        jdbc.update("UPDATE chronicle_physiology SET energy_level=100, energy_reserves=80, "
                  + " labour_carry=0, labour_reserve_carry=0, reserves_carry=0, hygiene_level=90, "
                  + " wetness_level=10, hours_without_water=0 WHERE chronicle_id=?", chronicle);
    }

    private double reserves(UUID chronicle) {
        return jdbc.queryForObject(
            "SELECT energy_reserves + labour_reserve_carry FROM chronicle_physiology WHERE chronicle_id=?",
            Double.class, chronicle);
    }

    private double metabolicCarry(UUID chronicle) {
        return jdbc.queryForObject("SELECT reserves_carry FROM chronicle_physiology WHERE chronicle_id=?",
            Double.class, chronicle);
    }

    /**
     * THE ONE THAT WOULD HAVE CAUGHT IT. Before this change the assertion below read 80 after an hour of
     * felling, because work never reached the food store at all.
     */
    @Test
    void anHourOfFellingCostsTheBodyFoodAndNotOnlyFatigue() {
        UUID chronicle = aLivingChronicle();
        restedAndFed(chronicle);
        double before = reserves(chronicle);

        physiology.applyLabor(chronicle, items, Exertion.costOf(12, 60), 8, true);

        double after = reserves(chronicle);
        assertTrue(after < before,
            () -> "an hour of felling must cost the body food: reserves went " + before + " -> " + after
                + " (before #1042 requirement 5 it did not move at all)");
        assertTrue(auditor.inspect().consistent(),
            () -> "world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    /**
     * THE TICKET'S OWN FRAMING. A day of hauling against a day of sitting, over the same elapsed hours, so
     * the only difference between them is the work.
     */
    @Test
    void aDayOfHaulingCostsMoreFoodThanADayOfSitting() {
        UUID chronicle = aLivingChronicle();

        restedAndFed(chronicle);
        double sittingBefore = reserves(chronicle);
        for (int hour = 0; hour < 8; hour++) physiology.applyLabor(chronicle, items, Exertion.costOf(0, 60), 0, false);
        double sittingCost = sittingBefore - reserves(chronicle);

        restedAndFed(chronicle);
        double haulingBefore = reserves(chronicle);
        for (int hour = 0; hour < 8; hour++) physiology.applyLabor(chronicle, items, Exertion.costOf(12, 60), 2, true);
        double haulingCost = haulingBefore - reserves(chronicle);

        assertEquals(0.0, sittingCost, 1e-6, "sitting still is not work and must cost no food beyond upkeep");
        assertTrue(haulingCost > 8.0,
            () -> "eight hours of hauling must cost real food, got " + haulingCost + " reserve points");
    }

    /**
     * AND A HUNDRED SMALL JOBS ARE NOT FREE. energy_reserves is a smallint and a twenty-minute gather costs
     * about a third of a point, so without the carry every small job would round to nothing — the same
     * defect V509 fixed for energy. Twelve short gathers must cost what twelve short gathers cost.
     */
    @Test
    void theRemainderIsKeptSoSmallJobsAreNotFree() {
        UUID chronicle = aLivingChronicle();
        restedAndFed(chronicle);
        double before = reserves(chronicle);

        double oneGather = Exertion.costOf(12, 20);
        for (int job = 0; job < 12; job++) physiology.applyLabor(chronicle, items, oneGather, 1, true);

        double spent = before - reserves(chronicle);
        double expected = 12 * Exertion.reservePointsFor(oneGather);
        // BOUNDED BOTH WAYS, and the upper bound is the one that matters. The first cut of this asserted
        // only a floor, and the deliberate break — rounding per action instead of carrying the remainder —
        // walked straight past it: Math.round() turned each 0.56-point gather into a whole point, so twelve
        // of them cost 12 instead of 6.72 and a floor-only assertion was satisfied by the defect. A rounded
        // remainder can err in EITHER direction, and a test that only watches one of them is not watching.
        // TOLERANCE 10%, and the slack is a real effect rather than a fudge: applyLabor multiplies the
        // charge by (1 + laden) before the rate is applied, and a Chronicle carries their arrival kit, so
        // twelve gathers came to 7.14 against the 6.72 of an empty-handed body — 6.3% for the clothes on
        // their back. That is the load reaching the stomach, which is the point. The deliberate break
        // (rounding per action) lands at 12.0, +79%, so this stays well able to fail.
        assertEquals(expected, spent, expected * 0.10,
            () -> "twelve short gathers must cost about " + expected + " reserve points, not " + spent
                + " — a rounded-away remainder makes small work free or overcharges it");
    }

    /**
     * THE TWO CARRIES MUST NOT RACE. reserves_carry belongs to the metabolic sweep and labour_reserve_carry
     * to the work; sharing one would make each writer silently lose the other's fraction. Labour must leave
     * the metabolic remainder exactly where it found it.
     */
    @Test
    void labourKeepsItsOwnRemainderAndNotTheMetabolismOne() {
        UUID chronicle = aLivingChronicle();
        restedAndFed(chronicle);
        jdbc.update("UPDATE chronicle_physiology SET reserves_carry=0.44 WHERE chronicle_id=?", chronicle);

        physiology.applyLabor(chronicle, items, Exertion.costOf(12, 25), 2, true);

        assertEquals(0.44, metabolicCarry(chronicle), 1e-6,
            "work must not touch the metabolic sweep's own remainder");
        assertTrue(jdbc.queryForObject(
                "SELECT labour_reserve_carry FROM chronicle_physiology WHERE chronicle_id=?",
                Double.class, chronicle) > 0,
            "and it must keep its own");
    }

    /**
     * Resting stays free, so time spent not working costs only what being alive costs.
     *
     * <p>Kept as a statement of the contract rather than claimed as a guard: {@code applyLabor} returns
     * early when there is no energy and no hygiene to charge, so this passes even with the rate itself
     * broken. {@code WhatAHaulCostsToEatTest.restingEatsNothingBeyondBeingAlive} is the one that fails for
     * that — verified by breaking it.
     */
    @Test
    void restingCostsNoFoodBeyondBeingAlive() {
        UUID chronicle = aLivingChronicle();
        restedAndFed(chronicle);
        double before = reserves(chronicle);
        physiology.applyLabor(chronicle, items, Exertion.costOf(0, 480), 0, false);
        assertEquals(before, reserves(chronicle), 1e-6,
            "eight hours of rest must cost no food here — upkeep is the metabolic sweep's business");
    }
}
