package com.oasissmp.locks;

import java.util.Arrays;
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
        return Optional.<OfflinePlayer>ofNullable(server.getPlayerExact(name))
                .or(() -> Arrays.stream(server.getOfflinePlayers())
                        .filter(player -> name.equalsIgnoreCase(player.getName())).findFirst())
                .map(OfflinePlayer::getUniqueId);
    }
}
