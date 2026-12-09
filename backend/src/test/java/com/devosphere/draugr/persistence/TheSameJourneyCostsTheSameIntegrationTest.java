package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.audit.PersistentStateAuditor;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.chronicle.Exertion;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterAll;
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

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1042 requirement 4, through the live action path.
 *
 * <p>The arithmetic is held by {@code TheSameJourneyCostsTheSameTest}. What only this test can show is that
 * the code actually charges by the CLOCK: that a step into hard ground now costs a walking body more than a
 * step into easy ground, where under the activity card every step cost the same half hour whatever the
 * country was.
 *
 * <p>Measured before the fix, against the live cards and {@code terrain_going}:
 *
 * <pre>
 *   MOVE's card says 30 minutes   -> a 15-minute grassland stride and a 40-minute mountain haul
 *                                    both cost 3.50
 *   TRAVEL's card says 5 minutes  -> five chunks of wetland, three hours of wading, cost 0.58, where
 *                                    walking the identical ground as five `move` steps cost 17.50:
 *                                    a thirtyfold gap between two ways of asking for one journey
 * </pre>
 *
 * <p>Two things had to be got right before any of this could be measured at all, and each lied convincingly
 * first — see {@link #standSoTheNextStepEnters} and {@link #labourOfAStepInto}.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class TheSameJourneyCostsTheSameIntegrationTest {

    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    /** V309 costs both MOVE and TRAVEL at six labour-energy points, which is the MODERATE tier. */
    private static final int ON_FOOT = 6;

    @BeforeAll
    static void startDatabase() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(),
            "Docker is required for this integration test");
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
    @Autowired PersistentStateAuditor auditor;
    @Autowired JdbcTemplate jdbc;

    private void world() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
    }

    private UUID living() {
        var s = chronicles.awaken();
        assertNotNull(s, "awakening must produce a living Chronicle");
        return s.id();
    }

    /**
     * Stand the body so that its NEXT STEP NORTH ENTERS ground of this kind, fed, watered, rested, unladen.
     *
     * <p>Not "stand on this kind of ground". The going is read from the chunk being ENTERED, which is where
     * the effort is spent. Standing the Chronicle on a fen and stepping north read whatever lay to the north
     * instead, so all three grounds measured the same 3.72 — the card's fallback figure. Three grounds
     * agreeing to two decimal places is the measurement telling you it is not measuring what you think.
     *
     * <p>The metabolic debt is settled first for the same reason. It is charged from
     * {@code last_metabolic_update} and it DWARFS a single step: left alone it took about 29 points off a
     * fresh body whatever ground was crossed. Brought up to the simulation clock, what follows is the span
     * of this one action and nothing owed from before it.
     */
    private UUID standSoTheNextStepEnters(UUID me, String biome, int skip) {
        UUID ground = jdbc.queryForObject(
            "SELECT here.id FROM world_chunk here " +
            " JOIN world_chunk next ON next.world_id=here.world_id " +
            "   AND next.grid_x=here.grid_x AND next.grid_y=here.grid_y-1 " +
            " WHERE next.biome=? ORDER BY here.grid_y, here.grid_x OFFSET ? LIMIT 1", UUID.class, biome, skip);
        assertNotNull(ground, () -> "this world must have " + biome + " with a chunk to its south to step from");
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", ground, me);
        // Everything that can kill a body is put back, not only its energy. Measuring one step a dozen
        // times walks a Chronicle a dozen kilometres up a mountain, and on about one run in three it died
        // of exposure or illness partway through -- after which every later measurement failed with
        // "No living Chronicle exists", which says nothing at all about what a step costs.
        jdbc.update("UPDATE chronicle_physiology SET energy_level=100, labour_carry=0, hours_without_food=1, " +
                    "hours_without_water=1, sleep_debt_hours=0, wetness_level=0, core_temperature_c=37.0, " +
                    "illness_severity=0, illness_carry=0, injury_severity=0, blood_loss_ml=0, " +
                    "hygiene_level=100, " +
                    "last_metabolic_update=(SELECT simulated_at FROM simulation_clock ORDER BY id LIMIT 1) " +
                    "WHERE chronicle_id=?", me);
        return ground;
    }

    private int energyOf(UUID me) {
        Integer e = jdbc.queryForObject(
            "SELECT energy_level FROM chronicle_physiology WHERE chronicle_id=?", Integer.class, me);
        return e == null ? -1 : e;
    }

    /** The carry matters: at these rates a step costs a fraction of a point, and the fraction is the answer. */
    private double carryOf(UUID me) {
        Double c = jdbc.queryForObject(
            "SELECT labour_carry FROM chronicle_physiology WHERE chronicle_id=?", Double.class, me);
        return c == null ? 0 : c;
    }

    /** What one step north gave up, and whether the step was taken at all. */
    private record Step(double spent, boolean taken) { }

    /**
     * Energy given up over one step north, metabolism included.
     *
     * <p>A REFUSED step is charged half, so it silently measures half the going -- grassland came back as
     * 0.86 against an expected 1.75 on about one run in four, which looks exactly like a rate being wrong
     * rather than a step not being taken. The caller must be able to tell the two apart.
     */
    private Step aStepInto(String biome, int skip) {
        UUID me = living();
        UUID from = standSoTheNextStepEnters(me, biome, skip);
        double before = energyOf(me) + carryOf(me);
        actions.resolve("move north");
        UUID now = jdbc.queryForObject(
            "SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        return new Step(before - (energyOf(me) + carryOf(me)), !from.equals(now));
    }

    /**
     * The LABOUR alone of one step into this ground, with the metabolism differenced out.
     *
     * <p>Charging by the clock means labour and baseline metabolism now BOTH scale with the span of the act,
     * so a raw energy delta cannot tell them apart — and the baseline is much the larger of the two. Walking
     * the same ground twice, once with MOVE at its real tier and once with the tier set to nothing, leaves
     * exactly the labour in the difference. The card is put back whatever happens, because the whole suite
     * shares this world.
     */
    private double labourOfAStepInto(String biome) {
        Integer tier = jdbc.queryForObject(
            "SELECT labor_energy FROM activity_impact WHERE intent_key='MOVE'", Integer.class);
        assertNotNull(tier, "MOVE must have a card to borrow");
        try {
            for (int pair = 0; pair < 6; pair++) {
                jdbc.update("UPDATE activity_impact SET labor_energy=? WHERE intent_key='MOVE'", tier);
                Step asItIs = aStepInto(biome, pair);
                jdbc.update("UPDATE activity_impact SET labor_energy=0 WHERE intent_key='MOVE'");
                Step withNoLabourAtAll = aStepInto(biome, pair);
                if (asItIs.taken() && withNoLabourAtAll.taken()) {
                    return asItIs.spent() - withNoLabourAtAll.spent();
                }
            }
            throw new AssertionError("no " + biome + " step could be taken in six tries, so nothing was measured");
        } finally {
            jdbc.update("UPDATE activity_impact SET labor_energy=? WHERE intent_key='MOVE'", tier);
        }
    }

    // ---------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("the cards that used to decide the charge are still exactly the ones that could not")
    void theCardsCouldNotHaveKnown() {
        world();
        Integer moveCard = jdbc.queryForObject(
            "SELECT duration_minutes FROM activity_impact WHERE intent_key='MOVE'", Integer.class);
        Integer travelCard = jdbc.queryForObject(
            "SELECT duration_minutes FROM activity_impact WHERE intent_key='TRAVEL'", Integer.class);
        Integer grass = jdbc.queryForObject(
            "SELECT minutes_per_chunk FROM terrain_going WHERE biome='GRASSLAND'", Integer.class);
        Integer mountain = jdbc.queryForObject(
            "SELECT minutes_per_chunk FROM terrain_going WHERE biome='MOUNTAIN'", Integer.class);

        // MOVE's card sits between the easiest and the hardest ground, so it overcharged one and
        // undercharged the other, and could never have been right about both.
        assertTrue(moveCard > grass, () -> "the card overcharged a meadow stride: " + moveCard + " vs " + grass);
        assertTrue(moveCard < mountain, () -> "and undercharged a mountain haul: " + moveCard + " vs " + mountain);

        // TRAVEL's card is five minutes for ANY distance, which is the segmentation exploit itself.
        assertTrue(travelCard < grass,
            () -> "TRAVEL's card is shorter than the easiest single chunk: " + travelCard + " vs " + grass);

        // Both cards stay, because durationFor still needs them where no ground can be read. What must not
        // happen is the CHARGE reading them. The tier is what the charge takes from a card, and the tier was
        // never the problem.
        assertEquals(ON_FOOT, jdbc.queryForObject(
            "SELECT labor_energy FROM activity_impact WHERE intent_key='MOVE'", Integer.class),
            "MOVE is MODERATE work, and that is what the charge must read from the card");
        assertEquals(ON_FOOT, jdbc.queryForObject(
            "SELECT labor_energy FROM activity_impact WHERE intent_key='TRAVEL'", Integer.class),
            "so is TRAVEL, which is why one flat figure could never have served both");
    }

    @Test
    @DisplayName("THE LIVE CHARGE: wading into a fen costs a body more than striding into meadow")
    void harderGroundTakesMoreOutOfYou() {
        world();

        double intoMeadow = labourOfAStepInto("GRASSLAND");
        double intoFen = labourOfAStepInto("WETLAND");
        double upTheMountain = labourOfAStepInto("MOUNTAIN");

        // Under the card all three were charged for thirty minutes and cost the same 3.50. If this passes
        // with them equal, the charge is reading a fixed figure again.
        assertTrue(intoFen > intoMeadow,
            () -> "wading must take more out of a body than a meadow stride: fen " + intoFen
                + " vs meadow " + intoMeadow);
        // Against MEADOW, not against the fen. Mountain is 40 minutes and wetland 36 -- eleven per cent
        // apart, which is inside the weather tax's own swing, and the pair duly inverted (mountain 3.80,
        // fen 4.11) on a run where everything was working. A guard that can be flipped by the weather is
        // not measuring the going. Grassland against mountain is 15 against 40, and nothing in this model
        // moves a number that far.
        assertTrue(upTheMountain > intoMeadow,
            () -> "and a mountain climb more than a meadow stride: mountain " + upTheMountain
                + " vs meadow " + intoMeadow);

        // And the easy step must still cost something, or short trips become free.
        assertTrue(intoMeadow > 0, () -> "a kilometre on foot is not free: " + intoMeadow);

        assertTrue(auditor.inspect().consistent(),
            () -> "the world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    @Test
    @DisplayName("a step is charged the going of the ground it enters")
    void theStepCostsWhatTheGoingSays() {
        world();
        for (String biome : new String[]{ "GRASSLAND", "TEMPERATE_FOREST", "WETLAND", "MOUNTAIN" }) {
            Integer going = jdbc.queryForObject(
                "SELECT minutes_per_chunk FROM terrain_going WHERE biome=?", Integer.class, biome);
            assertNotNull(going, () -> biome + " must declare its going");
            double spent = labourOfAStepInto(biome);
            double expected = Exertion.costOf(ON_FOOT, going);
            // Weather taxes work in cold and in heat, so the claim is a band around the going rather than an
            // equality. It is still far tighter than one flat figure for every ground could ever be.
            assertTrue(spent >= expected * 0.5 && spent <= expected * 2.0,
                () -> biome + ": a " + going + "-minute step should cost about " + expected + ", not " + spent);
        }
    }

    @Test
    @DisplayName("the clock governs a rest too, and the resting tier is what spares it")
    void restingIsSparedByItsTierAndNotByItsLength() {
        world();
        Integer restTier = jdbc.queryForObject(
            "SELECT labor_energy FROM activity_impact WHERE intent_key='REST'", Integer.class);
        assertEquals(0, restTier, "REST is the resting tier, which is what must spare it");

        // A rest changes energy for its own reasons — recovery and metabolism both run over the span — so
        // what the LABOUR is, is what changes when the TIER changes and nothing else does.
        double asItIs = aRest();
        double asModerateWork;
        try {
            jdbc.update("UPDATE activity_impact SET labor_energy=7 WHERE intent_key='REST'");
            asModerateWork = aRest();
        } finally {
            jdbc.update("UPDATE activity_impact SET labor_energy=? WHERE intent_key='REST'", restTier);
        }

        // This is the other half of requirement 4: travel labour is separate from the cost of being alive
        // for those hours, and the resting tier is what keeps a rest out of the labour account entirely.
        assertTrue(asModerateWork > asItIs,
            () -> "resting at MODERATE must cost what resting at the resting tier does not: "
                + asModerateWork + " vs " + asItIs);

        assertTrue(auditor.inspect().consistent(),
            () -> "the world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    /** Energy given up over one rest, with the metabolic debt brought up to the clock first. */
    private double aRest() {
        UUID me = living();
        standSoTheNextStepEnters(me, "GRASSLAND", 0);
        double before = energyOf(me) + carryOf(me);
        actions.resolve("rest");
        return before - (energyOf(me) + carryOf(me));
    }
}
