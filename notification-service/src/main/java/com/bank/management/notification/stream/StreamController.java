package com.bank.management.notification.stream;

import com.bank.management.common.core.error.ApiErrorResponse;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.web.filter.CorrelationIdFilter;
import com.bank.management.common.web.security.CurrentUser;
import com.bank.management.notification.inbox.InboxService;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * The live stream (DESIGN §10, task 4.12): first a ticket, with the access token; then the stream,
 * with the ticket. See {@link StreamTickets} for why.
 *
 * <p>{@code GET /stream} is open in {@code SecurityConfiguration} (no token): the ticket is checked
 * here instead.
 */
@RestController
@RequestMapping("/api/notifications")
public class StreamController {
    private final StreamTickets tickets;
    private final NotificationStreams streams;
    private final InboxService inboxService;
    private final Clock clock;

    public StreamController(
            StreamTickets tickets, NotificationStreams streams, InboxService inboxService, Clock clock) {
        this.tickets = tickets;
        this.streams = streams;
        this.inboxService = inboxService;
        this.clock = clock;
    }

    @PostMapping("/stream-ticket")
    public StreamTicketResponse ticket(@AuthenticationPrincipal CurrentUser currentUser) {
        return tickets.issue(currentUser.userId());
    }

    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam(required = false) String ticket) {
        long userId = tickets.redeem(ticket).orElseThrow(InvalidStreamTicketException::new);
        return streams.open(userId, inboxService.unreadCount(userId).count());
    }

    /**
     * 401 with the usual error body. Built here, with its content type set, because the browser asked
     * for {@code text/event-stream}: left to the normal handler, Spring would look for a way to
     * write the error as an event stream, find none, and answer 406 instead.
     */
    @ExceptionHandler(InvalidStreamTicketException.class)
    ResponseEntity<ApiErrorResponse> invalidTicket(InvalidStreamTicketException exception, HttpServletRequest request) {
        String correlationId = Objects.toString(request.getAttribute(CorrelationIdFilter.ATTRIBUTE_NAME), "");
        ApiErrorResponse body = new ApiErrorResponse(ErrorCode.UNAUTHORIZED.name(), exception.getMessage(),
                Instant.now(clock), request.getRequestURI(), correlationId, List.of());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .contentType(MediaType.APPLICATION_JSON)
                .header(CorrelationIdFilter.HEADER_NAME, correlationId)
                .body(body);
    }
}
