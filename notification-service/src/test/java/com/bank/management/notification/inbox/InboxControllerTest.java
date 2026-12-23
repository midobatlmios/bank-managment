package com.bank.management.notification.inbox;

import static com.bank.management.notification.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.notification.test.MockMvcAuthSupport.asEmployee;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.notification.test.TestJwtConfiguration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Task 4.10: the in-app inbox, owner only (DESIGN §10). Someone else's notification is a 404, like
 * one that doesn't exist. Really commits, so not @Transactional; each test uses its own users.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestJwtConfiguration.class)
@ActiveProfiles("test")
class InboxControllerTest {
    /** Fixed times, so "newest first" doesn't depend on how fast the test runs. */
    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private NotificationRepository repository;

    private long alice;
    private long bob;

    @BeforeEach
    void newUsers() {
        alice = ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
        bob = alice + 1;
    }

    // --- Owner only (the "Done when" of task 4.10) ---

    @Test
    void readingAnotherUsersNotificationIs404() throws Exception {
        Notification bobs = save(bob, NotificationType.TRANSFER_SENT, T0);

        mockMvc.perform(put("/api/notifications/{id}/read", bobs.getId()).with(asCustomer(alice)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        assertThat(repository.findById(bobs.getId()).orElseThrow().getReadAt()).as("still unread").isNull();
    }

    /** Same answer as for someone else's: the caller can't tell which one it was. */
    @Test
    void unknownIdIs404() throws Exception {
        mockMvc.perform(put("/api/notifications/{id}/read", Long.MAX_VALUE).with(asCustomer(alice)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    /** Email only (task 4.9): not in the inbox, so not reachable through it. */
    @Test
    void emailOnlyNotificationIs404() throws Exception {
        Notification emailOnly = repository.save(new Notification(alice, NotificationType.TRANSFER_SENT,
                new RenderedText("Title", "Message"), "/transfers/ref/TRF-1", false, T0));

        mockMvc.perform(put("/api/notifications/{id}/read", emailOnly.getId()).with(asCustomer(alice)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/notifications/my").with(asCustomer(alice)))
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(get("/api/notifications/my/unread-count").with(asCustomer(alice)))
                .andExpect(jsonPath("$.count").value(0));
    }

    @Test
    void myListsOnlyMyOwn() throws Exception {
        Notification mine = save(alice, NotificationType.TRANSFER_SENT, T0);
        save(bob, NotificationType.TRANSFER_RECEIVED, T0);

        mockMvc.perform(get("/api/notifications/my").with(asCustomer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(mine.getId()));
    }

    @Test
    void readAllMarksOnlyMyOwn() throws Exception {
        save(alice, NotificationType.TRANSFER_SENT, T0);
        save(alice, NotificationType.CASH_COMPLETED, T0.plusSeconds(1));
        Notification bobs = save(bob, NotificationType.TRANSFER_RECEIVED, T0);

        mockMvc.perform(put("/api/notifications/read-all").with(asCustomer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated").value(2));

        assertThat(repository.findByUserIdOrderByIdAsc(alice)).allSatisfy(n -> assertThat(n.getReadAt()).isNotNull());
        assertThat(repository.findById(bobs.getId()).orElseThrow().getReadAt()).isNull();
    }

    // --- my ---

    @Test
    void myIsNewestFirstWithTheWholeNotification() throws Exception {
        Notification older = save(alice, NotificationType.TRANSFER_SENT, T0);
        Notification newer = save(alice, NotificationType.CASH_COMPLETED, T0.plus(1, ChronoUnit.HOURS));

        mockMvc.perform(get("/api/notifications/my").with(asCustomer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].id").value(contains(newer.getId().intValue(), older.getId().intValue())))
                .andExpect(jsonPath("$.content[0].type").value("CASH_COMPLETED"))
                .andExpect(jsonPath("$.content[0].title").value("Title CASH_COMPLETED"))
                .andExpect(jsonPath("$.content[0].message").value("Message"))
                .andExpect(jsonPath("$.content[0].link").value("/link"))
                .andExpect(jsonPath("$.content[0].readAt").isEmpty())
                .andExpect(jsonPath("$.content[0].createdAt").value("2026-12-01T11:00:00Z"))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalPages").value(1));
    }

    @Test
    void myIsPaged() throws Exception {
        for (int i = 0; i < 5; i++) {
            save(alice, NotificationType.TRANSFER_SENT, T0.plusSeconds(i));
        }

        mockMvc.perform(get("/api/notifications/my?page=2&size=2").with(asCustomer(alice)))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].createdAt").value("2026-12-01T10:00:00Z"))
                .andExpect(jsonPath("$.totalElements").value(5))
                .andExpect(jsonPath("$.totalPages").value(3));
    }

    @Test
    void myFiltersOnUnreadAndType() throws Exception {
        Notification read = save(alice, NotificationType.TRANSFER_SENT, T0);
        markRead(read);
        Notification unreadTransfer = save(alice, NotificationType.TRANSFER_SENT, T0.plusSeconds(1));
        Notification unreadCash = save(alice, NotificationType.CASH_COMPLETED, T0.plusSeconds(2));

        mockMvc.perform(get("/api/notifications/my?unreadOnly=true").with(asCustomer(alice)))
                .andExpect(jsonPath("$.content[*].id").value(contains(
                        unreadCash.getId().intValue(), unreadTransfer.getId().intValue())));
        mockMvc.perform(get("/api/notifications/my?type=TRANSFER_SENT").with(asCustomer(alice)))
                .andExpect(jsonPath("$.content[*].id").value(contains(
                        unreadTransfer.getId().intValue(), read.getId().intValue())));
        mockMvc.perform(get("/api/notifications/my?type=TRANSFER_SENT&unreadOnly=true").with(asCustomer(alice)))
                .andExpect(jsonPath("$.content[*].id").value(contains(unreadTransfer.getId().intValue())));
    }

    /** Staff have an inbox too (task 4.13 sends them notifications). */
    @Test
    void staffHaveAnInbox() throws Exception {
        save(alice, NotificationType.WELCOME, T0);

        mockMvc.perform(get("/api/notifications/my").with(asEmployee(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    // --- unread-count, read ---

    @Test
    void unreadCountCountsOnlyMyUnread() throws Exception {
        save(alice, NotificationType.TRANSFER_SENT, T0);
        save(alice, NotificationType.TRANSFER_SENT, T0);
        markRead(save(alice, NotificationType.TRANSFER_SENT, T0));
        save(bob, NotificationType.TRANSFER_SENT, T0);

        mockMvc.perform(get("/api/notifications/my/unread-count").with(asCustomer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(2));
    }

    @Test
    void readMarksItAndReturnsIt() throws Exception {
        Notification notification = save(alice, NotificationType.TRANSFER_SENT, T0);

        mockMvc.perform(put("/api/notifications/{id}/read", notification.getId()).with(asCustomer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(notification.getId()))
                .andExpect(jsonPath("$.readAt").isNotEmpty());

        assertThat(repository.findById(notification.getId()).orElseThrow().getReadAt()).isNotNull();
    }

    /** A retry (double click, network error) must not move the time it was first read. */
    @Test
    void readingTwiceKeepsTheFirstTime() throws Exception {
        Notification notification = save(alice, NotificationType.TRANSFER_SENT, T0);
        mockMvc.perform(put("/api/notifications/{id}/read", notification.getId()).with(asCustomer(alice)))
                .andExpect(status().isOk());
        Instant first = repository.findById(notification.getId()).orElseThrow().getReadAt();

        mockMvc.perform(put("/api/notifications/{id}/read", notification.getId()).with(asCustomer(alice)))
                .andExpect(status().isOk());

        assertThat(repository.findById(notification.getId()).orElseThrow().getReadAt()).isEqualTo(first);
    }

    @Test
    void readAllWithNothingUnreadUpdatesNothing() throws Exception {
        mockMvc.perform(put("/api/notifications/read-all").with(asCustomer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated").value(0));
    }

    // --- Bad requests ---

    @ParameterizedTest
    @ValueSource(strings = {"?size=0", "?size=101", "?page=-1", "?type=NO_SUCH_TYPE", "?unreadOnly=maybe"})
    void badQueryIs400(String query) throws Exception {
        mockMvc.perform(get("/api/notifications/my" + query).with(asCustomer(alice)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void nonNumericIdIs400() throws Exception {
        mockMvc.perform(put("/api/notifications/abc/read").with(asCustomer(alice)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("id"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/notifications/my", "/api/notifications/my/unread-count"})
    void noTokenIs401(String path) throws Exception {
        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
    }

    private Notification save(long userId, NotificationType type, Instant createdAt) {
        return repository.save(new Notification(
                userId, type, new RenderedText("Title " + type, "Message"), "/link", true, createdAt));
    }

    private void markRead(Notification notification) {
        notification.markRead(T0.plus(1, ChronoUnit.DAYS));
        repository.save(notification);
    }
}
