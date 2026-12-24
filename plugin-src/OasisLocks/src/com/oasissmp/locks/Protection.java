package com.oasissmp.locks;

import io.papermc.paper.event.block.BlockLockCheckEvent;
import io.papermc.paper.event.entity.ItemTransportingEntityValidateTargetEvent;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.kyori.adventure.audience.Audience;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.world.PortalCreateEvent;
import org.bukkit.plugin.Plugin;

/** Gives storage its {@link Lock} as it's placed, and holds everyone and everything to it. */
final class Protection implements Listener {

    private static final Set<Material> GOLEM_HEADS = Set.of(Material.CARVED_PUMPKIN, Material.JACK_O_LANTERN);

    private final Plugin plugin;
    private final Storage storage;
    private final Names names;

    Protection(Plugin plugin, Storage storage, Names names) {
        this.plugin = plugin;
        this.storage = storage;
        this.names = names;
    }

    // Last, once nothing else can turn the placing away.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        Block block = event.getBlockPlaced();
        if (!Storage.isStorage(block)) {
            return;
        }
        Player player = event.getPlayer();
        Optional<Block> firstHalf = Storage.otherHalf(block);
        if (firstHalf.isEmpty()) {
            storage.setLock(block, Lock.placedBy(player.getUniqueId()));
            ((Audience) player).sendActionBar(Messages.placed(Storage.noun(block)));
            return;
        }
        Optional<Lock> lock = storage.lock(firstHalf.get());
        if (lock.isEmpty()) {
            ((Audience) player).sendMessage(Messages.joinedUnowned());
            return;
        }
        storage.setLock(block, lock.get());
        if (!lock.get().owner().equals(player.getUniqueId())) {
            ((Audience) player).sendMessage(
                    Messages.joined(names.of(lock.get().owner()), lock.get().opensFor(player.getUniqueId())));
        }
    }

    // A pumpkin on a copper block makes a copper golem, and the copper block a
    // copper chest, once the pumpkin is placed.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBuildGolem(BlockPlaceEvent event) {
        Block below = event.getBlockPlaced().getRelative(BlockFace.DOWN);
        if (!GOLEM_HEADS.contains(event.getBlockPlaced().getType()) || Storage.isStorage(below)) {
            return;
        }
        Player player = event.getPlayer();
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (Storage.isStorage(below) && storage.lock(below).isEmpty()) {
                storage.setLock(below, Lock.placedBy(player.getUniqueId()));
                ((Audience) player).sendActionBar(Messages.placed(Storage.noun(below)));
            }
        });
    }

    @EventHandler
    public void onOpen(BlockLockCheckEvent event) {
        Player player = event.getPlayer();
        storage.lock(event.getBlock())
                .filter(lock -> !lock.opensFor(player.getUniqueId()) && !OasisLocks.isStaff(player))
                .ifPresent(lock -> event.denyWithMessageAndSound(
                        Messages.locked(Storage.noun(event.getBlock()), names.of(lock.owner())),
                        event.getLockedSound()));
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        storage.lock(event.getBlock())
                .filter(lock -> !lock.breaksFor(player.getUniqueId()) && !OasisLocks.isStaff(player))
                .ifPresent(lock -> {
                    event.setCancelled(true);
                    ((Audience) player).sendActionBar(
                            Messages.cantBreak(Storage.noun(event.getBlock()), names.of(lock.owner())));
                });
    }

    // Taken out of the explosion, which still happens around it.
    @EventHandler(ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(this::isLocked);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(this::isLocked);
    }

    // The wither breaks blocks it touches. Players wax and scrape copper chests
    // through this too, which only changes how they look.
    @EventHandler(ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        if (!(event.getEntity() instanceof Player) && isLocked(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    // Pistons break shulker boxes. They can't move or break the rest.
    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        keepFromPiston(event, event.getBlocks());
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        keepFromPiston(event, event.getBlocks());
    }

    // Travelling to the End rebuilds the platform there, breaking what's on it.
    @EventHandler(ignoreCancelled = true)
    public void onPortalCreate(PortalCreateEvent event) {
        if (event.getBlocks().stream().map(BlockState::getBlock).anyMatch(this::isLocked)) {
            event.setCancelled(true);
        }
    }

    private void keepFromPiston(Cancellable event, List<Block> blocks) {
        if (blocks.stream().anyMatch(this::isLocked)) {
            event.setCancelled(true);
        }
    }

    // Hoppers and hopper minecarts. Putting items in is always fine.
    @EventHandler(ignoreCancelled = true)
    public void onMoveItem(InventoryMoveItemEvent event) {
        if (storage.lock(event.getSource()).filter(lock -> !lock.letsHoppersTake()).isPresent()) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onGolemTarget(ItemTransportingEntityValidateTargetEvent event) {
        if (event.isAllowed() && storage.lock(event.getBlock()).filter(lock -> !lock.letsGolemsUse()).isPresent()) {
            event.setAllowed(false);
        }
    }

    private boolean isLocked(Block block) {
        return storage.lock(block).filter(Lock::locked).isPresent();
    }
}
