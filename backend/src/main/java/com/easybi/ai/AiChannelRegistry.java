package com.easybi.ai;

import java.util.concurrent.atomic.AtomicReference;

/**
 * The AI channels in use, swapped atomically when an administrator changes the AI settings (no restart). A request
 * reads the channels once and keeps that snapshot, so a swap never mixes old and new settings within one call.
 * A channel whose settings and rate limit did not change keeps its provider and rate limiter across a swap.
 */
public class AiChannelRegistry {

    private final AtomicReference<AiChannels> current;

    public AiChannelRegistry(AiChannels initial) {
        this.current = new AtomicReference<>(initial);
    }

    public AiChannels current() {
        return current.get();
    }

    /** Puts {@code next} in place and returns what is now in use. */
    public synchronized AiChannels replace(AiChannels next) {
        AiChannels old = current.get();
        AiChannels merged = new AiChannels(keepIfSame(old.interactive(), next.interactive()),
                keepIfSame(old.metadata(), next.metadata()), next.metadataShared());
        current.set(merged);
        return merged;
    }

    private static AiChannel keepIfSame(AiChannel old, AiChannel next) {
        boolean same = old.settings().equals(next.settings()) && old.source().equals(next.source())
                && old.limiter().perMinute() == next.limiter().perMinute();
        return same ? old : next;
    }
}
