package com.oasissmp.pvp;

import com.destroystokyo.paper.event.entity.EntityKnockbackByEntityEvent;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Particle;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LightningStrike;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityCombustByEntityEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.projectiles.ProjectileSource;

/**
 * Stops what one player does to another unless both have PvP on, and puts both
 * in combat when it lands: damage, being set on fire and harmful potion
 * effects, by hand or by anything the game traces to a player, such as a
 * projectile, a pet, or TNT they lit. A stopped hit still lands, with its
 * sounds and particles, but deals no damage, knocks no one back and dismounts
 * no one. Lava, placed fire, falling anvils, TNT set off by redstone, and
 * exploding beds and respawn anchors aren't traced to anyone, so they hurt
 * whoever they reach. So do pushes that aren't hits, such as a wind charge's,
 * a fishing rod's, a blast's or a mace smash's on those nearby: they deal no
 * damage themselves.
 */
final class Attacks implements Listener {

    private static final Set<EntityKnockbackEvent.Cause> HIT_KNOCKBACK = EnumSet.of(
            EntityKnockbackEvent.Cause.DAMAGE, EntityKnockbackEvent.Cause.ENTITY_ATTACK,
            EntityKnockbackEvent.Cause.SWEEP_ATTACK);

    private final Plugin plugin;
    private final PvpState state;
    private final NamespacedKey litBy;
    // The server tick on which each player was last struck by an attack that couldn't hurt them.
    private final Map<UUID, Integer> struck = new HashMap<>();
    // The hit stopDamage last made harmless, and the damage it would have dealt.
    private EntityDamageByEntityEvent harmless;
    private double wouldHaveDealt;

    Attacks(Plugin plugin, PvpState state) {
        this.plugin = plugin;
        this.state = state;
        this.litBy = new NamespacedKey(plugin, "lit_by");
    }

    // The game forgets who lit TNT once they leave, so the TNT carries it.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(EntitySpawnEvent event) {
        if (event.getEntity() instanceof TNTPrimed tnt && tnt.getSource() instanceof Player player) {
            tnt.getPersistentDataContainer().set(litBy, PersistentDataType.STRING, player.getUniqueId().toString());
        }
    }

    // Each is stopped first, so no other plugin acts on it, and counted as
    // combat last, once no other plugin has stopped it.

    // A spear's stab dismounts its target in the same tick, with nothing on the dismount saying who did it.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onAttack(PrePlayerAttackEntityEvent event) {
        if (isBlocked(Optional.of(event.getPlayer().getUniqueId()), event.getAttacked())) {
            struck.put(event.getAttacked().getUniqueId(), plugin.getServer().getCurrentTick());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void stopDismount(EntityDismountEvent event) {
        Integer tick = struck.remove(event.getEntity().getUniqueId());
        if (tick != null && tick == plugin.getServer().getCurrentTick()) {
            event.setCancelled(true);
        }
    }

    // Zeroed rather than cancelled, so the hit still flashes, sounds and shows its particles.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void stopDamage(EntityDamageByEntityEvent event) {
        if (isBlocked(attacker(event), event.getEntity())) {
            harmless = event;
            wouldHaveDealt = event.getFinalDamage();
            event.setDamage(0);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (event == harmless) {
            showHearts(event);
        }
        harmless = null;
        hurt(attacker(event), event.getEntity());
    }

    // A zeroed hit still knocks back: by default, by a sprint or the Knockback enchantment, or by a sweep.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void stopKnockback(EntityKnockbackByEntityEvent event) {
        if (HIT_KNOCKBACK.contains(event.getCause()) && isBlocked(playerBehind(event.getHitBy()), event.getEntity())) {
            event.setCancelled(true);
        }
    }

    // The fire's own damage isn't traced to whoever lit it.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void stopFire(EntityCombustByEntityEvent event) {
        if (isBlocked(playerBehind(event.getCombuster()), event.getEntity())) {
            event.setCancelled(true);
        }
    }

    // Nor is the damage of an effect such as poison.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void stopEffect(EntityPotionEffectEvent event) {
        if (isHarmful(event) && isBlocked(playerBehind(event.getSource()), event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEffect(EntityPotionEffectEvent event) {
        if (isHarmful(event)) {
            hurt(playerBehind(event.getSource()), event.getEntity());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        state.endCombat(event.getEntity().getUniqueId());
    }

    /**
     * The dark hearts a player's own blow raises from what it hurts, which the
     * game sizes by the health it took and so leaves off a zeroed hit.
     */
    private void showHearts(EntityDamageByEntityEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK
                || !(event.getDamager() instanceof Player)
                || !(event.getEntity() instanceof LivingEntity victim)) {
            return;
        }
        double taken = Math.min(wouldHaveDealt, victim.getHealth());
        if (taken > 2) {
            victim.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR,
                    victim.getLocation().add(0, victim.getHeight() / 2, 0), (int) (taken / 2), 0.1, 0, 0.1, 0.2);
        }
    }

    private boolean isBlocked(Optional<UUID> attacker, Entity victim) {
        return victim instanceof Player && attacker.isPresent()
                && !state.canHurt(attacker.get(), victim.getUniqueId());
    }

    private void hurt(Optional<UUID> attacker, Entity victim) {
        if (victim instanceof Player && attacker.isPresent()) {
            state.hurt(attacker.get(), victim.getUniqueId(), Instant.now());
        }
    }

    private static boolean isHarmful(EntityPotionEffectEvent event) {
        return event.getNewEffect() != null
                && event.getNewEffect().getType().getEffectCategory() == PotionEffectType.Category.HARMFUL;
    }

    // The causing entity is whoever lit the TNT or set off the end crystal that did the damage.
    private Optional<UUID> attacker(EntityDamageByEntityEvent event) {
        return playerBehind(event.getDamageSource().getCausingEntity()).or(() -> playerBehind(event.getDamager()));
    }

    /** The player whose doing it is when {@code entity}, which may be null, hurts someone. They may have left. */
    private Optional<UUID> playerBehind(Entity entity) {
        return switch (entity) {
            case Player player -> Optional.of(player.getUniqueId());
            case Tameable pet -> Optional.ofNullable(pet.getOwnerUniqueId());
            case Projectile projectile -> thrower(projectile.getShooter(), projectile.getOwnerUniqueId());
            case AreaEffectCloud cloud -> thrower(cloud.getSource(), cloud.getOwnerUniqueId());
            case TNTPrimed tnt -> Optional.ofNullable(
                    tnt.getPersistentDataContainer().get(litBy, PersistentDataType.STRING)).map(UUID::fromString);
            case LightningStrike lightning -> Optional.ofNullable(lightning.getCausingPlayer()).map(Player::getUniqueId);
            case null, default -> Optional.empty();
        };
    }

    /**
     * The player who threw or shot something, if it wasn't a mob. Once its
     * {@code source} is gone only the {@code owner}'s UUID is left, which is a
     * player's if the server has their record.
     */
    private Optional<UUID> thrower(ProjectileSource source, UUID owner) {
        if (source != null) {
            return source instanceof Player player ? Optional.of(player.getUniqueId()) : Optional.empty();
        }
        return Optional.ofNullable(owner).filter(id -> {
            OfflinePlayer player = plugin.getServer().getOfflinePlayer(id);
            return player.isOnline() || player.hasPlayedBefore();
        });
    }
}
