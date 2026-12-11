package com.devosphere.draugr.fixtures;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration for seeded fixture data (#1116). <b>The master defaults OFF</b>, following the same shape as
 * the AI switch: an environment opts in deliberately, and a fresh checkout behaves exactly as it did before.
 *
 * <p>Two values rather than one, and both are required, because the question "may I seed here?" cannot be
 * answered by a single boolean. A boolean that is accidentally true has to be caught by something, and the
 * only honest something is the environment saying which place this is — see {@link FixtureGuard}.
 */
@ConfigurationProperties(prefix = "draugr.fixtures")
public class FixtureProperties {

    /** MASTER switch, default OFF. On, and in a named seedable environment, fixture data is seeded at startup. */
    private boolean enabled = false;

    /**
     * Which place this is: {@code development} or {@code staging}. Blank by default, and blank is a refusal
     * rather than a default — an environment that does not name itself does not get seeded.
     */
    private String environment = "";

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getEnvironment() { return environment; }
    public void setEnvironment(String environment) { this.environment = environment; }
}
