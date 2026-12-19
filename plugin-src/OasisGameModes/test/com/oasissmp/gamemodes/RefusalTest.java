package com.oasissmp.gamemodes;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.bukkit.GameMode;
import org.bukkit.event.player.PlayerGameModeChangeEvent.Cause;

/**
 * Checks a denied mode is refused by /gamemode and F3+F4 alone, an allowed one
 * never is, and each mode's permission is the one plugin.yml declares.
 */
public final class RefusalTest {

    private RefusalTest() { }

    public static void main(String[] args) {
        List<String> failures = new ArrayList<>();
        Set<String> trainee = Set.of(
                OasisGameModes.permission(GameMode.SURVIVAL), OasisGameModes.permission(GameMode.SPECTATOR));
        for (Cause cause : Cause.values()) {
            boolean checked = cause == Cause.COMMAND || cause == Cause.GAMEMODE_SWITCHER;
            for (GameMode mode : GameMode.values()) {
                boolean denied = !trainee.contains(OasisGameModes.permission(mode));
                boolean expected = checked && denied;
                if (OasisGameModes.refuses(cause, mode, trainee::contains) != expected) {
                    failures.add(cause + " to " + mode + (expected ? " wasn't refused" : " was refused"));
                }
            }
        }
        for (GameMode mode : GameMode.values()) {
            String permission = OasisGameModes.permission(mode);
            if (!declared().contains(permission)) {
                failures.add(permission + " isn't declared in plugin.yml");
            }
        }

        if (!failures.isEmpty()) {
            failures.forEach(System.err::println);
            System.exit(1);
        }
        System.out.println("RefusalTest: passed");
    }

    private static List<String> declared() {
        try {
            return Files.readAllLines(Path.of("plugin-src/OasisGameModes/plugin.yml")).stream()
                    .map(String::trim)
                    .filter(line -> line.startsWith(OasisGameModes.PERMISSION_PREFIX) && line.endsWith(":"))
                    .map(line -> line.substring(0, line.length() - 1))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
