package com.bank.management.notification.stream;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/** Task 4.12: a ticket works once, for 30 seconds, for the user it was made for. */
class StreamTicketsTest {
    private static final Instant NOON = Instant.parse("2026-12-09T12:00:00Z");

    private final MutableClock clock = new MutableClock(NOON);
    private final StreamTickets tickets = new StreamTickets(clock);

    @Test
    void aTicketOpensTheStreamOfItsUserOnce() {
        StreamTicketResponse ticket = tickets.issue(42);

        assertThat(ticket.expiresAt()).isEqualTo(NOON.plusSeconds(30));
        assertThat(tickets.redeem(ticket.ticket())).isEqualTo(OptionalLong.of(42));
        assertThat(tickets.redeem(ticket.ticket())).as("one time only").isEmpty();
    }

    @Test
    void aTicketExpiresAfter30Seconds() {
        String stillValid = tickets.issue(42).ticket();
        String expired = tickets.issue(42).ticket();

        clock.now = NOON.plusSeconds(29);
        assertThat(tickets.redeem(stillValid)).isPresent();
        clock.now = NOON.plusSeconds(30);
        assertThat(tickets.redeem(expired)).isEmpty();
    }

    @Test
    void unknownOrMissingTicketIsRefused() {
        tickets.issue(42);

        assertThat(tickets.redeem("made-up")).isEmpty();
        assertThat(tickets.redeem(null)).isEmpty();
    }

    @Test
    void ticketsAreLongAndRandom() {
        String first = tickets.issue(42).ticket();
        String second = tickets.issue(42).ticket();

        assertThat(first).hasSize(43).matches("[A-Za-z0-9_-]+").isNotEqualTo(second);
    }

    /** Unused tickets don't pile up in memory: the next issue removes the expired ones. */
    @Test
    void expiredTicketsAreForgotten() {
        tickets.issue(1);
        tickets.issue(2);

        clock.now = NOON.plus(Duration.ofMinutes(1));
        tickets.issue(3);

        assertThat(tickets.size()).isEqualTo(1);
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }
    }
}
