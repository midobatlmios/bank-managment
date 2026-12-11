package com.bank.management.ledger.demo;

import java.util.List;

/**
 * Who the demo customers are (task 6.3). In a running system: auth-service's demo endpoint
 * ({@link HttpDemoCustomerSource}); in tests: a fixed list.
 */
public interface DemoCustomerSource {
    DemoCustomers fetch();

    /** @param operatorUserId the admin, recorded as the one who made the starting deposits */
    record DemoCustomers(long operatorUserId, List<Customer> customers) {
        public record Customer(long userId, String email) {
        }
    }
}
