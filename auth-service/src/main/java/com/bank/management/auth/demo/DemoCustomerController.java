package com.bank.management.auth.demo;

import com.bank.management.auth.user.Role;
import com.bank.management.auth.user.User;
import com.bank.management.auth.user.UserRepository;
import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Profile {@code demo} only (task 6.3): tells the ledger who the demo customers are, so it can open
 * their accounts. Under {@code /internal/**}: a service key, never through the gateway (DESIGN §6.2).
 * Outside the demo profile this endpoint does not exist at all.
 */
@RestController
@Profile("demo")
public class DemoCustomerController {
    private final DemoCustomerSeeder seeder;
    private final UserRepository userRepository;

    public DemoCustomerController(DemoCustomerSeeder seeder, UserRepository userRepository) {
        this.seeder = seeder;
        this.userRepository = userRepository;
    }

    /** 503 until the seeder has finished: the ledger waits and asks again instead of seeding half. */
    @GetMapping("/internal/demo/customers")
    @Transactional(readOnly = true)
    public DemoCustomersResponse customers() {
        if (!seeder.isReady()) {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "Demo customers are still being created");
        }
        long operatorId = userRepository.findFirstByRoleOrderByIdAsc(Role.ADMIN).map(User::getId).orElseThrow();
        List<DemoCustomersResponse.Customer> customers = seeder.emails().stream()
                .map(email -> userRepository.findByEmail(email)
                        .map(user -> new DemoCustomersResponse.Customer(user.getId(), user.getEmail()))
                        .orElseThrow(() -> new IllegalStateException("Demo customer missing: " + email)))
                .toList();
        return new DemoCustomersResponse(operatorId, customers);
    }

    /**
     * @param operatorUserId the admin: the ledger records the starting deposits as made by them
     */
    public record DemoCustomersResponse(long operatorUserId, List<Customer> customers) {
        public record Customer(long userId, String email) {
        }
    }
}
