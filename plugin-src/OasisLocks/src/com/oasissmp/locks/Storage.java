package com.oasissmp.locks;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Barrel;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.DoubleChest;
import org.bukkit.block.ShulkerBox;
import org.bukkit.block.TileState;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/**
 * The blocks that lock: every kind of chest but ender chests, barrels, and
 * shulker boxes. A block's {@link Lock} is saved with the block, on both
 * halves of a double chest, so either half keeps it once the other is broken.
 */
final class Storage {

    private final NamespacedKey ownerKey;
    private final NamespacedKey lockedKey;
    private final NamespacedKey allowedKey;
    private final NamespacedKey hoppersKey;
    private final NamespacedKey golemsKey;

    Storage(Plugin plugin) {
        ownerKey = new NamespacedKey(plugin, "owner");
        lockedKey = new NamespacedKey(plugin, "locked");
        allowedKey = new NamespacedKey(plugin, "allowed");
        hoppersKey = new NamespacedKey(plugin, "hoppers");
        golemsKey = new NamespacedKey(plugin, "golems");
    }

    static boolean isStorage(Block block) {
        return isStorage(block.getState(false));
    }

    private static boolean isStorage(Object holder) {
        return holder instanceof Chest || holder instanceof Barrel || holder instanceof ShulkerBox;
    }

    /** What players call it. */
    static String noun(Block block) {
        BlockState state = block.getState(false);
        return state instanceof Barrel ? "barrel" : state instanceof ShulkerBox ? "shulker box" : "chest";
    }

    /** The lock on the block, or none if it isn't storage or has no owner. */
    Optional<Lock> lock(Block block) {
        return ownLock(block).or(() -> otherHalf(block).flatMap(this::ownLock));
    }

    /** The lock on the block an inventory belongs to. */
    Optional<Lock> lock(Inventory inventory) {
        return block(inventory).flatMap(this::lock);
    }

    // For a double chest, its left half.
    private static Optional<Block> block(Inventory inventory) {
        InventoryHolder holder = inventory.getHolder(false);
        if (holder instanceof DoubleChest chest) {
            holder = chest.getLeftSide(false);
        }
        return isStorage(holder) && holder instanceof TileState state && state.isPlaced()
                ? Optional.of(state.getBlock()) : Optional.empty();
    }

    void setLock(Block block, Lock lock) {
        write(block, lock);
        otherHalf(block).ifPresent(half -> write(half, lock));
    }

    /**
     * Whether the player has this storage open. Asked of the player, since the
     * block's own inventory doesn't know who has a double chest open.
     */
    static boolean isOpenFor(Player player, Block block) {
        return block(player.getOpenInventory().getTopInventory())
                .filter(open -> open.equals(block) || otherHalf(block).filter(open::equals).isPresent()).isPresent();
    }

    /**
     * The other half of a double chest. Read from this half alone, which has it
     * before the other does while a player places the second half.
     */
    static Optional<Block> otherHalf(Block block) {
        if (!(block.getBlockData() instanceof org.bukkit.block.data.type.Chest chest)
                || chest.getType() == org.bukkit.block.data.type.Chest.Type.SINGLE) {
            return Optional.empty();
        }
        Block other = block.getRelative(
                towardsOtherHalf(chest.getFacing(), chest.getType() == org.bukkit.block.data.type.Chest.Type.LEFT));
        return isStorage(other) ? Optional.of(other) : Optional.empty();
    }

    /** From a left half, clockwise of the way it faces; from a right half, counterclockwise. */
    static BlockFace towardsOtherHalf(BlockFace facing, boolean left) {
        BlockFace clockwise = switch (facing) {
            case NORTH -> BlockFace.EAST;
            case EAST -> BlockFace.SOUTH;
            case SOUTH -> BlockFace.WEST;
            case WEST -> BlockFace.NORTH;
            default -> throw new IllegalArgumentException("A chest can't face " + facing);
        };
        return left ? clockwise : clockwise.getOppositeFace();
    }

    private Optional<Lock> ownLock(Block block) {
        BlockState state = block.getState(false);
        if (!isStorage(state) || !(state instanceof TileState tile)) {
            return Optional.empty();
        }
        PersistentDataContainer data = tile.getPersistentDataContainer();
        String owner = data.get(ownerKey, PersistentDataType.STRING);
        if (owner == null) {
            return Optional.empty();
        }
        List<UUID> allowed = data.getOrDefault(allowedKey, PersistentDataType.LIST.strings(), List.of())
                .stream().map(UUID::fromString).toList();
        return Optional.of(new Lock(UUID.fromString(owner),
                data.getOrDefault(lockedKey, PersistentDataType.BOOLEAN, true),
                new LinkedHashSet<>(allowed),
                data.getOrDefault(hoppersKey, PersistentDataType.BOOLEAN, false),
                data.getOrDefault(golemsKey, PersistentDataType.BOOLEAN, false)));
    }

    private void write(Block block, Lock lock) {
        if (!(block.getState(false) instanceof TileState state)) {
            throw new IllegalArgumentException(block.getType() + " can't hold a lock");
        }
        PersistentDataContainer data = state.getPersistentDataContainer();
        data.set(ownerKey, PersistentDataType.STRING, lock.owner().toString());
        data.set(lockedKey, PersistentDataType.BOOLEAN, lock.locked());
        data.set(allowedKey, PersistentDataType.LIST.strings(),
                lock.allowed().stream().map(UUID::toString).toList());
        data.set(hoppersKey, PersistentDataType.BOOLEAN, lock.hoppers());
        data.set(golemsKey, PersistentDataType.BOOLEAN, lock.golems());
        // The data is on the block already; this has the server save its chunk.
        state.update();
    }
}
