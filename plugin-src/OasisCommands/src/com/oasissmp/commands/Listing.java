package com.oasissmp.commands;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Which commands {@code /commands} lists: every command of the repo's own
 * plugins, each named Oasis-something, and the few others in {@link #OTHERS},
 * each only where its sender passes the command's own requirement. A
 * subcommand that refuses the sender past that, as {@code /locatorbar} refuses
 * the console, doesn't keep it out. {@code /commands} itself is left out.
 */
final class Listing {

    static final String NAME = "commands";

    /**
     * A command the server knows, by the label it's known by, its own name,
     * the plugin that registered it, and its description. The plugin is null
     * for a command that names none: the server's own, such as {@code /tp} or
     * {@code /version}, and any a plugin registered without naming itself.
     */
    record Known(String label, String name, String plugin, String description) { }

    /** A line of the listing. */
    record Entry(String command, String description) { }

    /** What the sender of {@code /commands} can use. */
    interface Sender {

        /** Whether the sender passes the requirement of the command of this name. */
        boolean canUse(String name);

        boolean hasPermission(String permission);
    }

    /**
     * A command of another plugin, or of the server where {@code plugin} is
     * null, that players should know about, with a description of its own: the
     * plugin's is no help. {@code command} is what the listing shows and
     * clicking it types: a command's name, or its name and a subcommand. A
     * subcommand's plugin guards it with {@code permission}, which the sender
     * must have as well; a command's own requirement covers it, so it has none.
     */
    record Other(String command, String plugin, String permission, String description) {

        /** The name of the command the server knows: the first word of {@code command}. */
        String name() {
            int space = command.indexOf(' ');
            return space < 0 ? command : command.substring(0, space);
        }
    }

    static final List<Other> OTHERS = List.of(
            new Other("ban", "LibertyBans", null, "Bans a player for a specified time"),
            new Other("endersee", "InvSeePlusPlus", null, "View and modify a player's ender chest"),
            new Other("graves", "Graves", null, "Lists your graves and where they are"),
            new Other("grim spectate", "GrimAC", "grim.spectate",
                    "Changes your game mode to spectator and teleports you to a specified player"),
            new Other("invsee", "InvSeePlusPlus", null, "View and modify a player's inventory"),
            new Other("mute", "LibertyBans", null, "Mutes a player for a specified time"),
            new Other("tp", null, null, "Teleports one player to another player"));

    private static final String PREFIX = "Oasis";

    private Listing() { }

    /**
     * The commands to list, by command. A command is listed only under the
     * plain label that is its own name, so not under an alias, a namespaced
     * label such as {@code oasisend:end}, or a label another plugin's command
     * took from it. A command known more than once is listed once, as first
     * known.
     */
    static List<Entry> select(Collection<Known> known, Sender sender) {
        Map<String, Entry> entries = new LinkedHashMap<>();
        for (Known command : known) {
            if (!command.label().equals(command.name()) || command.name().contains(":")
                    || !sender.canUse(command.name())) {
                continue;
            }
            for (Other other : OTHERS) {
                if (other.name().equals(command.name()) && Objects.equals(other.plugin(), command.plugin())
                        && (other.permission() == null || sender.hasPermission(other.permission()))) {
                    entries.putIfAbsent(other.command(), new Entry(other.command(), other.description()));
                }
            }
            if (command.plugin() != null && command.plugin().startsWith(PREFIX) && !command.name().equals(NAME)) {
                entries.putIfAbsent(command.name(), new Entry(command.name(), command.description()));
            }
        }
        return entries.values().stream().sorted(Comparator.comparing(Entry::command)).toList();
    }
}
