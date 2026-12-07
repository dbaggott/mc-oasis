package com.oasissmp.pvp;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LightningStrike;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityCombustByEntityEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.potion.PotionEffectType;

/**
 * Stops what one player does to another unless both have PvP on, and puts both
 * in combat when it lands: damage, being set on fire and harmful potion
 * effects, by hand or by anything the game traces to a player, such as a
 * projectile, a pet, or TNT they lit. Lava, placed fire, falling anvils, and
 * exploding beds and respawn anchors aren't traced to anyone, so they hurt
 * whoever they reach.
 */
final class Attacks implements Listener {

    private final PvpState state;

    Attacks(PvpState state) {
        this.state = state;
    }

    // Each is stopped first, so no other plugin acts on it, and counted as
    // combat last, once no other plugin has stopped it.

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void stopDamage(EntityDamageByEntityEvent event) {
        if (isBlocked(attacker(event), event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        hurt(attacker(event), event.getEntity());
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
            // These two can be a mob's as well.
            case Projectile projectile -> Optional.ofNullable(projectile.getOwnerUniqueId()).filter(state::hasJoined);
            case AreaEffectCloud cloud -> Optional.ofNullable(cloud.getOwnerUniqueId()).filter(state::hasJoined);
            case LightningStrike lightning -> Optional.ofNullable(lightning.getCausingPlayer()).map(Player::getUniqueId);
            case null, default -> Optional.empty();
        };
    }
}
