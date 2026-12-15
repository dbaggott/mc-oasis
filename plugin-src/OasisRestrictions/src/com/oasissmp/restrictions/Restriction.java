package com.oasissmp.restrictions;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.logging.Logger;
import java.util.stream.Stream;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.entity.Player;

/**
 * A restriction staff put on a player, or everyone, until they lift it, such
 * as silence or a freeze: who it's on, and the pair of commands that put it on
 * and lift it, for players with its permission and the console. Players with
 * the permission are never under it. What it stops is up to the listeners that
 * ask {@link #applies}.
 *
 * <p>Without a player, each command does to everyone what it does to one, so it
 * overrides whatever was set for a player before it. {@link Targets} has who
 * that leaves under it.
 *
 * <p>It lasts until it's lifted or the server stops: it isn't saved.
 */
final class Restriction {

    /** What the commands say, each the restriction's own. */
    interface Wording {

        /** To the sender when everyone already is, or nobody is, under it. */
        Component everyoneAlready(boolean on);

        /** To the sender and everyone online when it's put on or lifted for everyone. */
        Component everyone(boolean on);

        /** To the sender when the player already is, or isn't, under it. */
        Component playerAlready(String name, boolean on);

        /** To the sender when it's put on or lifted for the player. */
        Component player(String name, boolean on);

        /** To the player when it's put on or lifted for them alone. */
        Component you(boolean on);

        /** To the sender when the player has the permission. */
        Component exempt(String name);

        /** For the log, when the sender puts it on or lifts it, for the target or for everyone if null. */
        String logged(String sender, String target, boolean on);
    }

    private final Server server;
    private final Logger logger;
    private final String permission;
    private final Wording wording;
    private final BiConsumer<Player, Boolean> changed;
    // Read off the main thread by chat and voice chat.
    private volatile Targets targets = Targets.NOBODY;

    /**
     * {@code changed} is told of each player online whose restriction the
     * commands change, and whether it's now on.
     */
    Restriction(Server server, Logger logger, String permission, Wording wording,
            BiConsumer<Player, Boolean> changed) {
        this.server = server;
        this.logger = logger;
        this.permission = permission;
        this.wording = wording;
        this.changed = changed;
    }

    Targets targets() {
        return targets;
    }

    boolean exempt(Player player) {
        return player.hasPermission(permission);
    }

    boolean applies(Player player) {
        return targets.includes(player.getUniqueId()) && !exempt(player);
    }

    /** The command that puts the restriction on, if {@code on}, or lifts it. */
    LiteralCommandNode<CommandSourceStack> command(String name, boolean on) {
        return Commands.literal(name)
                // Players need the permission even to see the command; the console doesn't.
                .requires(source -> !(source.getSender() instanceof Player)
                        || source.getSender().hasPermission(permission))
                .executes(context -> setEveryone(context.getSource(), on))
                // A name rather than a player argument, which takes only players online,
                // and greedy because a word is ASCII only, which a Bedrock name may not be.
                .then(Commands.argument("player", StringArgumentType.greedyString())
                        .suggests((context, builder) -> {
                            String typed = builder.getRemainingLowerCase();
                            changeable(on)
                                    .filter(player -> player.toLowerCase(Locale.ROOT).startsWith(typed))
                                    .forEach(builder::suggest);
                            return builder.buildFuture();
                        })
                        .executes(context -> setPlayer(context.getSource(),
                                StringArgumentType.getString(context, "player"), on)))
                .build();
    }

    /** The names of the players online the command would change, and of those under it alone who have left. */
    private Stream<String> changeable(boolean on) {
        Targets current = targets;
        Stream<String> online = server.getOnlinePlayers().stream()
                .filter(player -> current.includes(player.getUniqueId()) != on && !exempt(player))
                .map(Player::getName);
        if (on || current.everyone()) {
            return online;
        }
        Stream<String> left = current.exceptions().stream()
                .map(server::getOfflinePlayer)
                .filter(player -> !player.isOnline())
                .map(OfflinePlayer::getName)
                .filter(Objects::nonNull);
        return Stream.concat(online, left);
    }

    // Messages go to a sender as an Audience: CommandSender's own sendMessage
    // overloads reach for BungeeCord's chat classes, which aren't here.

    private int setEveryone(CommandSourceStack source, boolean on) {
        Audience sender = source.getSender();
        Targets before = targets;
        Targets after = on ? Targets.EVERYONE : Targets.NOBODY;
        if (before.equals(after)) {
            sender.sendMessage(wording.everyoneAlready(on));
            return 0;
        }
        targets = after;
        logger.info(wording.logged(source.getSender().getName(), null, on));
        Component notice = wording.everyone(on);
        boolean announce = before.everyone() != on;
        for (Player player : server.getOnlinePlayers()) {
            boolean change = before.includes(player.getUniqueId()) != on && !exempt(player);
            if (change) {
                changed.accept(player, on);
            }
            if (player.equals(source.getSender())) {
                continue;
            }
            if (announce) {
                ((Audience) player).sendMessage(notice);
            } else if (change) {
                ((Audience) player).sendMessage(wording.you(on));
            }
        }
        sender.sendMessage(notice);
        return Command.SINGLE_SUCCESS;
    }

    private int setPlayer(CommandSourceStack source, String name, boolean on) {
        Audience sender = source.getSender();
        Player online = server.getPlayerExact(name);
        // Only someone online can be put under it, but it can be lifted after they leave.
        OfflinePlayer target = online != null || on ? online : server.getOfflinePlayerIfCached(name);
        if (target == null) {
            sender.sendMessage(Component.text(
                    on ? name + " isn't online." : "No player called " + name + " has joined.",
                    NamedTextColor.RED));
            return 0;
        }
        String targetName = target.getName() == null ? name : target.getName();
        if (online != null && exempt(online)) {
            sender.sendMessage(wording.exempt(targetName));
            return 0;
        }
        UUID id = target.getUniqueId();
        if (targets.includes(id) == on) {
            sender.sendMessage(wording.playerAlready(targetName, on));
            return 0;
        }
        targets = targets.with(id, on);
        logger.info(wording.logged(source.getSender().getName(), targetName, on));
        if (online != null) {
            changed.accept(online, on);
            ((Audience) online).sendMessage(wording.you(on));
        }
        sender.sendMessage(wording.player(targetName, on));
        return Command.SINGLE_SUCCESS;
    }
}
