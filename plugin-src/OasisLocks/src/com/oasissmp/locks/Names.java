package com.oasissmp.locks;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

/**
 * The name each player who has joined was last on under. Read once at start:
 * the server keeps each in a file of its own.
 */
final class Names implements Listener {

    private final Map<UUID, String> names = new ConcurrentHashMap<>();

    Names(Server server) {
        for (var player : server.getOfflinePlayers()) {
            if (player.getName() != null) {
                names.put(player.getUniqueId(), player.getName());
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        names.put(player.getUniqueId(), player.getName());
    }

    String of(UUID player) {
        return names.getOrDefault(player, "another player");
    }

    /** Everyone, by name. */
    List<UUID> everyone() {
        return names.entrySet().stream()
                .sorted(Map.Entry.comparingByValue(String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder())))
                .map(Map.Entry::getKey).toList();
    }
}
