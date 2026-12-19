package com.oasissmp.restrictions;

import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import io.papermc.paper.event.player.AsyncChatEvent;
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
 * Silence, put on with {@code /silence} and lifted with {@code /unsilence}, as
 * a {@link Restriction} with {@value #PERMISSION}. A silenced player can't
 * chat, send a message with a command ({@link MessageCommands}) or be heard in
 * voice chat, nearby or in a group. They're told so when they try, and when
 * they join.
 */
final class Silencing implements Listener, VoicechatPlugin {

    static final String PERMISSION = "oasissilence.silence";

    private static final Component SILENCED =
            Component.text("Chat is currently silenced.", NamedTextColor.RED);
    private static final Component VOICE_SILENCED =
            Component.text("Voice chat is currently silenced.", NamedTextColor.RED);
    private static final Component BOTH_SILENCED =
            Component.text("Chat and voice chat are currently silenced.", NamedTextColor.RED);
    private static final Component YOU_SILENCED =
            Component.text("You are currently silenced.", NamedTextColor.RED);

    private final JavaPlugin plugin;
    private final Restriction silence;
    private final Reminders reminders = new Reminders();

    Silencing(JavaPlugin plugin) {
        this.plugin = plugin;
        silence = new Restriction(plugin.getServer(), plugin.getLogger(), PERMISSION, new SilenceWording(),
                (player, on) -> reminders.forget(player.getUniqueId()));
    }

    Restriction restriction() {
        return silence;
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
        Component refusal = refusal(event.getPlayer(), SILENCED);
        if (refusal != null) {
            event.setCancelled(true);
            ((Audience) event.getPlayer()).sendMessage(refusal);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (!MessageCommands.sends(event.getMessage())) {
            return;
        }
        Component refusal = refusal(event.getPlayer(), SILENCED);
        if (refusal != null) {
            event.setCancelled(true);
            ((Audience) event.getPlayer()).sendMessage(refusal);
        }
    }

    // Dropping a player's microphone packets silences them everywhere: what
    // others hear, nearby or in a group, is made from these. This runs on the
    // voice thread, so the player is told on the main one.
    private void onMicrophone(MicrophonePacketEvent event) {
        VoicechatConnection sender = event.getSenderConnection();
        if (sender == null || !(sender.getPlayer().getPlayer() instanceof Player player)) {
            return;
        }
        Component refusal = refusal(player, VOICE_SILENCED);
        if (refusal == null) {
            return;
        }
        event.cancel();
        // isEnabled: packets keep coming while the server stops, after the plugin is disabled.
        if (reminders.due(player.getUniqueId(), Instant.now()) && plugin.isEnabled()) {
            plugin.getServer().getScheduler().runTask(plugin, () -> ((Audience) player).sendActionBar(refusal));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Component refusal = refusal(event.getPlayer(), BOTH_SILENCED);
        if (refusal != null) {
            ((Audience) event.getPlayer()).sendMessage(refusal);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        reminders.forget(event.getPlayer().getUniqueId());
    }

    /**
     * What to tell the player if they're silenced: {@code everyone} if everyone
     * is, or that they are. Null if they aren't.
     */
    private Component refusal(Player player, Component everyone) {
        Targets current = silence.targets();
        if (!current.includes(player.getUniqueId()) || silence.exempt(player)) {
            return null;
        }
        return current.everyone() ? everyone : YOU_SILENCED;
    }

    private static final class SilenceWording implements Restriction.Wording {

        @Override
        public Component everyoneAlready(boolean on) {
            return Component.text(on ? "Chat and voice chat are already silenced."
                    : "Chat and voice chat aren't silenced.", NamedTextColor.YELLOW);
        }

        @Override
        public Component everyone(boolean on) {
            return on
                    ? Component.text("Chat and voice chat have been temporarily silenced.", NamedTextColor.GOLD)
                    : Component.text("Chat and voice chat have been unsilenced.", NamedTextColor.GREEN);
        }

        @Override
        public Component playerAlready(String name, boolean on) {
            return Component.text(name + (on ? " is already silenced." : " isn't silenced."), NamedTextColor.YELLOW);
        }

        @Override
        public Component player(String name, boolean on) {
            return on
                    ? Component.text(name + " has been temporarily silenced.", NamedTextColor.GOLD)
                    : Component.text(name + " has been unsilenced.", NamedTextColor.GREEN);
        }

        @Override
        public Component you(boolean on) {
            return on
                    ? Component.text("You have been temporarily silenced.", NamedTextColor.GOLD)
                    : Component.text("You have been unsilenced.", NamedTextColor.GREEN);
        }

        @Override
        public Component exempt(String name) {
            return Component.text(name + " can't be silenced: moderators and owners never are.", NamedTextColor.RED);
        }

        @Override
        public String logged(String sender, String target, boolean on) {
            return sender + (on ? " silenced " : " unsilenced ") + (target == null ? "chat and voice chat" : target);
        }
    }
}
