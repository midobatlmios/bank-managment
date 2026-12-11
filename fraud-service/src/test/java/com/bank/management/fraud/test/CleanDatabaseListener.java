package com.bank.management.fraud.test;

import com.bank.management.fraud.rule.FraudRuleCache;
import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.context.ApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;

/**
 * Before every Spring test class: drop everything in fraud_test and run the migrations again.
 *
 * <p>Same listener as ledger-service (see its copy for the full "why"). Some tests really commit,
 * so without a reset one class's rows would still be there for the next one, and results could
 * depend on the order classes run in. Clean + migrate needs no list of tables to keep up to date.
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
        // The rules are also kept in memory for 60 s, and the Spring context (with that cache) is
        // shared by test classes. A class that changed a rule (task 5.6) would otherwise leave its
        // version in the cache for the next class, even though the table is back to the seed.
        context.getBeanProvider(FraudRuleCache.class).ifAvailable(FraudRuleCache::evict);
    }

    /** Wipes the test schema and rebuilds it: tables, then seed data, from the real migrations. */
    public static void reset(Flyway flyway) throws SQLException {
        requireTestSchema(flyway.getConfiguration().getDataSource());
        flyway.clean();
        flyway.migrate();
    }

    /**
     * A second lock on the door: even if someone runs the tests with the wrong profile or URL,
     * never wipe a schema whose name does not end in "_test" (for example fraud_db).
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
