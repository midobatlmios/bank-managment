package com.bank.management.ledger.demo;

import static org.assertj.core.api.Assertions.assertThat;

import com.bank.management.ledger.reconciliation.ReconciliationService;
import com.bank.management.ledger.reconciliation.ReconciliationStatus;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Task 6.3: the ledger's demo data. Three customers instead of 1,000, from a fixed list instead of
 * auth-service (TestUserDirectory says every user is VERIFIED). The "Done when": reconciliation is OK.
 */
@SpringBootTest(properties = {
        "banking.demo.seed-on-startup=false",
        "banking.demo.export-file=${java.io.tmpdir}/bank-demo-customers-test.csv"
})
@ActiveProfiles({"test", "demo"})
@Import(DemoDataSeederTest.FixedCustomers.class)
class DemoDataSeederTest {
    private static final long FIRST_USER = ThreadLocalRandom.current().nextLong(2_000_000_000L, 3_000_000_000L);
    private static final long OPERATOR = 1;

    @Autowired
    private DemoDataSeeder seeder;

    @Autowired
    private ReconciliationService reconciliationService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void everyCustomerGetsAnAccountAndTheStartingDepositOnceAndTheBooksBalance() throws Exception {
        DemoDataSeeder.Result result = seeder.seed();

        assertThat(result.customers()).isEqualTo(3);
        assertThat(result.accountsOpened()).isEqualTo(3);
        assertThat(result.depositsMade()).isEqualTo(3);
        assertThat(result.limitsRaised()).isEqualTo(3);
        for (long userId = FIRST_USER; userId < FIRST_USER + 3; userId++) {
            Map<String, Object> account = jdbcTemplate.queryForMap(
                    "SELECT id, balance, daily_transfer_limit, per_transfer_limit, overdraft_limit "
                            + "FROM ledger_accounts WHERE owner_user_id = ?", userId);
            assertThat((BigDecimal) account.get("balance")).isEqualByComparingTo("10000.00");
            // Raised for the load tests; the product's other limits are kept (CURRENT: 2,000 and 1,000).
            assertThat((BigDecimal) account.get("daily_transfer_limit")).isEqualByComparingTo("1000000.00");
            assertThat((BigDecimal) account.get("per_transfer_limit")).isEqualByComparingTo("2000.00");
            assertThat((BigDecimal) account.get("overdraft_limit")).isEqualByComparingTo("1000.00");
            // A real cash deposit: a COMPLETED cash operation made by the operator, posted from the vault.
            assertThat(jdbcTemplate.queryForMap(
                    "SELECT type, status, requested_by FROM cash_operations WHERE account_id = ?", account.get("id")))
                    .containsEntry("type", "DEPOSIT")
                    .containsEntry("status", "COMPLETED")
                    .containsEntry("requested_by", OPERATOR);
        }

        // The k6 list: a header and one line per customer.
        List<String> lines = Files.readAllLines(result.exportFile());
        assertThat(lines).hasSize(4);
        assertThat(lines.get(0)).isEqualTo("email,userId,accountId,accountNumber");
        assertThat(lines.get(1)).startsWith("customer0001@demo.bank.local," + FIRST_USER + ",");

        // The "Done when" of the task.
        assertThat(reconciliationService.run().status()).isEqualTo(ReconciliationStatus.OK);

        DemoDataSeeder.Result again = seeder.seed();
        assertThat(again.accountsOpened()).as("the second start opens nothing").isZero();
        assertThat(again.depositsMade()).as("and deposits nothing").isZero();
        assertThat(again.limitsRaised()).as("and changes no limit").isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ledger_accounts WHERE owner_user_id BETWEEN ? AND ?",
                Integer.class, FIRST_USER, FIRST_USER + 2)).isEqualTo(3);
        Files.deleteIfExists(result.exportFile());
    }

    @TestConfiguration
    static class FixedCustomers {
        @Bean
        @Primary
        DemoCustomerSource fixedDemoCustomers() {
            return () -> new DemoCustomerSource.DemoCustomers(OPERATOR, List.of(
                    new DemoCustomerSource.DemoCustomers.Customer(FIRST_USER, "customer0001@demo.bank.local"),
                    new DemoCustomerSource.DemoCustomers.Customer(FIRST_USER + 1, "customer0002@demo.bank.local"),
                    new DemoCustomerSource.DemoCustomers.Customer(FIRST_USER + 2, "customer0003@demo.bank.local")));
        }
    }
}
