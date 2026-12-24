package com.oasissmp.locks;

import java.util.Arrays;
import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;

/** Players' names and ids, for everyone who has joined, online or not. */
final class Names {

    private final Server server;

    Names(Server server) {
        this.server = server;
    }

    String of(UUID player) {
        String name = server.getOfflinePlayer(player).getName();
        return name == null ? "another player" : name;
    }

    Optional<UUID> find(String name) {
        // The server's cache first: reading everyone's saved name takes a file
        // each. Of several players saved under a name, the last one on has it now.
        return Optional.<OfflinePlayer>ofNullable(server.getPlayerExact(name))
                .or(() -> Optional.ofNullable(server.getOfflinePlayerIfCached(name))
                        .filter(OfflinePlayer::hasPlayedBefore))
                .or(() -> Arrays.stream(server.getOfflinePlayers())
                        .filter(player -> name.equalsIgnoreCase(player.getName()))
                        .max(Comparator.comparingLong(OfflinePlayer::getLastSeen)))
                .map(OfflinePlayer::getUniqueId);
    }
}
