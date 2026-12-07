package com.devosphere.draugr.persistence;

import com.devosphere.draugr.chronicle.ChroniclePhysiologyService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1049 and #1050 — ONE ENERGY BALANCE, AND A NIGHT ASLEEP IS NOT A NIGHT AWAKE.
 *
 * <p><b>#1049.</b> Three faults, one loop. The tick computed {@code reserves + gained - spent} and left
 * {@code reserves_carry} out of it, then forty lines down added the OLD carry back on to whatever store
 * survived — so a fraction of a reserve point was real energy the body owned and could never spend:
 *
 * <pre>
 *   reserves 0, carry 0.8, gained 0.1, spent 0.2
 *     true balance   0 + 0.8 + 0.1 - 0.2 = 0.7, nothing uncovered
 *     what it did    0 + 0.1 - 0.2 = -0.1 -&gt; starvation damage, clamp to 0, and keep the 0.8 unspent
 * </pre>
 *
 * <p>Mending was gated on {@code digested > 0}, which is false every night and in every gap between meals,
 * so the deficit was free to undo in the dark whatever the day had mended. And basal upkeep of 0.85 points
 * an hour — 2244 kcal a day, a whole day's active expenditure charged as the cost of doing nothing — left
 * no margin to rebuild on; the ticket does that arithmetic itself. Chronicle 57 sat at 98/100 starvation
 * holding 0.817 of a point, taking tissue damage every interval for a tenth of a point it had all along:
 * fifty-three starvation increases against one decrease.
 *
 * <p><b>#1050.</b> The tick added the whole elapsed span to {@code sleep_debt_hours}, slept hours included,
 * because the clock is advanced by a sleep's own duration before the SLEEP branch runs. An eight-hour night
 * accrued +8 and paid −16.28, netting −8.28 against a night that should have paid the lot — and at the 1.1
 * coefficient an ideal night repaid exactly the sixteen hours a waking day accrues, so a body that had
 * fallen behind could never climb out. Chronicle 57 slept three nights under cover on a comfort-3 platform
 * and stayed Sleep deprived at 50.52 hours.
 *
 * <p><b>Why some costs here are MEASURED and some are exact.</b> What an hour of upkeep costs depends on the
 * weather where the body stands and what it wears, so the energy tests calibrate against a control run under
 * identical conditions — the world clock is never moved, so the weather cannot change between the two. What
 * a night repays depends only on what is built at the body's feet, so the sleep tests clear the ground (or
 * build on it) and then assert the final debt outright.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class OneEnergyBalanceIntegrationTest {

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


    /** What this world's best night repays per hour slept: sheltered, on a comfort-3 platform. */
    private static final double IDEAL = 2.75;
    /** And what bare open ground repays, which is 0.70/1.85 of it. */
    private static final double BARE = 2.75 * 0.70 / 1.85;

    /** The name this class's own hearths carry, so {@link #putTestHearthsOut()} can find them again. */
    private static final String TEST_HEARTH = "Stone fire pit (a test's own warmth)";

    /**
     * THE ONLY LIVING CHRONICLE IN THE WORLD, which a test that TICKS has to be — {@code advanceTo} takes
     * the first living Chronicle and no others, so a body left alive by an earlier test is the one every
     * tick here would advance and the body under test would never move at all. Same reasoning, and the same
     * gear-releasing care for the Auditor, as {@link StarvationMendsSlowlyIntegrationTest}.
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

    /** Nothing built where this body stands, so the night it sleeps is bare ground and nothing else. */
    private void clearTheGround(UUID me) {
        jdbc.update("UPDATE construction_project SET state='DESTROYED' WHERE object_id IN " +
                    "(SELECT id FROM world_object WHERE current_location_id = " +
                    " (SELECT current_location_id FROM world_object WHERE id=?))", me);
    }

    /**
     * A well-fed fire burning where the body stands, so the COLD cannot answer a question about FOOD.
     *
     * <p>Needed since #1067, which stopped thermoregulation saturating on the length of the span. The old
     * per-tick ceiling meant a twelve- or twenty-four-hour span cooled a body by a fraction of what the
     * same hours cooled it in pieces; integrated honestly, a day outdoors in winter with nothing on is
     * lethal — which is correct, and is what the cap had been hiding.
     *
     * <p>Every other test in this class spans hours rather than a day and survives on {@code body()}'s
     * 37°C start alone. Call this where the span is long enough that the weather would otherwise be the
     * thing under test.
     */
    private void aFireAtMyFeet(UUID me) {
        UUID pit = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) " +
                    "SELECT ?,'CONSTRUCTION',?,current_location_id " +
                    "  FROM world_object WHERE id=?", pit, TEST_HEARTH, me);
        jdbc.update("INSERT INTO construction_project " +
                    " (object_id,project_kind,state,progress_percent,completed_at,integrity_percent,built_by) " +
                    "VALUES (?,'STONE_FIRE_PIT','COMPLETED',100,now(),100,?)", pit, me);
        // Fuel past the well-fed threshold and far past the span, so it is still burning at the end.
        jdbc.update("INSERT INTO fire_state (construction_id,active,fuel_minutes,last_updated_at) " +
                    "VALUES (?,true,6000,now())", pit);
    }

    /**
     * AND IT GOES OUT AGAIN, which is not tidiness but correctness.
     *
     * <p>A fire belongs to a CHUNK, not to a Chronicle, and the chunk is the one every later test awakens
     * on — so a hearth left burning is inherited by every class that runs afterwards, and it changes their
     * thermoregulation completely. Left in, it broke three tests in this very class and would have been
     * invisible noise in whichever shard ran next. Retiring the Chronicle does not take it away; only this
     * does.
     *
     * <p>Marking the fire out rather than deleting the rows is the domain's own way of saying it: the
     * physiology tick asks only for {@code fire_state.active}, and a world object that still exists and has
     * stopped burning is a thing the Auditor already understands.
     */
    @AfterEach
    void putTestHearthsOut() {
        jdbc.update("UPDATE fire_state SET active=false, fuel_minutes=0 WHERE construction_id IN " +
                    " (SELECT id FROM world_object WHERE display_name=?)", TEST_HEARTH);
    }

    /** And the other end of the scale: something finished and standing at the body's feet. */
    private void raise(UUID me, String kind, String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) " +
                    "SELECT ?,'CONSTRUCTION',?,current_location_id FROM world_object WHERE id=?", id, name, me);
        jdbc.update("INSERT INTO construction_project " +
                    " (object_id,project_kind,state,progress_percent,completed_at,integrity_percent,built_by) " +
                    "VALUES (?,?,'COMPLETED',100,now(),100,?)", id, kind, me);
    }

    /**
     * Put the body in an exact, named state and set its metabolic clock back by {@code hoursAgo}, so the
     * next {@code advanceTo(now())} spans exactly that long. The world clock is never moved: every test in
     * this class runs under one and the same weather.
     *
     * <p><b>The uncovered-deficit measure is left at zero,</b> which is not the same as saying the body is
     * undamaged: it says this body has been COVERING its upkeep, so its grace is intact. That is
     * deliberately the shape of the playthrough this came from — Chronicle 57 was eating substantial cooked
     * meals to Full and still losing ground — and it is the case the grace exists for. A fixture that means
     * a body which has been starving sets the deficit explicitly, as anUncoveredDeficitStillStarves and
     * sustainedInadequateIntakeStillKills do.
     */
    private void body(UUID me, int reserves, double reservesCarry, int starvation, int nutrition,
                      int fullness, int kcal, double sleepDebt, int hoursAgo) {
        jdbc.update("UPDATE chronicle_physiology SET energy_reserves=?, reserves_carry=?, " +
            " starvation_severity=?, starvation_carry=0, nutrition=?, nutrition_carry=0, " +
            " stomach_fullness_ml=?, stomach_kcal=?, stomach_digest_ml_per_hour=90, " +
            " sleep_debt_hours=?, core_temperature_c=37.0, uncovered_deficit_points=0, " +
            " asleep_from=NULL, asleep_until=NULL, " +
            " hours_without_food=0, hours_without_water=0, illness_severity=0, injury_severity=0, " +
            " blood_loss_ml=0, energy_level=70, wetness_level=0, " +
            " last_metabolic_update = (SELECT simulated_at FROM simulation_clock WHERE id=1)" +
            "                       - make_interval(hours => ?) WHERE chronicle_id=?",
            reserves, reservesCarry, starvation, nutrition, fullness, kcal, sleepDebt, hoursAgo, me);
    }

    /** Wind the metabolic clock back by this many hours without touching anything else. */
    private void spanOf(UUID me, int hours) {
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=" +
                    " (SELECT simulated_at FROM simulation_clock WHERE id=1) - make_interval(hours => ?)" +
                    " WHERE chronicle_id=?", hours, me);
    }

    private Instant now() {
        return jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1",
            java.sql.Timestamp.class).toInstant();
    }

    private double num(UUID me, String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM chronicle_physiology WHERE chronicle_id=?",
            Double.class, me);
    }

    /** Everything the body has in store, whole part and remainder together — the one number #1049 is about. */
    private double store(UUID me) { return num(me, "energy_reserves") + num(me, "reserves_carry"); }

    /** The damage and the fraction of it the body is carrying, which is where sub-point harm lands. */
    private double damage(UUID me) { return num(me, "starvation_severity") + num(me, "starvation_carry"); }

    /**
     * WHAT AN HOUR OF THIS BODY'S UPKEEP ACTUALLY COSTS, measured rather than assumed: basal plus whatever
     * the weather and its bare skin add. Twenty points in store, nothing digesting and no damage standing,
     * so neither the deficit branch nor the mending branch can run and the whole change in store is
     * expenditure.
     */
    private double upkeepOfAnHour(UUID me) {
        body(me, 20, 0, 0, 70, 0, 0, 0, 1);
        physiology.advanceTo(now());
        double spent = 20 - store(me);
        assertTrue(spent > 0.1 && spent < 20,
            () -> "the control run must actually cost something recognisable: " + spent);
        return spent;
    }

    // ===================================================================================================
    //  #1049 — ONE AUTHORITATIVE BALANCE
    // ===================================================================================================

    /**
     * #1049'S OWN ACCEPTANCE EXAMPLE: a deficit the fraction covers is not a deficit, AND THE FRACTION IS
     * ACTUALLY SPENT. The ticket's shape is 0 + 0.8 + 0.1 − 0.2 leaving 0.7; this is that shape with the
     * real upkeep in place of 0.2 and the leftover pinned exactly.
     *
     * <p>Before the fix this read {@code 0 - spent}, damaged the body, clamped the store to zero and then
     * handed the untouched fraction back for next time — so both assertions failed together.
     */
    @Test void theFractionCountsTowardTheBalanceAndIsSpent() {
        UUID me = chronicle();
        double spent = upkeepOfAnHour(me);

        // Nothing whole in store; the hour's upkeep plus a tenth of a point, all of it in the fraction.
        body(me, 0, spent + 0.1, 40, 70, 0, 0, 0, 1);
        physiology.advanceTo(now());

        assertEquals(40.0, damage(me), 0.0001,
            "a deficit covered by the fraction does no damage, not even a fraction of it");
        assertEquals(0.1, store(me), 0.001,
            () -> "and the fraction was SPENT, not kept: " + (spent + 0.1) + " - " + spent
                + " should leave 0.1, found " + store(me));
        assertEquals(0.0, num(me, "uncovered_deficit_points"), 0.0001,
            "nothing went uncovered, so nothing accumulates");
        retire(me);
    }

    /**
     * The mirror, or the fix would have abolished starvation rather than accounted for it. A body whose
     * grace is already spent takes damage from the first uncovered hour, and what little it had is gone.
     */
    @Test void anUncoveredDeficitStillStarves() {
        UUID me = chronicle();
        double spent = upkeepOfAnHour(me);

        body(me, 0, spent * 0.25, 40, 70, 0, 0, 0, 1);
        jdbc.update("UPDATE chronicle_physiology SET uncovered_deficit_points=? WHERE chronicle_id=?",
            ChroniclePhysiologyService.DEFICIT_GRACE_POINTS, me);
        physiology.advanceTo(now());
        double afterTheGrace = damage(me);
        // STILL ALIVE, or the span after this one measures nothing: advanceTo only advances a LIVING
        // Chronicle, so a body the cold had killed in the span above would leave the damage untouched and
        // the assertion below would read "the grace held" when what really happened was a death. That is
        // exactly how this test failed after a class that had moved the clock to winter.
        assertEquals("LIVING", jdbc.queryForObject(
            "SELECT life_state FROM chronicle WHERE id=?", String.class, me),
            () -> "the body has to survive the first span for the second to mean anything: " + damage(me));

        // A second span, with nothing coming in — and the cold kept out of it, because what this test is
        // about is uncovered EXPENDITURE and not the weather. Warm and watered, the only thing left
        // uncovered is the food.
        jdbc.update("UPDATE chronicle_physiology SET core_temperature_c=37.0, hours_without_water=0, " +
                    " wetness_level=0 WHERE chronicle_id=?", me);
        spanOf(me, 12);
        physiology.advanceTo(now());

        assertTrue(damage(me) > afterTheGrace,
            () -> "past the grace, uncovered expenditure is tissue damage again: " + afterTheGrace
                + " -> " + damage(me));
        retire(me);
    }

    /**
     * #1049's GRACE: "a brief digestion shortfall must not immediately count as starvation tissue damage".
     * A short uncovered stretch is a hungry evening, and an evening is not a wound — but the shortfall is
     * recorded, because the next one must not be free as well.
     *
     * <p>Two hours, which is inside the grace whatever the weather does: upkeep is basal 0.65 plus a cold
     * term capped at 1.6 an hour, so two hours can cost at most 4.5 reserve points against a grace of five.
     * The precondition is asserted anyway, so the test says so rather than assuming it.
     */
    @Test void aBriefShortfallIsNotAWound() {
        UUID me = chronicle();
        body(me, 0, 0, 40, 70, 0, 0, 0, 2);
        physiology.advanceTo(now());

        double owed = num(me, "uncovered_deficit_points");
        assertTrue(owed > 0 && owed < ChroniclePhysiologyService.DEFICIT_GRACE_POINTS,
            () -> "this test only means anything if the shortfall landed INSIDE the grace: " + owed);
        assertEquals(40.0, damage(me), 0.0001,
            () -> "an uncovered stretch inside the grace must not damage tissue: " + damage(me));
        retire(me);
    }

    /**
     * And the next one is not. A body whose grace is already spent takes tissue damage from uncovered
     * expenditure, and goes on taking it.
     *
     * <p><b>Asserted against the shortfall itself, not against a threshold.</b> What a span of uncovered
     * hours costs depends on the weather where the body stands — basal is 0.65 an hour and the cold adds up
     * to 1.6 more — so "did six hours cross a five-point grace" is a question the SKY answers, and this test
     * failed on it after a class that had moved the clock to winter. The grace is exercised by
     * {@code aBriefShortfallIsNotAWound}; what this one is for is that past the grace, damage resumes. So the
     * grace is spent outright, and the thing checked is that the shortfall grows and the damage grows with
     * it.
     */
    @Test void aSustainedShortfallStillWounds() {
        UUID me = chronicle();
        body(me, 0, 0, 40, 70, 0, 0, 0, 12);
        // The grace spent, and the cold kept out of it: the only thing uncovered here is the food.
        jdbc.update("UPDATE chronicle_physiology SET uncovered_deficit_points=?, core_temperature_c=37.0, " +
                    " hours_without_water=0, wetness_level=0 WHERE chronicle_id=?",
            ChroniclePhysiologyService.DEFICIT_GRACE_POINTS * 2, me);
        double before = damage(me), owedBefore = num(me, "uncovered_deficit_points");

        physiology.advanceTo(now());

        assertEquals("LIVING", jdbc.queryForObject(
            "SELECT life_state FROM chronicle WHERE id=?", String.class, me),
            "a body at severity 40 survives a day of it — this test is about the damage, not a death");
        assertTrue(num(me, "uncovered_deficit_points") > owedBefore,
            () -> "the shortfall is still being recorded: " + owedBefore + " -> "
                + num(me, "uncovered_deficit_points"));
        assertTrue(damage(me) > before,
            () -> "and past the grace it is tissue damage again: " + before + " -> " + damage(me));
        retire(me);
    }

    /** AND BEING FED MAKES THE SHORTFALL GOOD AGAIN, so the grace is earned back and not spent once. */
    @Test void beingFedPaysTheShortfallBackDown() {
        UUID me = chronicle();
        body(me, 0, 0, 40, 70, 0, 0, 0, 6);
        physiology.advanceTo(now());
        double owed = num(me, "uncovered_deficit_points");
        assertTrue(owed > 0, "the shortfall has to exist before it can be made good");

        jdbc.update("UPDATE chronicle_physiology SET energy_reserves=60, stomach_fullness_ml=900," +
                    " stomach_kcal=1400 WHERE chronicle_id=?", me);
        // A covered hour repays one basal hour of the shortfall, so a day of being fed clears the six-hour
        // stretch above outright. Reserves high enough that the span stays covered start to finish.
        //
        // AND A FIRE, BECAUSE A DAY IS LONG ENOUGH FOR THE COLD TO ANSWER INSTEAD (#1067). Setting the body
        // to 37°C only sets where the day STARTS; over twenty-four hours outdoors in December it froze —
        // Severe Hypothermia at 33.1°C with all sixty reserve points still in store, so the repayment this
        // test is about never ran and the shortfall came back unchanged rather than paid. That is the right
        // answer to the question the weather was being asked and the wrong question: this one is about
        // whether FOOD makes a shortfall good. A body being fed for a day has a fire, so it has one here.
        aFireAtMyFeet(me);
        spanOf(me, 24);
        physiology.advanceTo(now());

        assertEquals("LIVING", jdbc.queryForObject(
            "SELECT life_state FROM chronicle WHERE id=?", String.class, me),
            "the body has to live through the day for the repayment to have happened at all");
        assertEquals(0.0, num(me, "uncovered_deficit_points"), 0.0001,
            () -> "a day of covered hours repays a six-hour shortfall in full: " + owed + " -> "
                + num(me, "uncovered_deficit_points"));
        retire(me);
    }

    /** But the grace does not make starvation survivable: nothing coming in, for long enough, still kills. */
    @Test void sustainedInadequateIntakeStillKills() {
        UUID me = chronicle();
        body(me, 0, 0, 99, 10, 0, 0, 0, 0);
        jdbc.update("UPDATE chronicle_physiology SET uncovered_deficit_points=? WHERE chronicle_id=?",
            ChroniclePhysiologyService.DEFICIT_GRACE_POINTS, me);
        spanOf(me, 4);
        physiology.advanceTo(now());

        assertEquals("DEAD", jdbc.queryForObject("SELECT life_state FROM chronicle WHERE id=?", String.class, me),
            "the grace forgives a hungry night, not a month of them");
        assertEquals("Critical Starvation", jdbc.queryForObject(
            "SELECT death_cause FROM chronicle WHERE id=?", String.class, me));
    }

    /**
     * A FED BODY PASSES THE NIGHT, and goes on mending through it. The old gate was {@code digested > 0}, so
     * mending stopped the moment the stomach ran dry — which is every night and every gap between meals —
     * while the deficit above was free to undo the progress in all those hours.
     */
    @Test void aProvisionedBodyMendsThroughTheNightOnItsStoreAlone() {
        UUID me = chronicle();
        body(me, 40, 0, 30, 75, 0, 0, 0, 8);
        physiology.advanceTo(now());

        assertTrue(damage(me) < 30,
            () -> "eight fed, watered hours must mend some of the damage, stomach empty or not: " + damage(me));
        assertTrue(store(me) > 0,
            () -> "and it lived off its store, which is what a store is for: " + store(me));
        assertEquals(0.0, num(me, "uncovered_deficit_points"), 0.0001,
            "a body spending its own reserves is not running a deficit");
        retire(me);
    }

    /**
     * AND A NIBBLED SCRAP IS NOT PROVISION. A trickle of digestion with no store behind it has
     * {@code digested > 0} and would mend under a bare "is anything coming in" gate;
     * {@code STORE_THAT_IS_NOT_HAND_TO_MOUTH} is what separates a fed body from one kept at a fraction of a
     * point by repeated scraps.
     */
    @Test void repeatedScrapsDoNotBuyMending() {
        UUID me = chronicle();
        body(me, 0, 0, 50, 60, 40, 30, 0, 8);
        physiology.advanceTo(now());

        assertTrue(damage(me) >= 50,
            () -> "thirty kcal across eight hours is not nourishment and must not mend: " + damage(me));
        retire(me);
    }

    /**
     * #1049's RECOVERY TRAJECTORY, from where the ticket says to start it: 98 of 100, which is where
     * Chronicle 57 died. Not one formula branch exercised once with reserves set positive — the warm,
     * hydrated, rested control the ticket asks to compare against, living ten days on two substantial
     * cooked meals, with the damage coming down on every one of them and the store holding.
     *
     * <p><b>The control conditions, stated.</b> Hourly spans with the core held at 37 and thirst and sleep
     * answered: a body kept warm by fire, clothing and shelter and sleeping properly, which is what
     * "controlled warm/hydrated conditions" means. Cold is deliberately outside this test — it is a real and
     * large cost, measured here at over a point an hour on bare skin at 18 °C, more than basal itself — and
     * what it does to this balance belongs to #951 and #987, not here.
     *
     * <p><b>What the numbers come to.</b> 900 ml at 1400 kcal digesting at 90 ml an hour releases about
     * 140 kcal an hour, worth 1.10 reserve points at nutrition 70, against 0.65 of basal upkeep: a surplus of
     * 0.45 an hour while digesting and a cost of 0.65 in the gaps, so about +3.2 points per twelve-hour span.
     * Mending runs at {@code 0.11 * depth}, and depth is 0.3 at severity 98, so roughly 0.8 of a point of
     * damage a day, quickening as the damage falls. #960 built that curve on purpose — severe deprivation
     * takes longer to come back from. The defect #1049 fixes is that the trajectory did not EXIST: at 0.85
     * basal the same schedule lost ground, and the fraction the body held kept the deficit branch firing.
     */
    @Test void aBodyAt98Recovers() {
        UUID me = chronicle();
        body(me, 90, 0, 98, 70, 900, 1400, 0, 0);
        double storeAtStart = store(me);
        double previous = 98;

        for (int day = 1; day <= 10; day++) {
            for (int hour = 0; hour < 24; hour++) {
                if (hour == 0 || hour == 12) {
                    jdbc.update("UPDATE chronicle_physiology SET stomach_fullness_ml=900, stomach_kcal=1400" +
                                " WHERE chronicle_id=?", me);
                }
                jdbc.update("UPDATE chronicle_physiology SET core_temperature_c=37.0, hours_without_water=0," +
                            " sleep_debt_hours=0 WHERE chronicle_id=?", me);
                spanOf(me, 1);
                physiology.advanceTo(now());
            }
            double today = damage(me), yesterday = previous;
            int which = day;
            assertTrue(today < yesterday,
                () -> "day " + which + " of being fed must leave less damage than the day before, not hold "
                    + "and not worsen: " + yesterday + " -> " + today);
            assertEquals("LIVING", jdbc.queryForObject(
                "SELECT life_state FROM chronicle WHERE id=?", String.class, me),
                () -> "and a fed body does not die of starvation on day " + which);
            previous = today;
        }

        double ended = previous, endedStore = store(me);
        assertTrue(ended <= 93,
            () -> "ten provisioned days from 98 must be a real trajectory, not a rounding: " + ended);
        assertTrue(endedStore >= storeAtStart,
            () -> "and it is SUSTAINABLE: two good meals a day more than cover the upkeep, so the store is "
                + "not run down to pay for the mending. Started " + storeAtStart + ", ended " + endedStore);
        assertEquals(0.0, num(me, "uncovered_deficit_points"), 0.0001,
            "nothing went uncovered across ten fed days");
        retire(me);
    }

    /**
     * #1049: "equivalent food/time/exposure divided into short versus long actions gives comparable
     * aggregate results within explained tolerances". Identical food and identical elapsed time, once as
     * twelve one-hour spans and once as a single twelve-hour span, both meeting the same weather — neither
     * run holds the core steady, or the comparison would be the fixture rather than the model.
     *
     * <p><b>What this found.</b> The cold was priced at the temperature the body ENDED the span at, which is
     * the coldest it got, and charged for every hour of it. The twelve hourly spans came to 10.3 reserve
     * points of cold and the single span to 19.2 — the two runs ten points apart on identical food, time and
     * weather, which is a body's survival depending on nothing but how finely the player sliced their play.
     * The cold is now priced across the span and the gap is some three points.
     *
     * <p><b>What remains, and why it is not this ticket's.</b> Thermoregulation's own terms saturate in the
     * length of the span — {@code Math.min(.40, hours * .07)} for the body's own heat, {@code Math.min(0.5,
     * hours * fireRate)} for a fire — so one long span reaches the cap once where twelve short ones apply a
     * twelfth of it twelve times, and those are not the same number by construction. That is a defect in how
     * the cold integrates, not in how energy is accounted, and un-saturating it changes what cold does to
     * every body in the world: it belongs with #951 and #987, and is filed separately.
     *
     * <p>So the food side — which is what #1049 is about — is asserted exactly, and the store is asserted
     * within the three-point band the saturating cold leaves.
     */
    @Test void theSameFoodAndTimeInShortOrLongSpansAgree() {
        UUID me = chronicle();

        body(me, 30, 0, 0, 70, 900, 1400, 0, 12);
        physiology.advanceTo(now());
        double oneSpanStore = store(me), oneSpanStomach = num(me, "stomach_fullness_ml");
        double oneSpanKcal = num(me, "stomach_kcal");
        // Nourishment whole part AND remainder: the drift is fractional and only the sum is the quantity,
        // so comparing the integer alone reports a difference of one where the two agree to four decimals.
        double oneSpanFed = num(me, "nutrition") + num(me, "nutrition_carry");

        body(me, 30, 0, 0, 70, 900, 1400, 0, 0);
        for (int hour = 0; hour < 12; hour++) {
            spanOf(me, 1);
            physiology.advanceTo(now());
        }

        assertEquals(oneSpanStomach, num(me, "stomach_fullness_ml"), 0.0001,
            "the stomach empties at its own rate, and twelve hours is twelve hours");
        assertEquals(oneSpanKcal, num(me, "stomach_kcal"), 0.0001,
            "and the nourishment leaves in step with the bulk, however the span is cut");
        assertEquals(oneSpanFed, num(me, "nutrition") + num(me, "nutrition_carry"), 0.0001,
            "and the same diet over the same time is the same nourishment");
        // AND THE STORE TOO, NOW (#1067 — this is the assertion that ticket was filed to make possible).
        // What used to be left disagreeing between the two slicings was the COLD: thermoregulation applied
        // each of its three pulls as a capped fraction of the gap, saturating in the LENGTH of the span, so
        // one long span and twelve short ones were different numbers by construction. It disagreed by 4.8
        // reserve points under one sky and under 3 beneath another, so no band was both stable and
        // meaningful, and the comparison had to come out with the reason written in its place.
        //
        // The pulls integrate in closed form now and compose exactly, so the cold costs what it costs
        // however the hour arrives. A tenth of a reserve point is left for the rounding that is genuinely
        // there — the stomach empties in whole millilitres — and nothing else.
        double twelve = store(me);
        assertEquals(oneSpanStore, twelve, 0.1,
            () -> "twelve hours of the same weather must cost the same whether it arrives in one span or "
                + "twelve: " + oneSpanStore + " against " + twelve);
        assertTrue(twelve > 0, () -> "and both slicings leave the body with something in store: " + twelve);
        retire(me);
    }

    // ===================================================================================================
    //  #1050 — AWAKE HOURS ARE WHAT SLEEP DEBT IS MADE OF
    // ===================================================================================================

    /** #1050's awake control: a waking span accrues its hours, one for one, as the documented model says. */
    @Test void anAwakeSpanAccruesItsHours() {
        UUID me = chronicle();
        body(me, 40, 0, 0, 75, 600, 800, 30, 8);
        physiology.advanceTo(now());
        assertEquals(38.0, num(me, "sleep_debt_hours"), 0.0001,
            "eight hours awake is eight hours of debt");
        retire(me);
    }

    /**
     * #1050'S CENTRAL CASE: an eight-hour night accrues NONE of its hours, and the final debt is the starting
     * debt less what the night repaid — asserted outright, as the ticket requires, not merely as "lower than
     * before".
     *
     * <p>The ground is cleared first, so the quality of the night is bare open ground and nothing else:
     * {@code 2.75 * 0.70/1.85} an hour, 8.32 debt-hours for the eight. The {@code Slept} record is checked to
     * prove it, so the number cannot quietly become some other grade's.
     *
     * <p>Under the old behaviour the tick charged the night as wakefulness first and the same night landed on
     * 29.68 — a body that slept eight hours under no roof and woke all but exactly as tired as it lay down.
     */
    @Test void aNightAsleepAccruesNoneOfItsHours() {
        UUID me = chronicle();
        clearTheGround(me);
        body(me, 40, 0, 0, 75, 600, 800, 30, 8);

        // The SLEEP action declares the window before the clock runs; this is that call, with the same
        // instant the action passes — the clock as it stood when the body lay down.
        physiology.sleepingThrough(me, now().minus(Duration.ofHours(8)), 8 * 60);
        physiology.advanceTo(now());
        assertEquals(30.0, num(me, "sleep_debt_hours"), 0.0001,
            "the tick now knows those eight hours were slept, and charges none of them as wakefulness");

        ChroniclePhysiologyService.Slept slept = physiology.sleep(me, 8 * 60);
        assertTrue(!slept.sheltered() && !slept.bedded(),
            "the ground was cleared, so this is the bare-ground grade and no other");
        assertEquals(30.0 - 8 * BARE, num(me, "sleep_debt_hours"), 0.01,
            () -> "the final debt is the starting 30 less the night's own repayment of " + (8 * BARE)
                + ", and nothing else: " + num(me, "sleep_debt_hours"));
        retire(me);
    }

    /**
     * AND THE WINDOW IS SPENT ONCE. A span that has run past the declared sleep finds it cleared, so the
     * following day is charged in full — an interrupted sleep, or one the Chronicle never woke from, cannot
     * leave a stale window forgiving a day of wakefulness. This is the idempotency safeguard #1050 asks for.
     */
    @Test void aSleepWindowTheSpanRanPastIsSpent() {
        UUID me = chronicle();
        body(me, 40, 0, 0, 75, 600, 800, 10, 8);
        physiology.sleepingThrough(me, now().minus(Duration.ofHours(8)), 8 * 60);
        physiology.advanceTo(now());
        assertEquals(10.0, num(me, "sleep_debt_hours"), 0.0001, "the night itself accrues nothing");

        spanOf(me, 8);                        // the next span, with no fresh declaration
        physiology.advanceTo(now());
        assertEquals(18.0, num(me, "sleep_debt_hours"), 0.0001,
            "and the window does not pay for a second span: eight waking hours are eight hours of debt");
        retire(me);
    }

    /**
     * CONSECUTIVE NIGHTS CONVERGE UNDER ADEQUATE RECOVERY CONDITIONS — #1050's acceptance criterion, and the
     * one the shipped coefficients failed. A debris hut over a comfort-3 raised bed is the best night this
     * world affords; a normal waking schedule is sixteen hours.
     *
     * <p>Each cycle accrues 16 and repays 22, so the body gains six hours a night and Chronicle 57's 50.52
     * hours clears in some eight days. At the 1.1 coefficient the same night repaid 16.28 against the same
     * 16 — break-even, and a body that had fallen behind stayed behind for good.
     */
    @Test void consecutiveNightsConvergeUnderAdequateConditions() {
        UUID me = chronicle();
        clearTheGround(me);
        raise(me, "DEBRIS_HUT", "Debris hut");
        raise(me, "RAISED_BED_PLATFORM", "Raised bed platform");
        body(me, 60, 0, 0, 80, 900, 1300, 50, 0);

        double previous = 50;
        for (int night = 1; night <= 3; night++) {
            jdbc.update("UPDATE chronicle_physiology SET stomach_fullness_ml=900, stomach_kcal=1300," +
                        " hours_without_water=0, core_temperature_c=37.0 WHERE chronicle_id=?", me);
            spanOf(me, 16);                                     // sixteen hours awake
            physiology.advanceTo(now());

            spanOf(me, 8);                                      // then eight asleep, declared as the action does
            physiology.sleepingThrough(me, now().minus(Duration.ofHours(8)), 8 * 60);
            physiology.advanceTo(now());
            ChroniclePhysiologyService.Slept slept = physiology.sleep(me, 8 * 60);
            assertTrue(slept.sheltered() && slept.bedded(),
                "this is the adequate-conditions case: a roof and a bed, or it tests nothing");

            double today = num(me, "sleep_debt_hours"), yesterday = previous;
            int which = night;
            assertTrue(today < yesterday,
                () -> "night " + which + " of a normal day and an adequate night must leave the body better "
                    + "rested than the night before: " + yesterday + " -> " + today);
            previous = today;
        }
        double ended = previous;
        assertEquals(50 - 3 * (8 * IDEAL - 16), ended, 0.05,
            () -> "three cycles of sixteen hours awake and eight ideally asleep gain six hours apiece: " + ended);
        clearTheGround(me);
        retire(me);
    }

    /**
     * AND SLEEPING ROUGH DOES NOT KEEP UP, which is the deliberate other end of that gradient: bare open
     * ground repays 8.32 against a sixteen-hour day's 16, so a Chronicle with nothing built falls behind. A
     * roof and something to lie on are how a body becomes rested — which is what #919 built the bedding
     * grades for, and asserting it keeps the gradient from being flattened by a later tuning pass.
     */
    @Test void sleepingRoughDoesNotKeepUpWithBeingAwake() {
        UUID me = chronicle();
        clearTheGround(me);
        body(me, 60, 0, 0, 80, 900, 1300, 20, 16);
        physiology.advanceTo(now());                            // sixteen hours awake

        spanOf(me, 8);
        physiology.sleepingThrough(me, now().minus(Duration.ofHours(8)), 8 * 60);
        physiology.advanceTo(now());
        physiology.sleep(me, 8 * 60);

        assertEquals(20 + 16 - 8 * BARE, num(me, "sleep_debt_hours"), 0.01,
            () -> "a day awake and a night on the bare earth leaves a body further behind, by design: "
                + num(me, "sleep_debt_hours"));
        retire(me);
    }

    /**
     * EQUIVALENT SLEEP SPLIT ACROSS UPDATES comes to the same place as one long span, from a starting debt
     * near zero, mid-range, and near the 72-hour ceiling — #1050's own acceptance line. Identical
     * conditions: one body, one place, and no world time moved between the runs.
     */
    @Test void segmentedSleepEqualsOneLongSpan() {
        UUID me = chronicle();
        clearTheGround(me);
        for (double from : new double[] { 3.0, 30.0, 71.0 }) {
            body(me, 40, 0, 0, 75, 600, 800, from, 0);
            physiology.sleep(me, 8 * 60);
            double inOneSpan = num(me, "sleep_debt_hours");

            body(me, 40, 0, 0, 75, 600, 800, from, 0);
            physiology.sleep(me, 4 * 60);
            physiology.sleep(me, 4 * 60);
            double segmented = num(me, "sleep_debt_hours");

            double a = inOneSpan, b = segmented, start = from;
            assertEquals(a, b, 0.0001,
                () -> "from " + start + ", eight hours slept in one go and in two halves must leave the same "
                    + "debt: " + a + " vs " + b);
            assertEquals(Math.max(0, start - 8 * BARE), a, 0.01,
                () -> "and the final debt is the starting " + start + " less the night's repayment: " + a);
        }
        retire(me);
    }

    /** Bounded at zero: a small debt and a full night leaves nothing owed, and never a negative. */
    @Test void sleepDebtIsBoundedAtZero() {
        UUID me = chronicle();
        clearTheGround(me);
        body(me, 40, 0, 0, 75, 600, 800, 2, 8);
        physiology.sleepingThrough(me, now().minus(Duration.ofHours(8)), 8 * 60);
        physiology.advanceTo(now());
        physiology.sleep(me, 8 * 60);
        assertEquals(0.0, num(me, "sleep_debt_hours"), 0.0001,
            "a two-hour debt and a full night leaves nothing owed, and the floor holds");
        retire(me);
    }

    /**
     * #1050's UNDERFED CONTROL: "debt can improve while energy remains appropriately limited by depleted
     * reserves. Do not reintroduce #999's temporary energy spike that the next tick erases." A starved body
     * genuinely rests — a sleep deficit is not the same thing as weakness — and the energy it wakes with is
     * the energy the next tick leaves it.
     */
    @Test void anUnderfedBodyRestsWhileItsEnergyStaysCapped() {
        UUID me = chronicle();
        clearTheGround(me);
        body(me, 0, 0, 70, 30, 0, 0, 40, 0);
        jdbc.update("UPDATE chronicle_physiology SET energy_level=10 WHERE chronicle_id=?", me);
        physiology.sleep(me, 8 * 60);

        assertEquals(40 - 8 * BARE, num(me, "sleep_debt_hours"), 0.01,
            () -> "the sleep deficit improves on its own terms, whatever the body has eaten: "
                + num(me, "sleep_debt_hours"));
        double woke = num(me, "energy_level");
        assertTrue(woke > 10,
            () -> "the night gave the body something, or this tests nothing: " + woke);
        assertTrue(woke <= 35,
            () -> "but energy stays held to what empty reserves and severity-70 starvation allow: " + woke);

        spanOf(me, 1);
        physiology.advanceTo(now());
        assertTrue(num(me, "energy_level") >= woke - 1,
            () -> "what sleep gave must be what the body keeps: woke at " + woke + ", tick left "
                + num(me, "energy_level"));
        retire(me);
    }
}
