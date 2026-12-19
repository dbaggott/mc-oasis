package com.oasissmp.gamemodes;

import java.util.Locale;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Refuses a /gamemode or F3+F4 change into a game mode whose
 * {@code oasisgamemodes.<mode>} permission is denied to the player being
 * changed or to the player who ran the command. Paper lets anyone with
 * {@code minecraft.command.gamemode} put anyone in every mode. Everyone has
 * each mode's permission unless a group denies it, and changes made by
 * plugins, such as going on duty, are let through.
 *
 * <p>Paper shows the refusal to whoever ran the command or pressed F3+F4.
 */
public final class OasisGameModes extends JavaPlugin implements Listener {

    static final String PERMISSION_PREFIX = "oasisgamemodes.";

    // The player whose command is running. Paper runs a player's command
    // straight after its preprocess event, so a COMMAND change in the same tick
    // is theirs; the console and command blocks don't fire that event.
    private Player commandSender;
    private int commandTick = -1;

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        commandSender = event.getPlayer();
        commandTick = getServer().getCurrentTick();
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onGameModeChange(PlayerGameModeChangeEvent event) {
        Player player = event.getPlayer();
        Player sender = event.getCause() == PlayerGameModeChangeEvent.Cause.COMMAND
                && commandTick == getServer().getCurrentTick() ? commandSender : null;
        GameMode mode = event.getNewGameMode();
        Component refusal;
        if (refuses(event.getCause(), mode, player::hasPermission)) {
            boolean own = event.getCause() == PlayerGameModeChangeEvent.Cause.GAMEMODE_SWITCHER || sender == player;
            refusal = own
                    ? Component.text("You're not allowed in " + mode.name().toLowerCase(Locale.ROOT) + " mode.")
                    : Component.text(player.getName() + " isn't allowed in " + label(mode) + " mode.");
        } else if (sender != null && refuses(event.getCause(), mode, sender::hasPermission)) {
            refusal = Component.text("You can't put players in " + label(mode) + " mode.");
        } else {
            return;
        }
        event.setCancelled(true);
        event.cancelMessage(refusal.color(NamedTextColor.RED));
    }

    static boolean refuses(PlayerGameModeChangeEvent.Cause cause, GameMode mode, Predicate<String> hasPermission) {
        return (cause == PlayerGameModeChangeEvent.Cause.COMMAND
                || cause == PlayerGameModeChangeEvent.Cause.GAMEMODE_SWITCHER)
                && !hasPermission.test(permission(mode));
    }

    static String permission(GameMode mode) {
        return PERMISSION_PREFIX + mode.name().toLowerCase(Locale.ROOT);
    }

    private static String label(GameMode mode) {
        String name = mode.name().toLowerCase(Locale.ROOT);
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }
}
