package com.devosphere.draugr.fixtures;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * WHERE FIXTURE DATA MAY BE SEEDED, AND NOWHERE ELSE (#1116).
 *
 * <p>The requirement is one sentence: test data is welcome in development and staging, and production is the
 * one place that stays clean. The difficulty is that "stays clean" has to survive being wrong — no branch on
 * this repository is protected, so nothing stops a commit that enables fixtures from reaching
 * {@code production}, and a switch that quietly does nothing when misconfigured is indistinguishable from a
 * switch that quietly does the wrong thing. "It was off, we think" is not evidence.
 *
 * <p>So this guard FAILS CLOSED and FAILS LOUD, in both directions:
 *
 * <ul>
 *   <li>Seeding happens only in an environment that <b>names itself</b> as one of {@link #SEEDABLE}. An
 *       unnamed environment is refused — absence of the word "production" is not a claim to be development.</li>
 *   <li>Naming {@code production} is refused outright.</li>
 *   <li>A datasource that looks like production is refused <b>even when the environment claims otherwise</b>,
 *       because the environment name is a label someone typed and the URL is where the writes actually land.
 *       This is the case the missing branch protection makes real.</li>
 * </ul>
 *
 * <p>Refusal is an exception, not a skip: the application does not start. A pure static with no Spring and no
 * database behind it, so every one of these rules is provable in the no-database lane.
 */
public final class FixtureGuard {

    /** The only environments that may hold seeded test data. Deliberately a closed set, not a denylist. */
    public static final Set<String> SEEDABLE = Set.of("development", "staging");

    /**
     * A datasource that names production. Bounded so an ordinary word merely containing the letters cannot
     * trip it: {@code reproduction_test} is not production, {@code draugr_prod} and {@code prod-db} are.
     */
    private static final Pattern LOOKS_LIKE_PRODUCTION =
        Pattern.compile("(^|[^a-z])(prod|production|live)([^a-z]|$)");

    private FixtureGuard() { }

    /**
     * Refuses unless this is a place fixture data belongs.
     *
     * @param environment the value of {@code draugr.fixtures.environment}; may be null or blank
     * @param datasourceUrl the JDBC URL the application will write to; may be null or blank
     * @throws IllegalStateException naming the switch and the reason, when seeding must not happen here
     */
    public static void refuseUnlessSeedable(String environment, String datasourceUrl) {
        String named = environment == null ? "" : environment.trim().toLowerCase(Locale.ROOT);
        if (named.isEmpty()) {
            throw new IllegalStateException(
                "draugr.fixtures.enabled is on but draugr.fixtures.environment names no environment. "
                + "Fixture data is seeded only in " + sorted() + ", and an environment that does not name "
                + "itself is not one of them. Name it, or turn draugr.fixtures.enabled off.");
        }
        if (!SEEDABLE.contains(named)) {
            throw new IllegalStateException(
                "draugr.fixtures.enabled is on in environment '" + named + "', which is not a place fixture "
                + "data belongs. Seeding is permitted only in " + sorted() + ". Turn "
                + "draugr.fixtures.enabled off here.");
        }
        String url = datasourceUrl == null ? "" : datasourceUrl.toLowerCase(Locale.ROOT);
        if (LOOKS_LIKE_PRODUCTION.matcher(url).find()) {
            throw new IllegalStateException(
                "draugr.fixtures.enabled is on and the environment claims to be '" + named + "', but the "
                + "datasource looks like production. The environment name is a label; the URL is where the "
                + "writes land, so the URL wins. Refusing to seed.");
        }
    }

    private static String sorted() {
        return SEEDABLE.stream().sorted().reduce((a, b) -> a + " and " + b).orElse("");
    }
}
