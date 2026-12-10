package com.oasissmp.pvp;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LightningStrike;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityCombustByEntityEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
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
 * projectile, a pet, or TNT they lit. A stopped hit still makes its victim
 * flash, and a stopped blow still sounds and sparks, though always as a weak
 * one ({@link #showBlow}). Lava, placed fire, falling anvils, TNT
 * set off by redstone, and exploding beds and respawn anchors aren't traced to
 * anyone, so they hurt whoever they reach. So do pushes that aren't hits, such
 * as a wind charge's, a fishing rod's or a blast's: they deal no damage
 * themselves.
 */
final class Attacks implements Listener {

    private final Plugin plugin;
    private final PvpState state;
    private final NamespacedKey litBy;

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

    // A spear knocks back and dismounts its target even when its damage is
    // stopped. Stopping the blow stops its sounds and sparks too.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void stopAttack(PrePlayerAttackEntityEvent event) {
        if (isBlocked(Optional.of(event.getPlayer().getUniqueId()), event.getAttacked())) {
            event.setCancelled(true);
            if (event.willAttack()) {
                showBlow(event.getPlayer(), (Player) event.getAttacked());
                // The blow would have reset the attacker's cooldown, as their own client already has.
                event.getPlayer().resetCooldown();
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void stopDamage(EntityDamageByEntityEvent event) {
        if (isBlocked(attacker(event), event.getEntity())) {
            event.setCancelled(true);
            flash((Player) event.getEntity(), event.getDamager().getLocation());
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

    /**
     * What a blow by {@code attacker} that the game would have let land shows
     * and sounds like, with no damage: the weak blow's sound whatever its
     * strength, the knockback sound of a sprinting full-strength blow, the
     * sparks of a critical or enchanted one, and the victim's flash without
     * their hurt sound.
     */
    private static void showBlow(Player attacker, Player victim) {
        boolean fullStrength = attacker.getAttackCooldown() > 0.9F;
        if (attacker.isSprinting() && fullStrength) {
            playAttackSound(attacker, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK);
        }
        playAttackSound(attacker, Sound.ENTITY_PLAYER_ATTACK_WEAK);
        Location chest = victim.getLocation().add(0, victim.getHeight() / 2, 0);
        double width = victim.getWidth() / 4;
        double height = victim.getHeight() / 4;
        if (fullStrength && attacker.canCriticalAttack(victim)) {
            victim.getWorld().spawnParticle(Particle.CRIT, chest, 48, width, height, width, 0.5);
        }
        if (attacker.getInventory().getItemInMainHand().containsEnchantment(Enchantment.SHARPNESS)) {
            victim.getWorld().spawnParticle(Particle.ENCHANTED_HIT, chest, 48, width, height, width, 0.5);
        }
        flash(victim, attacker.getLocation());
    }

    private static void playAttackSound(Player attacker, Sound sound) {
        attacker.getWorld().playSound(attacker.getLocation(), sound, SoundCategory.PLAYERS, 1, 1);
    }

    /** Flashes {@code victim} red and tilts their view away from {@code from}, as a hit does. */
    private static void flash(Player victim, Location from) {
        double toward = Math.toDegrees(Math.atan2(from.getZ() - victim.getZ(), from.getX() - victim.getX()));
        // The game's angle starts from the victim's right, this method's from their front.
        victim.playHurtAnimation((float) (toward - victim.getYaw() - 90));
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
