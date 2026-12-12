package com.easybi.ai;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** At most {@code perMinute} AI requests per user in any sliding minute. In memory, per instance. */
public class AiRateLimiter {

    static final Duration WINDOW = Duration.ofMinutes(1);

    private final int perMinute;
    private final Clock clock;
    private final Map<Long, Deque<Instant>> recent = new ConcurrentHashMap<>();

    public AiRateLimiter(int perMinute, Clock clock) {
        this.perMinute = Math.max(1, perMinute);
        this.clock = clock;
    }

    public int perMinute() {
        return perMinute;
    }

    /** Records the request and returns true when it is within the limit. */
    public boolean tryAcquire(long userId) {
        Deque<Instant> calls = recent.computeIfAbsent(userId, k -> new ArrayDeque<>());
        synchronized (calls) {
            Instant now = clock.instant();
            Instant cutoff = now.minus(WINDOW);
            while (!calls.isEmpty() && !calls.peekFirst().isAfter(cutoff)) {
                calls.removeFirst();
            }
            if (calls.size() >= perMinute) {
                return false;
            }
            calls.addLast(now);
            return true;
        }
    }
}
