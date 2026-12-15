package com.oasissmp.restrictions;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Who a {@link Restriction} is on: everyone or nobody, whichever was last set,
 * except the players set the other way since. Someone who hasn't joined yet
 * goes with everyone.
 */
record Targets(boolean everyone, Set<UUID> exceptions) {

    static final Targets NOBODY = new Targets(false, Set.of());
    static final Targets EVERYONE = new Targets(true, Set.of());

    Targets {
        exceptions = Set.copyOf(exceptions);
    }

    boolean includes(UUID player) {
        return everyone != exceptions.contains(player);
    }

    /** This, with one player included or not. */
    Targets with(UUID player, boolean included) {
        Set<UUID> changed = new HashSet<>(exceptions);
        if (included == everyone) {
            changed.remove(player);
        } else {
            changed.add(player);
        }
        return new Targets(everyone, changed);
    }
}
