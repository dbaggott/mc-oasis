package com.oasissmp.locks;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.Plugin;

/**
 * The menu a storage's owner, or staff, get by crouching and right-clicking it
 * with an empty hand. Every button shows a setting and flips it. All buttons,
 * with nothing to type or save, so it works by mouse, touch and controller:
 * Geyser shows it to Bedrock players as a form.
 */
final class Menu implements Listener {

    // How far they can go from the storage and still change it.
    private static final int REACH = 8;
    private static final ClickCallback.Options ONCE =
            ClickCallback.Options.builder().uses(1).lifetime(Duration.ofHours(1)).build();

    private final Plugin plugin;
    private final Storage storage;
    private final Names names;

    Menu(Plugin plugin, Storage storage, Names names) {
        this.plugin = plugin;
        this.storage = storage;
        this.names = names;
    }

    // Fired once per hand. The other hand's click is stopped too, or what it
    // holds would be placed.
    @EventHandler
    public void onClick(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        Block block = event.getClickedBlock();
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || block == null
                || event.useInteractedBlock() == Event.Result.DENY
                || !player.isSneaking() || !player.getInventory().getItemInMainHand().isEmpty()
                || changeable(player, block).isEmpty()) {
            return;
        }
        event.setCancelled(true);
        if (event.getHand() == EquipmentSlot.HAND) {
            showSettings(player, block);
        }
    }

    private Optional<Lock> changeable(Player player, Block block) {
        return storage.lock(block)
                .filter(lock -> lock.owner().equals(player.getUniqueId()) || OasisLocks.isStaff(player));
    }

    private void showSettings(Player player, Block block) {
        changeable(player, block).ifPresent(lock -> {
            List<ActionButton> buttons = new ArrayList<>();
            buttons.add(setting("Locked", lock.locked(), player, block, now -> now.withLocked(!lock.locked())));
            // Unlocked, it's open to everyone and everything, so nothing else applies.
            if (lock.locked()) {
                buttons.add(setting("Hoppers", lock.hoppers(), player, block,
                        now -> now.withHoppers(!lock.hoppers())));
                buttons.add(setting("Copper golems", lock.golems(), player, block,
                        now -> now.withGolems(!lock.golems())));
                buttons.add(button(Component.text("Allowed players"), player, () -> showPlayers(player, block)));
            }
            show(player, title(lock, block), 1, buttons, ActionButton.builder(Component.text("Done")).build());
        });
    }

    // Kept short: who's allowed now, and who's on to be allowed.
    private void showPlayers(Player player, Block block) {
        changeable(player, block).ifPresent(lock -> {
            List<ActionButton> buttons = new ArrayList<>(playerButtons(player, block, lock,
                    other -> lock.allowed().contains(other) || plugin.getServer().getPlayer(other) != null,
                    () -> showPlayers(player, block)));
            buttons.add(button(Component.text("All players"), player, () -> showAllPlayers(player, block)));
            show(player, "Allowed players", 2, buttons,
                    button(Component.text("Back"), player, () -> showSettings(player, block)));
        });
    }

    private void showAllPlayers(Player player, Block block) {
        changeable(player, block).ifPresent(lock -> show(player, "All players", 2,
                playerButtons(player, block, lock, other -> true, () -> showAllPlayers(player, block)),
                button(Component.text("Back"), player, () -> showPlayers(player, block))));
    }

    private List<ActionButton> playerButtons(
            Player player, Block block, Lock lock, Predicate<UUID> listed, Runnable showAgain) {
        return names.everyone().stream().filter(other -> !other.equals(lock.owner())).filter(listed).map(other -> {
            boolean allowed = lock.allowed().contains(other);
            return button(label(names.of(other), allowed), player, () -> {
                change(player, block, now -> now.withAllowed(other, !allowed));
                showAgain.run();
            });
        }).toList();
    }

    private ActionButton setting(String name, boolean on, Player player, Block block, UnaryOperator<Lock> flip) {
        return button(label(name, on), player, () -> {
            change(player, block, flip);
            showSettings(player, block);
        });
    }

    private String title(Lock lock, Block block) {
        return names.of(lock.owner()) + "'s " + Storage.noun(block);
    }

    private static Component label(String name, boolean on) {
        return Component.text(name + ": ").append(
                Component.text(Messages.onOff(on), on ? NamedTextColor.GREEN : NamedTextColor.RED));
    }

    private ActionButton button(Component label, Player player, Runnable onClick) {
        return ActionButton.builder(label)
                .action(DialogAction.customClick((response, audience) ->
                        plugin.getServer().getScheduler().runTask(plugin, () -> {
                            if (player.isOnline()) {
                                onClick.run();
                            }
                        }), ONCE))
                .build();
    }

    private static void show(Player player, String title, int columns, List<ActionButton> buttons, ActionButton exit) {
        // With nobody else to list, only the way out: a dialog needs a button.
        DialogType type = buttons.isEmpty() ? DialogType.notice(exit) : DialogType.multiAction(buttons, exit, columns);
        ((Audience) player).showDialog(Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(Component.text(title)).pause(false).build())
                .type(type)));
    }

    // Checked again on each click: the menu can stay open while the player
    // walks off or loses their rank, or the storage is broken.
    private void change(Player player, Block block, UnaryOperator<Lock> change) {
        if (!player.getWorld().equals(block.getWorld())
                || player.getLocation().distance(block.getLocation().toCenterLocation()) > REACH) {
            return;
        }
        changeable(player, block).map(change).ifPresent(lock -> {
            storage.setLock(block, lock);
            // The lock is only checked on opening.
            plugin.getServer().getOnlinePlayers().stream()
                    .filter(other -> !lock.opensFor(other.getUniqueId()) && !OasisLocks.isStaff(other)
                            && Storage.isOpenFor(other, block))
                    .forEach(Player::closeInventory);
        });
    }
}
