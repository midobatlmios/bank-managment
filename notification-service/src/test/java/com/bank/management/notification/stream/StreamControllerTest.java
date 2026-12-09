package com.bank.management.notification.stream;

import static com.bank.management.notification.test.MockMvcAuthSupport.asCustomer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.notification.inbox.Notification;
import com.bank.management.notification.inbox.NotificationType;
import com.bank.management.notification.inbox.NotificationWriter;
import com.bank.management.notification.preferences.Channels;
import com.bank.management.notification.preferences.NotificationPreferences;
import com.bank.management.notification.test.TestJwtConfiguration;
import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Task 4.12 (DESIGN §10): a ticket with the token, then the stream with the ticket. The stream gets
 * the unread count when it opens, and again after each change is <b>committed</b>.
 *
 * <p>MockMvc keeps the stream open and collects what is written to it, so the test reads the events
 * as they arrive. Each test uses its own user.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestJwtConfiguration.class)
@ActiveProfiles("test")
class StreamControllerTest {
    private static final Pattern COUNT = Pattern.compile("event:unread-count\ndata: ?\\{\"count\":(\\d+)}");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private NotificationWriter writer;

    @Autowired
    private NotificationPreferences preferences;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private NotificationStreams streams;

    private long userId;

    @BeforeEach
    void newUser() {
        userId = ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
    }

    // --- The ticket ---

    @Test
    void ticketNeedsALoggedInUser() throws Exception {
        mockMvc.perform(post("/api/notifications/stream-ticket"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ticketIsGivenToALoggedInUser() throws Exception {
        mockMvc.perform(post("/api/notifications/stream-ticket").with(asCustomer(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticket").isString())
                .andExpect(jsonPath("$.expiresAt").isString());
    }

    // --- Opening the stream ---

    @Test
    void streamWithoutTicketIs401() throws Exception {
        mockMvc.perform(get("/api/notifications/stream").accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    /** What a browser sends: Accept text/event-stream. The error must still be the usual JSON body. */
    @Test
    void madeUpTicketIs401WithTheUsualBody() throws Exception {
        mockMvc.perform(get("/api/notifications/stream").param("ticket", "made-up")
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.path").value("/api/notifications/stream"));
    }

    /** No token needed: the ticket says who it is. */
    @Test
    void streamStartsWithTheCurrentCount() throws Exception {
        write(NotificationType.ACCOUNT_OPENED);
        write(NotificationType.ACCOUNT_FROZEN);

        MockHttpServletResponse stream = open(ticket());

        assertThat(stream.getContentType()).startsWith(MediaType.TEXT_EVENT_STREAM_VALUE);
        assertThat(counts(stream)).containsExactly(2L);
    }

    @Test
    void aTicketOpensOnlyOneStream() throws Exception {
        String ticket = ticket();
        open(ticket);

        mockMvc.perform(get("/api/notifications/stream").param("ticket", ticket))
                .andExpect(status().isUnauthorized());
    }

    // --- Updates (the "Done when" of task 4.12, without the real transfer) ---

    @Test
    void newNotificationPushesTheNewCountAfterCommit() throws Exception {
        MockHttpServletResponse stream = open(ticket());

        transaction.executeWithoutResult(status -> {
            write(NotificationType.TRANSFER_RECEIVED);
            assertThat(counts(stream)).as("nothing before the commit").containsExactly(0L);
        });

        assertThat(counts(stream)).containsExactly(0L, 1L);
    }

    /** Rolled back = it never happened: the page must not count it. */
    @Test
    void rolledBackNotificationPushesNothing() throws Exception {
        MockHttpServletResponse stream = open(ticket());

        transaction.executeWithoutResult(status -> {
            write(NotificationType.TRANSFER_RECEIVED);
            status.setRollbackOnly();
        });

        assertThat(counts(stream)).containsExactly(0L);
    }

    /** Email only (task 4.9): not in the inbox, so the counter doesn't move. */
    @Test
    void emailOnlyNotificationPushesNothing() throws Exception {
        preferences.set(userId, NotificationType.TRANSFER_RECEIVED, new Channels(false, true));
        MockHttpServletResponse stream = open(ticket());

        write(NotificationType.TRANSFER_RECEIVED);

        assertThat(counts(stream)).containsExactly(0L);
    }

    /** Reading in one tab updates the counter in the others. */
    @Test
    void readingPushesTheLowerCountToEveryTab() throws Exception {
        Notification first = write(NotificationType.ACCOUNT_OPENED);
        write(NotificationType.ACCOUNT_FROZEN);
        MockHttpServletResponse tab1 = open(ticket());
        MockHttpServletResponse tab2 = open(ticket());

        mockMvc.perform(put("/api/notifications/{id}/read", first.getId()).with(asCustomer(userId)))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/notifications/{id}/read", first.getId()).with(asCustomer(userId)))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/notifications/read-all").with(asCustomer(userId)))
                .andExpect(status().isOk());

        // Reading the same one again changes nothing, so it sends nothing.
        assertThat(counts(tab1)).containsExactly(2L, 1L, 0L);
        assertThat(counts(tab2)).containsExactly(2L, 1L, 0L);
    }

    /** Another user's news never reaches this stream. */
    @Test
    void onlyTheOwnersCountIsPushed() throws Exception {
        MockHttpServletResponse stream = open(ticket());

        writer.write(userId + 1, NotificationType.ACCOUNT_OPENED, Map.of(), "/accounts/1");

        assertThat(counts(stream)).containsExactly(0L);
    }

    @Test
    void closedStreamIsForgotten() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/notifications/stream").param("ticket", ticket()))
                .andExpect(request().asyncStarted())
                .andReturn();
        assertThat(streams.hasStreams(userId)).isTrue();

        // What Spring does when the browser goes away.
        result.getRequest().getAsyncContext().complete();

        assertThat(streams.hasStreams(userId)).isFalse();
    }

    private String ticket() throws Exception {
        String body = mockMvc.perform(post("/api/notifications/stream-ticket").with(asCustomer(userId)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.ticket");
    }

    private MockHttpServletResponse open(String ticket) throws Exception {
        return mockMvc.perform(get("/api/notifications/stream").param("ticket", ticket)
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andReturn().getResponse();
    }

    private Notification write(NotificationType type) {
        return writer.write(userId, type, Map.of(), "/accounts/1").orElseThrow();
    }

    private static List<Long> counts(MockHttpServletResponse stream) {
        try {
            Matcher matcher = COUNT.matcher(stream.getContentAsString());
            return matcher.results().map(match -> Long.parseLong(match.group(1))).toList();
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
