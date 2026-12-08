package com.bank.management.ledger.account;

import static com.bank.management.ledger.test.ErrorBodyAssert.assertErrorBody;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.ledger.directory.KycStatus;
import com.bank.management.ledger.directory.UserDirectoryStatus;
import com.bank.management.ledger.directory.UserDirectorySummary;
import com.bank.management.ledger.test.TestUserDirectory;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Task 3.11: what auth-service's answer does to opening an account (DESIGN §8.4). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AccountOpeningUserCheckTest {
    private static final long USER = 88_001;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestUserDirectory userDirectory;

    @AfterEach
    void resetDirectory() {
        userDirectory.reset();
    }

    @ParameterizedTest
    @CsvSource({
        "LOCKED, VERIFIED, FORBIDDEN",
        "DISABLED, VERIFIED, FORBIDDEN",
        "ACTIVE, PENDING, KYC_NOT_VERIFIED",
        "ACTIVE, REJECTED, KYC_NOT_VERIFIED"})
    void onlyActiveAndVerifiedUsersGetAnAccount(UserDirectoryStatus status, KycStatus kyc, String code)
            throws Exception {
        assertRefused(() -> new UserDirectorySummary(USER, "Yassine A.", status, kyc), 403, code);
    }

    /** Fail closed: no answer means no account. */
    @Test
    void authDownIs503AndOpensNothing() throws Exception {
        assertRefused(() -> {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "down");
        }, 503, "SERVICE_UNAVAILABLE");
    }

    @Test
    void unknownUserIs404() throws Exception {
        assertRefused(() -> {
            throw new NotFoundException("User not found");
        }, 404, "NOT_FOUND");
    }

    /**
     * The call goes over the network. Inside a transaction it would hold a database connection
     * while auth-service is slow, and a few such requests would block the whole ledger.
     */
    @Test
    void userIsCheckedOutsideTheDatabaseTransaction() throws Exception {
        long user = USER + 1;
        AtomicReference<Boolean> inTransaction = new AtomicReference<>();
        userDirectory.answer(user, () -> {
            inTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
            return new UserDirectorySummary(user, "Yassine A.", UserDirectoryStatus.ACTIVE, KycStatus.VERIFIED);
        });

        assertThat(open(user).getResponse().getStatus()).isEqualTo(201);

        assertThat(inTransaction.get()).isFalse();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT owner_display_name FROM ledger_accounts WHERE owner_user_id = ?", String.class, user))
                .isEqualTo("Yassine A.");
    }

    private void assertRefused(Supplier<UserDirectorySummary> answer, int status, String code) throws Exception {
        userDirectory.answer(USER, answer);

        assertErrorBody(open(USER), status, code, "/api/accounts");

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ledger_accounts WHERE owner_user_id = ?", Integer.class, USER)).isZero();
    }

    private MvcResult open(long userId) throws Exception {
        return mockMvc.perform(post("/api/accounts")
                .with(asCustomer(userId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"productCode\":\"CURRENT\"}")).andReturn();
    }
}
