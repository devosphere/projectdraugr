package com.devosphere.draugr.testsupport;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1051 — proves the clone really is the migrated database, against a REAL PostgreSQL.
 *
 * <p>Testcontainers cannot reach Docker on every developer machine, and where it cannot, all 502 integration
 * classes skip — which is exactly the condition under which a change to the shared fixture would look fine
 * locally and fail the whole suite in CI. So this test does not use Testcontainers at all. Point it at any
 * PostgreSQL with {@code DRAUGR_TEST_PG_URL} (plus {@code _USER} / {@code _PASSWORD}) and it exercises the
 * real thing: build the template, clone it, and check the clone is a complete migrated database.
 *
 * <p>It skips when no server is offered, so it is free in CI and on a machine without one.
 */
class TemplateDatabaseTest {

    private static String url() { return System.getenv("DRAUGR_TEST_PG_URL"); }
    private static String user() {
        String u = System.getenv("DRAUGR_TEST_PG_USER");
        return u == null ? "postgres" : u;
    }
    private static String password() {
        String p = System.getenv("DRAUGR_TEST_PG_PASSWORD");
        return p == null ? "pw" : p;
    }

    /** The URL rewrite is pure string work, so it is checked without a server at all. */
    @Test
    void namesTheDatabaseWithoutLosingTheRestOfTheUrl() {
        TemplateDatabase t = new TemplateDatabase("jdbc:postgresql://localhost:5432/postgres", "u", "p");
        assertEquals("jdbc:postgresql://localhost:5432/draugr_test_1", t.urlFor("draugr_test_1"));

        TemplateDatabase withQuery = new TemplateDatabase(
            "jdbc:postgresql://localhost:5432/postgres?loggerLevel=OFF", "u", "p");
        assertEquals("jdbc:postgresql://localhost:5432/draugr_test_1?loggerLevel=OFF",
            withQuery.urlFor("draugr_test_1"), "a query string must survive the swap, or the clone is "
                + "reached with different connection settings from the template");
    }

    @Test
    void aClonedDatabaseIsTheWholeMigratedSchemaAndNotAnEmptyOne() {
        Assumptions.assumeTrue(url() != null, "set DRAUGR_TEST_PG_URL to run this against a real server");
        TemplateDatabase template = new TemplateDatabase(url(), user(), password());

        int inTemplate = tableCount(template.urlFor(TemplateDatabase.TEMPLATE_NAME), template);
        String cloneUrl = template.freshDatabase();
        int inClone = tableCount(cloneUrl, template);

        assertTrue(inTemplate > 100, "the template should hold the whole schema, found " + inTemplate);
        assertEquals(inTemplate, inClone, "a clone must carry every table the template has");
    }

    @Test
    void everyMigrationIsRecordedAsAppliedInTheCloneSoFlywayHasNothingLeftToDo() {
        Assumptions.assumeTrue(url() != null, "set DRAUGR_TEST_PG_URL to run this against a real server");
        TemplateDatabase template = new TemplateDatabase(url(), user(), password());
        String cloneUrl = template.freshDatabase();

        int applied = scalar(cloneUrl, template, "SELECT count(*) FROM flyway_schema_history WHERE success");
        assertTrue(applied > 400, "the clone must carry the migration history, or the application's own Flyway "
            + "would try to run all 514 files again and the saving would be imaginary; found " + applied);
    }

    /** Two clones must not be the same database, or the isolation this change promises to keep is gone. */
    @Test
    void twoClonesAreSeparateDatabases() {
        Assumptions.assumeTrue(url() != null, "set DRAUGR_TEST_PG_URL to run this against a real server");
        TemplateDatabase template = new TemplateDatabase(url(), user(), password());
        String first = template.freshDatabase();
        String second = template.freshDatabase();
        assertNotEquals(first, second, "each test class must get its own database");

        exec(first, template, "CREATE TABLE only_in_the_first (id int)");
        assertEquals(0, scalar(second, template,
            "SELECT count(*) FROM information_schema.tables WHERE table_name='only_in_the_first'"),
            "a table made in one clone must not be visible in another, or test classes would see each "
                + "other's writes");
    }

    private int tableCount(String url, TemplateDatabase t) {
        return scalar(url, t, "SELECT count(*) FROM information_schema.tables WHERE table_schema='public'");
    }

    private int scalar(String url, TemplateDatabase t, String sql) {
        try (Connection c = DriverManager.getConnection(url, user(), password());
             Statement s = c.createStatement();
             ResultSet r = s.executeQuery(sql)) {
            r.next();
            return r.getInt(1);
        } catch (Exception e) { throw new IllegalStateException(sql, e); }
    }

    private void exec(String url, TemplateDatabase t, String sql) {
        try (Connection c = DriverManager.getConnection(url, user(), password());
             Statement s = c.createStatement()) {
            s.execute(sql);
        } catch (Exception e) { throw new IllegalStateException(sql, e); }
    }
}
