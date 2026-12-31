package com.oasissmp.tradereroll;

import java.util.stream.Collectors;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.GameMode;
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
import org.geysermc.floodgate.api.FloodgateApi;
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
 *
 * <p>Forms go through Floodgate. It and Geyser each bundle the form classes,
 * and a plugin gets Floodgate's, which Geyser's own sendForm won't link with.
 */
public final class OasisTradeReroll extends JavaPlugin implements Listener {

    /** How far a player can be from the villager when they press a button. */
    private static final double REACH_BLOCKS = 8;

    /** Whether the interact event being fired is this plugin's own, from {@link #mayInteract}. */
    private boolean askingOtherPlugins;

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
    }

    // Last, so a click another plugin has refused or used, such as
    // ClickVillagers' pickup, gets no form.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        if (askingOtherPlugins) {
            return;
        }
        Player player = event.getPlayer();
        if (player.getGameMode() == GameMode.SPECTATOR
                || !(event.getRightClicked() instanceof Villager villager) || !canReroll(villager)
                || usedOnVillagers(player.getInventory().getItem(event.getHand()))) {
            return;
        }
        GeyserConnection bedrock = GeyserApi.api().connectionByUuid(player.getUniqueId());
        if (bedrock == null) {
            return;
        }
        event.setCancelled(true);
        // A second press can arrive before the form shows.
        if (event.getHand() == EquipmentSlot.HAND && !bedrock.hasFormOpen()) {
            showForm(player, villager);
        }
    }

    private void showForm(Player player, Villager villager) {
        FloodgateApi.getInstance().sendForm(player.getUniqueId(), SimpleForm.builder()
                .title(plain(villager.name()))
                .content(villager.getRecipes().stream().map(OasisTradeReroll::describe)
                        .collect(Collectors.joining("\n")))
                .button("Trade")
                .button("Reroll trades")
                // Not called on the server's main thread.
                .validResultHandler(response -> getServer().getScheduler().runTask(this,
                        () -> onButton(player, villager, response.clickedButtonId() == 1))));
    }

    private void onButton(Player player, Villager villager, boolean reroll) {
        if (!player.isOnline() || player.isDead()) {
            return;
        }
        // Since the form was sent, the villager may have died, walked off, or
        // started or finished a trade with someone else.
        if (!canReroll(villager) || !inReach(player, villager)) {
            ((Audience) player).sendActionBar(Component.text("That villager isn't available any more. Try it again."));
            return;
        }
        if (!mayInteract(player, villager)) {
            return;
        }
        if (reroll) {
            villager.resetOffers();
            showForm(player, villager);
        } else {
            player.openInventory(MenuType.MERCHANT.builder().merchant(villager).checkReachable(true).build(player));
        }
    }

    /**
     * Whether the player could still click the villager. A press on the form
     * isn't a click to other plugins, so this fires one for them to refuse, as
     * OasisRestrictions does for a player frozen since the form was sent.
     */
    private boolean mayInteract(Player player, Villager villager) {
        if (player.getGameMode() == GameMode.SPECTATOR) {
            return false;
        }
        askingOtherPlugins = true;
        try {
            return new PlayerInteractEntityEvent(player, villager, EquipmentSlot.HAND).callEvent();
        } finally {
            askingOtherPlugins = false;
        }
    }

    /**
     * Whether the villager has trades to offer now, and no one has traded with
     * it. One above level 1 with no experience is a datapack's trader, whose
     * trades were set by hand and can't be made again.
     */
    private static boolean canReroll(Villager villager) {
        return villager.isValid() && villager.isAdult() && !villager.isSleeping() && !villager.isTrading()
                && villager.getVillagerExperience() == 0 && villager.getVillagerLevel() == 1
                && villager.getRecipeCount() > 0;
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
