package com.oasissmp.pvp;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Who has PvP on, and how long since each was last in combat. Nothing is
 * saved, so PvP is off for everyone when the server starts. Until it stops,
 * leaving changes nothing: time since combat is counted on a clock of each
 * player's own, which runs only while they're online.
 */
final class PvpState {

    private final Set<UUID> on = new HashSet<>();
    private final Map<UUID, Instant> joined = new HashMap<>();
    // Time online before the current visit.
    private final Map<UUID, Duration> earlierVisits = new HashMap<>();
    // When each was last in combat, on their own clock.
    private final Map<UUID, Duration> lastCombat = new HashMap<>();

    void join(UUID player, Instant now) {
        joined.put(player, now);
    }

    void leave(UUID player, Instant now) {
        earlierVisits.put(player, timeOnline(player, now));
        joined.remove(player);
    }

    /** Whether the player has been online since the server started. */
    boolean hasJoined(UUID player) {
        return joined.containsKey(player) || earlierVisits.containsKey(player);
    }

    boolean isOn(UUID player) {
        return on.contains(player);
    }

    void turnOn(UUID player) {
        on.add(player);
    }

    /**
     * Turns PvP off for the player, unless they were in combat less than
     * {@code wait} ago. Returns what is left of the wait: zero if PvP is now off.
     */
    Duration turnOff(UUID player, Duration wait, Instant now) {
        Duration left = combatLeft(player, wait, now);
        if (left.isZero()) {
            on.remove(player);
        }
        return left;
    }

    /** Players can always hurt themselves. */
    boolean canHurt(UUID attacker, UUID victim) {
        return attacker.equals(victim) || isOn(attacker) && isOn(victim);
    }

    /** Puts both in combat, unless the player hurt themselves. */
    void hurt(UUID attacker, UUID victim, Instant now) {
        if (!attacker.equals(victim)) {
            lastCombat.put(attacker, timeOnline(attacker, now));
            lastCombat.put(victim, timeOnline(victim, now));
        }
    }

    void endCombat(UUID player) {
        lastCombat.remove(player);
    }

    private Duration combatLeft(UUID player, Duration wait, Instant now) {
        Duration combat = lastCombat.get(player);
        if (!isOn(player) || combat == null) {
            return Duration.ZERO;
        }
        Duration left = combat.plus(wait).minus(timeOnline(player, now));
        return left.isNegative() ? Duration.ZERO : left;
    }

    private Duration timeOnline(UUID player, Instant now) {
        Duration earlier = earlierVisits.getOrDefault(player, Duration.ZERO);
        Instant since = joined.get(player);
        return since == null ? earlier : earlier.plus(Duration.between(since, now));
    }
}
