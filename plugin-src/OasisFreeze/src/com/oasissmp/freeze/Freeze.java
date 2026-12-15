package com.oasissmp.freeze;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Who is frozen: everyone or nobody, whichever was last set, except the
 * players set the other way since. Someone who hasn't joined yet goes with
 * everyone.
 */
record Freeze(boolean everyone, Set<UUID> exceptions) {

    static final Freeze NOBODY = new Freeze(false, Set.of());
    static final Freeze EVERYONE = new Freeze(true, Set.of());

    Freeze {
        exceptions = Set.copyOf(exceptions);
    }

    boolean includes(UUID player) {
        return everyone != exceptions.contains(player);
    }

    /** This, with one player frozen or not. */
    Freeze with(UUID player, boolean frozen) {
        Set<UUID> changed = new HashSet<>(exceptions);
        if (frozen == everyone) {
            changed.remove(player);
        } else {
            changed.add(player);
        }
        return new Freeze(everyone, changed);
    }
}
