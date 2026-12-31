package com.oasissmp.tradereroll;

import java.util.stream.Collectors;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MenuType;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.geyser.api.GeyserApi;
import org.geysermc.geyser.api.connection.GeyserConnection;

/**
 * A Bedrock player who opens a villager whose trades can still change gets a
 * form listing them, with a button to trade and one to reroll. Rerolling shows
 * the form again with the new trades.
 *
 * <p>TradeCycle and ClickVillagers reroll for Java players from inside the
 * trade screen. Neither can for Bedrock players: Geyser has no swap-hands click
 * to send, and tells the server which trade is selected only once the player
 * has paid for it, which ClickVillagers' reset entry never lets them do.
 */
public final class OasisTradeReroll extends JavaPlugin implements Listener {

    /** How far a player can be from the villager when they press a button. */
    private static final double REACH_BLOCKS = 8;

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
    }

    // Last, so a click another plugin has refused or used, such as
    // ClickVillagers' pickup, gets no form.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (!(event.getRightClicked() instanceof Villager villager) || !canReroll(villager)
                || usedOnVillagers(player.getInventory().getItem(event.getHand()))) {
            return;
        }
        GeyserConnection connection = GeyserApi.api().connectionByUuid(player.getUniqueId());
        if (connection == null) {
            return;
        }
        event.setCancelled(true);
        // A second press can arrive before the form shows.
        if (event.getHand() == EquipmentSlot.HAND && !connection.hasFormOpen()) {
            showForm(connection, player, villager);
        }
    }

    private void showForm(GeyserConnection connection, Player player, Villager villager) {
        connection.sendForm(SimpleForm.builder()
                .title(plain(villager.name()))
                .content(villager.getRecipes().stream().map(OasisTradeReroll::describe)
                        .collect(Collectors.joining("\n")))
                .button("Trade")
                .button("Reroll trades")
                // Called on Geyser's thread.
                .validResultHandler(response -> getServer().getScheduler().runTask(this,
                        () -> onButton(connection, player, villager, response.clickedButtonId() == 1))));
    }

    private void onButton(GeyserConnection connection, Player player, Villager villager, boolean reroll) {
        if (!player.isOnline() || player.isDead()) {
            return;
        }
        // Since the form was sent, the villager may have died, walked off, or
        // started or finished a trade with someone else.
        if (!canReroll(villager) || !inReach(player, villager)) {
            ((Audience) player).sendActionBar(Component.text("That villager isn't available any more. Try it again."));
            return;
        }
        if (reroll) {
            villager.resetOffers();
            showForm(connection, player, villager);
        } else {
            player.openInventory(MenuType.MERCHANT.builder().merchant(villager).checkReachable(true).build(player));
        }
    }

    /** Whether the villager has trades to offer now, and no one has traded with it. */
    private static boolean canReroll(Villager villager) {
        return villager.isValid() && villager.isAdult() && !villager.isSleeping() && !villager.isTrading()
                && villager.getVillagerExperience() == 0 && villager.getRecipeCount() > 0;
    }

    /** Whether the game uses the item on a villager instead of opening its trades. */
    private static boolean usedOnVillagers(ItemStack item) {
        return item.getType() == Material.NAME_TAG || item.getType() == Material.VILLAGER_SPAWN_EGG;
    }

    private static boolean inReach(Player player, Entity entity) {
        return player.getWorld().equals(entity.getWorld())
                && player.getLocation().distanceSquared(entity.getLocation()) <= REACH_BLOCKS * REACH_BLOCKS;
    }

    /** Such as "12 Emerald + 1 Book = 1 Enchanted Book (Mending)", before any discount. */
    private static String describe(MerchantRecipe trade) {
        return trade.getIngredients().stream().filter(item -> !item.isEmpty()).map(OasisTradeReroll::describe)
                .collect(Collectors.joining(" + ")) + " = " + describe(trade.getResult());
    }

    private static String describe(ItemStack item) {
        String name = item.getAmount() + " " + plain(item.effectiveName());
        var enchantments = item.getItemMeta() instanceof EnchantmentStorageMeta book
                ? book.getStoredEnchants() : item.getEnchantments();
        if (enchantments.isEmpty()) {
            return name;
        }
        return name + enchantments.entrySet().stream()
                .map(enchantment -> plain(enchantment.getKey().displayName(enchantment.getValue())))
                .collect(Collectors.joining(", ", " (", ")"));
    }

    private static String plain(Component text) {
        return PlainTextComponentSerializer.plainText().serialize(text);
    }
}
