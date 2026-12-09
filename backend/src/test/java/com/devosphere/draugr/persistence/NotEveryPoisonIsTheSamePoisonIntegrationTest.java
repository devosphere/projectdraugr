package com.devosphere.draugr.persistence;

import com.devosphere.draugr.audit.PersistentStateAuditor;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.chronicle.ToxinService;
import com.devosphere.draugr.item.PhysicalItemService;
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

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #952 — substance-specific poison susceptibility, against a real database.
 *
 * <p>The unit test holds the arithmetic; this holds the wiring, which is where the old defect actually
 * lived: five poisonous things in the catalogue all reached one flat {@code applyFoodborneIllness}. Here a
 * death cap and a fly agaric are eaten by the same body and the world has to tell them apart.
 *
 * <p>Skips gracefully without Docker.
 */
@SpringBootTest
class NotEveryPoisonIsTheSamePoisonIntegrationTest {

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
    @Autowired PhysicalItemService items;
    @Autowired ToxinService toxins;
    @Autowired PersistentStateAuditor auditor;
    @Autowired JdbcTemplate jdbc;

    /**
     * THE one living Chronicle. There is only ever one, so every comparison below is the same body across
     * time rather than two bodies side by side — which is the honest shape anyway: a tolerance belongs to a
     * body that has lived through something.
     */
    private UUID aLivingBody() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        return chronicles.awaken().id();
    }

    /** Forget everything this body has met, so a test owns what it measures. */
    private void neverMetAnything(UUID chronicle) {
        jdbc.update("DELETE FROM chronicle_toxin_exposure WHERE chronicle_id=?", chronicle);
        wellAgain(chronicle);
    }

    private int illness(UUID chronicle) {
        Integer n = jdbc.queryForObject("SELECT illness_severity FROM chronicle_physiology WHERE chronicle_id=?", Integer.class, chronicle);
        return n == null ? 0 : n;
    }

    private void wellAgain(UUID chronicle) {
        jdbc.update("UPDATE chronicle_physiology SET illness_severity=0, stress_level=0 WHERE chronicle_id=?", chronicle);
    }

    private double tolerance(UUID chronicle, String toxin) {
        Double d = jdbc.queryForObject("SELECT tolerance FROM chronicle_toxin_exposure WHERE chronicle_id=? AND toxin_key=?",
            Double.class, chronicle, toxin);
        return d == null ? 0 : d;
    }

    private double harm(UUID chronicle, String toxin) {
        Double d = jdbc.queryForObject("SELECT lasting_harm FROM chronicle_toxin_exposure WHERE chronicle_id=? AND toxin_key=?",
            Double.class, chronicle, toxin);
        return d == null ? 0 : d;
    }

    /**
     * THE HEADLINE. The two mushrooms that were one boolean now land differently — on the same body, with
     * nothing between them but which mushroom it was.
     */
    @Test
    void theDeathCapAndTheFlyAgaricAreNoLongerTheSameEvent() {
        Instant now = Instant.parse("2026-06-15T12:00:00Z");
        UUID body = aLivingBody();

        neverMetAnything(body);
        assertNotNull(toxins.met(body, "AMATOXIN", null, now));
        int deathCap = illness(body);

        neverMetAnything(body);
        assertNotNull(toxins.met(body, "MUSCIMOL", null, now));
        int flyAgaric = illness(body);

        assertTrue(deathCap > flyAgaric,
            "the death cap was no worse than the fly agaric: " + deathCap + " vs " + flyAgaric);
        assertTrue(auditor.inspect().consistent(), () -> "the world stopped balancing: " + auditor.inspect().violations());
    }

    /** The ticket's own rule, end to end: repetition must not universally grant resistance. */
    @Test
    void eatingADeathCapTwiceIsWorseRatherThanEasier() {
        Instant first = Instant.parse("2026-06-15T12:00:00Z");
        UUID body = aLivingBody();
        neverMetAnything(body);

        toxins.met(body, "AMATOXIN", null, first);
        int firstDose = illness(body);
        double harmAfterOne = harm(body, "AMATOXIN");
        wellAgain(body);

        // A year later, long past anything still in the blood.
        toxins.met(body, "AMATOXIN", null, first.plus(Duration.ofDays(365)));
        int secondDose = illness(body);

        assertEquals(0.0, tolerance(body, "AMATOXIN"), 1e-9, "a body learned to take amatoxin");
        assertEquals(firstDose, secondDose, "the second death cap landed more softly than the first");
        assertTrue(harm(body, "AMATOXIN") > harmAfterOne, "the second one left nothing extra behind");
        assertEquals(2, (int) jdbc.queryForObject(
            "SELECT times_met FROM chronicle_toxin_exposure WHERE chronicle_id=? AND toxin_key='AMATOXIN'",
            Integer.class, body));
    }

    /** And the one substance that does allow it, allows it — otherwise the column would be decoration. */
    @Test
    void aBodyThatHasHadFlyAgaricTakesItBetter() {
        Instant first = Instant.parse("2026-06-15T12:00:00Z");
        UUID body = aLivingBody();
        neverMetAnything(body);

        toxins.met(body, "MUSCIMOL", null, first);
        int firstDose = illness(body);
        wellAgain(body);

        toxins.met(body, "MUSCIMOL", null, first.plus(Duration.ofDays(30)));
        int secondDose = illness(body);

        assertTrue(tolerance(body, "MUSCIMOL") > 0, "fly agaric taught the body nothing");
        assertTrue(secondDose < firstDose,
            "the second fly agaric was no easier: " + secondDose + " vs " + firstDose);
        assertTrue(secondDose > 0, "a poison was learned away entirely");
        assertEquals(0.0, harm(body, "MUSCIMOL"), 1e-9, "a survivable poison left permanent harm");
    }

    /**
     * A second dose arriving while the first still holds is the cumulative case the ticket asks for.
     *
     * <p>SAMANDARIN is the right substance to ask with: it never builds tolerance, so a clean dose is the
     * same size whatever this body has met before, and the ONLY thing that can differ between the two
     * measurements below is whether the previous dose had finished.
     */
    @Test
    void aSecondDoseOnTopOfAnUnfinishedOneCostsMore() {
        Instant first = Instant.parse("2026-06-15T12:00:00Z");
        UUID body = aLivingBody();
        neverMetAnything(body);

        toxins.met(body, "SAMANDARIN", null, first);
        int onItsOwn = illness(body);
        wellAgain(body);

        // Six hours later: samandarin clears after thirty-six, so the first is still working.
        ToxinService.Meeting second = toxins.met(body, "SAMANDARIN", null, first.plus(Duration.ofHours(6)));
        assertNotNull(second);
        assertTrue(second.stillCarryingTheLast(), "the first dose was treated as finished after six hours");
        assertTrue(illness(body) > onItsOwn,
            "a dose on top of an unfinished one cost no more: " + illness(body) + " vs " + onItsOwn);
    }

    /** Every poisonous thing in the catalogue names a substance, so no caller has to invent one. */
    @Test
    void everyPoisonousThingSaysWhatIsInIt() {
        aLivingBody();
        Integer floraGaps = jdbc.queryForObject(
            "SELECT count(*) FROM flora_definition WHERE is_poisonous AND toxin_key IS NULL", Integer.class);
        Integer faunaGaps = jdbc.queryForObject(
            "SELECT count(*) FROM wildlife_species WHERE toxic AND toxin_key IS NULL", Integer.class);
        assertEquals(0, floraGaps);
        assertEquals(0, faunaGaps);

        // And the reader the eating path actually uses answers for the real items, not just the flora rows.
        List<String> poisonousFoods = jdbc.queryForList(
            "SELECT DISTINCT d.item_key FROM flora_drop d JOIN flora_definition fd ON fd.flora_key=d.flora_key "
          + "WHERE fd.is_poisonous", String.class);
        assertFalse(poisonousFoods.isEmpty(), "nothing poisonous is reachable as an item at all");
        for (String item : poisonousFoods) {
            assertTrue(items.isPoisonousForage(item), item + " is not treated as poisonous when eaten");
            assertNotNull(items.toxinOfForage(item), item + " poisons without naming a substance");
        }
    }

    /** Both hidden numbers are accounted for, so neither can move without the ledger saying why. */
    @Test
    void theLedgerSaysWhyEitherNumberMoved() {
        Instant now = Instant.parse("2026-06-15T12:00:00Z");
        UUID body = aLivingBody();
        neverMetAnything(body);

        toxins.met(body, "MUSCIMOL", null, now);

        Integer recorded = jdbc.queryForObject(
            "SELECT count(*) FROM chronicle_metric_change WHERE chronicle_id=? AND metric_key='TOXIN_TOLERANCE'",
            Integer.class, body);
        assertTrue(recorded > 0, "tolerance moved with nothing recorded about why");

        // And the metrics stay out of the Body HUD, which is what #952 asks for.
        Integer shown = jdbc.queryForObject(
            "SELECT count(*) FROM metric_subject WHERE source_table='chronicle_toxin_exposure' AND NOT hidden",
            Integer.class);
        assertEquals(0, shown, "a poison-exposure number is on show in the Body HUD");
    }

    /** The item a Chronicle would actually pick up resolves to the substance, not just to "poisonous". */
    @Test
    void theMushroomItselfNamesWhatIsInIt() {
        Instant now = Instant.parse("2026-06-15T12:00:00Z");
        UUID body = aLivingBody();
        neverMetAnything(body);

        String item = jdbc.queryForObject(
            "SELECT d.item_key FROM flora_drop d JOIN flora_definition fd ON fd.flora_key=d.flora_key "
          + "WHERE fd.flora_key='death_cap' LIMIT 1", String.class);
        assertNotNull(item, "the death cap drops nothing a Chronicle could eat");
        assertEquals("AMATOXIN", items.toxinOfForage(item));

        toxins.met(body, items.toxinOfForage(item), null, now);
        assertTrue(illness(body) > 0);
        assertTrue(harm(body, "AMATOXIN") > 0, "amatoxin left nothing behind");
        assertTrue(auditor.inspect().consistent(), () -> auditor.inspect().violations().toString());
    }
}
