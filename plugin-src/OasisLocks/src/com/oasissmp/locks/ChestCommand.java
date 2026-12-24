package com.oasissmp.locks;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;

/**
 * {@code /chest}, on the storage the player is looking at: who owns it and who
 * can use it, and, for its owner and staff, changing that.
 */
final class ChestCommand {

    private static final int REACH = 5;
    private static final String PLAYER = "player";

    /** Changes a lock, and says what happened. */
    private interface Change {

        Result to(Lock lock, String noun);
    }

    private record Result(Lock lock, Component message) { }

    private final Server server;
    private final Storage storage;
    private final Names names;

    ChestCommand(Server server, Storage storage, Names names) {
        this.server = server;
        this.storage = storage;
        this.names = names;
    }

    LiteralCommandNode<CommandSourceStack> node() {
        return Commands.literal("chest")
                .executes(this::show)
                .then(Commands.literal("lock").executes(context -> change(context, locking(true))))
                .then(Commands.literal("unlock").executes(context -> change(context, locking(false))))
                .then(Commands.literal("allow").then(Commands.argument(PLAYER, StringArgumentType.word())
                        .suggests((context, builder) -> suggest(builder,
                                server.getOnlinePlayers().stream().map(Player::getName)))
                        .executes(context -> change(context, allowing(name(context), true)))))
                .then(Commands.literal("remove").then(Commands.argument(PLAYER, StringArgumentType.word())
                        .suggests((context, builder) -> suggest(builder, allowedNames(context.getSource())))
                        .executes(context -> change(context, allowing(name(context), false)))))
                .then(onOff("hoppers", (lock, on) -> lock.withHoppers(on), Messages::hoppers))
                .then(onOff("golems", (lock, on) -> lock.withGolems(on), Messages::golems))
                .build();
    }

    private interface Setting {

        Lock set(Lock lock, boolean on);
    }

    private interface Told {

        Component of(String noun, boolean on);
    }

    private LiteralArgumentBuilder<CommandSourceStack> onOff(String name, Setting setting, Told told) {
        return Commands.literal(name)
                .then(Commands.literal("on").executes(context -> change(context,
                        (lock, noun) -> new Result(setting.set(lock, true), told.of(noun, true)))))
                .then(Commands.literal("off").executes(context -> change(context,
                        (lock, noun) -> new Result(setting.set(lock, false), told.of(noun, false)))));
    }

    private static Change locking(boolean locked) {
        return (lock, noun) -> lock.locked() == locked
                ? new Result(lock, Messages.already(noun, locked))
                : new Result(lock.withLocked(locked), locked ? Messages.nowLocked(noun) : Messages.nowUnlocked(noun));
    }

    private Change allowing(String typed, boolean allowed) {
        return (lock, noun) -> {
            Optional<UUID> found = names.find(typed);
            if (found.isEmpty()) {
                return new Result(lock, Messages.unknownPlayer(typed));
            }
            UUID player = found.get();
            String name = names.of(player);
            if (player.equals(lock.owner())) {
                return new Result(lock, Messages.isOwner(noun, name));
            }
            if (lock.allowed().contains(player) == allowed) {
                return new Result(lock,
                        allowed ? Messages.alreadyAllowed(noun, name) : Messages.wasntAllowed(name));
            }
            return new Result(lock.withAllowed(player, allowed),
                    allowed ? Messages.allowed(noun, name) : Messages.removed(noun, name));
        };
    }

    // Messages go to senders as an Audience: CommandSender's own sendMessage
    // overloads reach for BungeeCord's chat classes, which aren't here.
    private int show(CommandContext<CommandSourceStack> context) {
        Audience sender = context.getSource().getSender();
        if (!(context.getSource().getSender() instanceof Player player)) {
            sender.sendMessage(Messages.playersOnly());
            return 0;
        }
        Optional<Block> target = target(player);
        if (target.isEmpty()) {
            sender.sendMessage(Messages.lookAtOne());
            return 0;
        }
        String noun = Storage.noun(target.get());
        Optional<Lock> found = storage.lock(target.get());
        if (found.isEmpty()) {
            sender.sendMessage(Messages.unowned(noun));
            return Command.SINGLE_SUCCESS;
        }
        Lock lock = found.get();
        sender.sendMessage(Messages.summary(noun, names.of(lock.owner()), lock.locked()));
        if (canChange(player, lock)) {
            sender.sendMessage(Messages.allowedPlayers(lock.allowed().stream().map(names::of).toList()));
            sender.sendMessage(Messages.movers(lock.hoppers(), lock.golems()));
            if (!lock.locked()) {
                sender.sendMessage(Messages.whenLocked());
            }
        }
        return Command.SINGLE_SUCCESS;
    }

    private int change(CommandContext<CommandSourceStack> context, Change change) {
        Audience sender = context.getSource().getSender();
        if (!(context.getSource().getSender() instanceof Player player)) {
            sender.sendMessage(Messages.playersOnly());
            return 0;
        }
        Optional<Block> target = target(player);
        if (target.isEmpty()) {
            sender.sendMessage(Messages.lookAtOne());
            return 0;
        }
        String noun = Storage.noun(target.get());
        Optional<Lock> lock = storage.lock(target.get());
        if (lock.isEmpty()) {
            sender.sendMessage(Messages.unowned(noun));
            return 0;
        }
        if (!canChange(player, lock.get())) {
            sender.sendMessage(Messages.notYours(noun, names.of(lock.get().owner())));
            return 0;
        }
        Result result = change.to(lock.get(), noun);
        storage.setLock(target.get(), result.lock());
        // The lock is only checked on opening.
        Storage.viewers(target.get()).stream()
                .filter(viewer -> !result.lock().opensFor(viewer.getUniqueId()) && !OasisLocks.isStaff(viewer))
                .forEach(HumanEntity::closeInventory);
        sender.sendMessage(result.message());
        return Command.SINGLE_SUCCESS;
    }

    private static boolean canChange(Player player, Lock lock) {
        return lock.owner().equals(player.getUniqueId()) || OasisLocks.isStaff(player);
    }

    private static Optional<Block> target(Player player) {
        return Optional.ofNullable(player.getTargetBlockExact(REACH)).filter(Storage::isStorage);
    }

    private static String name(CommandContext<CommandSourceStack> context) {
        return StringArgumentType.getString(context, PLAYER);
    }

    private Stream<String> allowedNames(CommandSourceStack source) {
        return source.getSender() instanceof Player player
                ? target(player).flatMap(storage::lock).filter(lock -> canChange(player, lock)).stream()
                        .flatMap(lock -> lock.allowed().stream()).map(names::of)
                : Stream.empty();
    }

    private static CompletableFuture<Suggestions> suggest(SuggestionsBuilder builder, Stream<String> options) {
        options.filter(option -> option.toLowerCase(Locale.ROOT).startsWith(builder.getRemainingLowerCase()))
                .forEach(builder::suggest);
        return builder.buildFuture();
    }
}
