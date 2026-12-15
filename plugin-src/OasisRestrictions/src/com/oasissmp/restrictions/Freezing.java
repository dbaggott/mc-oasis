package com.oasissmp.restrictions;

import java.util.EnumSet;
import java.util.Set;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * A freeze, put on with {@code /freeze} and lifted with {@code /unfreeze}, as a
 * {@link Restriction} with {@value #PERMISSION}. A frozen player can look
 * around but not move, other than falling, and can't break, place or use
 * blocks, use items or entities, hit anything, ride, glide, drop or pick up
 * items, or teleport by ender pearl, chorus fruit or portal. They take no
 * damage but {@code /kill} and the void's, since they can't get out of harm's
 * way. Their action bar says they're frozen.
 */
final class Freezing implements Listener {

    static final String PERMISSION = "oasisfreeze.freeze";

    // Often enough that the action bar, which fades after a few seconds, stays up.
    private static final long REMINDER_TICKS = 40;
    private static final Component REMINDER = Component.text("You are frozen.", NamedTextColor.AQUA);
    private static final Set<TeleportCause> OWN_TELEPORTS =
            EnumSet.of(TeleportCause.ENDER_PEARL, TeleportCause.CONSUMABLE_EFFECT);
    private static final Set<DamageCause> UNAVOIDABLE = EnumSet.of(DamageCause.KILL, DamageCause.VOID);

    private final Restriction freeze;

    Freezing(JavaPlugin plugin) {
        freeze = new Restriction(plugin.getServer(), plugin.getLogger(), PERMISSION, new FreezeWording(),
                (player, on) -> {
                    if (on) {
                        ground(player);
                    }
                });
        plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            for (Player player : plugin.getServer().getOnlinePlayers()) {
                if (freeze.applies(player)) {
                    ((Audience) player).sendActionBar(REMINDER);
                }
            }
        }, 0, REMINDER_TICKS);
    }

    Restriction restriction() {
        return freeze;
    }

    private boolean isFrozen(Entity entity) {
        return entity instanceof Player player && freeze.applies(player);
    }

    private void refuse(Cancellable event, Entity entity) {
        if (isFrozen(entity)) {
            event.setCancelled(true);
        }
    }

    // Holds the player where they are, but lets them turn their head and fall:
    // held in the air, they'd float there until unfrozen.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to.getX() == from.getX() && to.getZ() == from.getZ() && to.getY() <= from.getY()
                || !isFrozen(event.getPlayer())) {
            return;
        }
        Location held = from.clone();
        held.setY(Math.min(from.getY(), to.getY()));
        held.setYaw(to.getYaw());
        held.setPitch(to.getPitch());
        event.setTo(held);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (OWN_TELEPORTS.contains(event.getCause())) {
            refuse(event, event.getPlayer());
        }
    }

    // A PlayerPortalEvent has a handler list of its own, so onTeleport never sees it.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPortal(PlayerPortalEvent event) {
        refuse(event, event.getPlayer());
    }

    // Not ignoreCancelled: a click on air comes already cancelled, as no block is
    // used, yet the item in hand still is unless the event is cancelled again.
    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent event) {
        refuse(event, event.getPlayer());
    }

    // PlayerInteractAtEntityEvent, and the armor stand manipulation that extends it, come here too.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        refuse(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        refuse(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        refuse(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        refuse(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        refuse(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        refuse(event, event.getDamager());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onHangingBreak(HangingBreakByEntityEvent event) {
        refuse(event, event.getRemover());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        refuse(event, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        refuse(event, event.getEntity());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onVehicleEnter(VehicleEnterEvent event) {
        refuse(event, event.getEntered());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onGlide(EntityToggleGlideEvent event) {
        if (event.isGliding()) {
            refuse(event, event.getEntity());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!UNAVOIDABLE.contains(event.getCause())) {
            refuse(event, event.getEntity());
        }
    }

    // A player who joins frozen, as everyone is, may have left riding or gliding.
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        if (isFrozen(event.getPlayer())) {
            ground(event.getPlayer());
        }
    }

    // Riding moves the vehicle, which no PlayerMoveEvent of the player's catches,
    // and a glide carries on while onMove holds them back, so a player is taken
    // off a vehicle and out of a glide as they're frozen.
    private static void ground(Player player) {
        player.leaveVehicle();
        player.setGliding(false);
    }

    private static final class FreezeWording implements Restriction.Wording {

        @Override
        public Component everyoneAlready(boolean on) {
            return Component.text(on ? "Everyone is already frozen." : "Nobody is frozen.", NamedTextColor.WHITE);
        }

        @Override
        public Component everyone(boolean on) {
            return on
                    ? Component.text("Everyone has been frozen.", NamedTextColor.AQUA)
                    : Component.text("Everyone has been unfrozen.", NamedTextColor.DARK_AQUA);
        }

        @Override
        public Component playerAlready(String name, boolean on) {
            return Component.text(name + (on ? " is already frozen." : " isn't frozen."), NamedTextColor.WHITE);
        }

        @Override
        public Component player(String name, boolean on) {
            return on
                    ? Component.text(name + " has been frozen.", NamedTextColor.AQUA)
                    : Component.text(name + " has been unfrozen.", NamedTextColor.DARK_AQUA);
        }

        @Override
        public Component you(boolean on) {
            return on
                    ? Component.text("You have been frozen.", NamedTextColor.AQUA)
                    : Component.text("You have been unfrozen.", NamedTextColor.DARK_AQUA);
        }

        @Override
        public Component exempt(String name) {
            return Component.text(name + " can't be frozen.", NamedTextColor.RED);
        }

        @Override
        public String logged(String sender, String target, boolean on) {
            return sender + (on ? " froze " : " unfroze ") + (target == null ? "everyone" : target);
        }
    }
}
