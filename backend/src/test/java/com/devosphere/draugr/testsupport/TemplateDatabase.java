package com.devosphere.draugr.testsupport;

import org.flywaydb.core.Flyway;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * #1051 — MIGRATE ONCE, THEN COPY, instead of migrating 514 files for every test class.
 *
 * <p>Every one of the 502 database-backed test classes used to start its own PostgreSQL container and run the
 * whole migration chain into an empty database before a single assertion ran. All 502 databases end up
 * IDENTICAL, because they all apply the same files in the same order from the same empty start — so the work
 * was done 502 times to produce 502 copies of one thing.
 *
 * <p>Postgres can copy a database directly: {@code CREATE DATABASE x TEMPLATE y} clones the files on disk.
 * Measured on this project's own 514 migrations and the 161 tables they produce:
 *
 * <pre>
 *   migrating from empty  ~17 s      (Flyway, warm)
 *   cloning the template  ~0.8 s     (and that figure includes the docker exec around it)
 * </pre>
 *
 * <p>So the template is built once per JVM and every class after the first takes a copy.
 *
 * <h2>Why this slice and not a shared context</h2>
 *
 * <p>The larger cost is that each class also builds its own Spring context, and the obvious cure — one shared
 * fixture — would have every test sharing one database and seeing each other's rows. This change leaves
 * isolation exactly where it was: each class still gets a private database that nothing else writes to. It is
 * the same guarantee, reached by copying rather than by rebuilding.
 *
 * <h2>Why Flyway still runs afterwards</h2>
 *
 * <p>The clone carries {@code flyway_schema_history} with it, so the application's own Flyway starts, finds
 * every migration already applied, validates and does nothing. Flyway is deliberately NOT disabled for tests:
 * disabling it would mean the suite stops exercising the configuration the application actually boots with,
 * and a migration that breaks startup would then be found in production rather than here.
 *
 * <p>Kept free of Testcontainers on purpose, so it can be pointed at any PostgreSQL and proved without Docker
 * discovery — see {@code TemplateDatabaseTest}, which runs against a plain server when one is offered.
 */
public final class TemplateDatabase {

    /** The one migrated database every test database is copied from. */
    public static final String TEMPLATE_NAME = "draugr_template";

    private final String adminUrl;
    private final String user;
    private final String password;
    private final AtomicInteger next = new AtomicInteger();
    /**
     * A tag unique to this JVM, so two runs -- or two surefire forks against one server -- never pick the
     * same database name. Without it the counter restarts at 1 every time and the second run dies on
     * "database draugr_test_1 already exists", which is how this was found rather than guessed.
     */
    private final String tag = Long.toHexString(System.nanoTime() & 0xffffffffL);
    private volatile boolean built;

    /**
     * @param adminUrl a JDBC URL for a database that is NOT the template — CREATE DATABASE cannot run while
     *                 connected to the database being copied, and nothing may hold a connection to the
     *                 template when a copy is taken.
     */
    public TemplateDatabase(String adminUrl, String user, String password) {
        this.adminUrl = adminUrl;
        this.user = user;
        this.password = password;
    }

    /**
     * Build the template once. Idempotent and safe to call from every test class: the second and later calls
     * return immediately, which is what makes "migrate once" true across a whole shard.
     */
    public synchronized void buildOnce() {
        if (built) return;
        exec("DROP DATABASE IF EXISTS " + TEMPLATE_NAME);
        exec("CREATE DATABASE " + TEMPLATE_NAME);
        Flyway flyway = Flyway.configure()
            .dataSource(urlFor(TEMPLATE_NAME), user, password)
            .locations("classpath:db/migration")
            .outOfOrder(true)          // matches application.yml; see the comment there for why
            .load();
        flyway.migrate();
        // Hand the connection back before anybody tries to copy this database.
        javax.sql.DataSource ds = flyway.getConfiguration().getDataSource();
        if (ds instanceof AutoCloseable closeable) {
            try { closeable.close(); } catch (Exception ignored) { /* best effort; the terminate below covers it */ }
        }
        built = true;
    }

    /**
     * A private, fully migrated database for one test class, by copy rather than by migration.
     *
     * @return the JDBC URL of the new database
     */
    public String freshDatabase() {
        buildOnce();
        String name = "draugr_test_" + tag + "_" + next.incrementAndGet();
        // Nothing may hold a connection to a database being copied. Flyway's own pool is closed above, but a
        // pool that lingers for a moment, or a stray psql, would otherwise fail the clone with a message
        // about the source being in use -- and that failure would land in CI, where it is dear to diagnose.
        exec("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = '" + TEMPLATE_NAME
            + "' AND pid <> pg_backend_pid()");
        // TEMPLATE, not a dump and restore: Postgres copies the files, which is why this costs well under a
        // second against the seventeen the migration chain costs.
        exec("CREATE DATABASE " + name + " TEMPLATE " + TEMPLATE_NAME);
        return urlFor(name);
    }

    /** The same URL with a different database on the end, so callers never assemble one by hand. */
    public String urlFor(String database) {
        int slash = adminUrl.lastIndexOf('/');
        int query = adminUrl.indexOf('?', slash);
        String tail = query < 0 ? "" : adminUrl.substring(query);
        return adminUrl.substring(0, slash + 1) + database + tail;
    }

    private void exec(String sql) {
        try (Connection c = DriverManager.getConnection(adminUrl, user, password);
             Statement s = c.createStatement()) {
            s.execute(sql);
        } catch (Exception e) {
            throw new IllegalStateException("could not run: " + sql, e);
        }
    }
}
