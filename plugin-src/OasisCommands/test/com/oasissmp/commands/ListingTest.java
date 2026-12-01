package com.oasissmp.commands;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Checks that the listing takes the repo's plugins' commands and the others it
 * names, such as Graves' /graves, InvSee++'s /endersee, the server's /tp and
 * GrimAC's /grim spectate, once each, as first known, by plain name, in
 * command order; leaves out namespaced labels, aliases, /commands, other
 * plugins' commands and a /graves or /tp some other plugin registered; and
 * leaves out what the sender can't use, including a subcommand whose
 * permission the sender lacks.
 */
public final class ListingTest {

    private ListingTest() { }

    public static void main(String[] args) {
        List<String> failures = new ArrayList<>();
        List<Listing.Known> known = List.of(
                new Listing.Known("rules", "rules", "OasisRules", "Shows the server rules"),
                new Listing.Known("end", "end", "OasisEnd", "Whether the End is enabled"),
                new Listing.Known("end", "end", "OasisEnd", "Listed again"),
                new Listing.Known("oasisend:end", "oasisend:end", "OasisEnd", "Whether the End is enabled"),
                new Listing.Known("commands", "commands", "OasisCommands", "List the Oasis commands, and a few others, you can use"),
                new Listing.Known("graves", "graves", "Graves", "Graves command"),
                new Listing.Known("graves:graves", "graves", "Graves", "Graves command"),
                new Listing.Known("grave", "graves", "Graves", "Graves command"),
                new Listing.Known("graveyards", "graveyards", "Graves", "Graveyards command"),
                new Listing.Known("mute", "mute", "LibertyBans", ""),
                new Listing.Known("ban", "ban", "LibertyBans", ""),
                new Listing.Known("kick", "kick", "LibertyBans", ""),
                new Listing.Known("invsee", "invsee", "InvSeePlusPlus", "View a player's inventory"),
                new Listing.Known("isee", "invsee", "InvSeePlusPlus", "View a player's inventory"),
                new Listing.Known("endersee", "endersee", "InvSeePlusPlus", "View a player's ender chest"),
                new Listing.Known("esee", "endersee", "InvSeePlusPlus", "View a player's ender chest"),
                new Listing.Known("grim", "grim", "GrimAC", ""),
                new Listing.Known("grimac", "grim", "GrimAC", ""),
                new Listing.Known("tp", "tp", null, "/tp <targets>"),
                new Listing.Known("minecraft:tp", "minecraft:tp", null, "/tp <targets>"),
                new Listing.Known("gamemode", "gamemode", null, "/gamemode <gamemode>"),
                new Listing.Known("lp", "lp", "LuckPerms", "Manage permissions"));

        List<Listing.Entry> all = Listing.select(known, sender(name -> true, Set.of("grim.spectate")));
        check(failures, all.equals(List.of(
                entry("ban"),
                new Listing.Entry("end", "Whether the End is enabled"),
                entry("endersee"),
                entry("graves"),
                entry("grim spectate"),
                entry("invsee"),
                entry("mute"),
                new Listing.Entry("rules", "Shows the server rules"),
                entry("tp"))),
                "a sender who can use everything got " + all);

        Set<String> usable = Set.of("rules", "graves", "mute", "lp", "grim", "tp");
        List<Listing.Entry> some = Listing.select(known, sender(usable::contains, Set.of()));
        check(failures, some.stream().map(Listing.Entry::command).toList().equals(List.of("graves", "mute", "rules", "tp")),
                "a sender who can't use /end, /ban or /invsee, nor has grim.spectate, got " + some);

        List<Listing.Entry> impostor = Listing.select(
                List.of(new Listing.Known("graves", "graves", "SomethingElse", "Not Graves"),
                        new Listing.Known("tp", "tp", "SomethingElse", "Not the server's")),
                sender(name -> true, Set.of("grim.spectate")));
        check(failures, impostor.isEmpty(), "another plugin's /graves or /tp was listed: " + impostor);

        if (!failures.isEmpty()) {
            failures.forEach(System.err::println);
            System.exit(1);
        }
        System.out.println("ListingTest passed");
    }

    private static Listing.Entry entry(String command) {
        Listing.Other other = Listing.OTHERS.stream().filter(o -> o.command().equals(command)).findFirst().orElseThrow();
        return new Listing.Entry(command, other.description());
    }

    private static Listing.Sender sender(Predicate<String> usable, Set<String> permissions) {
        return new Listing.Sender() {
            @Override
            public boolean canUse(String name) {
                return usable.test(name);
            }

            @Override
            public boolean hasPermission(String permission) {
                return permissions.contains(permission);
            }
        };
    }

    private static void check(List<String> failures, boolean passed, String failure) {
        if (!passed) {
            failures.add(failure);
        }
    }
}
