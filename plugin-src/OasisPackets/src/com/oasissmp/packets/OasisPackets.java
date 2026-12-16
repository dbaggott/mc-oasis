package com.oasissmp.packets;

import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.connection.UserConnection;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Lifts Paper's and ViaVersion's packet limits for players with
 * {@code oasispackets.unlimited}, which ops have by default, so pasting a
 * schematic with Litematica, which sends a command for each block or run of
 * blocks, doesn't get them kicked for exceeding the packet rate.
 *
 * <p>Paper's {@code packet-limiter} setting is one limit for every player. Each
 * connection counts its packets against it in a counter of its own, which is
 * null, and so not checked, when the limit is off. This sets a player's to null
 * as they join. The limits Paper has for single kinds of packet still apply.
 *
 * <p>ViaVersion has a limit of its own, lower than Paper's, which it checks for
 * every client, whatever its version. Its API switches that off per connection.
 *
 * <p>The permission is read on joining only: a player given or losing it while
 * online has to rejoin.
 */
public final class OasisPackets extends JavaPlugin implements Listener {

    private static final String UNLIMITED = "oasispackets.unlimited";

    private Method handle;
    private Field listener;
    private Field connection;
    private Field packetCounter;
    private Field packetCounterLock;

    // No API reaches the counter, so it's found by reflection, all of it here:
    // a Paper build without it fails as the plugin enables, not as staff join.
    @Override
    public void onEnable() {
        try {
            handle = Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer").getMethod("getHandle");
            listener = Class.forName("net.minecraft.server.level.ServerPlayer").getField("connection");
            connection = Class.forName("net.minecraft.server.network.ServerCommonPacketListenerImpl")
                    .getField("connection");
            Class<?> connectionClass = Class.forName("net.minecraft.network.Connection");
            packetCounter = connectionClass.getDeclaredField("allPacketCounts");
            packetCounter.setAccessible(true);
            packetCounterLock = connectionClass.getDeclaredField("PACKET_LIMIT_LOCK");
            packetCounterLock.setAccessible(true);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("This Paper build doesn't count packets where OasisPackets looks", e);
        }
        getServer().getPluginManager().registerEvents(this, this);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) throws ReflectiveOperationException {
        Player player = event.getPlayer();
        if (player.hasPermission(UNLIMITED)) {
            Object playerConnection = connection.get(listener.get(handle.invoke(player)));
            // Paper's network thread reads the counter more than once under this lock.
            synchronized (packetCounterLock.get(playerConnection)) {
                packetCounter.set(playerConnection, null);
            }
            // Null for a connection ViaVersion isn't handling, which it doesn't limit either.
            UserConnection viaConnection =
                    Via.getManager().getConnectionManager().getServerConnection(player.getUniqueId());
            if (viaConnection != null) {
                viaConnection.getPacketTracker().setPacketLimiterEnabled(false);
            }
            getLogger().info("Lifted the packet limits for " + player.getName()
                    + (viaConnection != null ? ": Paper's and ViaVersion's" : ": Paper's; ViaVersion isn't handling the connection"));
        }
    }
}
