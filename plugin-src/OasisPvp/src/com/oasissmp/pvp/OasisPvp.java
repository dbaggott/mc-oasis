package com.oasissmp.pvp;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.logging.Level;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * {@code /pvp on} and {@code /pvp off}, for every player. Two players can hurt
 * each other only while both have PvP on ({@link Attacks}). It's off for
 * everyone when the server starts, and a player can't turn it off until
 * they've been out of combat for a while ({@link PvpState}). Players with
 * {@value #CONFIG_PERMISSION} and the console set how long with
 * {@code /pvp config wait} ({@link CombatWait}).
 *
 * <p>This is a guardrail, not consent: the server rules still ask for that, so
 * nothing shows a player who else has PvP on.
 */
public final class OasisPvp extends JavaPlugin implements Listener {

    static final String CONFIG_PERMISSION = "oasispvp.config";

    private static final Component NOT_IN_CONSOLE = Component.text("Not available in console.", NamedTextColor.RED);

    private final PvpState state = new PvpState();
    private Path waitFile;
    private int waitSeconds;

    @Override
    public void onEnable() {
        waitFile = getDataPath().resolve(CombatWait.FILE_NAME);
        try {
            waitSeconds = CombatWait.load(waitFile, saved -> getLogger().warning(waitFile + " says '" + saved
                    + "', which isn't a wait from 0 to " + CombatWait.MAX_SECONDS + " seconds; using the default"));
        } catch (IOException e) {
            // The default rather than failing to enable, which would let everyone hurt everyone.
            getLogger().log(Level.SEVERE, "Couldn't read " + waitFile + "; using the default wait", e);
            waitSeconds = CombatWait.DEFAULT_SECONDS;
        }
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(new Attacks(this, state), this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register(Commands.literal("pvp")
                        .executes(context -> report(context.getSource()))
                        .then(Commands.literal("on").executes(context -> turnOn(context.getSource())))
                        .then(Commands.literal("off").executes(context -> turnOff(context.getSource())))
                        .then(Commands.literal("config")
                                // Players need the permission even to see it; the console doesn't.
                                .requires(source -> !(source.getSender() instanceof Player)
                                        || source.getSender().hasPermission(CONFIG_PERMISSION))
                                .executes(context -> reportWait(context.getSource()))
                                .then(Commands.literal("wait")
                                        .executes(context -> reportWait(context.getSource()))
                                        .then(Commands.argument("seconds",
                                                        IntegerArgumentType.integer(0, CombatWait.MAX_SECONDS))
                                                .executes(context -> setWait(context.getSource(),
                                                        IntegerArgumentType.getInteger(context, "seconds"))))))
                        .build(), "Enables or disables PvP between you and others who have it enabled"));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        state.join(event.getPlayer().getUniqueId(), Instant.now());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        state.leave(event.getPlayer().getUniqueId(), Instant.now());
    }

    // Messages go to a sender as an Audience: CommandSender's own sendMessage
    // overloads reach for BungeeCord's chat classes, which aren't here.

    private int report(CommandSourceStack source) {
        Audience sender = source.getSender();
        if (!(source.getSender() instanceof Player player)) {
            sender.sendMessage(NOT_IN_CONSOLE);
            return 0;
        }
        sender.sendMessage(describe(state.isOn(player.getUniqueId())));
        return Command.SINGLE_SUCCESS;
    }

    private int turnOn(CommandSourceStack source) {
        Audience sender = source.getSender();
        if (!(source.getSender() instanceof Player player)) {
            sender.sendMessage(NOT_IN_CONSOLE);
            return 0;
        }
        state.turnOn(player.getUniqueId());
        sender.sendMessage(describe(true));
        return Command.SINGLE_SUCCESS;
    }

    private int turnOff(CommandSourceStack source) {
        Audience sender = source.getSender();
        if (!(source.getSender() instanceof Player player)) {
            sender.sendMessage(NOT_IN_CONSOLE);
            return 0;
        }
        UUID id = player.getUniqueId();
        Duration left = state.turnOff(id, Duration.ofSeconds(waitSeconds), Instant.now());
        if (!left.isZero()) {
            // Rounded up, so it never says 0 seconds.
            long seconds = left.plusSeconds(1).minusNanos(1).toSeconds();
            sender.sendMessage(Component.text("You cannot end PvP while still in combat. " + seconds(seconds)
                    + " left.", NamedTextColor.RED));
            return 0;
        }
        sender.sendMessage(describe(false));
        return Command.SINGLE_SUCCESS;
    }

    private static Component describe(boolean on) {
        return on
                ? Component.text("PvP is on: you and other players with PvP on can hurt each other.",
                        NamedTextColor.GOLD)
                : Component.text("PvP is off: you and other players can't hurt each other.", NamedTextColor.GREEN);
    }

    private int reportWait(CommandSourceStack source) {
        ((Audience) source.getSender()).sendMessage(Component.text("Players can turn PvP off " + seconds(waitSeconds)
                + " after combat.", NamedTextColor.GREEN));
        return Command.SINGLE_SUCCESS;
    }

    // Takes effect at once, for players already waiting too.
    private int setWait(CommandSourceStack source, int seconds) {
        waitSeconds = seconds;
        getLogger().info(source.getSender().getName() + " set the wait after combat to " + seconds(seconds));
        try {
            CombatWait.save(waitFile, seconds);
        } catch (IOException e) {
            getLogger().log(Level.SEVERE, "Couldn't save " + waitFile + "; the change lasts until a restart", e);
            ((Audience) source.getSender()).sendMessage(Component.text(
                    "The wait couldn't be saved, so it lasts until a restart.", NamedTextColor.RED));
        }
        return reportWait(source);
    }

    private static String seconds(long seconds) {
        return seconds + (seconds == 1 ? " second" : " seconds");
    }
}
