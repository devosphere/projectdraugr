package com.devosphere.draugr.fixtures;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * #1116 — WHERE FIXTURE DATA MAY BE SEEDED.
 *
 * <p>The requirement that matters is negative: production stays clean. A negative requirement is only worth
 * what its failures are worth, so each test below is a way the switch could be wrong, and every one of them
 * must stop the application rather than quietly skip.
 *
 * <p>No Spring and no database here on purpose — the guard is a pure static, so these rules are provable in
 * the no-database lane and on a machine where Testcontainers cannot reach Docker.
 */
class FixtureGuardTest {

    private static final String ORDINARY_URL = "jdbc:postgresql://localhost:5432/draugr";

    @Test
    @DisplayName("development and staging are the places fixture data belongs")
    void theTwoSeedableEnvironmentsAreAllowed() {
        assertDoesNotThrow(() -> FixtureGuard.refuseUnlessSeedable("development", ORDINARY_URL));
        assertDoesNotThrow(() -> FixtureGuard.refuseUnlessSeedable("staging", ORDINARY_URL));
    }

    @Test
    @DisplayName("naming production refuses, and says which switch to turn off")
    void productionIsRefusedByName() {
        IllegalStateException refused = assertThrows(IllegalStateException.class,
            () -> FixtureGuard.refuseUnlessSeedable("production", ORDINARY_URL));
        assertTrue(refused.getMessage().contains("draugr.fixtures.enabled"),
            "the refusal must name the switch, or whoever reads the log cannot act on it: " + refused.getMessage());
        assertTrue(refused.getMessage().contains("production"),
            "and it must say where it refused: " + refused.getMessage());
    }

    @Test
    @DisplayName("an environment that does not name itself is refused, not assumed safe")
    void silenceIsNotConsent() {
        // THE POINT OF THE WHOLE GUARD. Not being called production is not the same as being development.
        for (String unnamed : new String[]{null, "", "   "}) {
            IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> FixtureGuard.refuseUnlessSeedable(unnamed, ORDINARY_URL),
                "an unnamed environment must be refused, and '" + unnamed + "' was not");
            assertTrue(refused.getMessage().contains("names no environment"), refused.getMessage());
        }
    }

    @Test
    @DisplayName("an unknown environment is refused too, because the list is closed")
    void anythingNotOnTheListIsRefused() {
        for (String other : new String[]{"prod", "live", "qa", "sandbox", "preview", "test"}) {
            assertThrows(IllegalStateException.class,
                () -> FixtureGuard.refuseUnlessSeedable(other, ORDINARY_URL),
                "'" + other + "' is not on the seedable list and must be refused");
        }
    }

    @Test
    @DisplayName("a production datasource beats a development label")
    void theUrlWinsOverTheLabel() {
        // No branch on this repository is protected, so a commit enabling fixtures can reach production with
        // its environment string still saying 'development'. The URL is where the writes actually land.
        for (String productionish : new String[]{
                "jdbc:postgresql://db.prod.internal:5432/draugr",
                "jdbc:postgresql://localhost:5432/draugr_prod",
                "jdbc:postgresql://production-db:5432/draugr",
                "jdbc:postgresql://live-db:5432/draugr"}) {
            IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> FixtureGuard.refuseUnlessSeedable("development", productionish),
                "a development label over '" + productionish + "' must still be refused");
            assertTrue(refused.getMessage().contains("the URL wins"), refused.getMessage());
        }
    }

    @Test
    @DisplayName("a word that merely contains the letters is not production")
    void theUrlCheckIsBoundedAndDoesNotCryWolf() {
        // A guard that refuses ordinary databases gets turned off, and then it guards nothing.
        assertDoesNotThrow(() -> FixtureGuard.refuseUnlessSeedable(
            "development", "jdbc:postgresql://localhost:5432/reproduction_fixtures"));
        assertDoesNotThrow(() -> FixtureGuard.refuseUnlessSeedable(
            "development", "jdbc:postgresql://localhost:5432/prodigy"));
    }

    @Test
    @DisplayName("case and surrounding space do not decide where data lands")
    void theEnvironmentNameIsReadLeniently() {
        assertDoesNotThrow(() -> FixtureGuard.refuseUnlessSeedable("  Development ", ORDINARY_URL));
        assertDoesNotThrow(() -> FixtureGuard.refuseUnlessSeedable("STAGING", ORDINARY_URL));
        assertThrows(IllegalStateException.class,
            () -> FixtureGuard.refuseUnlessSeedable("  PRODUCTION  ", ORDINARY_URL));
    }

    @Test
    @DisplayName("the seedable list is exactly development and staging")
    void theListItselfIsTheGuard() {
        // Stated as an assertion so that widening it is a visible, deliberate edit to a test rather than a
        // one-word change nobody reviews.
        assertEquals(java.util.Set.of("development", "staging"), FixtureGuard.SEEDABLE);
        assertFalse(FixtureGuard.SEEDABLE.contains("production"));
    }
}
