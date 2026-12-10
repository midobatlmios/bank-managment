package com.bank.management.notification.broadcast;

import static com.bank.management.notification.test.MockMvcAuthSupport.asAdmin;
import static com.bank.management.notification.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.notification.test.MockMvcAuthSupport.asEmployee;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.notification.directory.UserDirectory;
import com.bank.management.notification.directory.UserProfileEvent;
import com.bank.management.notification.directory.UserStatusChangedEvent;
import com.bank.management.notification.inbox.Notification;
import com.bank.management.notification.inbox.NotificationRepository;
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
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Task 4.13: {@code POST /api/notifications/broadcast} (DESIGN §10). ADMIN only; to one role or to
 * everyone; the users come from user_directory. The directory is emptied before each test, so the
 * {@code recipients} count is exact.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestJwtConfiguration.class)
@ActiveProfiles("test")
class BroadcastControllerTest {
    private static final String PATH = "/api/notifications/broadcast";
    private static final String BODY = """
            {"role":"CUSTOMER","title":"Maintenance on Sunday",
             "message":"The app will be closed on Sunday from 2 to 4 a.m.","link":"/profile"}""";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserDirectory userDirectory;

    @Autowired
    private NotificationRepository notifications;

    private long nextId;
    private long admin;

    @BeforeEach
    void emptyDirectory() {
        jdbcTemplate.update("DELETE FROM user_directory");
        nextId = ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
        admin = user("ADMIN");
    }

    // --- To one role (the "Done when" of task 4.13) ---

    @Test
    void broadcastToARoleReachesOnlyThatRole() throws Exception {
        long amina = user("CUSTOMER");
        long omar = user("CUSTOMER");
        long disabled = user("CUSTOMER");
        userDirectory.applyStatus(new UserStatusChangedEvent(disabled, "ACTIVE", "DISABLED"), 1);
        long employee = user("EMPLOYEE");

        broadcast(asAdmin(admin), BODY)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recipients").value(2));

        for (long customer : new long[] {amina, omar}) {
            assertThat(notifications.findByUserIdOrderByIdAsc(customer)).singleElement().satisfies(n -> {
                assertThat(n.getType()).isEqualTo(NotificationType.BROADCAST);
                assertThat(n.getTitle()).isEqualTo("Maintenance on Sunday");
                assertThat(n.getMessage()).isEqualTo("The app will be closed on Sunday from 2 to 4 a.m.");
                assertThat(n.getLink()).isEqualTo("/profile");
                assertThat(n.isInApp()).isTrue();
            });
        }
        assertThat(notifications.findByUserIdOrderByIdAsc(disabled)).as("disabled").isEmpty();
        assertThat(notifications.findByUserIdOrderByIdAsc(employee)).as("other role").isEmpty();
        assertThat(notifications.findByUserIdOrderByIdAsc(admin)).as("the sender, another role").isEmpty();
    }

    /** No role: every user we know, staff included. The same text whatever the language. */
    @Test
    void noRoleReachesEveryone() throws Exception {
        long customer = user("CUSTOMER");
        long employee = user("EMPLOYEE");

        broadcast(asAdmin(admin), """
                {"title":"Bonne année","message":"Toute l'équipe vous souhaite une bonne année."}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recipients").value(3));

        for (long userId : new long[] {customer, employee, admin}) {
            assertThat(notifications.findByUserIdOrderByIdAsc(userId)).singleElement().satisfies(n -> {
                assertThat(n.getTitle()).isEqualTo("Bonne année");
                assertThat(n.getLink()).isNull();
            });
        }
    }

    /** Both channels off → nothing for that user, and not counted. */
    @Test
    void preferencesApply() throws Exception {
        long quiet = user("CUSTOMER");
        long other = user("CUSTOMER");
        jdbcTemplate.update(
                "INSERT INTO notification_preferences (user_id, type, in_app, email) VALUES (?, 'BROADCAST', FALSE, FALSE)",
                quiet);

        broadcast(asAdmin(admin), BODY).andExpect(jsonPath("$.recipients").value(1));

        assertThat(notifications.findByUserIdOrderByIdAsc(quiet)).isEmpty();
        assertThat(notifications.findByUserIdOrderByIdAsc(other)).hasSize(1);
    }

    /** With email on, the broadcast is emailed too, like any notification (task 4.11). */
    @Test
    void emailIsScheduled() throws Exception {
        long customer = user("CUSTOMER");

        broadcast(asAdmin(admin), BODY).andExpect(status().isOk());

        Notification sent = notifications.findByUserIdOrderByIdAsc(customer).get(0);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT to_email FROM email_deliveries WHERE notification_id = ?", String.class, sent.getId()))
                .isEqualTo("u" + customer + "@example.com");
    }

    // --- Who may call it ---

    @Test
    void onlyAnAdminMayBroadcast() throws Exception {
        long customer = user("CUSTOMER");

        broadcast(asCustomer(customer), BODY)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        broadcast(asEmployee(user("EMPLOYEE")), BODY)
                .andExpect(status().isForbidden());

        assertThat(notifications.findByUserIdOrderByIdAsc(customer)).isEmpty();
    }

    @Test
    void noTokenIs401() throws Exception {
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
    }

    // --- Bad bodies ---

    /**
     * Including links that would lead off our site: {@code //evil.example} is a link to another
     * site for a browser (same scheme, other host), even though it starts with "/".
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"message\":\"Hello\"}",
            "{\"title\":\" \",\"message\":\"Hello\"}",
            "{\"title\":\"Hi\"}",
            "{\"title\":\"Two\\nlines\",\"message\":\"Hello\"}",
            "{\"title\":\"Hi\",\"message\":\"Hello\",\"role\":\"BOSS\"}",
            "{\"title\":\"Hi\",\"message\":\"Hello\",\"link\":\"https://evil.example\"}",
            "{\"title\":\"Hi\",\"message\":\"Hello\",\"link\":\"//evil.example\"}",
            "{\"title\":\"Hi\",\"message\":\"Hello\",\"link\":\"/\\\\evil.example\"}"})
    void badBodyIs400(String body) throws Exception {
        long customer = user("CUSTOMER");

        broadcast(asAdmin(admin), body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        assertThat(notifications.findByUserIdOrderByIdAsc(customer)).isEmpty();
    }

    @Test
    void tooLongMessageIs400() throws Exception {
        broadcast(asAdmin(admin), "{\"title\":\"Hi\",\"message\":\"%s\"}".formatted("x".repeat(1001)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("message"));
    }

    private ResultActions broadcast(RequestPostProcessor user, String body) throws Exception {
        return mockMvc.perform(post(PATH).with(user).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private long user(String role) {
        long userId = nextId++;
        userDirectory.applyProfile(new UserProfileEvent(userId, "u" + userId + "@example.com", "Amina", "EN", role), 0);
        return userId;
    }
}
