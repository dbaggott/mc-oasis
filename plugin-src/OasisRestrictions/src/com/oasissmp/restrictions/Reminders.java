package com.oasissmp.restrictions;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * When to remind a player speaking into a silenced voice chat that nobody
 * hears them. Their microphone sends many packets a second, so they're
 * reminded once per {@link #INTERVAL} rather than once a packet. Asked off
 * the main thread; two of a player's packets asked at once remind them twice
 * at worst.
 */
final class Reminders {

    static final Duration INTERVAL = Duration.ofSeconds(3);

    private final Map<UUID, Instant> last = new ConcurrentHashMap<>();

    /** Whether to remind the player now, and if so, starts the next interval from now. */
    boolean due(UUID player, Instant now) {
        Instant previous = last.get(player);
        if (previous != null && now.isBefore(previous.plus(INTERVAL))) {
            return false;
        }
        last.put(player, now);
        return true;
    }

    void forget(UUID player) {
        last.remove(player);
    }

    /** Forgets every player, so each is reminded straight away the next time. */
    void clear() {
        last.clear();
    }
}
