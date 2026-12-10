package com.devosphere.draugr.persistence;

import com.devosphere.draugr.chronicle.Exertion;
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

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #987 requirement 3 onward — NO ACT MAY COST MORE THAN A NIGHT OF ORDINARY SLEEP CAN REPAY.
 *
 * <p>The whole of #987 is one sustainability property, and until the sweep it was asserted only of the
 * TIERS — {@code SleepSustainsTheDayTest} — and never of the CARDS. That is how a card at six times the next
 * cost in the game survived V509's general fix: a tier that is affordable per hour says nothing about a card
 * that runs for six of them.
 *
 * <p>{@code WORK_FOR_PEOPLE} was authored at 12/360 min in V353, when the charge was flat and a duration was
 * therefore free. Under V509's rate it cost <b>72 energy</b> against the 12 of the next dearest act, took a
 * body from 100 to 28 — past {@code SPENT_BELOW} into the Exhausted band — and could not be undone by any
 * full night of unsheltered sleep. V516 moved it to the top of the MODERATE band, 42 energy.
 *
 * <p>V516 carries this same guard, and it fires on every fresh database. This test is here because the
 * migration cannot see a card a LATER migration adds, and the catalogue is authored in SQL: the next card
 * with a long duration should be caught by the suite on the run that introduces it, not by a player.
 *
 * <p>Asked of the real catalogue through {@link Exertion}'s own arithmetic rather than a copy of it, so a
 * change to the tier rates moves this test with them.
 */
@SpringBootTest
class NoActCostsMoreThanANightCanRepayIntegrationTest {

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

    @Autowired JdbcTemplate jdbc;

    /**
     * SIX HOURS OF ORDINARY, UNSHELTERED SLEEP, which is the figure that matters: a Chronicle who cannot yet
     * build a bed is exactly the one #987 is about. Read from {@link Exertion} so the two cannot drift.
     */
    private static double whatANightRepays() {
        return 6 * Exertion.ORDINARY_SLEEP_PER_HOUR;
    }

    @Test
    void noSingleActCostsMoreEnergyThanANightOfOrdinarySleepReturns() {
        List<String> ruinous = new ArrayList<>();
        jdbc.query("SELECT intent_key, labor_energy, duration_minutes FROM activity_impact "
                 + " WHERE duration_minutes IS NOT NULL", rs -> {
            double costs = Exertion.costOf(rs.getInt("labor_energy"), rs.getInt("duration_minutes"));
            if (costs > whatANightRepays())
                ruinous.add(rs.getString("intent_key") + " (" + Math.round(costs) + ")");
        });
        assertTrue(ruinous.isEmpty(),
            () -> "no act may cost more energy than a night of ordinary sleep repays ("
                + whatANightRepays() + "), but these do: " + ruinous
                + " — a body that cannot sleep off one action is the compounding deterioration #987 reports");
    }

    /**
     * AND THE WORST CARD IS STILL WORTH DOING. A sweep that answered the first test by flattening every
     * duration to nothing would satisfy it and ruin the game, so the band has a floor as well as a ceiling:
     * the hardest thing a Chronicle can do must still be a real day's work.
     */
    @Test
    void andTheHardestWorkInTheGameIsStillWorthDoing() {
        Double worst = jdbc.queryForObject(
            "SELECT max(CASE WHEN labor_energy <= 0 THEN 0 WHEN labor_energy <= 2 THEN 2 " +
            "            WHEN labor_energy <= 5 THEN 4 WHEN labor_energy <= 8 THEN 7 ELSE 12 END " +
            "          * duration_minutes / 60.0) FROM activity_impact WHERE duration_minutes IS NOT NULL",
            Double.class);
        assertTrue(worst != null && worst > whatANightRepays() / 3,
            () -> "the hardest act in the game must still be a real day of work, not flattened to nothing: "
                + worst + " against the " + whatANightRepays() + " a night repays");
    }
}
