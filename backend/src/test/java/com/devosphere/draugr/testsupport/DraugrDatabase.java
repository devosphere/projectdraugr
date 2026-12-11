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

    /**
     * A POSTGRES THAT IS ALREADY RUNNING, named by DRAUGR_TEST_PG_URL, is used instead of a container.
     *
     * <p>Testcontainers cannot reach the Docker daemon on some developer machines -- on this project's own
     * Windows checkout it never has -- so every one of the 502 database tests silently SKIPS there, and the
     * only way to exercise one before pushing was to push. That is how three defects in this very change
     * reached CI before anyone saw them.
     *
     * <p>Since the work above already reduced "a database for a test" to a URL and a clone, honouring a URL
     * from the environment costs nothing and makes the whole suite runnable anywhere there is a Postgres:
     *
     * <pre>
     *   docker run -d -e POSTGRES_PASSWORD=pw -p 55432:5432 postgres:16
     *   DRAUGR_TEST_PG_URL=jdbc:postgresql://localhost:55432/postgres \
     *   DRAUGR_TEST_PG_PASSWORD=pw mvn test -Dtest=SomeIntegrationTest
     * </pre>
     *
     * <p>CI sets nothing and keeps the container path, so what CI runs is unchanged.
     */
    /**
     * ONE SERVER MEANS ONE CONNECTION BUDGET, which is the bill that comes with sharing a container.
     *
     * <p>While every class had its own container it also had its own default 100 connections, and no class
     * could exhaust another's. Pooled into one server they compete: Spring caches up to 32 application
     * contexts at a time and each keeps its own connection pool open for as long as it is cached, so a shard
     * can hold dozens of live pools at once. The first CI run of this change died exactly there --
     * {@code FATAL: sorry, too many clients already} -- after the template had been built and clones were
     * being handed out, so the mechanism was right and only the budget was wrong.
     *
     * <p>Answered from both ends: a far larger ceiling here, and a small pool per context below. 32 cached
     * contexts at {@link #POOL_SIZE} apiece is well inside this, with room for the admin connections that
     * create and copy databases.
     */
    private static final PostgreSQLContainer<?> CONTAINER =
        new PostgreSQLContainer<>("postgres:16-alpine")
            .withCommand("postgres", "-c", "max_connections=500");

    /**
     * Connections per test context. A test class runs one thing at a time, so a pool of four is ample --
     * the default of ten was sized for a server, not for 32 of them sharing one database engine.
     */
    private static final int POOL_SIZE = 4;
    private static TemplateDatabase template;

    /**
     * ONE DATABASE PER TEST CLASS, NOT PER SPRING CONTEXT.
     *
     * <p>A class can build its context more than once -- {@code @DirtiesContext} exists to do exactly that --
     * and the database must survive the rebuild. {@code AHerdSurvivesARestartIntegrationTest} is built on it:
     * it writes a herd, dirties the context, and asserts in a second context that the herd, its byre and
     * every reading are still there. Handing out a fresh clone on each context would have given the second
     * context an empty database, which is how it failed in CI -- "expected 1, actual 0" on a row that had
     * just been written.
     *
     * <p>So the clone is remembered against the class that asked for it. That also restores the old shape
     * exactly: one database for the life of one test class, which is what a container-per-class gave.
     */
    private static final java.util.Map<String, String> BY_TEST_CLASS = new java.util.HashMap<>();

    private DraugrDatabase() { }

    /**
     * Start the shared container and build the template, once. Idempotent: every class calls it, and all but
     * the first return immediately.
     *
     * <p>Skips the calling class when Docker is not reachable, exactly as the per-class fixtures did.
     */
    public static synchronized void start() {
        if (template != null) return;
        System.setProperty("java.awt.headless", "true");

        String server = System.getenv("DRAUGR_TEST_PG_URL");
        if (server != null && !server.isBlank()) {
            serverUser = valueOr(System.getenv("DRAUGR_TEST_PG_USER"), "postgres");
            serverPassword = valueOr(System.getenv("DRAUGR_TEST_PG_PASSWORD"), "postgres");
        } else {
            Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(),
                "Docker is required for this integration test");
            if (!CONTAINER.isRunning()) CONTAINER.start();
            server = CONTAINER.getJdbcUrl();
            serverUser = CONTAINER.getUsername();
            serverPassword = CONTAINER.getPassword();
        }

        template = new TemplateDatabase(server, serverUser, serverPassword);
        template.buildOnce();
    }

    private static String valueOr(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    /**
     * WHERE THE SERVER IS, once {@link #start()} has settled it. Read rather than asked of the container,
     * because the container is only one of the two ways to get one.
     */
    private static String serverUser;
    private static String serverPassword;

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

    /**
     * The test class that asked for a database, read from the stack.
     *
     * <p>Taken from the stack rather than passed in, because passing it would mean every one of the 502
     * classes naming itself and getting that wrong in one of them is a silent shared database. The first
     * frame outside this class is the caller, and the caller is the {@code @DynamicPropertySource} method,
     * which is always declared on the test class itself.
     */
    private static String callingTestClass() {
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            String name = frame.getClassName();
            if (name.equals(DraugrDatabase.class.getName()) || name.startsWith("java.")
                || name.equals(Thread.class.getName())) continue;
            return name;
        }
        throw new IllegalStateException("could not tell which test class asked for a database");
    }

    public static String user() { start(); return serverUser; }

    public static String password() { start(); return serverPassword; }

    /**
     * Point one test class's Spring context at its own fresh copy of the migrated database.
     *
     * <p>The URL is taken ONCE and then handed out as a constant. Spring may ask a {@code DynamicPropertySource}
     * supplier for its value more than once, and creating a database per ask would make a new database on each
     * one — leaving the context pointed at a different database from the one it migrated.
     */
    public static synchronized void register(DynamicPropertyRegistry registry) {
        start();
        final String url = BY_TEST_CLASS.computeIfAbsent(callingTestClass(), ignored -> template.freshDatabase());
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> serverUser);
        registry.add("spring.datasource.password", () -> serverPassword);
        // See POOL_SIZE: cached contexts hold their pools open, so each must ask for little.
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> POOL_SIZE);
        // Idle connections on a context nobody is using are pure cost against the shared ceiling.
        registry.add("spring.datasource.hikari.minimum-idle", () -> 0);
        registry.add("spring.datasource.hikari.idle-timeout", () -> 10000);
    }
}
