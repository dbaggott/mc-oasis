package com.oasissmp.staff;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/**
 * A player's two sets of belongings: the one they have on them, and the one
 * stowed until they next swap. A set is everything in their inventory, worn
 * and held items included, their ender chest, and their XP. A set never used
 * is empty, at level 0.
 *
 * <p>The stowed set is saved with the player, in the same file as the one on
 * them, so a crash can't leave an item in both or in neither.
 */
final class Belongings {

    private final NamespacedKey stowedKey;
    private final NamespacedKey inventoryKey;
    private final NamespacedKey enderChestKey;
    private final NamespacedKey levelKey;
    private final NamespacedKey levelProgressKey;
    private final NamespacedKey totalExperienceKey;

    Belongings(Plugin plugin) {
        stowedKey = new NamespacedKey(plugin, "stowed");
        inventoryKey = new NamespacedKey(plugin, "inventory");
        enderChestKey = new NamespacedKey(plugin, "ender_chest");
        levelKey = new NamespacedKey(plugin, "level");
        levelProgressKey = new NamespacedKey(plugin, "level_progress");
        totalExperienceKey = new NamespacedKey(plugin, "total_experience");
    }

    /** Swaps the sets. The player must be alive: a respawn discards what a dead one is given. */
    void swap(Player player) {
        if (player.isDead()) {
            throw new IllegalStateException("can't swap a dead player's belongings");
        }
        // Puts what's on the cursor or in a crafting grid back in the inventory,
        // so it's stowed with the rest.
        player.closeInventory();

        PersistentDataContainer saved = player.getPersistentDataContainer();
        PersistentDataContainer incoming = saved.getOrDefault(stowedKey,
                PersistentDataType.TAG_CONTAINER, saved.getAdapterContext().newPersistentDataContainer());
        // Everything that can fail on bad data comes before the first change.
        ItemStack[] inventory = items(incoming, inventoryKey);
        ItemStack[] enderChest = items(incoming, enderChestKey);
        PersistentDataContainer outgoing = pack(player);

        saved.set(stowedKey, PersistentDataType.TAG_CONTAINER, outgoing);
        player.getInventory().setContents(inventory);
        player.getEnderChest().setContents(enderChest);
        player.setLevel(incoming.getOrDefault(levelKey, PersistentDataType.INTEGER, 0));
        player.setExp(incoming.getOrDefault(levelProgressKey, PersistentDataType.FLOAT, 0f));
        player.setTotalExperience(incoming.getOrDefault(totalExperienceKey, PersistentDataType.INTEGER, 0));
    }

    private PersistentDataContainer pack(Player player) {
        PersistentDataContainer set =
                player.getPersistentDataContainer().getAdapterContext().newPersistentDataContainer();
        set.set(inventoryKey, PersistentDataType.BYTE_ARRAY,
                ItemStack.serializeItemsAsBytes(player.getInventory().getContents()));
        set.set(enderChestKey, PersistentDataType.BYTE_ARRAY,
                ItemStack.serializeItemsAsBytes(player.getEnderChest().getContents()));
        set.set(levelKey, PersistentDataType.INTEGER, player.getLevel());
        set.set(levelProgressKey, PersistentDataType.FLOAT, player.getExp());
        set.set(totalExperienceKey, PersistentDataType.INTEGER, player.getTotalExperience());
        return set;
    }

    private static ItemStack[] items(PersistentDataContainer set, NamespacedKey key) {
        byte[] bytes = set.get(key, PersistentDataType.BYTE_ARRAY);
        return bytes == null ? new ItemStack[0] : ItemStack.deserializeItemsFromBytes(bytes);
    }
}
