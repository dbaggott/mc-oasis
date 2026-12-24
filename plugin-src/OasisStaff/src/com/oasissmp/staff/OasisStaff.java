package com.oasissmp.staff;

import com.destroystokyo.paper.event.player.PlayerAdvancementCriterionGrantEvent;
import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.context.ContextCalculator;
import net.luckperms.api.context.ContextConsumer;
import net.luckperms.api.context.ContextSet;
import net.luckperms.api.context.ImmutableContextSet;
import net.luckperms.api.event.user.UserDataRecalculateEvent;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * {@code /onduty} and {@code /offduty}, for players with
 * {@value #DUTY_PERMISSION}. Duty decides whether a player's group prefix shows,
 * which of their two sets of {@link Belongings} they have on them, and their
 * game mode: creative on duty, survival off it. A player who goes off duty in
 * the air takes no damage from the fall. Their permissions are the same either
 * way.
 *
 * <p>A player's play doesn't count while they're on duty or have
 * {@value #UNTRACKED_PERMISSION}: they earn no advancements, and their
 * {@link Tallies} are put back once neither holds, so their advancements,
 * statistics and scores stay what they earned when their play counted.
 * Gaining or losing {@value #UNTRACKED_PERMISSION} takes effect as LuckPerms
 * recalculates the player, or as they next join.
 *
 * <p>A player with the permission is off duty until they go on it, so what they
 * had before they were given it is their off-duty set. Being on duty is saved
 * with the player, so it lasts through leaving and restarts. A player who loses
 * the permission gets their off-duty set back, in survival; their on-duty one
 * stays stowed.
 *
 * <p>LuckPerms gets the {@value #CONTEXT} context, and the staff groups'
 * prefixes apply only where it's {@code on}. It's {@code off} for a player with
 * the permission who's off duty, and {@code on} for everyone else: staff who
 * can't go on and off duty always show their prefix.
 */
public final class OasisStaff extends JavaPlugin implements Listener {

    static final String DUTY_PERMISSION = "oasisstaff.duty";
    static final String UNTRACKED_PERMISSION = "oasisstaff.untracked";
    static final String CONTEXT = "staff-duty";

    private NamespacedKey onDutyKey;
    private Belongings belongings;
    private Tallies tallies;
    private LuckPerms luckPerms;
    private final DutyContext dutyContext = new DutyContext();
    // Online players whose context is off. LuckPerms reads it off the main
    // thread, where a player's saved data can't be.
    private final Set<UUID> contextOff = ConcurrentHashMap.newKeySet();
    // Online players who went off duty in the air and haven't landed.
    private final Set<UUID> landing = new HashSet<>();

    @Override
    public void onEnable() {
        onDutyKey = new NamespacedKey(this, "on_duty");
        belongings = new Belongings(this);
        tallies = new Tallies(this);
        luckPerms = getServer().getServicesManager().load(LuckPerms.class);
        if (luckPerms == null) {
            throw new IllegalStateException("LuckPerms' API isn't registered");
        }
        luckPerms.getContextManager().registerCalculator(dutyContext);
        // Subscribed as this plugin, so LuckPerms drops it when the plugin disables.
        luckPerms.getEventBus().subscribe(this, UserDataRecalculateEvent.class,
                event -> onRecalculate(event.getUser().getUniqueId()));
        getServer().getPluginManager().registerEvents(this, this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            event.registrar().register(dutyCommand("onduty", true),
                    "Go on duty: creative, with your on-duty inventory and XP, your staff prefix, and no advancements");
            event.registrar().register(dutyCommand("offduty", false),
                    "Go off duty: survival, with your off-duty inventory and XP, and no staff prefix");
        });
        getServer().getOnlinePlayers().forEach(this::applyPermission);
    }

    @Override
    public void onDisable() {
        if (luckPerms != null) {
            luckPerms.getContextManager().unregisterCalculator(dutyContext);
        }
        contextOff.clear();
    }

    // Before other plugins see the player, so nothing shows them on duty when
    // they're not.
    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        applyPermission(event.getPlayer());
    }

    // For a player who lost the permission while dead.
    @EventHandler
    public void onRespawn(PlayerPostRespawnEvent event) {
        applyPermission(event.getPlayer());
    }

    // LuckPerms recalculates off the main thread; the player is checked on it.
    private void onRecalculate(UUID playerId) {
        getServer().getScheduler().runTask(this, () -> {
            Player player = getServer().getPlayer(playerId);
            if (player != null) {
                applyPermission(player);
            }
        });
    }

    // Brings a player in line with the permissions they have now. One who's
    // lost the duty permission on duty is taken off it: they'd have no way to
    // get their off-duty belongings back themselves.
    private void applyPermission(Player player) {
        if (isOnDuty(player) && !player.hasPermission(DUTY_PERMISSION) && !player.isDead()) {
            setOnDuty(player, false);
            Audience audience = player;
            audience.sendMessage(Component.text(
                    "You can't be on duty anymore. You're in survival, with your off-duty inventory and XP.",
                    NamedTextColor.YELLOW));
        }
        updateContext(player);
        updateTallies(player);
    }

    // Cancelled rather than put back like tallies: undoing an advancement
    // can't undo its rewards, and BACAP's add to its scores, give items and
    // can grant other players advancements. Also while tallies wait to be put
    // back, so nothing is granted from them. Recipe unlocks go through: they're
    // hidden advancements whose only reward is the recipe book.
    @EventHandler(ignoreCancelled = true)
    public void onAdvancementCriterion(PlayerAdvancementCriterionGrantEvent event) {
        Player player = event.getPlayer();
        if ((!playCounts(player) || tallies.isRecorded(player))
                && !event.getAdvancement().getKey().getKey().startsWith("recipes/")) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFall(EntityDamageEvent event) {
        if (event.getCause() == DamageCause.FALL && landing.remove(event.getEntity().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    // A tick after touching down, so landing's own fall damage still finds them.
    // Landing in water or on a ladder takes none, and leaves them here till then.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (landing.contains(player.getUniqueId()) && onGround(player)) {
            getServer().getScheduler().runTask(this, () -> landing.remove(player.getUniqueId()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        landing.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        contextOff.remove(event.getPlayer().getUniqueId());
        landing.remove(event.getPlayer().getUniqueId());
    }

    private boolean isOnDuty(Player player) {
        return player.getPersistentDataContainer().has(onDutyKey);
    }

    private boolean playCounts(Player player) {
        return !isOnDuty(player) && !player.hasPermission(UNTRACKED_PERMISSION);
    }

    // Records the player's tallies as their play stops counting, and puts them
    // back as it starts again.
    private void updateTallies(Player player) {
        boolean counts = playCounts(player);
        if (counts == tallies.isRecorded(player)) {
            if (counts) {
                tallies.restore(player);
            } else {
                tallies.record(player);
            }
        }
    }

    // Only for a change of duty: each call swaps the player's belongings.
    private void setOnDuty(Player player, boolean onDuty) {
        belongings.swap(player);
        if (onDuty) {
            player.getPersistentDataContainer().set(onDutyKey, PersistentDataType.BOOLEAN, true);
        } else {
            player.getPersistentDataContainer().remove(onDutyKey);
        }
        updateTallies(player);
        player.setGameMode(onDuty ? GameMode.CREATIVE : GameMode.SURVIVAL);
        if (!onDuty && !onGround(player)) {
            landing.add(player.getUniqueId());
        }
    }

    // Deprecated because the client reports it, so a modified one can lie; that
    // only spares its own player a fall.
    @SuppressWarnings("deprecation")
    private static boolean onGround(Player player) {
        return player.isOnGround();
    }

    private void updateContext(Player player) {
        UUID playerId = player.getUniqueId();
        boolean off = player.hasPermission(DUTY_PERMISSION) && !isOnDuty(player);
        if (off ? contextOff.add(playerId) : contextOff.remove(playerId)) {
            luckPerms.getContextManager().signalContextUpdate(player);
        }
    }

    private final class DutyContext implements ContextCalculator<Player> {

        @Override
        public void calculate(Player player, ContextConsumer consumer) {
            consumer.accept(CONTEXT, contextOff.contains(player.getUniqueId()) ? "off" : "on");
        }

        @Override
        public ContextSet estimatePotentialContexts() {
            return ImmutableContextSet.builder().add(CONTEXT, "on").add(CONTEXT, "off").build();
        }
    }

    private LiteralCommandNode<CommandSourceStack> dutyCommand(String name, boolean onDuty) {
        return Commands.literal(name)
                // Players need the permission even to see the command. The console
                // doesn't, so it's told why it can't use it rather than that it's unknown.
                .requires(source -> !(source.getSender() instanceof Player)
                        || source.getSender().hasPermission(DUTY_PERMISSION))
                .executes(context -> setDuty(context.getSource(), onDuty))
                .build();
    }

    private int setDuty(CommandSourceStack source, boolean onDuty) {
        // Messages go to it as an Audience: CommandSender's own sendMessage
        // overloads reach for BungeeCord's chat classes, which aren't here.
        Audience sender = source.getSender();
        if (!(source.getSender() instanceof Player player)) {
            sender.sendMessage(Component.text(
                    "Only a player can go on or off duty.", NamedTextColor.RED));
            return 0;
        }
        String duty = onDuty ? "on" : "off";
        if (isOnDuty(player) == onDuty) {
            sender.sendMessage(Component.text("You're already " + duty + " duty.", NamedTextColor.RED));
            return 0;
        }
        if (player.isDead()) {
            sender.sendMessage(Component.text("Respawn first.", NamedTextColor.RED));
            return 0;
        }
        setOnDuty(player, onDuty);
        updateContext(player);
        // Some commands are only for staff on duty.
        player.updateCommands();
        sender.sendMessage(Component.text("You're " + duty + " duty, in "
                + (onDuty ? "creative" : "survival") + ", with your " + duty
                + "-duty inventory and XP.", NamedTextColor.GREEN));
        return Command.SINGLE_SUCCESS;
    }
}
