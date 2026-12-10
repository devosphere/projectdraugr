package com.devosphere.draugr.testsupport;

import org.junit.jupiter.api.Assumptions;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * #1051 — ONE PostgreSQL for the whole JVM, and one migrated database every test class copies.
 *
 * <p>Each of the 502 database-backed test classes used to declare its own container, start it, migrate 514
 * files into it from empty, and stop it. Per class that is roughly three seconds of container and seventeen
 * of migration before anything is asserted; across the ~120 classes in a CI shard it is most of the shard.
 *
 * <p>Here the container starts once and the migration runs once. A class asks for a database and gets a COPY
 * of the migrated one, which Postgres makes by cloning files — measured at well under a second against the
 * seventeen a migration costs. See {@link TemplateDatabase} for the mechanism and the figures.
 *
 * <h2>What has NOT changed</h2>
 *
 * <p>Every test class still gets its own private database that nothing else writes to. That is the whole
 * reason this slice was taken first: it is a pure saving, with the isolation guarantee untouched. Sharing one
 * database between classes would be faster still and would let them see each other's rows, which this project
 * has been bitten by before — see the order-dependence notes on the shared-world tests.
 *
 * <h2>Stopping</h2>
 *
 * <p>Nothing stops the container. It is one process for the JVM and Testcontainers' own reaper removes it when
 * the JVM exits; a class that stopped it would pull the floor out from under every class that ran after it.
 */
public final class DraugrDatabase {

    private static final PostgreSQLContainer<?> CONTAINER = new PostgreSQLContainer<>("postgres:16-alpine");
    private static TemplateDatabase template;

    private DraugrDatabase() { }

    /**
     * Start the shared container and build the template, once. Idempotent: every class calls it, and all but
     * the first return immediately.
     *
     * <p>Skips the calling class when Docker is not reachable, exactly as the per-class fixtures did.
     */
    public static synchronized void start() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(),
            "Docker is required for this integration test");
        System.setProperty("java.awt.headless", "true");
        if (!CONTAINER.isRunning()) CONTAINER.start();
        if (template == null) {
            template = new TemplateDatabase(CONTAINER.getJdbcUrl(), CONTAINER.getUsername(), CONTAINER.getPassword());
            template.buildOnce();
        }
    }

    /**
     * A fresh copy of the migrated database for a test that drives JDBC itself rather than through Spring.
     *
     * <p>It is already migrated, so a caller must NOT run Flyway over it again: there is nothing left to
     * apply, and running the chain is the seventeen seconds this class exists to avoid.
     */
    public static synchronized String freshUrl() {
        start();
        return template.freshDatabase();
    }

    public static String user() { return CONTAINER.getUsername(); }

    public static String password() { return CONTAINER.getPassword(); }

    /**
     * Point one test class's Spring context at its own fresh copy of the migrated database.
     *
     * <p>The URL is taken ONCE and then handed out as a constant. Spring may ask a {@code DynamicPropertySource}
     * supplier for its value more than once, and creating a database per ask would make a new database on each
     * one — leaving the context pointed at a different database from the one it migrated.
     */
    public static synchronized void register(DynamicPropertyRegistry registry) {
        start();
        final String url = template.freshDatabase();
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", CONTAINER::getUsername);
        registry.add("spring.datasource.password", CONTAINER::getPassword);
    }
}
