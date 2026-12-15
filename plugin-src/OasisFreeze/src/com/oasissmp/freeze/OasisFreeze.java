package com.oasissmp.freeze;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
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
 * {@code /freeze} and {@code /unfreeze}, of everyone or of the player named,
 * for players with {@value #PERMISSION} and the console. A frozen player can
 * look around but not move, other than falling, and can't break, place or use
 * blocks, use items or entities, hit anything, ride, glide, drop or pick up
 * items, or teleport by ender pearl, chorus fruit or portal. They take no
 * damage but {@code /kill} and the void's, since they can't get out of harm's
 * way. Their action bar says they're frozen. Players with the permission are
 * never frozen.
 *
 * <p>Without a player, each command does to everyone what it does to one, so it
 * overrides whatever was set for a player before it. {@link Freeze} has who
 * that leaves frozen.
 *
 * <p>A freeze lasts until {@code /unfreeze} or the server stops: it isn't saved.
 */
public final class OasisFreeze extends JavaPlugin implements Listener {

    static final String PERMISSION = "oasisfreeze.freeze";

    // Often enough that the action bar, which fades after a few seconds, stays up.
    private static final long REMINDER_TICKS = 40;
    private static final Component REMINDER = Component.text("You are frozen.", NamedTextColor.AQUA);
    private static final Set<TeleportCause> OWN_TELEPORTS =
            EnumSet.of(TeleportCause.ENDER_PEARL, TeleportCause.CONSUMABLE_EFFECT);
    private static final Set<DamageCause> UNAVOIDABLE = EnumSet.of(DamageCause.KILL, DamageCause.VOID);

    private Freeze freeze = Freeze.NOBODY;

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            event.registrar().register(freezeCommand("freeze", true),
                    "Freezes a player, or everyone, except admins and owners, in place");
            event.registrar().register(freezeCommand("unfreeze", false),
                    "Unfreezes a player, or everyone");
        });
        getServer().getScheduler().runTaskTimer(this, () -> {
            for (Player player : getServer().getOnlinePlayers()) {
                if (isFrozen(player)) {
                    ((Audience) player).sendActionBar(REMINDER);
                }
            }
        }, 0, REMINDER_TICKS);
    }

    private boolean isFrozen(Entity entity) {
        return entity instanceof Player player
                && freeze.includes(player.getUniqueId()) && !player.hasPermission(PERMISSION);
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

    private LiteralCommandNode<CommandSourceStack> freezeCommand(String name, boolean frozen) {
        return Commands.literal(name)
                // Players need the permission even to see the command; the console doesn't.
                .requires(source -> !(source.getSender() instanceof Player)
                        || source.getSender().hasPermission(PERMISSION))
                .executes(context -> setEveryone(context.getSource(), frozen))
                // A name rather than a player argument, which takes only players online,
                // and greedy because a word is ASCII only, which a Bedrock name may not be.
                .then(Commands.argument("player", StringArgumentType.greedyString())
                        .suggests((context, builder) -> {
                            String typed = builder.getRemainingLowerCase();
                            changeable(frozen)
                                    .filter(player -> player.toLowerCase(Locale.ROOT).startsWith(typed))
                                    .forEach(builder::suggest);
                            return builder.buildFuture();
                        })
                        .executes(context -> setPlayer(context.getSource(),
                                StringArgumentType.getString(context, "player"), frozen)))
                .build();
    }

    /** The names of the players online the command would change, and of those frozen alone who have left. */
    private Stream<String> changeable(boolean frozen) {
        Freeze current = freeze;
        Stream<String> online = getServer().getOnlinePlayers().stream()
                .filter(player -> current.includes(player.getUniqueId()) != frozen
                        && !player.hasPermission(PERMISSION))
                .map(Player::getName);
        if (frozen || current.everyone()) {
            return online;
        }
        Stream<String> left = current.exceptions().stream()
                .map(getServer()::getOfflinePlayer)
                .filter(player -> !player.isOnline())
                .map(OfflinePlayer::getName)
                .filter(Objects::nonNull);
        return Stream.concat(online, left);
    }

    // Messages go to a sender as an Audience: CommandSender's own sendMessage
    // overloads reach for BungeeCord's chat classes, which aren't here.

    private int setEveryone(CommandSourceStack source, boolean frozen) {
        Audience sender = source.getSender();
        Freeze before = freeze;
        Freeze after = frozen ? Freeze.EVERYONE : Freeze.NOBODY;
        if (before.equals(after)) {
            sender.sendMessage(Component.text(
                    frozen ? "Everyone is already frozen." : "Nobody is frozen.", NamedTextColor.YELLOW));
            return 0;
        }
        freeze = after;
        getLogger().info(source.getSender().getName() + (frozen ? " froze" : " unfroze") + " everyone");
        Component notice = frozen
                ? Component.text("Everyone has been frozen in place.", NamedTextColor.GOLD)
                : Component.text("Everyone has been unfrozen.", NamedTextColor.GREEN);
        boolean announce = before.everyone() != frozen;
        for (Player player : getServer().getOnlinePlayers()) {
            boolean changed = before.includes(player.getUniqueId()) != frozen && !player.hasPermission(PERMISSION);
            if (frozen && changed) {
                ground(player);
            }
            if (player.equals(source.getSender())) {
                continue;
            }
            if (announce) {
                ((Audience) player).sendMessage(notice);
            } else if (changed) {
                tell(player, frozen);
            }
        }
        sender.sendMessage(notice);
        return Command.SINGLE_SUCCESS;
    }

    private int setPlayer(CommandSourceStack source, String name, boolean frozen) {
        Audience sender = source.getSender();
        Player online = getServer().getPlayerExact(name);
        // Only someone online can be frozen, but they can be unfrozen after they leave.
        OfflinePlayer target = online != null || frozen ? online : getServer().getOfflinePlayerIfCached(name);
        if (target == null) {
            sender.sendMessage(Component.text(
                    frozen ? name + " isn't online." : "No player called " + name + " has joined.",
                    NamedTextColor.RED));
            return 0;
        }
        String targetName = target.getName() == null ? name : target.getName();
        if (online != null && online.hasPermission(PERMISSION)) {
            sender.sendMessage(Component.text(
                    targetName + " can't be frozen: admins and owners never are.", NamedTextColor.RED));
            return 0;
        }
        UUID id = target.getUniqueId();
        if (freeze.includes(id) == frozen) {
            sender.sendMessage(Component.text(
                    targetName + (frozen ? " is already frozen." : " isn't frozen."), NamedTextColor.YELLOW));
            return 0;
        }
        freeze = freeze.with(id, frozen);
        getLogger().info(source.getSender().getName() + (frozen ? " froze " : " unfroze ") + targetName);
        if (online != null) {
            if (frozen) {
                ground(online);
            }
            tell(online, frozen);
        }
        sender.sendMessage(frozen
                ? Component.text(targetName + " has been frozen in place.", NamedTextColor.GOLD)
                : Component.text(targetName + " has been unfrozen.", NamedTextColor.GREEN));
        return Command.SINGLE_SUCCESS;
    }

    private static void tell(Player player, boolean frozen) {
        ((Audience) player).sendMessage(frozen
                ? Component.text("You have been frozen in place.", NamedTextColor.GOLD)
                : Component.text("You have been unfrozen.", NamedTextColor.GREEN));
    }
}
