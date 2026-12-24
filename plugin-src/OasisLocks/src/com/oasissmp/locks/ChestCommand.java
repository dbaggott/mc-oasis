package com.oasissmp.locks;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.util.Optional;
import net.kyori.adventure.audience.Audience;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

/** {@code /chest}, for staff: who owns the storage they're looking at, and its settings. */
final class ChestCommand {

    private static final int REACH = 5;

    private final Storage storage;
    private final Names names;

    ChestCommand(Storage storage, Names names) {
        this.storage = storage;
        this.names = names;
    }

    LiteralCommandNode<CommandSourceStack> node() {
        return Commands.literal("chest")
                // The console passes, so it's told why it can't use it rather than that it's unknown.
                .requires(source -> !(source.getSender() instanceof Player player) || OasisLocks.isStaff(player))
                .executes(context -> show(context.getSource()))
                .build();
    }

    // Messages go to senders as an Audience: CommandSender's own sendMessage
    // overloads reach for BungeeCord's chat classes, which aren't here.
    private int show(CommandSourceStack source) {
        Audience sender = source.getSender();
        if (!(source.getSender() instanceof Player player)) {
            sender.sendMessage(Messages.playersOnly());
            return 0;
        }
        Block target = player.getTargetBlockExact(REACH);
        if (target == null || !Storage.isStorage(target)) {
            sender.sendMessage(Messages.lookAtOne());
            return 0;
        }
        Optional<Lock> lock = storage.lock(target);
        sender.sendMessage(lock.isEmpty() ? Messages.unowned(Storage.noun(target))
                : Messages.summary(names.of(lock.get().owner()),
                        lock.get().allowed().stream().map(names::of).toList(), lock.get()));
        return Command.SINGLE_SUCCESS;
    }
}
