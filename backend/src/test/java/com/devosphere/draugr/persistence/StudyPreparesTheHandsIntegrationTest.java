package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.audit.PersistentStateAuditor;
import com.devosphere.draugr.chronicle.ChronicleService;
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
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #954 item 4 — STUDY AND INSTRUCTION, through the real stack.
 *
 * <p>The ticket's last open item: <i>"Study and instruction can improve preparation and learning, while
 * practical experience develops both execution and understanding. Mastery requires relevant practice."</i>
 *
 * <p>A Chronicle could already study. {@code study the journal}, {@code read the tablet} and
 * {@code consult the record} have all routed to Intent.READ since the literature system shipped, and the
 * act worked — it found the writing, opened it, read it back. It taught <b>nothing at all</b>. The only
 * route to any skill in this game was to succeed at it, which is the wall #965 found for the sword, in
 * the one place where a person's real answer is to go and read about it first.
 *
 * <p>The arithmetic is held without a database in {@code WhatIsUnderstoodBeforeTheHandsKnowItTest}. What
 * only this test can show is that the chain closes: that writing a page, reading it, and then doing the
 * work are three acts the world connects — and, just as importantly, that no amount of the first two
 * moves a proficiency.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class StudyPreparesTheHandsIntegrationTest {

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
    @Autowired SimulationTickService ticks;
    @Autowired PersistentStateAuditor auditor;
    @Autowired com.devosphere.draugr.item.PhysicalItemService items;
    @Autowired com.devosphere.draugr.literature.LiteratureService literature;
    @Autowired JdbcTemplate jdbc;

    private UUID me;

    private void awake() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        me = summary.id();
        // A body fit to learn, so bodyFitForLearning is not the thing being measured here.
        jdbc.update("UPDATE chronicle_physiology SET energy_level=100, pain_level=0, injury_severity=0, " +
                    "illness_severity=0, sleep_debt_hours=0 WHERE chronicle_id=?", me);
        // MIDDAY, PINNED. Reading is fine work and refuses in the dark -- "It is too dark to see the fine
        // of it" -- and the shared simulation_clock is seeded from the real now(), so this suite fails by
        // the HOUR as well as by the month. An evening CI run is not a defect in the act being measured.
        jdbc.update("UPDATE simulation_clock SET simulated_at = " +
                    "(date_trunc('day', simulated_at AT TIME ZONE 'UTC') + interval '12 hours') AT TIME ZONE 'UTC'");
    }

    /**
     * Puts a page about a named subject within this Chronicle's reach, through the same service the WRITE
     * act uses: a surface to mark, something to mark it with, and literature.createFromSurface. A document
     * IS a world_object here, so hand-rolling the rows would have been a fixture the matcher could not
     * tell from a stranger's -- the trap this suite has been caught by before.
     */
    private void aPageAbout(String title, String content) {
        Instant now = ticks.current().simulatedAt();
        items.createCarriedItem(me, "charcoal", "Charcoal", now, "TEST_FIXTURE");
        UUID surface = items.createCarriedItem(me, "bark_sheet", "Bark sheet", now, "TEST_FIXTURE");
        assertNotNull(surface, "the fixture needs something to write on");
        assertNotNull(literature.createFromSurface(surface, me, UUID.randomUUID(), now, "LITERATURE", title, content),
            "the page must actually come into being, or the reading below proves nothing");
    }

    private double understanding(String skill) { return skills.understandingHeld(me, skill); }

    private double proficiency(String skill) {
        Double v = jdbc.query("SELECT proficiency FROM chronicle_skill_practice WHERE chronicle_id=? AND skill_key=?",
            rs -> rs.next() ? rs.getDouble(1) : null, me, skill);
        return v == null ? 0.0 : v;
    }

    /**
     * THE HEADLINE: reading a page about the anvil prepares a Chronicle for forging, AND MOVES NO
     * PROFICIENCY.
     *
     * <p>Both halves in one test on purpose, because either alone would be the wrong feature. A reading
     * that taught nothing is what was there before; a reading that raised a skill would break the ticket's
     * own "mastery requires relevant practice".
     */
    @Test
    void readingAboutTheWorkPreparesForItAndIsNotIt() {
        awake();
        assertEquals(0.0, understanding("FORGING"), 1e-9, "nothing is understood before anything is read");
        double profBefore = proficiency("FORGING");

        aPageAbout("Smith's notes",
            "What I have been told of the anvil, set down before I forget it. The iron is worked hot and "
            + "never cold, and the hammer falls where the eye is looking.");
        var r = actions.resolve("I study the Smith's notes.", null);
        assertNotNull(r);
        assertEquals("SUCCEEDED", r.outcome(), () -> "studying a page within reach must succeed: " + r.perception());

        assertTrue(understanding("FORGING") > 0.05,
            () -> "a page about the anvil must prepare a Chronicle for forging, got " + understanding("FORGING"));
        assertEquals(profBefore, proficiency("FORGING"), 1e-9,
            "and must move no proficiency whatever -- mastery requires relevant practice (#954)");
        // READING PRACTISES READING, AND NOT ITS SUBJECT. I first asserted that a reading awards no
        // practice event at all, and it failed: activity_impact has mapped READ to LORE with a KNOWLEDGE
        // domain all along, which is right and is not this change. An hour with a page is an hour of
        // reading, and a Chronicle gets better at reading. What it must NOT be is an hour of forging.
        List<String> practised = jdbc.queryForList(
            "SELECT skill_key FROM chronicle_skill_practice_event WHERE chronicle_id=? AND action_id=? ORDER BY 1",
            String.class, me, r.actionId());
        assertTrue(!practised.contains("FORGING"),
            () -> "reading about the anvil must not practise forging -- that is the whole of #954's "
                + "\"mastery requires relevant practice\": " + practised);
        assertEquals(List.of("LORE"), practised,
            "and what it does practise is the reading itself, which activity_impact has always said");

        // And the Chronicle is told, in words, with no number in them.
        assertTrue(r.perception().chars().anyMatch(Character::isLetter));
        assertTrue(auditor.inspect().consistent(), () -> "world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    /**
     * AND THE PREPARED HAND LEARNS MORE FROM THE SAME HOUR. This is the measurement the ticket asks for,
     * taken through {@code practise} itself rather than through the arithmetic.
     *
     * <p>Two Chronicles are not available to this suite — it shares one world — so the comparison is made
     * on one, by taking the same act twice from the same proficiency: once cold, once prepared. The second
     * reading is of a different page, because the saturation term would otherwise be the explanation.
     */
    @Test
    void anHourAtTheWorkTeachesMoreToAHeadThatPreparedForIt() {
        awake();
        Instant now = ticks.current().simulatedAt();
        // Cold: what one act of weaving teaches a Chronicle who has read nothing.
        jdbc.update("DELETE FROM chronicle_study_preparation WHERE chronicle_id=?", me);
        jdbc.update("DELETE FROM chronicle_skill_practice WHERE chronicle_id=? AND skill_key='WEAVING'", me);
        var cold = skills.practise(me, UUID.randomUUID(), "WEAVING", 60, 0.5, null, now);
        assertNotNull(cold, "weaving must be a catalogued skill that can be practised");
        double coldGain = cold.after() - cold.before();
        assertTrue(coldGain > 0, () -> "an hour of weaving must teach something: " + coldGain);

        // Prepared: the same act from the same standing start, after a reading.
        jdbc.update("DELETE FROM chronicle_skill_practice WHERE chronicle_id=? AND skill_key='WEAVING'", me);
        var sat = skills.studied(me, "WEAVING", "STUDY", now);
        assertNotNull(sat, "studying a catalogued skill must record something");
        assertTrue(sat.after() > sat.before(), "and must leave more understood than before");
        var warm = skills.practise(me, UUID.randomUUID(), "WEAVING", 60, 0.5, null, now);
        assertNotNull(warm);
        double warmGain = warm.after() - warm.before();

        assertTrue(warmGain > coldGain,
            () -> "the same hour must teach more to a Chronicle who prepared for it (prepared=" + warmGain
                + ", cold=" + coldGain + ") -- #954's 'study can improve preparation and learning'");
        // Bounded, without naming the bound: StudyPreparation.HELPS_AT_MOST is package-private and the
        // exact figure is held by WhatIsUnderstoodBeforeTheHandsKnowItTest, which lives beside it. Widening
        // a constant's visibility so a second test can restate it is how two readers of one number start.
        assertTrue(warmGain < coldGain * 2.0,
            () -> "the help must be bounded, not transformative: " + warmGain + " against a cold " + coldGain);
    }

    /**
     * AND THE PREPARATION IS SPENT ON THE WORK IT PREPARED FOR. One reading cannot make a whole week of
     * work cheaper to learn from: a Chronicle is ready for the first act and ordinary by the last.
     */
    @Test
    void whatWasPreparedIsSpentByDoingTheWork() {
        awake();
        Instant now = ticks.current().simulatedAt();
        jdbc.update("DELETE FROM chronicle_study_preparation WHERE chronicle_id=?", me);
        jdbc.update("DELETE FROM chronicle_skill_practice WHERE chronicle_id=? AND skill_key='CARVING'", me);
        skills.studied(me, "CARVING", "STUDY", now);
        double held = understanding("CARVING");
        assertTrue(held > 0, "something must be understood before it can be spent");

        skills.practise(me, UUID.randomUUID(), "CARVING", 60, 0.5, null, now);
        double afterOne = understanding("CARVING");
        assertTrue(afterOne < held,
            () -> "the act must spend some of what was understood (was " + held + ", now " + afterOne + ")");

        for (int act = 0; act < 15; act++)
            skills.practise(me, UUID.randomUUID(), "CARVING", 60, 0.5, null, now);
        assertTrue(skills.preparednessFor(me, "CARVING", 0.0) < 1.02,
            () -> "and a week of it leaves the reading spent: " + understanding("CARVING"));
    }

    /** A page about nothing the game can do prepares nothing, and must not fault on the way past. */
    @Test
    void aPageAboutNothingInParticularPreparesNothing() {
        awake();
        jdbc.update("DELETE FROM chronicle_study_preparation WHERE chronicle_id=?", me);
        aPageAbout("Day book",
            "Cold again. The wind came round in the night and I slept badly. Nothing to set down.");
        var r = actions.resolve("I read the Day book.", null);
        assertNotNull(r);
        assertEquals("SUCCEEDED", r.outcome(), () -> "reading an ordinary page still works: " + r.perception());
        assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM chronicle_study_preparation WHERE chronicle_id=?", Integer.class, me).intValue(),
            "writing about the weather prepares a Chronicle for no discipline at all");
        assertNull(skills.subjectOf("Cold again. The wind came round in the night."),
            "and the subject reader must say so rather than guess");
    }

    /**
     * THE SUBJECT IS DECIDED BY WHAT THE WRITING SAYS, longest phrase first.
     *
     * <p>{@code the bow drill} must beat {@code the bow} — the same rule V318 settled for process keywords,
     * and the reason V514 carries a guard refusing any shorter subject a longer one would shadow. Read from
     * the live catalogue, so this cannot drift from the rows that ship.
     */
    @Test
    void theLongerSubjectWinsAndTheCatalogueIsHeldToIt() {
        awake();
        assertEquals("FORGING", skills.subjectOf("a few notes on the anvil and what it is for"));
        assertEquals("FISHING", skills.subjectOf("The ways of fish in the slack water below the bar."));

        // A PAGE THAT MENTIONS TWO THINGS IS ABOUT THE MORE PARTICULAR ONE. This is where the ordering
        // actually decides the answer, and it is the ordinary shape of a journal: a day's notes touch
        // several subjects. The longest phrase is the most specific claim the writing makes, so it wins --
        // the rule V318 settled for process keywords. (The shadowing case, a phrase held INSIDE a longer
        // one naming a different discipline, cannot arise: V514 guard (d) refuses it outright, which is
        // why this and not that is the test that holds the ordering to account.)
        String bothOnOnePage = "A long day. Some felling in the morning, and I have written down what I "
            + "was told about the spear in the hand.";
        assertEquals("SPEAR_COMBAT", skills.subjectOf(bothOnOnePage),
            "the longer, more particular subject must win over the shorter one on the same page");

        // Every phrase that ships must reach the discipline it names. The catalogue keeps its word, or it
        // is a catalogue of claims -- the audit this project runs on every matcher it has.
        List<String> unreachable = jdbc.query(
            "SELECT phrase, skill_key FROM study_subject ORDER BY phrase",
            rs -> {
                List<String> bad = new java.util.ArrayList<>();
                while (rs.next()) {
                    String said = skills.subjectOf("some notes about " + rs.getString(1) + " written down");
                    if (!rs.getString(2).equals(said))
                        bad.add(rs.getString(1) + " -> " + rs.getString(2) + " but reached " + said);
                }
                return bad;
            });
        assertTrue(unreachable.isEmpty(), () -> "subjects that cannot reach their own discipline: " + unreachable);
    }

    /**
     * AND WORKING BESIDE PEOPLE WHO DO THE WORK IS INSTRUCTION.
     *
     * <p>The reedkin's declared {@code made_goods} are reed mats, fibre cordage, woven baskets and fish
     * traps. V514 says what that lets them teach, and it is read from their species rather than written
     * into Java, so a people added later teaches what their own goods say they know.
     */
    @Test
    void aPeopleCanTeachWhatTheyThemselvesMake() {
        awake();
        List<String> taught = jdbc.queryForList(
            "SELECT skill_key FROM community_instruction WHERE species_key='reedkin' ORDER BY 1", String.class);
        assertTrue(taught.contains("WEAVING"),
            () -> "a people whose goods are mats, cordage and baskets must be able to teach weaving: " + taught);
        assertTrue(taught.contains("FISHING"),
            () -> "and the fish trap is the fourth of those goods: " + taught);

        // Every discipline any people teaches must be one a Chronicle could then go and practise.
        List<String> dead = jdbc.queryForList(
            "SELECT i.species_key || ' -> ' || i.skill_key FROM community_instruction i " +
            " WHERE NOT EXISTS (SELECT 1 FROM skill_aptitude_support s WHERE s.skill_key = i.skill_key) " +
            " ORDER BY 1", String.class);
        assertTrue(dead.isEmpty(), () -> "peoples set to teach a skill nothing supports: " + dead);

        // And only peoples a Chronicle can actually work for, since working for them is how it is reached.
        List<String> unreachable = jdbc.queryForList(
            "SELECT DISTINCT i.species_key FROM community_instruction i " +
            "  JOIN cognition_profile c ON c.species_key = i.species_key " +
            " WHERE NOT c.working_relationship_eligible ORDER BY 1", String.class);
        assertTrue(unreachable.isEmpty(), () -> "a Chronicle cannot work for these, so they teach nothing: " + unreachable);
    }

    /**
     * AND INSTRUCTION GOES TO WHAT THEY HAVE MOST TO GIVE, which is the discipline this Chronicle
     * understands least of what these people know.
     */
    @Test
    void anHourAtTheirElbowGoesToWhatIsLeastUnderstood() {
        awake();
        UUID world = jdbc.queryForObject("SELECT world_id FROM world_genesis ORDER BY generated_at DESC LIMIT 1", UUID.class);
        UUID home = jdbc.queryForObject(
            "SELECT id FROM world_chunk WHERE biome='WETLAND' ORDER BY grid_y, grid_x LIMIT 1", UUID.class);
        Instant now = ticks.current().simulatedAt();
        UUID them = jdbc.queryForObject(
            "INSERT INTO native_community (world_id, species_key, name, home_chunk_id, governance, " +
            "    base_trade_policy, trade_policy, base_security_posture, security_posture, staple_item_key, " +
            "    founded_at, last_simulated_at) " +
            "VALUES (?, 'reedkin', 'Test reedkin isle', ?, 'ELDERS', 'OPEN', 'OPEN', 'WARY', 'WARY', " +
            "        'reed_mat', ?, ?) RETURNING id",
            UUID.class, world, home, java.sql.Timestamp.from(now), java.sql.Timestamp.from(now));
        assertNotNull(them);

        jdbc.update("DELETE FROM chronicle_study_preparation WHERE chronicle_id=?", me);
        String first = skills.whatTheyCanTeach(me, them);
        assertNotNull(first, "a reedkin isle must have something to teach");

        // Having been shown that one, the next hour goes somewhere else: they teach what you lack.
        skills.studied(me, first, "INSTRUCTION", now);
        String second = skills.whatTheyCanTeach(me, them);
        assertNotNull(second);
        assertTrue(!first.equals(second),
            () -> "an hour with people who know three crafts must not keep teaching the same one ("
                + first + " then " + second + ")");

        jdbc.update("DELETE FROM native_community WHERE id=?", them);
    }
}
