package com.oasissmp.silence;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Who is silenced: everyone or nobody, whichever was last set, except the
 * players set the other way since. Someone who hasn't joined yet goes with
 * everyone.
 */
record Silence(boolean everyone, Set<UUID> exceptions) {

    static final Silence NOBODY = new Silence(false, Set.of());
    static final Silence EVERYONE = new Silence(true, Set.of());

    Silence {
        exceptions = Set.copyOf(exceptions);
    }

    boolean includes(UUID player) {
        return everyone != exceptions.contains(player);
    }

    /** This, with one player silenced or not. */
    Silence with(UUID player, boolean silenced) {
        Set<UUID> changed = new HashSet<>(exceptions);
        if (silenced == everyone) {
            changed.remove(player);
        } else {
            changed.add(player);
        }
        return new Silence(everyone, changed);
    }
}
