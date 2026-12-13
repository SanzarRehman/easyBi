package com.easybi.embed;

import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Requests per public token per minute (fixed one-minute windows, in memory: one backend instance is assumed, as for
 * the rest of the in-memory limits). Windows of idle tokens are dropped as the map grows.
 */
@Component
public class EmbedRateLimiter {

    static final int MAX_TRACKED = 10_000;

    private record Window(long minute, int count) {
    }

    private final Map<Long, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;
    private final int perMinute;

    public EmbedRateLimiter(Clock clock, EmbedProperties properties) {
        this.clock = clock;
        this.perMinute = properties.publicRateLimitPerMinute();
    }

    /** Counts one request of the token; false when it is over its limit for this minute. */
    public boolean tryAcquire(long tokenId) {
        long minute = clock.millis() / 60_000;
        if (windows.size() > MAX_TRACKED) {
            windows.values().removeIf(w -> w.minute() < minute);
        }
        Window w = windows.compute(tokenId, (id, old) -> old == null || old.minute() != minute
                ? new Window(minute, 1) : new Window(minute, old.count() + 1));
        return w.count() <= perMinute;
    }
}
