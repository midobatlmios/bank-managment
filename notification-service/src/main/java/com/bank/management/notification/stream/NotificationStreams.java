package com.bank.management.notification.stream;

import com.bank.management.notification.inbox.UnreadCountResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * The open live streams, by user (DESIGN §10, task 4.12). A user can have several: one per browser
 * tab. Each one receives the new unread count when it changes.
 *
 * <p><b>SSE</b> (server-sent events) is a normal HTTP answer that never ends: the server writes a
 * small "event" whenever it has news, and the browser's {@code EventSource} calls the page for each
 * one. It only goes from server to browser, which is all a counter needs, and it is simpler than a
 * WebSocket: plain HTTP, through the gateway, with automatic reconnection in the browser.
 *
 * <p>In memory: a stream is a live connection to <i>this</i> instance, it can't be stored anywhere else.
 */
@Component
public class NotificationStreams {
    /** The event name the page listens to: {@code source.addEventListener("unread-count", ...)}. */
    public static final String UNREAD_COUNT_EVENT = "unread-count";
    /**
     * A stream ends after 30 minutes; the page then gets a new ticket and opens another. So a token
     * that has expired, or a user who was blocked, can't keep a stream open for ever.
     */
    static final Duration MAX_DURATION = Duration.ofMinutes(30);

    private static final Logger log = LoggerFactory.getLogger(NotificationStreams.class);

    private final Map<Long, Set<SseEmitter>> streams = new ConcurrentHashMap<>();

    /** A new stream for this user. Its first event is the current count, so the page starts right. */
    public SseEmitter open(long userId, long unreadCount) {
        SseEmitter emitter = new SseEmitter(MAX_DURATION.toMillis());
        streams.computeIfAbsent(userId, id -> ConcurrentHashMap.newKeySet()).add(emitter);
        // Whatever way it ends (closed by the browser, timed out, broken), forget it.
        Runnable forget = () -> remove(userId, emitter);
        emitter.onCompletion(forget);
        emitter.onTimeout(forget);
        emitter.onError(error -> forget.run());
        send(userId, emitter, unreadCount);
        return emitter;
    }

    public boolean hasStreams(long userId) {
        Set<SseEmitter> open = streams.get(userId);
        return open != null && !open.isEmpty();
    }

    /** Sends the count to every open stream of this user. A broken one is closed, the others still get it. */
    public void pushUnreadCount(long userId, long unreadCount) {
        Set<SseEmitter> open = streams.get(userId);
        if (open == null) {
            return;
        }
        for (SseEmitter emitter : open) {
            send(userId, emitter, unreadCount);
        }
    }

    /**
     * A comment line ({@code ": ping"}) to every stream. The browser ignores it. It finds the streams
     * whose browser went away without a word (the write fails), and keeps proxies that close silent
     * connections from closing ours.
     */
    public void heartbeat() {
        streams.forEach((userId, open) -> {
            for (SseEmitter emitter : open) {
                try {
                    emitter.send(SseEmitter.event().comment("ping"));
                } catch (IOException | IllegalStateException e) {
                    close(userId, emitter);
                }
            }
        });
    }

    public int openStreams() {
        return streams.values().stream().mapToInt(Set::size).sum();
    }

    private void send(long userId, SseEmitter emitter, long unreadCount) {
        try {
            emitter.send(SseEmitter.event().name(UNREAD_COUNT_EVENT).data(new UnreadCountResponse(unreadCount)));
        } catch (IOException | IllegalStateException e) {
            // The browser is gone (IOException) or the stream already ended (IllegalStateException).
            log.debug("Stream of user {} is closed: {}", userId, e.getMessage());
            close(userId, emitter);
        }
    }

    private void close(long userId, SseEmitter emitter) {
        remove(userId, emitter);
        emitter.complete();
    }

    private void remove(long userId, SseEmitter emitter) {
        streams.computeIfPresent(userId, (id, open) -> {
            open.remove(emitter);
            return open.isEmpty() ? null : open;
        });
    }
}
