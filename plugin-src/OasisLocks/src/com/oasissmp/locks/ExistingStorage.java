package com.oasissmp.locks;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.plugin.Plugin;
import org.prism_mc.prism.api.activities.Activity;
import org.prism_mc.prism.api.activities.ActivityQuery;
import org.prism_mc.prism.api.containers.PlayerContainer;
import org.prism_mc.prism.api.util.Coordinate;
import org.prism_mc.prism.paper.api.PrismPaperApi;
import org.prism_mc.prism.paper.api.activities.PaperActivityQuery;

/**
 * Locks the storage placed before this plugin was here to whoever Prism's log
 * says placed it. Runs once, and again at the next start if it fails.
 */
final class ExistingStorage {

    private record Place(UUID world, int x, int y, int z) { }

    private final Plugin plugin;
    private final Storage storage;
    private final Path done;

    ExistingStorage(Plugin plugin, Storage storage) {
        this.plugin = plugin;
        this.storage = storage;
        this.done = plugin.getDataFolder().toPath().resolve("existing-storage-locked");
    }

    void lockOnce() {
        if (Files.exists(done)) {
            return;
        }
        PrismPaperApi prism = plugin.getServer().getServicesManager().load(PrismPaperApi.class);
        // Logged rather than thrown, so the locks already set still hold.
        if (prism == null) {
            failed(new IllegalStateException("Prism's API isn't registered"));
            return;
        }
        prism.lookup(PaperActivityQuery.builder()
                        .actionTypeKey("block-place")
                        .affectedBlocks(storageBlocks())
                        .grouped(false)
                        .sort(ActivityQuery.Sort.DESCENDING)
                        .build())
                .thenAcceptAsync(this::lock, plugin.getServer().getScheduler().getMainThreadExecutor(plugin))
                .exceptionally(this::failed);
    }

    // Named as Prism logs them, without the namespace.
    private static List<String> storageBlocks() {
        List<Material> blocks = new ArrayList<>(Tag.SHULKER_BOXES.getValues());
        blocks.addAll(Tag.COPPER_CHESTS.getValues());
        blocks.addAll(List.of(Material.CHEST, Material.TRAPPED_CHEST, Material.BARREL));
        return blocks.stream().map(block -> block.getKey().getKey()).toList();
    }

    private void lock(List<Activity> placings) {
        // Who last placed storage at each place, the earliest placed first, so
        // a double chest goes to whoever placed its first half.
        Map<Place, UUID> owners = new LinkedHashMap<>();
        placings.reversed().stream().filter(placing -> !placing.reversed())
                .forEach(placing -> {
                    Coordinate at = placing.coordinate();
                    Place place = new Place(placing.worldUuid(), at.intX(), at.intY(), at.intZ());
                    owners.remove(place);
                    if (placing.cause().container() instanceof PlayerContainer player) {
                        owners.put(place, player.uuid());
                    }
                });
        AtomicInteger locked = new AtomicInteger();
        CompletableFuture<Void> all = CompletableFuture.completedFuture(null);
        for (Map.Entry<Place, UUID> entry : owners.entrySet()) {
            all = all.thenCompose(previous -> lock(entry.getKey(), entry.getValue(), locked));
        }
        all.thenRun(() -> {
            finish();
            plugin.getLogger().info("Locked " + locked + " chests, barrels and shulker boxes placed before now, at "
                    + owners.size() + " places in Prism's log");
        }).exceptionally(this::failed);
    }

    private CompletableFuture<Void> lock(Place place, UUID owner, AtomicInteger locked) {
        World world = plugin.getServer().getWorld(place.world());
        if (world == null) {
            return CompletableFuture.completedFuture(null);
        }
        return world.getChunkAtAsync(place.x() >> 4, place.z() >> 4, false).thenAccept(chunk -> {
            if (chunk == null) {
                return;
            }
            Block block = world.getBlockAt(place.x(), place.y(), place.z());
            if (Storage.isStorage(block) && storage.lock(block).isEmpty()) {
                storage.setLock(block, Lock.placedBy(owner));
                locked.incrementAndGet();
            }
        });
    }

    private void finish() {
        try {
            Files.createDirectories(done.getParent());
            Files.createFile(done);
        } catch (IOException e) {
            throw new UncheckedIOException("Couldn't write " + done, e);
        }
    }

    private Void failed(Throwable cause) {
        plugin.getLogger().log(Level.SEVERE,
                "Couldn't lock the storage placed before now; the next start tries again", cause);
        return null;
    }
}
