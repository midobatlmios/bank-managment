package com.bank.management.notification.preferences;

import static com.bank.management.notification.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.notification.test.MockMvcAuthSupport.asEmployee;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.notification.inbox.NotificationType;
import com.bank.management.notification.test.TestJwtConfiguration;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Task 4.9: {@code GET/PUT /api/notifications/preferences} and the security rule (DESIGN §10):
 * PASSWORD_CHANGED, FRAUD_ALERT and ACCOUNT_FROZEN can't have both channels off.
 * Really commits, so not @Transactional; each test uses its own user.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestJwtConfiguration.class)
@ActiveProfiles("test")
class PreferenceControllerTest {
    private static final String PATH = "/api/notifications/preferences";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long userId;

    @BeforeEach
    void newUser() {
        userId = ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
    }

    // --- The security rule (the "Done when" of task 4.9) ---

    @ParameterizedTest
    @ValueSource(strings = {"PASSWORD_CHANGED", "FRAUD_ALERT", "ACCOUNT_FROZEN"})
    void securityTypeCantHaveBothChannelsOff(String type) throws Exception {
        update("{\"type\":\"%s\",\"inApp\":false,\"email\":false}".formatted(type))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.path").value(PATH))
                .andExpect(jsonPath("$.errors[0].field").value("preferences[0]"));

        assertThat(rows()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"type\":\"PASSWORD_CHANGED\",\"inApp\":false,\"email\":true}",
                            "{\"type\":\"PASSWORD_CHANGED\",\"inApp\":true,\"email\":false}"})
    void securityTypeCanTurnOffOneChannel(String item) throws Exception {
        update(item).andExpect(status().isOk());

        assertThat(rows()).isOne();
    }

    @Test
    void otherTypesCanHaveBothChannelsOff() throws Exception {
        update("{\"type\":\"TRANSFER_SENT\",\"inApp\":false,\"email\":false}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preferences[?(@.type == 'TRANSFER_SENT')].inApp").value(false))
                .andExpect(jsonPath("$.preferences[?(@.type == 'TRANSFER_SENT')].email").value(false));
    }

    /** All or nothing: the valid first line is not saved either. */
    @Test
    void oneBadLineRejectsTheWholeRequest() throws Exception {
        update("{\"type\":\"TRANSFER_SENT\",\"inApp\":false,\"email\":false}",
                "{\"type\":\"FRAUD_ALERT\",\"inApp\":false,\"email\":false}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("preferences[1]"));

        assertThat(rows()).isZero();
    }

    /** The table says it too: a bug that skipped the service check would still be stopped. */
    @Test
    void databaseRefusesItToo() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbcTemplate.update(
                        "INSERT INTO notification_preferences (user_id, type, in_app, email) VALUES (?, 'FRAUD_ALERT', FALSE, FALSE)",
                        userId))
                .hasMessageContaining("chk_notification_preferences_security");
    }

    // --- The API ---

    @Test
    void defaultsAreBothChannelsForEveryType() throws Exception {
        mockMvc.perform(get(PATH).with(asCustomer(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preferences.length()").value(customerTypes()))
                .andExpect(jsonPath("$.preferences[?(@.type == 'KYC_TO_REVIEW')]").isEmpty())
                .andExpect(jsonPath("$.preferences[?(@.inApp == false || @.email == false)]").isEmpty())
                .andExpect(jsonPath("$.preferences[?(@.type == 'FRAUD_ALERT')].security").value(true))
                .andExpect(jsonPath("$.preferences[?(@.type == 'TRANSFER_SENT')].security").value(false));
    }

    @Test
    void changesOnlyTheListedTypes() throws Exception {
        update("{\"type\":\"TRANSFER_SENT\",\"inApp\":true,\"email\":false}").andExpect(status().isOk());
        update("{\"type\":\"CASH_COMPLETED\",\"inApp\":false,\"email\":true}").andExpect(status().isOk());

        mockMvc.perform(get(PATH).with(asCustomer(userId)))
                .andExpect(jsonPath("$.preferences[?(@.type == 'TRANSFER_SENT')].email").value(false))
                .andExpect(jsonPath("$.preferences[?(@.type == 'CASH_COMPLETED')].inApp").value(false))
                .andExpect(jsonPath("$.preferences[?(@.type == 'WELCOME')].email").value(true));
        assertThat(rows()).isEqualTo(2);
    }

    /** No row = both on, so going back to the default removes the row. */
    @Test
    void bothOnAgainDeletesTheRow() throws Exception {
        update("{\"type\":\"TRANSFER_SENT\",\"inApp\":true,\"email\":false}").andExpect(status().isOk());
        update("{\"type\":\"TRANSFER_SENT\",\"inApp\":true,\"email\":true}").andExpect(status().isOk());

        assertThat(rows()).isZero();
    }

    /** The id comes from the token: one user's change is invisible to another. */
    @Test
    void eachUserHasTheirOwn() throws Exception {
        update("{\"type\":\"TRANSFER_SENT\",\"inApp\":false,\"email\":false}").andExpect(status().isOk());

        mockMvc.perform(get(PATH).with(asEmployee(userId + 1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preferences[?(@.type == 'TRANSFER_SENT')].inApp").value(true));
    }

    @Test
    void sameTypeTwiceIsRefused() throws Exception {
        update("{\"type\":\"TRANSFER_SENT\",\"inApp\":true,\"email\":false}",
                "{\"type\":\"TRANSFER_SENT\",\"inApp\":false,\"email\":true}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("preferences[1].type"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"preferences\":[]}",
            "{\"preferences\":[{\"type\":\"TRANSFER_SENT\",\"inApp\":true}]}",
            "{\"preferences\":[{\"type\":\"NO_SUCH_TYPE\",\"inApp\":true,\"email\":true}]}",
            "{}"})
    void badBodyIs400(String body) throws Exception {
        mockMvc.perform(put(PATH).with(asCustomer(userId)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    // --- Staff-only types (task 4.13) ---

    @Test
    void staffSeeEveryType() throws Exception {
        mockMvc.perform(get(PATH).with(asEmployee(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preferences.length()").value(NotificationType.values().length))
                .andExpect(jsonPath("$.preferences[?(@.type == 'RECONCILIATION_FAILED')].email").value(true));

        mockMvc.perform(put(PATH).with(asEmployee(userId)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"preferences\":[{\"type\":\"KYC_TO_REVIEW\",\"inApp\":true,\"email\":false}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preferences[?(@.type == 'KYC_TO_REVIEW')].email").value(false));
    }

    @Test
    void customerCantSetAStaffType() throws Exception {
        update("{\"type\":\"KYC_TO_REVIEW\",\"inApp\":true,\"email\":false}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("preferences[0].type"));

        assertThat(rows()).isZero();
    }

    private static int customerTypes() {
        return (int) java.util.Arrays.stream(NotificationType.values()).filter(type -> !type.isStaffOnly()).count();
    }

    @Test
    void noTokenIs401() throws Exception {
        mockMvc.perform(get(PATH)).andExpect(status().isUnauthorized());
    }

    private ResultActions update(String... items) throws Exception {
        return mockMvc.perform(put(PATH).with(asCustomer(userId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"preferences\":[" + String.join(",", items) + "]}"));
    }

    private int rows() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notification_preferences WHERE user_id = ?", Integer.class, userId);
    }
}
