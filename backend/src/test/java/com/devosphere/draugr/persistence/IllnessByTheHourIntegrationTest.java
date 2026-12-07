package com.devosphere.draugr.persistence;

import com.devosphere.draugr.chronicle.ChroniclePhysiologyService;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1060 — ILLNESS IS CHARGED BY THE HOUR, NOT BY THE ACTION.
 *
 * <p>Chronicle 58 died of Systemic Illness in one day and seventeen minutes. It had not caught anything.
 * Every illness pressure in the tick was rounded UP to a whole point:
 *
 * <pre>
 *   int illnessPressure = (hygiene &lt;= 10 ? (int) Math.ceil(hours * .4) : 0) + ...
 * </pre>
 *
 * <p>and every resolved action ticks the body. So a Chronicle living in a smoky, unvented hut with no water
 * in reach to wash in paid a whole point for the filth and another for the smoke on <b>every act, however
 * short</b>. Ten five-minute jobs in an hour cost twenty points; the same hour spent on one long job cost
 * one. The thing killing that Chronicle was being asked questions, and the player could not have known it:
 * the counterplay the ticket asks about was working perfectly, and was simply outrun by the arithmetic.
 *
 * <p>The mending rate had the same fault in the opposite direction — {@code Math.ceil(hours * .2 * ...)}, a
 * point thrown off per <i>call</i> — so a well-kept body was flattered exactly as much as a filthy one was
 * punished, and neither number meant anything per hour.
 *
 * <p><b>This is the span-dependence defect for the third time</b> (#1049 priced a span of upkeep at its
 * endpoint; #1067 is thermoregulation saturating on span length). The other three counters in that tick —
 * {@code starvation_severity}, {@code energy_reserves}, {@code nutrition} — have carried a fraction and
 * accrued through {@code integrate()} since #997/#998. Illness was the last one rounding, and it is the
 * only one that kills at a hundred. {@code illness_carry} (V500) is what it was missing.
 *
 * <p><b>How the two slicings are held to the same weather.</b> The world clock is never moved. A span is
 * made by winding this body's own {@code last_metabolic_update} back and ticking to the unchanged clock, so
 * seventy-two five-minute acts and one six-hour act are lived under one and the same sky. That matters
 * because what filth costs is fixed but what the cold costs is not, and only the filth is on trial here:
 * the body is held warm, dry and off a fouled camp throughout so that hygiene is the single pressure.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class IllnessByTheHourIntegrationTest {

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
    @Autowired JdbcTemplate jdbc;

    /** The rate a filthy body is charged, per hour, written once here and once in the tick. */
    private static final double FILTH_PER_HOUR = .4;

    /**
     * Six hours of filth, lived seventy-two five-minute acts at a time and then all in one piece, must come
     * to the same sickness. This is the regression the ticket asks for by name.
     *
     * <p>Before V500 the short slicing cost seventy-two points and the long one cost three: the body was
     * being charged per question asked. A tolerance of a single point is left for the boundary a carry
     * legitimately falls either side of.
     */
    @Test void theSameFilthInShortOrLongActsComesToTheSameSickness() {
        UUID me = chronicle();
        filthyButOtherwiseWell(me);
        for (int act = 0; act < 72; act++) { spanOfMinutes(me, 5); physiology.advanceTo(now()); }
        double inShortActs = sickness(me);
        alive(me, "the body has to survive the short slicing for the long one to compare against anything");

        // The same body, put back exactly as it was, and the same six hours in one span.
        filthyButOtherwiseWell(me);
        spanOfMinutes(me, 6 * 60);
        physiology.advanceTo(now());
        double inOneAct = sickness(me);
        alive(me, "and it has to survive the long slicing too");

        assertTrue(Math.abs(inShortActs - inOneAct) <= 1.0,
            () -> "six hours of filth must cost the same whether it arrives in 72 pieces or one: "
                + inShortActs + " against " + inOneAct);
        // And both must be the real rate, not nothing: a fix that simply stopped charging would pass the
        // comparison above and would be a different bug.
        assertTrue(inOneAct >= 6 * FILTH_PER_HOUR - 1.0,
            () -> "filth must still make a body sick, at about .4 an hour: " + inOneAct);
        retire(me);
    }

    /**
     * And the single act, on its own. A five-minute job on a filthy body costs a fraction of a point, where
     * it used to cost a whole one — which is the entire mechanism of #1060 in one assertion.
     */
    @Test void aFiveMinuteActCostsAFractionOfAPointAndNotAWholeOne() {
        UUID me = chronicle();
        filthyButOtherwiseWell(me);
        double before = sickness(me);

        spanOfMinutes(me, 5);
        physiology.advanceTo(now());

        double cost = sickness(me) - before;
        assertTrue(cost > 0, () -> "five minutes of filth is not free: " + cost);
        assertTrue(cost < 0.5,
            () -> "but it is five minutes' worth, not a whole illness point — this was 1.0 before V500: " + cost);
        retire(me);
    }

    /**
     * The report has to survive the fix. {@code illness_trend} is read only for its sign, and taken as the
     * raw amount for the span it would now say "holding where it is" for every act shorter than two and a
     * half hours — the same defect moved out of the number and into the words. It is a rate per hour.
     */
    @Test void aShortActStillReportsASicknessThatIsBeingFed() {
        UUID me = chronicle();
        filthyButOtherwiseWell(me);

        spanOfMinutes(me, 5);
        physiology.advanceTo(now());

        assertTrue(num(me, "illness_trend") > 0,
            () -> "a body being made sicker is told so after five minutes as after five hours: "
                + num(me, "illness_trend"));
        retire(me);
    }

    /**
     * The other end, because a rate that no longer punishes must not have stopped rewarding either: #909's
     * mending is the counterplay the whole ticket turns on, and it was rounding too.
     */
    @Test void aBodyKeptWellStillThrowsOffASicknessItAlreadyHas() {
        UUID me = chronicle();
        wellKeptButSick(me);
        double before = sickness(me);

        spanOfMinutes(me, 6 * 60);
        physiology.advanceTo(now());

        assertTrue(sickness(me) < before,
            () -> "six hours of being properly kept must throw some of it off: " + before + " -> " + sickness(me));
        alive(me, "and the body has to be alive to have mended");
        retire(me);
    }

    // ---------------------------------------------------------------------------------------------------

    /**
     * THE ONLY LIVING CHRONICLE IN THE WORLD, which a test that TICKS has to be: {@code advanceTo} takes the
     * first living Chronicle and no others, so a body left alive by an earlier test is the one every tick
     * here would advance, and the body under test would never move at all.
     */
    private UUID chronicle() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        jdbc.update("DELETE FROM equipment_attachment WHERE chronicle_id IN " +
                    " (SELECT id FROM chronicle WHERE life_state='LIVING')");
        jdbc.update("UPDATE chronicle SET life_state='DEAD', died_at=now(), " +
                    " death_cause=COALESCE(death_cause,'retired by a test that needs the tick to itself') " +
                    " WHERE life_state='LIVING'");
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        return summary.id();
    }

    private void retire(UUID me) {
        jdbc.update("DELETE FROM equipment_attachment WHERE chronicle_id=?", me);
        jdbc.update("UPDATE chronicle SET life_state='DEAD', died_at=now(), " +
                    " death_cause=COALESCE(death_cause,'test') WHERE id=?", me);
    }

    /**
     * Filthy, and nothing else wrong: warm, dry, fed, watered, rested, standing on clean ground with nothing
     * burning over it. Hygiene is then the ONE pressure on the illness, which is what lets two slicings of
     * the same six hours be compared at all — the cold is span-dependent in its own right (#1067) and would
     * have answered this test instead of the filth.
     */
    private void filthyButOtherwiseWell(UUID me) {
        cleanGround(me);
        jdbc.update("UPDATE chronicle_physiology SET hygiene_level=0, illness_severity=0, illness_carry=0, " +
            " illness_trend=0, core_temperature_c=37.0, wetness_level=0, injury_severity=0, blood_loss_ml=0, " +
            " energy_level=80, energy_reserves=70, reserves_carry=0, nutrition=70, nutrition_carry=0, " +
            " starvation_severity=0, starvation_carry=0, uncovered_deficit_points=0, " +
            " stomach_fullness_ml=600, stomach_kcal=900, stomach_digest_ml_per_hour=90, " +
            " hours_without_food=0, hours_without_water=0, sleep_debt_hours=1, " +
            " asleep_from=NULL, asleep_until=NULL WHERE chronicle_id=?", me);
    }

    /** Sick already, and every cause of it answered — the state #909 exists to let a body out of. */
    private void wellKeptButSick(UUID me) {
        filthyButOtherwiseWell(me);
        jdbc.update("UPDATE chronicle_physiology SET hygiene_level=80, illness_severity=40, illness_carry=0 " +
                    " WHERE chronicle_id=?", me);
    }

    /**
     * No refuse where this body stands and nothing built over it, so neither the camp (#218) nor an unvented
     * hearth (#198) is adding a pressure of its own.
     */
    private void cleanGround(UUID me) {
        jdbc.update("UPDATE chunk_refuse SET refuse_level=0 WHERE chunk_id = " +
                    " (SELECT current_location_id FROM world_object WHERE id=?)", me);
        jdbc.update("UPDATE construction_project SET state='DESTROYED' WHERE object_id IN " +
                    "(SELECT id FROM world_object WHERE current_location_id = " +
                    " (SELECT current_location_id FROM world_object WHERE id=?))", me);
    }

    /** Wind this body's metabolic clock back, leaving the world clock — and so the weather — untouched. */
    private void spanOfMinutes(UUID me, int minutes) {
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=" +
                    " (SELECT simulated_at FROM simulation_clock WHERE id=1) - make_interval(mins => ?)" +
                    " WHERE chronicle_id=?", minutes, me);
    }

    private java.time.Instant now() {
        return jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1",
            java.sql.Timestamp.class).toInstant();
    }

    private double num(UUID me, String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM chronicle_physiology WHERE chronicle_id=?",
            Double.class, me);
    }

    /** The sickness and the fraction of it not yet whole, together — the one number #1060 is about. */
    private double sickness(UUID me) { return num(me, "illness_severity") + num(me, "illness_carry"); }

    /**
     * {@code advanceTo} only advances a LIVING Chronicle, so a body that died in a span leaves every number
     * frozen where it stood, and a comparison against it reads as agreement when what happened was a death.
     */
    private void alive(UUID me, String why) {
        assertEquals("LIVING", jdbc.queryForObject(
            "SELECT life_state FROM chronicle WHERE id=?", String.class, me), why);
    }
}
