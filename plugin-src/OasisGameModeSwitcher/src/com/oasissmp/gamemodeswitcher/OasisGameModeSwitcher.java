package com.oasissmp.gamemodeswitcher;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityStatus;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.event.user.UserDataRecalculateEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.geysermc.geyser.api.GeyserApi;

/**
 * Opens the F3+F4 game mode switcher to Java players who aren't ops but have
 * {@value #PERMISSION}. Paper already accepts the switch from them on that
 * permission; only the client refuses, since it opens the switcher only at op
 * level 2 or above.
 *
 * <p>The client learns its op level from an entity event the server sends the
 * player about themselves, whose status is {@value #OP_LEVEL_0} plus the level.
 * The server takes the level from the ops list alone and sends it again at
 * respawn, world change and op changes, so each one under level 2 is raised to
 * 2 on its way to a player with the permission. Bedrock players are left out:
 * Geyser makes a player at level 2 a Bedrock operator, and Bedrock has no
 * switcher.
 */
public final class OasisGameModeSwitcher extends JavaPlugin implements Listener {

    static final String PERMISSION = "minecraft.command.gamemode";
    static final int OP_LEVEL_0 = 24;
    static final int OP_LEVEL_2 = 26;

    // Online players whose op level is raised. The packet listener reads it on
    // network threads.
    private final Set<UUID> switchers = ConcurrentHashMap.newKeySet();
    private PacketListenerCommon opLevelRaiser;

    @Override
    public void onEnable() {
        LuckPerms luckPerms = getServer().getServicesManager().load(LuckPerms.class);
        if (luckPerms == null) {
            throw new IllegalStateException("LuckPerms' API isn't registered");
        }
        // Subscribed as this plugin, so LuckPerms drops it when the plugin disables.
        luckPerms.getEventBus().subscribe(this, UserDataRecalculateEvent.class,
                event -> onRecalculate(event.getUser().getUniqueId()));
        opLevelRaiser = PacketEvents.getAPI().getEventManager()
                .registerListener(new OpLevelRaiser(), PacketListenerPriority.NORMAL);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getOnlinePlayers().forEach(this::refresh);
    }

    @Override
    public void onDisable() {
        if (opLevelRaiser != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(opLevelRaiser);
        }
        switchers.clear();
    }

    // The server sends the player's op level before this, while they aren't
    // yet a switcher, so refresh sends it again.
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        refresh(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        switchers.remove(event.getPlayer().getUniqueId());
    }

    // LuckPerms recalculates off the main thread; the player is checked on it.
    private void onRecalculate(UUID playerId) {
        getServer().getScheduler().runTask(this, () -> {
            Player player = getServer().getPlayer(playerId);
            if (player != null) {
                refresh(player);
            }
        });
    }

    // Tells the client its new level when the player becomes a switcher or
    // stops being one. An op's real level comes from the ops list, which this
    // can't read, so an op is left with the one the server sent.
    private void refresh(Player player) {
        UUID id = player.getUniqueId();
        boolean switcher = player.hasPermission(PERMISSION) && !GeyserApi.api().isBedrockPlayer(id);
        boolean changed = switcher ? switchers.add(id) : switchers.remove(id);
        if (changed && !player.isOp()) {
            PacketEvents.getAPI().getPlayerManager().sendPacket(player,
                    new WrapperPlayServerEntityStatus(player.getEntityId(), switcher ? OP_LEVEL_2 : OP_LEVEL_0));
        }
    }

    /** The op-level status a switcher's client is sent in place of {@code status}. */
    static int switcherStatus(int status) {
        return status >= OP_LEVEL_0 && status < OP_LEVEL_2 ? OP_LEVEL_2 : status;
    }

    private final class OpLevelRaiser implements PacketListener {

        @Override
        public void onPacketSend(PacketSendEvent event) {
            if (event.getPacketType() != PacketType.Play.Server.ENTITY_STATUS) {
                return;
            }
            UUID id = event.getUser().getUUID();
            if (id == null || !switchers.contains(id)) {
                return;
            }
            WrapperPlayServerEntityStatus packet = new WrapperPlayServerEntityStatus(event);
            // Statuses 24 to 28 mean an op level only on the player's own entity.
            if (packet.getEntityId() != event.getUser().getEntityId()) {
                return;
            }
            int status = switcherStatus(packet.getStatus());
            if (status != packet.getStatus()) {
                packet.setStatus(status);
                event.markForReEncode(true);
            }
        }
    }
}
