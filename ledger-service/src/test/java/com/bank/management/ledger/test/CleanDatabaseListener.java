package com.bank.management.ledger.test;

import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.context.ApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;

/**
 * Before every Spring test class: drop everything in ledger_test and run the migrations again.
 *
 * <p>Why: some tests really commit (transfers, cash desk), because a test-wide transaction
 * would hide the "save FAILED in a new transaction" behaviour. Without a reset, what one class
 * commits is still there for the next class, so the result can depend on the order classes run
 * in. After clean + migrate every class starts from the same state: the schema plus the seed
 * data (products, system accounts, opening equity entry), straight from the real migrations.
 *
 * <p>Why clean + migrate and not a "truncate and keep the seed rows" helper: it needs no list of
 * tables or seed rows to keep up to date. A new migration (new table, new seed row) is picked
 * up for free. The cost is a second or so per test class.
 *
 * <p>Registered for every test class in {@code META-INF/spring.factories}, so nobody can forget
 * it. Flyway clean only works because the {@code test} profile sets
 * {@code spring.flyway.clean-disabled=false}; in every other profile Flyway refuses to clean.
 */
public class CleanDatabaseListener implements TestExecutionListener, Ordered {

    @Override
    public void beforeTestClass(TestContext testContext) throws Exception {
        ApplicationContext context = testContext.getApplicationContext();
        if (context.getBeanNamesForType(Flyway.class).length == 0) {
            return; // A test without a database: nothing to clean.
        }
        reset(context.getBean(Flyway.class));
    }

    /** Wipes the test schema and rebuilds it: tables, then seed data, from the real migrations. */
    public static void reset(Flyway flyway) throws SQLException {
        requireTestSchema(flyway.getConfiguration().getDataSource());
        flyway.clean();
        flyway.migrate();
    }

    /**
     * A second lock on the door: even if someone runs the tests with the wrong profile or URL,
     * never wipe a schema whose name does not end in "_test" (for example ledger_db).
     */
    static void requireTestSchema(DataSource dataSource) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            requireTestSchemaName(connection.getCatalog());
        }
    }

    static void requireTestSchemaName(String schema) {
        if (schema == null || !schema.endsWith("_test")) {
            throw new IllegalStateException(
                    "Refusing to wipe schema '" + schema + "': tests only clean schemas ending in _test");
        }
    }

    /** Run early, before anything else touches the database for this class. */
    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
