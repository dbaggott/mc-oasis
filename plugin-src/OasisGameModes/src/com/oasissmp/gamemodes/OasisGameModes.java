package com.oasissmp.gamemodes;

import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.GameMode;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Keeps a player out of each game mode whose {@code oasisgamemodes.<mode>}
 * permission they're denied, when /gamemode or the F3+F4 switcher would put
 * them in it. Paper lets anyone with {@code minecraft.command.gamemode} use
 * both for every mode. Everyone has each mode's permission unless a group
 * denies it, and changes made by plugins, such as going on duty, are let
 * through.
 *
 * <p>Paper shows the refusal to whoever ran the command or pressed F3+F4.
 */
public final class OasisGameModes extends JavaPlugin implements Listener {

    static final String PERMISSION_PREFIX = "oasisgamemodes.";

    private static final Set<PlayerGameModeChangeEvent.Cause> CHECKED = Set.of(
            PlayerGameModeChangeEvent.Cause.COMMAND, PlayerGameModeChangeEvent.Cause.GAMEMODE_SWITCHER);

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onGameModeChange(PlayerGameModeChangeEvent event) {
        GameMode mode = event.getNewGameMode();
        if (refuses(event.getCause(), mode, event.getPlayer()::hasPermission)) {
            event.setCancelled(true);
            event.cancelMessage(Component.text(
                    event.getPlayer().getName() + " isn't allowed in " + label(mode) + " mode.",
                    NamedTextColor.RED));
        }
    }

    static boolean refuses(PlayerGameModeChangeEvent.Cause cause, GameMode mode, Predicate<String> hasPermission) {
        return CHECKED.contains(cause) && !hasPermission.test(permission(mode));
    }

    static String permission(GameMode mode) {
        return PERMISSION_PREFIX + mode.name().toLowerCase(Locale.ROOT);
    }

    private static String label(GameMode mode) {
        String name = mode.name().toLowerCase(Locale.ROOT);
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }
}
