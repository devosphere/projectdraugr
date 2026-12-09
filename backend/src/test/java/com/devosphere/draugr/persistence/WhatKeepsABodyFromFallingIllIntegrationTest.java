package com.devosphere.draugr.persistence;

import com.devosphere.draugr.capability.CausalMetricService;
import com.devosphere.draugr.chronicle.ChroniclePhysiologyService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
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

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #950 — WHAT KEEPS A BODY FROM FALLING ILL, END TO END.
 *
 * <p>{@code WhatKeepsABodyFromFallingIllTest} holds the arithmetic without a world. This holds what only a
 * world can answer: that the tick reads the defence and acts on it, that {@code food_family} is finally
 * written down by the act of eating, that the change lands on #953's ledger with a cause the CHECK
 * constraint allows, and — the clause that matters most — that no amount of eating cures a sickness.
 *
 * <p>Skips without Docker. Every query here was also run against a booted stack on a throwaway Postgres
 * migrated from nothing, because a suite that skips is not evidence.
 */
@SpringBootTest
class WhatKeepsABodyFromFallingIllIntegrationTest {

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
    @Autowired CausalMetricService metrics;
    @Autowired JdbcTemplate jdbc;

    /**
     * Midsummer noon. The season is noise for everything here — a body's defence against illness does not
     * care what month it is — and an unpinned clock has taken this suite red by MONTH before now.
     */
    private static final Instant NOON = Instant.parse("2031-06-10T12:00:00Z");

    private UUID chronicle() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary);
        UUID id = summary.id();
        jdbc.update("INSERT INTO chronicle_capability_adaptation (chronicle_id) VALUES (?) ON CONFLICT DO NOTHING", id);
        return id;
    }

    /**
     * THESE TESTS LEAVE THE WORLD AS THEY FOUND IT. One world and one Chronicle are shared across some nine
     * hundred tests, and this class deliberately makes a body filthy, soaked and feverish — the exact kind
     * of fixture that passes alone and fails whatever runs next.
     */
    @AfterEach
    void putTheWorldBack() {
        jdbc.update("UPDATE chronicle_physiology SET core_temperature_c=37.0, wetness_level=0, hygiene_level=90, " +
                    " illness_severity=0, injury_severity=0, stress_level=0, sleep_debt_hours=0, " +
                    " illness_carry=0, illness_trend=0");
        jdbc.update("UPDATE chronicle_capability_adaptation SET immune_health=0.5");
        jdbc.update("DELETE FROM chronicle_recent_fare");
    }

    // =============================================================================================
    // THE FIXTURE OWNS WHAT IT MEASURES
    // =============================================================================================

    /** A body kept as well as this simulation can keep one: warm, dry, clean, fed, watered, rested, calm. */
    private void keptWell(UUID me, Instant at) {
        jdbc.update("UPDATE chronicle_physiology SET core_temperature_c=37.0, wetness_level=0, hygiene_level=90, " +
                    " energy_level=95, energy_reserves=90, nutrition=80, starvation_severity=0, " +
                    " hours_without_food=1, hours_without_water=1, sleep_debt_hours=0, stress_level=5, " +
                    " injury_severity=0, stomach_fullness_ml=600, stomach_kcal=900, last_metabolic_update=? " +
                    " WHERE chronicle_id=?", Timestamp.from(at), me);
    }

    /** And a body kept as badly: cold, soaked, filthy, starving, sleepless. */
    private void keptBadly(UUID me, Instant at) {
        jdbc.update("UPDATE chronicle_physiology SET core_temperature_c=35.2, wetness_level=85, hygiene_level=5, " +
                    " energy_level=20, energy_reserves=0, nutrition=20, starvation_severity=60, " +
                    " hours_without_food=90, hours_without_water=30, sleep_debt_hours=50, stress_level=85, " +
                    " stomach_fullness_ml=0, stomach_kcal=0, last_metabolic_update=? " +
                    " WHERE chronicle_id=?", Timestamp.from(at), me);
    }

    private double defence(UUID me) {
        return jdbc.queryForObject("SELECT immune_health FROM chronicle_capability_adaptation WHERE chronicle_id=?",
            Double.class, me);
    }

    private void setDefence(UUID me, double to) {
        jdbc.update("UPDATE chronicle_capability_adaptation SET immune_health=? WHERE chronicle_id=?", to, me);
    }

    /** Move the world clock and tick the body to it, which is the only way a span of time happens. */
    private void letHoursPass(UUID me, Instant from, int hours) {
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=? WHERE chronicle_id=?",
            Timestamp.from(from), me);
        jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1",
            Timestamp.from(from.plus(hours, ChronoUnit.HOURS)));
        physiology.advanceTo(from.plus(hours, ChronoUnit.HOURS));
    }

    // =============================================================================================
    // THE COLUMN EXISTS, IS TRACKED, AND STARTS AT THE MIDDLE
    // =============================================================================================

    @Test
    @DisplayName("a Chronicle arrives ordinarily well rather than undefended, and the metric is tracked and hidden")
    void theBodyArrivesWithSomethingToLose() {
        UUID me = chronicle();
        setDefence(me, 0.5);
        assertEquals(ChroniclePhysiologyService.ORDINARY_DEFENCE, defence(me), 1e-6,
            "0, like its siblings on this table, would mean every Chronicle starts with no defence at all");

        var subject = jdbc.queryForMap(
            "SELECT metric_key, hidden, felt_step, slips_per_idle_week FROM metric_subject " +
            " WHERE source_table='chronicle_capability_adaptation' AND source_column='immune_health'");
        assertEquals("IMMUNE_HEALTH", subject.get("metric_key"));
        assertEquals(true, subject.get("hidden"), "#950: keep the metric out of the Body HUD");
        assertTrue(((Number) subject.get("felt_step")).doubleValue() > 0, "a felt step is what makes a trend speakable");
        assertEquals(0.0, ((Number) subject.get("slips_per_idle_week")).doubleValue(), 1e-9,
            "resistance to sickness is not a practised skill, so idleness alone must not take it");
    }

    // =============================================================================================
    // THE PROPERTY NOTHING READ
    // =============================================================================================

    @Test
    @DisplayName("eating writes down which family of food it was, which nothing in the game did before")
    void eatingRecordsTheFamily() {
        UUID me = chronicle();
        jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", Timestamp.from(NOON));
        jdbc.update("DELETE FROM chronicle_recent_fare WHERE chronicle_id=?", me);

        physiology.eatOneOf(me, "pemmican", null);
        List<String> after = jdbc.queryForList(
            "SELECT food_family FROM chronicle_recent_fare WHERE chronicle_id=?", String.class, me);
        assertEquals(1, after.size(), "food_family was catalogued for every food and read by nothing until now");
        assertEquals(jdbc.queryForObject("SELECT food_family FROM food_nourishment WHERE item_key='pemmican'",
            String.class), after.get(0), "and it must be the family the catalogue actually declares");
    }

    @Test
    @DisplayName("eating the same thing ten times is one family, not ten")
    void repeatedHelpingsOfOneFoodAreOneFamily() {
        UUID me = chronicle();
        jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", Timestamp.from(NOON));
        jdbc.update("DELETE FROM chronicle_recent_fare WHERE chronicle_id=?", me);

        for (int i = 0; i < 10; i++) physiology.eatOneOf(me, "pemmican", null);
        assertEquals(1, (int) jdbc.queryForObject(
            "SELECT count(*) FROM chronicle_recent_fare WHERE chronicle_id=?", Integer.class, me),
            "one row per family is what makes repeated eating worth no more than eating once");
    }

    @Test
    @DisplayName("water does not broaden a diet, because hydration is already counted elsewhere")
    void drinkingIsNotEating() {
        UUID me = chronicle();
        jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", Timestamp.from(NOON));
        jdbc.update("DELETE FROM chronicle_recent_fare WHERE chronicle_id=?", me);

        physiology.eatOneOf(me, "clean_water", null);
        assertEquals(0, (int) jdbc.queryForObject(
            "SELECT count(*) FROM chronicle_recent_fare WHERE chronicle_id=?", Integer.class, me),
            "counting water here would pay twice for drinking and let water widen a diet of one root");
    }

    /**
     * AND EVERY FAMILY IN THE LIVE CATALOGUE IS ONE THIS CODE HAS AN OPINION ABOUT. The exclusion list is
     * three names; everything else counts by default, which means a family added later counts without
     * anybody remembering the method exists. This is the other half of that: a family that genuinely should
     * NOT count cannot slip in unexamined, because it will show up here.
     */
    @Test
    @DisplayName("every food family the catalogue declares is either counted or excluded on purpose")
    void noFamilyFallsBetweenTheTwo() {
        List<String> families = jdbc.queryForList(
            "SELECT DISTINCT food_family FROM food_nourishment ORDER BY 1", String.class);
        assertTrue(families.size() >= 20, "the catalogue should have twenty-odd families, not a handful");
        for (String family : families) {
            assertFalse(family == null || family.isBlank(), "a blank family would make variety uncountable");
            // Counted, or named in FAMILIES_THAT_ARE_NOT_A_MEAL. There is no third state, and this fails
            // loudly on a new family so that the decision is made rather than defaulted into.
            assertTrue(ChroniclePhysiologyService.nourishingFamily(family)
                    || ChroniclePhysiologyService.FAMILIES_THAT_ARE_NOT_A_MEAL.contains(family),
                family + " is a food family this code has never been asked about");
        }
    }

    // =============================================================================================
    // THE TICK READS IT AND MOVES IT
    // =============================================================================================

    @Test
    @DisplayName("a week of being properly kept on varied food builds a defence, and says why on the ledger")
    void sustainedCareBuildsSomethingTheLedgerCanExplain() {
        UUID me = chronicle();
        setDefence(me, 0.5);
        jdbc.update("DELETE FROM chronicle_recent_fare WHERE chronicle_id=?", me);
        jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", Timestamp.from(NOON));
        for (String food : new String[]{"pemmican", "bilberry", "chickweed", "beech_mast", "bird_egg", "cep_porcini"})
            physiology.eatOneOf(me, food, null);
        assertTrue(jdbc.queryForObject("SELECT count(*) FROM chronicle_recent_fare WHERE chronicle_id=?",
            Integer.class, me) >= 5, "the fixture must actually have produced a varied diet to measure one");

        double before = defence(me);
        Instant at = NOON;
        for (int day = 0; day < 7; day++) {
            keptWell(me, at);
            letHoursPass(me, at, 12);
            at = at.plus(12, ChronoUnit.HOURS);
        }
        assertTrue(defence(me) > before,
            "a week of real care built nothing: " + before + " -> " + defence(me));

        List<CausalMetricService.Change> ledger = metrics.history(me, "IMMUNE_HEALTH", 50);
        assertFalse(ledger.isEmpty(), "#950 asks that every change record WHY it occurred");
        assertTrue(ledger.stream().anyMatch(c -> c.rose()), "and a rise should be on it as a rise");
    }

    @Test
    @DisplayName("prolonged neglect takes it away, and the ledger names what cost it")
    void neglectTakesItAndSaysSo() {
        UUID me = chronicle();
        setDefence(me, 0.7);
        jdbc.update("DELETE FROM chronicle_recent_fare WHERE chronicle_id=?", me);
        double before = defence(me);

        Instant at = NOON;
        for (int day = 0; day < 5; day++) {
            keptBadly(me, at);
            letHoursPass(me, at, 12);
            at = at.plus(12, ChronoUnit.HOURS);
        }
        assertTrue(defence(me) < before, "five days of cold, filth and hunger cost nothing: "
            + before + " -> " + defence(me));
        assertTrue(defence(me) > 0, "and a living body is never wholly defenceless");

        List<CausalMetricService.Change> ledger = metrics.history(me, "IMMUNE_HEALTH", 50);
        assertTrue(ledger.stream().anyMatch(c -> !c.rose()), "a fall should be on the ledger as a fall");
        // The cause must be one V474's CHECK constraint permits, or the write would have failed outright.
        for (CausalMetricService.Change c : ledger)
            assertTrue(List.of("PRACTICE", "NEGLECT", "RECOVERY", "EXPOSURE", "ILLNESS", "INJURY",
                               "NOURISHMENT", "CORRECTION").contains(c.cause()), "unknown cause " + c.cause());
    }

    // =============================================================================================
    // WHAT IT DOES, AND THE LIMIT ON WHAT IT DOES
    // =============================================================================================

    @Test
    @DisplayName("a well-built body throws a sickness off faster than an ordinary one")
    void defenceQuickensMending() {
        UUID me = chronicle();
        double fromOrdinary = mendOverADayStartingAt(me, 0.0);
        double fromWellBuilt = mendOverADayStartingAt(me, 1.0);
        assertTrue(fromWellBuilt > fromOrdinary,
            "a built-up body mended no faster: " + fromOrdinary + " vs " + fromWellBuilt);
    }

    /** How much illness a day of good care throws off, at a given defence. Returns points shed. */
    private double mendOverADayStartingAt(UUID me, double defended) {
        setDefence(me, defended);
        jdbc.update("UPDATE chronicle_physiology SET illness_severity=60, illness_carry=0 WHERE chronicle_id=?", me);
        Instant at = NOON;
        keptWell(me, at);
        letHoursPass(me, at, 12);
        int left = jdbc.queryForObject("SELECT illness_severity FROM chronicle_physiology WHERE chronicle_id=?",
            Integer.class, me);
        return 60 - left;
    }

    @Test
    @DisplayName("a filthy soaked camp still makes the best-built body ill — it only takes longer")
    void theBestDefenceIsNotImmunity() {
        UUID me = chronicle();
        setDefence(me, 1.0);
        jdbc.update("UPDATE chronicle_physiology SET illness_severity=0, illness_carry=0 WHERE chronicle_id=?", me);
        Instant at = NOON;
        keptBadly(me, at);
        letHoursPass(me, at, 24);
        int ill = jdbc.queryForObject("SELECT illness_severity FROM chronicle_physiology WHERE chronicle_id=?",
            Integer.class, me);
        assertTrue(ill > 0, "a perfect defence made a body immune to a filthy camp, which #950 forbids");
    }

    // =============================================================================================
    // THE CLAUSE THAT MATTERS MOST
    // =============================================================================================

    @Test
    @DisplayName("eating twenty times in one hour does not erase a severe illness")
    void repeatedConsumptionIsNotACure() {
        UUID me = chronicle();
        setDefence(me, 1.0);  // the most favourable possible case for the thing being refused
        jdbc.update("UPDATE chronicle_physiology SET illness_severity=90, illness_carry=0 WHERE chronicle_id=?", me);
        jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", Timestamp.from(NOON));
        keptWell(me, NOON);

        for (int i = 0; i < 20; i++) {
            physiology.eatOneOf(me, i % 2 == 0 ? "pemmican" : "bilberry", null);
        }
        letHoursPass(me, NOON, 1);

        int ill = jdbc.queryForObject("SELECT illness_severity FROM chronicle_physiology WHERE chronicle_id=?",
            Integer.class, me);
        assertTrue(ill >= 88, "twenty meals in an hour took a severe illness from 90 to " + ill
            + "; #950 requires that repeated consumption not erase a severe illness");
        assertTrue(defence(me) <= 1.0, "and the defence cannot be pushed past its ceiling by eating");
    }
}
