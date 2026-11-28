package com.oasissmp.silence;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * When to remind a player speaking into a silenced voice chat that nobody
 * hears them. Their microphone sends many packets a second, so they're
 * reminded once per {@link #INTERVAL} rather than once a packet. Read on the
 * voice thread.
 */
final class Reminders {

    static final Duration INTERVAL = Duration.ofSeconds(3);

    private final Map<UUID, Instant> last = new ConcurrentHashMap<>();

    /** Whether to remind the player now, and if so, starts the next interval from now. */
    boolean due(UUID player, Instant now) {
        boolean[] due = {false};
        last.compute(player, (id, previous) -> {
            if (previous != null && now.isBefore(previous.plus(INTERVAL))) {
                return previous;
            }
            due[0] = true;
            return now;
        });
        return due[0];
    }

    void forget(UUID player) {
        last.remove(player);
    }
}
