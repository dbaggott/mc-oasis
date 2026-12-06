package com.oasissmp.silence;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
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
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * {@code /silence} and {@code /unsilence}, of everyone or of the player named,
 * for players with {@value #PERMISSION} and the console. A silenced player
 * can't chat, send a message with a command ({@link MessageCommands}) or be
 * heard in voice chat, nearby or in a group. They're told so when they try,
 * and when they join. Players with the permission are never silenced.
 *
 * <p>Without a player, each command does to everyone what it does to one, so it
 * overrides whatever was set for a player before it. {@link Silence} has who
 * that leaves silenced.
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
    private static final Component YOU_SILENCED =
            Component.text("You are currently silenced.", NamedTextColor.RED);

    // Read by chat and the voice thread as well as the main thread.
    private volatile Silence silence = Silence.NOBODY;
    private final Reminders reminders = new Reminders();

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            event.registrar().register(silenceCommand("silence", true),
                    "Silences chat and voice chat for a player, or everyone, except admins and owners");
            event.registrar().register(silenceCommand("unsilence", false),
                    "Unsilences chat and voice chat for a player, or everyone");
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
        // isEnabled: packets keep coming while the server stops, after this plugin is disabled.
        if (reminders.due(player.getUniqueId(), Instant.now()) && isEnabled()) {
            getServer().getScheduler().runTask(this, () -> ((Audience) player).sendActionBar(refusal));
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
        Silence current = silence;
        if (!current.includes(player.getUniqueId()) || player.hasPermission(PERMISSION)) {
            return null;
        }
        return current.everyone() ? everyone : YOU_SILENCED;
    }

    private LiteralCommandNode<CommandSourceStack> silenceCommand(String name, boolean silenced) {
        return Commands.literal(name)
                // Players need the permission even to see the command; the console doesn't.
                .requires(source -> !(source.getSender() instanceof Player)
                        || source.getSender().hasPermission(PERMISSION))
                .executes(context -> setEveryone(context.getSource(), silenced))
                // A name rather than a player argument, which takes only players online,
                // and greedy because a word is ASCII only, which a Bedrock name may not be.
                .then(Commands.argument("player", StringArgumentType.greedyString())
                        .suggests((context, builder) -> {
                            String typed = builder.getRemainingLowerCase();
                            changeable(silenced)
                                    .filter(player -> player.toLowerCase(Locale.ROOT).startsWith(typed))
                                    .forEach(builder::suggest);
                            return builder.buildFuture();
                        })
                        .executes(context -> setPlayer(context.getSource(),
                                StringArgumentType.getString(context, "player"), silenced)))
                .build();
    }

    /** The names of the players online the command would change, and of those silenced alone who have left. */
    private Stream<String> changeable(boolean silenced) {
        Silence current = silence;
        Stream<String> online = getServer().getOnlinePlayers().stream()
                .filter(player -> current.includes(player.getUniqueId()) != silenced
                        && !player.hasPermission(PERMISSION))
                .map(Player::getName);
        if (silenced || current.everyone()) {
            return online;
        }
        Stream<String> left = current.exceptions().stream()
                .map(getServer()::getOfflinePlayer)
                .filter(player -> !player.isOnline())
                .map(OfflinePlayer::getName)
                .filter(Objects::nonNull);
        return Stream.concat(online, left);
    }

    // Messages go to a sender as an Audience: CommandSender's own sendMessage
    // overloads reach for BungeeCord's chat classes, which aren't here.

    private int setEveryone(CommandSourceStack source, boolean silenced) {
        Audience sender = source.getSender();
        Silence before = silence;
        Silence after = silenced ? Silence.EVERYONE : Silence.NOBODY;
        if (before.equals(after)) {
            sender.sendMessage(Component.text(
                    silenced ? "Chat and voice chat are already silenced."
                            : "Chat and voice chat aren't silenced.", NamedTextColor.YELLOW));
            return 0;
        }
        silence = after;
        reminders.clear();
        getLogger().info(source.getSender().getName() + (silenced ? " silenced" : " unsilenced") + " chat and voice chat");
        Component notice = silenced
                ? Component.text("Chat and voice chat have been temporarily silenced.", NamedTextColor.GOLD)
                : Component.text("Chat and voice chat have been unsilenced.", NamedTextColor.GREEN);
        boolean announce = before.everyone() != silenced;
        for (Player player : getServer().getOnlinePlayers()) {
            if (player.equals(source.getSender())) {
                continue;
            }
            if (announce) {
                ((Audience) player).sendMessage(notice);
            } else if (before.includes(player.getUniqueId()) != silenced && !player.hasPermission(PERMISSION)) {
                tell(player, silenced);
            }
        }
        sender.sendMessage(notice);
        return Command.SINGLE_SUCCESS;
    }

    private int setPlayer(CommandSourceStack source, String name, boolean silenced) {
        Audience sender = source.getSender();
        Player online = getServer().getPlayerExact(name);
        // Only someone online can be silenced, but they can be unsilenced after they leave.
        OfflinePlayer target = online != null || silenced ? online : getServer().getOfflinePlayerIfCached(name);
        if (target == null) {
            sender.sendMessage(Component.text(
                    silenced ? name + " isn't online." : "No player called " + name + " has joined.",
                    NamedTextColor.RED));
            return 0;
        }
        String targetName = target.getName() == null ? name : target.getName();
        if (online != null && online.hasPermission(PERMISSION)) {
            sender.sendMessage(Component.text(
                    targetName + " can't be silenced: admins and owners never are.", NamedTextColor.RED));
            return 0;
        }
        UUID id = target.getUniqueId();
        if (silence.includes(id) == silenced) {
            sender.sendMessage(Component.text(
                    targetName + (silenced ? " is already silenced." : " isn't silenced."), NamedTextColor.YELLOW));
            return 0;
        }
        silence = silence.with(id, silenced);
        reminders.forget(id);
        getLogger().info(source.getSender().getName() + (silenced ? " silenced " : " unsilenced ") + targetName);
        if (online != null) {
            tell(online, silenced);
        }
        sender.sendMessage(silenced
                ? Component.text(targetName + " has been temporarily silenced.", NamedTextColor.GOLD)
                : Component.text(targetName + " has been unsilenced.", NamedTextColor.GREEN));
        return Command.SINGLE_SUCCESS;
    }

    private static void tell(Player player, boolean silenced) {
        ((Audience) player).sendMessage(silenced
                ? Component.text("You have been temporarily silenced.", NamedTextColor.GOLD)
                : Component.text("You have been unsilenced.", NamedTextColor.GREEN));
    }
}
