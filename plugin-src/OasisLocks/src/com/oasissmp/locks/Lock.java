package com.oasissmp.locks;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Who owns a chest, barrel or shulker box, and who and what else can use it
 * while it's locked. Unlocked, it's open to everyone and everything, and the
 * rest is kept for when it's locked again.
 */
record Lock(UUID owner, boolean locked, Set<UUID> allowed, boolean hoppers, boolean golems) {

    Lock {
        allowed = Collections.unmodifiableSet(new LinkedHashSet<>(allowed));
    }

    /** What storage gets as a player places it. */
    static Lock placedBy(UUID owner) {
        return new Lock(owner, true, Set.of(), false, false);
    }

    boolean opensFor(UUID player) {
        return !locked || player.equals(owner) || allowed.contains(player);
    }

    boolean breaksFor(UUID player) {
        return !locked || player.equals(owner);
    }

    boolean letsHoppersTake() {
        return !locked || hoppers;
    }

    boolean letsGolemsUse() {
        return !locked || golems;
    }

    Lock withLocked(boolean value) {
        return new Lock(owner, value, allowed, hoppers, golems);
    }

    Lock withHoppers(boolean value) {
        return new Lock(owner, locked, allowed, value, golems);
    }

    Lock withGolems(boolean value) {
        return new Lock(owner, locked, allowed, hoppers, value);
    }

    Lock withAllowed(UUID player, boolean value) {
        Set<UUID> changed = new LinkedHashSet<>(allowed);
        if (value) {
            changed.add(player);
        } else {
            changed.remove(player);
        }
        return new Lock(owner, locked, changed, hoppers, golems);
    }
}
