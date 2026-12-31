package com.oasissmp.tradereroll;

import io.papermc.paper.event.player.PlayerTradeEvent;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.TradeSelectEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MenuType;
import org.bukkit.inventory.MerchantInventory;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.geysermc.geyser.api.GeyserApi;

/**
 * Bedrock players get a "Reroll trades" entry at the end of the trades of a
 * villager whose trades can still change. Buying it takes nothing: the trade
 * is cancelled, and the screen opens again with new trades.
 *
 * <p>TradeCycle and ClickVillagers reroll for Java players from inside the
 * trade screen. Neither can for Bedrock players: Geyser has no swap-hands click
 * to send, and tells the server which trade is selected only once the player
 * buys it, which ClickVillagers' reset entry never lets them do. That is why
 * this entry has a price, and why ClickVillagers' is hidden from them.
 */
public final class OasisTradeReroll extends JavaPlugin implements Listener {

    private static final NamespacedKey CLICKVILLAGERS_RESET =
            new NamespacedKey("clickvillagers", "button_reset_trades");

    /**
     * Geyser carries out a purchase 100 ms after selecting the trade, on
     * whichever trade screen is open by then, so the new one has to open later.
     */
    private static final long REOPEN_DELAY_TICKS = 5;

    private final NamespacedKey rerollKey = new NamespacedKey(this, "reroll");

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
    }

    // After ClickVillagers has added its entry.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        if (villagerOf(event.getInventory()) instanceof Villager villager) {
            setEntries(villager, GeyserApi.api().isBedrockPlayer(event.getPlayer().getUniqueId()));
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (villagerOf(event.getInventory()) instanceof Villager villager) {
            setEntries(villager, false);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSelect(TradeSelectEvent event) {
        if (!(event.getMerchant() instanceof Villager villager) || !(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        // The index is whatever the client sent.
        int index = event.getIndex();
        if (index < 0 || index >= villager.getRecipeCount() || !has(villager.getRecipe(index), rerollKey)) {
            return;
        }
        event.setCancelled(true);
        // The entry stays on screen after a trade that settles the others.
        if (!canReroll(villager)) {
            return;
        }
        player.closeInventory();
        villager.resetOffers();
        getServer().getScheduler().runTaskLater(this, () -> open(player, villager), REOPEN_DELAY_TICKS);
    }

    /** Refuses the entry to a player who gets to its result without selecting it, by putting its price in the slot. */
    @EventHandler(ignoreCancelled = true)
    public void onTrade(PlayerTradeEvent event) {
        if (has(event.getTrade(), rerollKey)) {
            event.setCancelled(true);
        }
    }

    private static void open(Player player, Villager villager) {
        InventoryType screen = player.getOpenInventory().getType();
        // What a player with no screen open is viewing, by game mode.
        boolean noScreen = screen == InventoryType.CRAFTING || screen == InventoryType.CREATIVE;
        if (player.isOnline() && !player.isDead() && noScreen && villager.isValid() && !villager.isTrading()
                && !villager.isSleeping()) {
            player.openInventory(MenuType.MERCHANT.builder().merchant(villager).checkReachable(true).build(player));
        }
    }

    private void setEntries(Villager villager, boolean forBedrock) {
        List<MerchantRecipe> trades = new ArrayList<>(villager.getRecipes());
        trades.removeIf(trade -> has(trade, rerollKey) || (forBedrock && has(trade, CLICKVILLAGERS_RESET)));
        if (forBedrock && canReroll(villager)) {
            trades.add(rerollEntry());
        }
        villager.setRecipes(trades);
    }

    private MerchantRecipe rerollEntry() {
        ItemStack button = ItemStack.of(Material.CLOCK);
        button.editMeta(meta -> {
            meta.displayName(Component.text("Reroll trades").decoration(TextDecoration.ITALIC, false));
            meta.lore(List.of(Component.text("Your stick isn't used up").decoration(TextDecoration.ITALIC, false)));
            meta.getPersistentDataContainer().set(rerollKey, PersistentDataType.BOOLEAN, true);
        });
        MerchantRecipe entry = new MerchantRecipe(button, 1);
        entry.addIngredient(ItemStack.of(Material.STICK));
        return entry;
    }

    /**
     * Whether no one has traded with the villager. One above level 1 with no
     * experience is a datapack's trader, whose trades were set by hand and
     * can't be made again.
     */
    private static boolean canReroll(Villager villager) {
        return villager.getVillagerExperience() == 0 && villager.getVillagerLevel() == 1;
    }

    private static Villager villagerOf(Inventory inventory) {
        return inventory instanceof MerchantInventory trades && trades.getMerchant() instanceof Villager villager
                ? villager : null;
    }

    private static boolean has(MerchantRecipe trade, NamespacedKey key) {
        return trade.getResult().getPersistentDataContainer().has(key);
    }
}
