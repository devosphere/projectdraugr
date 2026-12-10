package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.audit.PersistentStateAuditor;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.simulation.SimulationTickService;
import com.devosphere.draugr.skill.SkillProgressionService;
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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #954 item 2 — FIVE WAYS TO TAKE A FISH, AND ALL OF THEM PRACTISED THE SAME THING (V513).
 *
 * <p>The ticket asks for this to be verified: <i>"that distinct fishing methods use the appropriate
 * skills"</i>. They did not. FISHING is one skill with one catalogued aptitude mix and
 * {@code activity_impact} maps the whole FISH intent to it, so spearing a pike, setting a trap in a run,
 * hauling a net and feeling for a take on a hand-line all credited the same four faculties in the same
 * proportions.
 *
 * <p>The method was never in doubt and was never asked for. V489 has recorded
 * {@code fishing_attempt.resolved_method} at every one of the six exits since #1014 — <b>under the very
 * action id the practice credit is written against</b> — and the learning side simply never read it.
 *
 * <p>The arithmetic of the tilt is held to account without a database in
 * {@code WhatTheWorkAskedOfYouTest}. What can only be shown here is the thing that makes it real: that the
 * action id {@code recordAttempt} writes and the action id {@code practise} credits are the SAME id, so
 * the join finds the row. That is the whole risk in this change, and a unit test cannot see it.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class FiveWaysToTakeAFishIntegrationTest {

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
    @Autowired SkillProgressionService skills;
    @Autowired PhysicalItemService items;
    @Autowired SimulationTickService ticks;
    @Autowired PersistentStateAuditor auditor;
    @Autowired JdbcTemplate jdbc;

    /**
     * The sentence and the gear that make the resolver land on each of the five methods.
     *
     * <p>NET and BARE_HAND share a sentence on purpose: the gear is then the ONLY difference between them,
     * which is the whole claim. And it is "I go fishing here" rather than "I fish here" because
     * {@code FISH_AS_THE_ACT} requires the word to OPEN a clause (#1012) -- "I fish here" reaches no intent
     * at all, answering "It does not come to anything", which is how this test first failed.</p>
     */
    private record Way(String method, String domain, String aptitude, String sentence, List<String> gear) { }

    private static final List<Way> FIVE = List.of(
        new Way("SPEAR", "AIM", "AIM",
            "I spear a fish in the shallows.", List.of("fish_spear")),
        new Way("LINE", "ATTENTION", "PERCEPTION",
            "I fish with a line here.", List.of("bone_fish_hook")),
        new Way("TRAP", "KNOWLEDGE", "KNOWLEDGE",
            "I fish the trap in the run.", List.of("fish_trap")),
        new Way("NET", "LOAD", "STRENGTH_ENDURANCE",
            "I go fishing here.", List.of("fishing_net")),
        new Way("BARE_HAND", "FINE_MOTOR", "DEXTERITY",
            "I go fishing here.", List.of()));

    private UUID me;
    private UUID water;

    private void atFishingWater() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        me = summary.id();
        water = jdbc.queryForObject(
            "SELECT id FROM world_chunk WHERE biome='WETLAND' ORDER BY grid_y, grid_x LIMIT 1", UUID.class);
        assertNotNull(water, "the approved world must contain a wetland chunk with fish");
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", water, me);
        // A body that can do the work, and a pack that can hold the gear: this test is about WHICH faculty
        // a method exercises, so nothing about load or fatigue may be allowed to decide the answer.
        jdbc.update("UPDATE chronicle_carry_capacity SET sustained_mass_grams=100000000, " +
                    "direct_bulk_ml=100000000, maximum_single_lift_grams=100000000 WHERE chronicle_id=?", me);
        jdbc.update("UPDATE chronicle_physiology SET energy_level=100, hours_without_food=0, " +
                    "hours_without_water=0, pain_level=0, injury_severity=0, illness_severity=0 WHERE chronicle_id=?", me);
        // Midday in June, pinned: the hour and the season are noise here and the shared clock is seeded from
        // the real one, so an overnight run must not be the reason a fishing act refuses.
        jdbc.update("UPDATE simulation_clock SET simulated_at = " +
                    "(date_trunc('day', simulated_at AT TIME ZONE 'UTC') + interval '12 hours') AT TIME ZONE 'UTC'");
    }

    /** Only the gear for this one way, so the resolver's own precedence cannot pick an earlier method. */
    private void holdOnly(List<String> gear) {
        java.util.Set<String> everyGear = new java.util.LinkedHashSet<>();
        for (Way w : FIVE) everyGear.addAll(w.gear());
        Instant now = ticks.current().simulatedAt();
        // Through the service rather than by hand: consumeOne records how the thing ended and clears its
        // location and owner, which raw SQL does not -- and the Auditor is right to refuse a destroyed object
        // that still has an owner. This test asserts auditor.consistent(), so the fixture must not be the
        // thing that breaks it.
        for (String item : everyGear)
            while (items.consumeOne(me, item, now)) { /* until the pack holds none */ }
        for (String item : gear) items.createCarriedItem(me, item, item.replace('_', ' '), now, "TEST_SEED");
    }

    /**
     * THE HEADLINE: five ways of taking a fish, five faculties, and the join really finds the row.
     *
     * <p>Each way is driven through the real action pipeline rather than by calling the fishing service, so
     * what is asserted is the chain the game actually runs: the sentence resolves, the method is resolved and
     * recorded against the action, and the credit written for that action reads the method back.
     */
    @Test
    void eachWayOfTakingAFishExercisesItsOwnFaculty() {
        atFishingWater();
        Map<String, String> domainByMethod = new LinkedHashMap<>();
        for (Way way : FIVE) {
            holdOnly(way.gear());
            jdbc.update("DELETE FROM fish_stock WHERE chunk_id=?", water);   // a fished-out stretch is not the question
            var r = actions.resolve(way.sentence(), null);
            assertNotNull(r, () -> "fishing by " + way.method() + " must resolve to something");

            String resolved = jdbc.query(
                "SELECT resolved_method FROM fishing_attempt WHERE action_id=?",
                rs -> rs.next() ? rs.getString(1) : null, r.actionId());
            assertEquals(way.method(), resolved,
                () -> "`" + way.sentence() + "` holding " + way.gear() + " must resolve method "
                    + way.method() + ", got " + resolved + " — narration: " + r.perception());

            // THE NEW READER, on the real action id. This is the assertion that proves recordAttempt and
            // practise agree about which action this was; everything else in the change is arithmetic.
            String domain = skills.exercisedDomainOf("FISH", null, r.actionId());
            assertEquals(way.domain(), domain,
                () -> "fishing by " + way.method() + " must exercise " + way.domain() + ", got " + domain);
            domainByMethod.put(way.method(), domain);
        }
        Set<String> faculties = new LinkedHashSet<>(domainByMethod.values());
        assertEquals(5, faculties.size(),
            () -> "the five methods must not collapse onto fewer faculties: " + domainByMethod);
        assertTrue(auditor.inspect().consistent(), () -> "world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    /**
     * AND THE CREDIT THAT WAS ACTUALLY WRITTEN FOLLOWS THE METHOD.
     *
     * <p>{@code chronicle_skill_practice_event.aptitude_shares} is what the Chronicle really gained from one
     * act, so this is the end of the chain rather than a restatement of the middle of it. Spearing must put
     * more into aim than into anything else; hauling a net must put more into strength — the aptitude FISHING
     * did not support at all until V513, which is why that migration widens the mix as well as declaring the
     * demand.
     *
     * <p>Asserted as a comparison and not against a figure: the size of a gain depends on the body, the
     * proficiency already held and how often the skill has been practised, none of which this test owns.
     * WHICH faculty leads is the claim; how much it gains is not.
     */
    @Test
    void theSpearCreditsAimAndTheNetCreditsTheHaul() {
        atFishingWater();
        for (Way way : List.of(FIVE.get(0), FIVE.get(3))) {   // SPEAR and NET: the two clearest opposites
            holdOnly(way.gear());
            String leader = null;
            // Fishing can legitimately come up empty, and practice is only awarded on a SUCCEEDED action.
            // Several attempts, then the first act that actually earned a credit is the one examined.
            for (int tries = 0; tries < 40 && leader == null; tries++) {
                jdbc.update("DELETE FROM fish_stock WHERE chunk_id=?", water);
                var r = actions.resolve(way.sentence(), null);
                leader = jdbc.query(
                    "SELECT k FROM chronicle_skill_practice_event e, " +
                    "     jsonb_each_text(e.aptitude_shares) AS s(k, v) " +
                    " WHERE e.action_id=? AND e.skill_key='FISHING' ORDER BY v::numeric DESC LIMIT 1",
                    rs -> rs.next() ? rs.getString(1) : null, r.actionId());
            }
            final String credited = leader;
            assertNotNull(credited,
                () -> "forty attempts at " + way.method() + " must land at least one fish and earn one credit");
            assertEquals(way.aptitude(), credited,
                () -> "fishing by " + way.method() + " must credit " + way.aptitude() + " above all, got " + credited);
        }
        assertTrue(auditor.inspect().consistent(), () -> "world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    /**
     * AN ACT THAT RESOLVED NO METHOD FALLS BACK EXACTLY WHERE IT USED TO, and nowhere else.
     *
     * <p>{@code TARGET_ABSENT} is the one exit that records no method, deliberately: a named quarry this
     * water does not hold is refused BEFORE the gear is read, so no bait is spent on a fish that was never
     * there. Nothing resolved, so there is nothing for V513 to say, and the reader must hand the question
     * back rather than invent a method.
     *
     * <p><b>And the answer it falls back to is AIM</b>, which is the sharpest statement of the defect this
     * change fixes. I first wrote this test asserting null, and it failed with AIM: that is
     * {@code activity_impact.capability_domain} for the FISH intent, the single method-blind answer that
     * every act of fishing used to get. So before V513 a trap set in a run and a net hauled off a bar both
     * tilted the Chronicle's learning toward <i>aim</i> — the faculty of exactly one of the five methods.
     * The fallback is kept unchanged on purpose, because an act with no resolved method has no better
     * answer available; what changed is that four of the five no longer reach it.
     */
    @Test
    void anActWithNoResolvedMethodFallsBackToWhereItAlwaysDid() {
        atFishingWater();
        String methodBlind = skills.exercisedDomainOf("FISH", null);
        assertEquals("AIM", methodBlind,
            "the FISH card's own domain, which every method used to be tilted toward");

        UUID invented = UUID.randomUUID();
        assertEquals(methodBlind, skills.exercisedDomainOf("FISH", null, invented),
            "an action with no fishing attempt on record must fall through, not fail and not invent");

        jdbc.update("INSERT INTO fishing_attempt (action_id, chronicle_id, chunk_id, attempted_at, " +
                    "  requested_method, resolved_method, baited, resolved_chance, outcome_stage, species_targeted) " +
                    "VALUES (?,?,?,?,?,NULL,false,0,'TARGET_ABSENT','atlantic_salmon')",
            invented, me, water, java.sql.Timestamp.from(ticks.current().simulatedAt()), "SPEAR");
        assertEquals(methodBlind, skills.exercisedDomainOf("FISH", null, invented),
            "TARGET_ABSENT resolves no method, so the question is handed back unchanged");

        // A requested method is NOT a resolved one. The sentence asking for a spear while holding none
        // resolves BARE_HAND, and the demand must follow what happened rather than what was wanted.
        assertEquals(methodBlind, skills.exercisedDomainOf("FISH", null, invented),
            "the row above requested SPEAR and resolved nothing: a request is not a resolution");

        assertEquals(methodBlind, skills.exercisedDomainOf("FISH", null, null),
            "passing no action at all must be exactly the answer this method gave before V513");
    }

    /** Every method the world can resolve declares a demand, and every demand is one FISHING can feel. */
    @Test
    void everyResolvableMethodDeclaresADemandFishingCanFeel() {
        atFishingWater();
        List<String> undeclared = jdbc.queryForList(
            "SELECT m FROM unnest(ARRAY['BARE_HAND','SPEAR','TRAP','LINE','NET']) AS m " +
            " WHERE NOT EXISTS (SELECT 1 FROM fishing_method_demand d WHERE d.resolved_method=m) ORDER BY 1",
            String.class);
        assertTrue(undeclared.isEmpty(),
            "fishing_attempt can resolve these methods but V513 declares no demand: " + undeclared);

        // The silent-no-op guard. tiltedShares lowers every unexercised weight by the same fraction and
        // renormalises, so a domain no supporting aptitude of FISHING declares renormalises straight back to
        // the catalogued split — the row would do nothing, with no error anywhere.
        List<String> unfelt = jdbc.queryForList(
            "SELECT d.resolved_method || ' -> ' || d.evidence_domain FROM fishing_method_demand d " +
            " WHERE NOT EXISTS (SELECT 1 FROM skill_aptitude_support s " +
            "   JOIN aptitude a ON a.aptitude_key=s.aptitude_key " +
            "  WHERE s.skill_key='FISHING' AND a.evidence_domain=d.evidence_domain) ORDER BY 1", String.class);
        assertTrue(unfelt.isEmpty(),
            "no aptitude supporting FISHING declares these domains, so the tilt is a silent no-op: " + unfelt);

        Double share = jdbc.queryForObject(
            "SELECT sum(weight) FROM skill_aptitude_support WHERE skill_key='FISHING'", Double.class);
        assertEquals(1.0, share, 0.0001, "FISHING's support weights must still be shares of one");
        assertEquals(5, jdbc.queryForObject("SELECT count(*) FROM fishing_method_demand", Integer.class).intValue());
    }
}
