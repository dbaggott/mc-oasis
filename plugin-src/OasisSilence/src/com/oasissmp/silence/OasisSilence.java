package com.oasissmp.silence;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.tree.LiteralCommandNode;
import de.maxhenkel.voicechat.api.BukkitVoicechatService;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.time.Instant;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * {@code /silence} and {@code /unsilence}, for players with
 * {@value #PERMISSION} and the console. While chat is silenced, only players
 * with the permission can chat, send a message with a command
 * ({@link MessageCommands}) or be heard in voice chat, nearby or in a group.
 * Anyone else is told chat is silenced instead, or voice chat when they talk in it,
 * and both when they join.
 *
 * <p>Silence lasts until {@code /unsilence} or the server stops: it isn't saved.
 */
public final class OasisSilence extends JavaPlugin implements Listener, VoicechatPlugin {

    static final String PERMISSION = "oasissilence.silence";

    private static final Component SILENCED =
            Component.text("Chat is currently silenced.", NamedTextColor.RED);
    private static final Component VOICE_SILENCED =
            Component.text("Voice chat is currently silenced.", NamedTextColor.RED);
    private static final Component BOTH_SILENCED =
            Component.text("Chat and voice chat are currently silenced.", NamedTextColor.RED);

    // Read by chat and the voice thread as well as the main thread.
    private volatile boolean silenced;
    private final Reminders reminders = new Reminders();

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            event.registrar().register(silenceCommand("silence", true),
                    "Silences chat and voice chat for everyone except admins and owners");
            event.registrar().register(silenceCommand("unsilence", false),
                    "Unsilences chat and voice chat for everyone");
        });
        BukkitVoicechatService service =
                getServer().getServicesManager().load(BukkitVoicechatService.class);
        if (service == null) {
            throw new IllegalStateException("Simple Voice Chat's service isn't registered");
        }
        service.registerPlugin(this);
    }

    @Override
    public String getPluginId() {
        return "oasis_silence";
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(MicrophonePacketEvent.class, this::onMicrophone);
    }

    // First, so a message refused for the silence isn't also reported by the
    // chat filter, which skips what's already cancelled.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (refuses(event.getPlayer())) {
            event.setCancelled(true);
            ((Audience) event.getPlayer()).sendMessage(SILENCED);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (MessageCommands.sends(event.getMessage()) && refuses(event.getPlayer())) {
            event.setCancelled(true);
            ((Audience) event.getPlayer()).sendMessage(SILENCED);
        }
    }

    // Dropping a player's microphone packets silences them everywhere: what
    // others hear, nearby or in a group, is made from these. This runs on the
    // voice thread, so the player is told on the main one.
    private void onMicrophone(MicrophonePacketEvent event) {
        if (!silenced) {
            return;
        }
        VoicechatConnection sender = event.getSenderConnection();
        if (sender == null || !(sender.getPlayer().getPlayer() instanceof Player player)
                || !refuses(player)) {
            return;
        }
        event.cancel();
        // isEnabled: packets keep coming while the server stops, after this plugin is disabled.
        if (reminders.due(player.getUniqueId(), Instant.now()) && isEnabled()) {
            getServer().getScheduler().runTask(this, () -> ((Audience) player).sendActionBar(VOICE_SILENCED));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        if (refuses(event.getPlayer())) {
            ((Audience) event.getPlayer()).sendMessage(BOTH_SILENCED);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        reminders.forget(event.getPlayer().getUniqueId());
    }

    private boolean refuses(Player player) {
        return silenced && !player.hasPermission(PERMISSION);
    }

    private LiteralCommandNode<CommandSourceStack> silenceCommand(String name, boolean silence) {
        return Commands.literal(name)
                // Players need the permission even to see the command; the console doesn't.
                .requires(source -> !(source.getSender() instanceof Player)
                        || source.getSender().hasPermission(PERMISSION))
                .executes(context -> setSilenced(context.getSource(), silence))
                .build();
    }

    private int setSilenced(CommandSourceStack source, boolean silence) {
        // Messages go to it as an Audience: CommandSender's own sendMessage
        // overloads reach for BungeeCord's chat classes, which aren't here.
        Audience sender = source.getSender();
        if (silenced == silence) {
            sender.sendMessage(Component.text(
                    silence ? "Chat and voice chat are already silenced."
                            : "Chat and voice chat aren't silenced.", NamedTextColor.YELLOW));
            return 0;
        }
        silenced = silence;
        reminders.clear();
        getLogger().info(source.getSender().getName() + (silence ? " silenced" : " unsilenced") + " chat and voice chat");
        Component notice = silence
                ? Component.text("Chat and voice chat have been silenced.", NamedTextColor.GOLD)
                : Component.text("Chat and voice chat have been unsilenced.", NamedTextColor.GREEN);
        for (Player player : getServer().getOnlinePlayers()) {
            ((Audience) player).sendMessage(notice);
        }
        if (!(source.getSender() instanceof Player)) {
            sender.sendMessage(notice);
        }
        return Command.SINGLE_SUCCESS;
    }
}
