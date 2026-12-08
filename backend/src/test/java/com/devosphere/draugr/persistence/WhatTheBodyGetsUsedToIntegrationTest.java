package com.devosphere.draugr.persistence;

import com.devosphere.draugr.capability.CausalMetricService;
import com.devosphere.draugr.chronicle.ChroniclePhysiologyService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.simulation.LocalWeatherService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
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

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #951 — WHAT THE BODY GETS USED TO, END TO END.
 *
 * <p>{@code WhatTheBodyGetsUsedToTest} holds the arithmetic without a world. This holds what only a world
 * can answer: that the tick reads what a body is used to, that a cold span moves it, that the move lands on
 * #953's ledger with its cause and the recovery it happened under, that it fades when the cold stops
 * coming, and that none of it is immunity.
 *
 * <p>Skips without Docker. Every query here was also run against a booted stack on a throwaway Postgres,
 * because a suite that skips is not evidence.
 */
@SpringBootTest
class WhatTheBodyGetsUsedToIntegrationTest {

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
    @Autowired com.devosphere.draugr.simulation.WeatherSimulationService weather;
    @Autowired JdbcTemplate jdbc;

    /** Midsummer noon, so the season is never a hidden variable — these tests set the air themselves. */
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
     * THESE TESTS LEAVE THE WORLD AS THEY FOUND IT. The suite shares one world and one Chronicle across some
     * nine hundred tests, and this class deliberately drives a body down into hypothermia — which is exactly
     * the kind of fixture that passes on its own and fails whatever runs after it.
     */
    @AfterEach
    void putTheWorldBack() {
        jdbc.update("UPDATE world_weather SET weather_kind='CLEAR', intensity=0, ambient_temperature_c=18, " +
                    " wind_speed_kph=4");
        jdbc.update("UPDATE chronicle_physiology SET core_temperature_c=37.0, wetness_level=0, energy_level=90, " +
                    " illness_severity=0, injury_severity=0");
        jdbc.update("UPDATE chronicle_capability_adaptation SET cold_acclimation=0, heat_acclimation=0");
    }

    /**
     * THE AIR WHERE THE BODY STANDS, set to what the test asked for.
     *
     * <p>Not {@code world_weather} alone: that is the front, and the local reading is the front plus the
     * lapse rate, the latitude and the biome residual — all additive ({@code BiomeClimate.at}), so the front
     * needed to produce a wanted local reading can be calibrated exactly by measuring the offset at zero.
     * The alternative was for the test to predict the geography of a generated world, which it has no
     * business doing.
     *
     * @return the local reading actually achieved, so a clamp shows up as a failure rather than as a
     *         silently different test
     */
    private double airHere(UUID me, double wantedC) {
        weather.advanceTo(NOON);
        UUID chunk = jdbc.queryForObject(
            "SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        assertNotNull(chunk, "the body must be standing somewhere for there to be weather at it");
        jdbc.update("UPDATE world_weather SET weather_kind='CLEAR', intensity=0, wind_speed_kph=0, " +
                    " ambient_temperature_c=0 WHERE world_id=(SELECT world_id FROM chronicle WHERE id=?)", me);
        double whereZeroLands = LocalWeatherService.at(jdbc, chunk).temperatureC();
        jdbc.update("UPDATE world_weather SET ambient_temperature_c=? " +
                    " WHERE world_id=(SELECT world_id FROM chronicle WHERE id=?)", wantedC - whereZeroLands, me);
        double got = LocalWeatherService.at(jdbc, chunk).temperatureC();
        assertEquals(wantedC, got, 0.5,
            "the test asked for air it could not get, so what it goes on to measure is not what it says");
        return got;
    }

    /**
     * THIS TEST OWNS WHAT IT MEASURES. The body is put into a known state rather than found in one: fed,
     * rested, sound, dry, unsheltered, no fire, and with nothing on — because clothing is one of the things
     * whose absence the hardening is standing in for, and a body in good furs learns nothing from a winter.
     */
    private void aBodyPlacedToAdapt(UUID me, double ambientC) {
        airHere(me, ambientC);
        jdbc.update("DELETE FROM equipment_attachment WHERE chronicle_id=?", me);
        jdbc.update("UPDATE chronicle_physiology SET core_temperature_c=37.0, wetness_level=0, energy_level=100, " +
                    " energy_reserves=90, nutrition=80, starvation_severity=0, illness_severity=0, " +
                    " injury_severity=0, sleep_debt_hours=0, hours_without_food=1, hours_without_water=1, " +
                    " stomach_fullness_ml=600, stomach_kcal=900, last_metabolic_update=? WHERE chronicle_id=?",
            Timestamp.from(NOON), me);
    }

    private double hardenedTo(UUID me, String side) {
        return jdbc.queryForObject("SELECT " + side + "_acclimation FROM chronicle_capability_adaptation "
            + " WHERE chronicle_id=?", Double.class, me);
    }

    private void usedTo(UUID me, double cold, double heat) {
        jdbc.update("UPDATE chronicle_capability_adaptation SET cold_acclimation=?, heat_acclimation=? "
            + " WHERE chronicle_id=?", cold, heat, me);
    }

    /** Long enough to tell on the body, short enough that the cold has not broken it. */
    private static final int TOLERABLE_HOURS = 2;

    /**
     * A TOLERABLE COLD EXPOSURE, which took measuring rather than guessing.
     *
     * <p>My first fixture here put a naked Chronicle out at -5 C for ten hours and asserted they hardened.
     * They do not, and should not: the equilibrium a bare body can hold in still air is about {@code ambient
     * + 20}, so ten hours at -5 C leaves the core near 30 C. That is hypothermia, and #951 is explicit that
     * severe exposure harms — so the code did the right thing and the test was asking for the wrong thing.
     *
     * <p>The band is cool air and a short span: 5 C for two hours leaves the core near 36.1 C, which is a
     * body that has genuinely given ground and is in no danger. That is what "tolerable exposure" means, and
     * it is the whole of why clothing and fire are an ALTERNATIVE to hardening rather than a supplement --
     * a Chronicle who sits out the winter in good furs holds 37 C and learns nothing from the winter.
     */
    private void aTolerableColdSpan(UUID me) {
        aBodyPlacedToAdapt(me, 5);
        usedTo(me, 0, 0);
        physiology.advanceTo(NOON.plus(Duration.ofHours(TOLERABLE_HOURS)));
        double core = jdbc.queryForObject(
            "SELECT core_temperature_c FROM chronicle_physiology WHERE chronicle_id=?", Double.class, me);
        assertTrue(core > 35.0 && core < 36.9,
            () -> "the fixture must leave the body strained but not broken, or it is measuring the wrong "
                + "thing entirely; core came out at " + core);
    }

    private double coreAfterASpanOutside(UUID me, double ambientC, double coldHardened, int hours) {
        aBodyPlacedToAdapt(me, ambientC);
        usedTo(me, coldHardened, 0);
        physiology.advanceTo(NOON.plus(Duration.ofHours(hours)));
        return jdbc.queryForObject("SELECT core_temperature_c FROM chronicle_physiology WHERE chronicle_id=?",
            Double.class, me);
    }

    /**
     * THE GAP THE TICKET NAMES. Temperature answered to weather, clothing, shelter, food and energy, and
     * never to TIME: a Chronicle who had lived out three months of frost felt the cold exactly as they had
     * on their first morning, because there was nothing about them to change.
     */
    @Test void aSpanOfRealColdHardensTheBodyToIt() {
        UUID me = chronicle();
        aTolerableColdSpan(me);

        double hardened = hardenedTo(me, "cold");
        assertTrue(hardened > 0,
            () -> "a morning spent genuinely cold and come through must harden a body to it; got " + hardened);
        assertEquals(0.0, hardenedTo(me, "heat"), 1e-9,
            "and must do nothing whatever for the heat -- a winter is not a summer");
    }

    /**
     * AND THE LEDGER SAYS WHY (#951: "record contributing exposures, recovery context, source actions, and
     * changes"). Every one of those is a column #953 already wrote; what #951 adds is something to put in
     * them. A rise nothing can account for is the defect that ticket exists to prevent.
     */
    @Test void theLedgerCanAccountForWhatTheColdDid() {
        UUID me = chronicle();
        aTolerableColdSpan(me);

        // Asked for the row THIS span wrote, by the hour it was written at. The ledger is immutable by
        // trigger (V474), so a test cannot clear it first and must not read a neighbour's row instead.
        List<java.util.Map<String, Object>> account = jdbc.queryForList(
            "SELECT cause, delta, exposure_minutes, recovery_context, source_event FROM chronicle_metric_change " +
            " WHERE chronicle_id=? AND metric_key='COLD_ACCLIMATION' AND occurred_at=? LIMIT 1",
            me, Timestamp.from(NOON.plus(Duration.ofHours(TOLERABLE_HOURS))));
        assertFalse(account.isEmpty(), "the rise must be on the ledger, not merely in the column");
        java.util.Map<String, Object> row = account.get(0);
        assertEquals("EXPOSURE", row.get("cause"), "the cold is an exposure, which is V474's own word for it");
        assertTrue(((Number) row.get("delta")).doubleValue() > 0, () -> "and a rise: " + row);
        assertTrue(((Number) row.get("exposure_minutes")).intValue() > 0,
            () -> "the hours spent in it are the contributing exposure: " + row);
        assertNotNull(row.get("recovery_context"),
            () -> "and the recovery it happened under, which is what makes the benefit a bounded one: " + row);
        assertNotNull(row.get("source_event"), () -> "something must say what happened: " + row);
    }

    /**
     * THE READING IS REAL: what the body is used to changes what the cold does to it. Asserted as a
     * comparison between two spans over the same ground rather than against a figure, because the thermal
     * model is #1081's and this test has no business restating its arithmetic.
     */
    @Test void whatTheBodyIsUsedToChangesWhatTheColdDoesToIt() {
        UUID me = chronicle();
        double newcomer = coreAfterASpanOutside(me, 10, 0.0, 12);
        double wintered = coreAfterASpanOutside(me, 10, 1.0, 12);
        assertTrue(wintered > newcomer,
            () -> "a body that has wintered must hold more of its heat in the same air: " + wintered
                + " against " + newcomer);
        assertTrue(wintered - newcomer > 0.2,
            () -> "and by enough to matter, not by arithmetic noise: " + (wintered - newcomer) + " C");
    }

    /**
     * AND IT IS NOT IMMUNITY — the thing #951 asks to be tested by name. Two independent reasons it cannot
     * be: the lift is a bounded fraction of a bounded ceiling, and the hardening itself approaches 1 without
     * ever reaching it. This asserts the consequence rather than either reason.
     */
    @Test void noAmountOfWinteringGrantsImmunityToHypothermia() {
        UUID me = chronicle();
        double wintered = coreAfterASpanOutside(me, -15, 1.0, 6);
        assertTrue(wintered < 35.0,
            () -> "six hours naked at -15 C must still put a fully hardened body into hypothermia; held "
                + wintered);
        assertTrue(hardenedTo(me, "cold") < 1.0,
            "and being broken by the cold must cost hardening rather than build it");
    }

    /**
     * WHAT IS NOT USED FADES, and this is the case that made #951 touch {@code letTheUnpractisedSlip} at
     * all. The decay measured idleness from the last {@code cause='PRACTICE'} row, and acclimatisation is
     * never practised — it is EXPOSURE — so a Chronicle hardening in the frost every day would have had no
     * practice row ever, would have had their idleness measured from the day they arrived, and would have
     * been charged neglect for a stretch they spent out in it. The gain and the decay would have been
     * answering two different questions about one number, which is this project's oldest defect.
     */
    @Test void hardeningFadesWhenTheColdStopsComingAndNotWhileItIsStillComing() {
        UUID me = chronicle();
        // A YEAR PAST THE SPANS THE REST OF THIS CLASS RUNS, because the ledger is immutable (V474) and
        // cannot be cleared: the rows this test writes have to be the NEWEST ones for the metric, or the
        // decay measures a neighbour's work instead of this test's and finds the body hardened yesterday.
        //
        // Dated from NOON and not from the wall clock, which is the mistake that cost a probe round: the
        // other tests here tick at NOON, NOON is years ahead of the real now, and "four hundred days from
        // now" therefore landed BEFORE them. A shared-world suite has to be ordered against the fixtures it
        // shares, not against today.
        Instant now = NOON.plus(400, ChronoUnit.DAYS);
        usedTo(me, 0.40, 0);
        jdbc.update("INSERT INTO chronicle_metric_change (chronicle_id, metric_key, occurred_at, before_value, " +
                    " after_value, delta, cause, source_event) VALUES (?,?,?,?,?,?,'EXPOSURE','set up by a test')",
            me, "COLD_ACCLIMATION", Timestamp.from(now.minus(42, ChronoUnit.DAYS)), 0.39, 0.40, 0.01);

        assertTrue(metrics.letTheUnpractisedSlip(me, now).stream()
                .anyMatch(c -> c.metricKey().equals("COLD_ACCLIMATION")),
            "six weeks in a kind climate must cost a body what the last winter taught it");
        double faded = hardenedTo(me, "cold");
        assertTrue(faded < 0.40, () -> "the hardening should have gone back out of them: " + faded);
        assertTrue(faded > 0.20, () -> "but over a season, not overnight: " + faded);

        // AND THE OTHER HALF, which is the half that was broken: a body still out in it keeps what it has.
        usedTo(me, faded, 0.30);
        jdbc.update("INSERT INTO chronicle_metric_change (chronicle_id, metric_key, occurred_at, before_value, " +
                    " after_value, delta, cause, source_event) VALUES (?,?,?,?,?,?,'EXPOSURE','set up by a test')",
            me, "HEAT_ACCLIMATION", Timestamp.from(now.minus(2, ChronoUnit.DAYS)), 0.29, 0.30, 0.01);
        assertTrue(metrics.letTheUnpractisedSlip(me, now).stream()
                .noneMatch(c -> c.metricKey().equals("HEAT_ACCLIMATION")),
            "two days out of the heat is not neglect, and EXPOSURE must count as having worked it");
        assertEquals(0.30, hardenedTo(me, "heat"), 1e-6);
    }

    /**
     * HIDDEN, AND FELT IN WORDS. #951: "keep the metrics out of the Body HUD", "narrate meaningful felt
     * improvements or declines". Both are already the behaviour of a {@code metric_subject} row, and this is
     * the assertion that V505 wrote one rather than adding two columns nothing watches.
     */
    @Test void theTwoAreHiddenFromTheHudAndSpokenOnlyAsSomethingFelt() {
        UUID me = chronicle();
        List<String> shown = jdbc.queryForList(
            "SELECT metric_key FROM metric_subject WHERE metric_key IN ('COLD_ACCLIMATION','HEAT_ACCLIMATION') " +
            "  AND NOT hidden", String.class);
        assertTrue(shown.isEmpty(), () -> "these are hidden numbers and must not reach the HUD: " + shown);

        for (String metric : new String[]{"COLD_ACCLIMATION", "HEAT_ACCLIMATION"}) {
            String rose = CausalMetricService.sentenceFor(metric, true);
            String fell = CausalMetricService.sentenceFor(metric, false);
            assertFalse(rose.equals(" Something in you has strengthened."),
                metric + " must have words of its own, not the fallback");
            assertFalse(fell.equals(" Something in you has slackened."),
                metric + " must have words of its own in decline too");
            assertTrue(rose.matches("[^0-9]*"), () -> "the felt effect, never the figure: " + rose);
            assertTrue(fell.matches("[^0-9]*"), () -> "in both directions: " + fell);
        }

        // And it is spoken through the LEDGER, so nothing is claimed that was not recorded.
        jdbc.update("UPDATE chronicle_metric_change SET told=TRUE WHERE chronicle_id=? AND NOT told", me);
        usedTo(me, 0.2, 0);
        metrics.move(me, "COLD_ACCLIMATION", 0.06, "EXPOSURE", null, "a hard winter", 600, 0.9, Instant.now());
        assertTrue(metrics.whatIsFelt(me).stream().anyMatch(s -> s.toLowerCase().contains("cold")),
            "a change past the felt step must reach the player as something they notice");
    }

    /**
     * AND THE EXERTION HALF (#951: "apply the resulting adaptation to relevant temperature AND EXERTION
     * calculations"). Work cost nothing extra for the air it was done in: splitting wood at 40 C in the sun
     * cost exactly what splitting it at 15 C cost.
     */
    @Test void workInHardWeatherCostsMoreAndBeingUsedToItCostsLess() {
        UUID me = chronicle();
        int mild   = energySpentWorking(me, 18, 0);
        int unused = energySpentWorking(me, 40, 0);
        int used   = energySpentWorking(me, 40, 1);
        assertTrue(unused > mild,
            () -> "hard work in the heat must cost more than the same work in kind air: " + unused
                + " against " + mild);
        assertTrue(used < unused,
            () -> "and a body used to that heat must pay less of the extra: " + used + " against " + unused);
        assertTrue(used >= mild,
            () -> "but never less than the work itself costs: " + used + " against " + mild);
    }

    /**
     * One bout of heavy labour with the air and the body's heat hardening both set by the caller. The pack is
     * passed as null deliberately: {@code loadFraction} then reads zero, so what is being measured is the
     * weather and not what the Chronicle happens to be carrying.
     */
    private int energySpentWorking(UUID me, double ambientC, double heatHardened) {
        aBodyPlacedToAdapt(me, ambientC);
        usedTo(me, 0, heatHardened);
        int before = jdbc.queryForObject(
            "SELECT energy_level FROM chronicle_physiology WHERE chronicle_id=?", Integer.class, me);
        physiology.applyLabor(me, null, 12, 0);
        int after = jdbc.queryForObject(
            "SELECT energy_level FROM chronicle_physiology WHERE chronicle_id=?", Integer.class, me);
        return before - after;
    }
}
