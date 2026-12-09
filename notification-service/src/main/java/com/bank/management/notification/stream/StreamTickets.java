package com.bank.management.notification.stream;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * One-time tickets for the live stream (DESIGN §10, task 4.12).
 *
 * <p><b>Why a ticket and not the access token?</b> A browser opens a stream with
 * {@code new EventSource(url)}, which cannot send an {@code Authorization} header. So the proof of
 * who you are must go in the URL, and URLs end up in server logs, proxy logs and browser history.
 * An access token there would be usable by anyone who reads those logs for 15 minutes. A ticket is
 * worth much less: it works <b>once</b>, for <b>30 seconds</b>, and only to open a stream.
 *
 * <p>Kept in memory, not in the database: a ticket lives 30 seconds, and losing them all in a restart
 * only means the page asks for a new one. This works because we run one instance (§19). With two,
 * the ticket could be redeemed on the instance that didn't issue it; they would then go in a table.
 */
@Component
public class StreamTickets {
    static final Duration VALIDITY = Duration.ofSeconds(30);

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Ticket> tickets = new ConcurrentHashMap<>();
    private final Clock clock;

    public StreamTickets(Clock clock) {
        this.clock = clock;
    }

    private record Ticket(long userId, Instant expiresAt) {
    }

    public StreamTicketResponse issue(long userId) {
        Instant now = Instant.now(clock);
        removeExpired(now);
        // 32 random bytes: impossible to guess. URL-safe, so it needs no encoding in "?ticket=".
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant expiresAt = now.plus(VALIDITY);
        tickets.put(ticket, new Ticket(userId, expiresAt));
        return new StreamTicketResponse(ticket, expiresAt);
    }

    /**
     * The ticket's user, or empty if the ticket is unknown, already used or expired. {@code remove}
     * takes it out in one step: two requests with the same ticket at the same moment can't both win.
     */
    public OptionalLong redeem(String ticket) {
        if (ticket == null) {
            return OptionalLong.empty();
        }
        Ticket found = tickets.remove(ticket);
        if (found == null || !Instant.now(clock).isBefore(found.expiresAt())) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(found.userId());
    }

    /** Tickets nobody used would otherwise stay in memory for ever. Cheap: there are only a few. */
    private void removeExpired(Instant now) {
        tickets.values().removeIf(ticket -> !now.isBefore(ticket.expiresAt()));
    }

    int size() {
        return tickets.size();
    }
}
