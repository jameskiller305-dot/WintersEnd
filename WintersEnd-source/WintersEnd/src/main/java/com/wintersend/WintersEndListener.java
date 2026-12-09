package com.wintersend;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class WintersEndListener implements Listener {

    // ---- Tunables ----
    private static final int HITS_FOR_FROST = 3;

    private static final int HEART_COOLDOWN_S = 45;
    private static final double HEART_HEALTH_THRESHOLD = 8.0; // below 4 hearts

    private static final int SLAM_COOLDOWN_S = 30;
    private static final double SLAM_RADIUS = 6.0;
    private static final double SLAM_DAMAGE = 4.0;
    private static final int SLAM_FREEZE_TICKS = 40;   // 2s
    private static final int SLAM_SLOW_TICKS = 80;     // 4s
    private static final int SLAM_SLOW_AMP = 3;        // Slowness IV

    private static final int ULT_COOLDOWN_S = 120;
    private static final double ULT_RADIUS = 15.0;
    private static final int ULT_DURATION_TICKS = 160; // 8s
    private static final double SPIKE_DAMAGE = 8.0;

    private final WintersEndPlugin plugin;
    private final Map<UUID, Integer> hitCounter = new HashMap<>();
    private final Map<UUID, Long> heartCd = new HashMap<>();
    private final Map<UUID, Long> slamCd = new HashMap<>();
    private final Map<UUID, Long> ultCd = new HashMap<>();
    private final NamespacedKey freezeKey;

    /** Set while the plugin itself damages an entity so those hits don't count as melee hits. */
    private boolean internalDamage = false;

    public WintersEndListener(WintersEndPlugin plugin) {
        this.plugin = plugin;
        this.freezeKey = new NamespacedKey(plugin, "frozen");

        // Frozen Heart: Resistance I while holding the axe.
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (plugin.isWintersEnd(p.getInventory().getItemInMainHand())) {
                    p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 40, 0, true, false, true));
                }
            }
        }, 0L, 10L);
    }

    // =====================================================================
    // 1. Eternal Frost
    // =====================================================================
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (internalDamage) return;
        if (!(e.getDamager() instanceof Player p)) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (!(e.getEntity() instanceof LivingEntity target)) return;
        if (!plugin.isWintersEnd(p.getInventory().getItemInMainHand())) return;

        int count = hitCounter.merge(p.getUniqueId(), 1, Integer::sum);
        if (count < HITS_FOR_FROST) return;
        hitCounter.put(p.getUniqueId(), 0);

        target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 1, false, true, true));
        target.getWorld().playSound(target.getLocation(), Sound.BLOCK_GLASS_BREAK, SoundCategory.PLAYERS, 0.8f, 1.6f);
        target.getWorld().playSound(target.getLocation(), Sound.ENTITY_PLAYER_HURT_FREEZE, SoundCategory.PLAYERS, 1f, 1f);

        // Frost particles that linger on the target for 3s.
        new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (ticks >= 60 || target.isDead() || !target.isValid()) {
                    cancel();
                    return;
                }
                Location c = target.getLocation().add(0, target.getHeight() / 2.0, 0);
                target.getWorld().spawnParticle(Particle.SNOWFLAKE, c, 12, 0.35, target.getHeight() / 3.0, 0.35, 0.02);
                if (ticks % 10 == 0) {
                    target.getWorld().spawnParticle(Particle.BLOCK, c, 8, 0.3, 0.4, 0.3, 0.0,
                            Material.ICE.createBlockData());
                }
                ticks += 4;
            }
        }.runTaskTimer(plugin, 0L, 4L);
    }

    // =====================================================================
    // 2. Frozen Heart (Absorption II below 4 hearts)
    // =====================================================================
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamaged(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        if (!plugin.isWintersEnd(p.getInventory().getItemInMainHand())) return;

        // Check health after the damage has been applied.
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!p.isOnline() || p.isDead()) return;
            if (!plugin.isWintersEnd(p.getInventory().getItemInMainHand())) return;
            if (p.getHealth() >= HEART_HEALTH_THRESHOLD) return;
            if (isOnCooldown(heartCd, p)) return;

            startCooldown(heartCd, p, HEART_COOLDOWN_S);
            p.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 80, 1, false, true, true));
            p.getWorld().playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.PLAYERS, 1f, 0.6f);
            p.getWorld().spawnParticle(Particle.SNOWFLAKE, p.getLocation().add(0, 1, 0), 40, 0.5, 0.8, 0.5, 0.05);
            p.sendActionBar(Component.text("Frozen Heart: the cold shields you!", NamedTextColor.AQUA));
        });
    }

    // =====================================================================
    // Ability triggers
    // =====================================================================
    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (!plugin.isWintersEnd(e.getItem())) return;

        e.setCancelled(true); // stop the axe from stripping logs etc.
        Player p = e.getPlayer();
        if (p.isSneaking()) {
            absoluteZero(p);
        } else {
            frostSlam(p);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        hitCounter.remove(e.getPlayer().getUniqueId());
    }

    // =====================================================================
    // 3. Frost Slam
    // =====================================================================
    private void frostSlam(Player p) {
        if (isOnCooldownMsg(slamCd, p, "Frost Slam")) return;
        startCooldown(slamCd, p, SLAM_COOLDOWN_S);

        Location origin = p.getLocation().clone();
        World w = origin.getWorld();

        w.playSound(origin, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.PLAYERS, 1f, 0.6f);
        w.playSound(origin, Sound.BLOCK_GLASS_BREAK, SoundCategory.PLAYERS, 1.5f, 0.5f);
        w.playSound(origin, Sound.ENTITY_PLAYER_HURT_FREEZE, SoundCategory.PLAYERS, 1.5f, 0.7f);
        w.spawnParticle(Particle.CLOUD, origin.clone().add(0, 0.3, 0), 60, 1.0, 0.2, 1.0, 0.15);
        w.spawnParticle(Particle.BLOCK, origin.clone().add(0, 0.3, 0), 80, 1.5, 0.2, 1.5, 0.0,
                Material.PACKED_ICE.createBlockData());

        // Expanding frost ring.
        new BukkitRunnable() {
            int step = 0;

            @Override
            public void run() {
                step++;
                double r = step * (SLAM_RADIUS / 8.0);
                int points = (int) Math.max(12, r * 10);
                for (int i = 0; i < points; i++) {
                    double a = 2 * Math.PI * i / points;
                    Location l = origin.clone().add(Math.cos(a) * r, 0.2, Math.sin(a) * r);
                    w.spawnParticle(Particle.SNOWFLAKE, l, 1, 0.05, 0.1, 0.05, 0.01);
                    if (i % 3 == 0) w.spawnParticle(Particle.CLOUD, l, 1, 0.05, 0.05, 0.05, 0.02);
                }
                if (step >= 8) cancel();
            }
        }.runTaskTimer(plugin, 0L, 1L);

        for (Entity ent : w.getNearbyEntities(origin, SLAM_RADIUS, SLAM_RADIUS / 2, SLAM_RADIUS)) {
            if (!isValidTarget(p, ent)) continue;
            LivingEntity target = (LivingEntity) ent;
            if (target.getLocation().distanceSquared(origin) > SLAM_RADIUS * SLAM_RADIUS) continue;

            dealDamage(p, target, SLAM_DAMAGE);
            freeze(target, SLAM_FREEZE_TICKS);

            // After the 2s freeze, Slowness IV for 4s.
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (target.isValid() && !target.isDead()) {
                    target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, SLAM_SLOW_TICKS,
                            SLAM_SLOW_AMP, false, true, true));
                }
            }, SLAM_FREEZE_TICKS);
        }
    }

    // =====================================================================
    // 4. Ultimate: Absolute Zero
    // =====================================================================
    private void absoluteZero(Player p) {
        if (isOnCooldownMsg(ultCd, p, "Absolute Zero")) return;
        startCooldown(ultCd, p, ULT_COOLDOWN_S);

        final Location center = p.getLocation().clone();
        final World w = center.getWorld();

        // Activation message
        Component msg = Component.text("THE LAST WINTER HAS BEGUN.", NamedTextColor.AQUA, TextDecoration.BOLD);
        Bukkit.broadcast(msg);
        Title title = Title.title(msg, Component.empty(),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(3), Duration.ofSeconds(1)));
        for (Player other : w.getPlayers()) {
            if (other.equals(p) || other.getLocation().distanceSquared(center) <= 40 * 40) {
                other.showTitle(title);
            }
        }

        w.playSound(center, Sound.ITEM_TRIDENT_THUNDER, SoundCategory.PLAYERS, 3f, 0.5f);
        w.playSound(center, Sound.ENTITY_BREEZE_WIND_BURST, SoundCategory.PLAYERS, 3f, 0.5f);
        w.playSound(center, Sound.ENTITY_PLAYER_HURT_FREEZE, SoundCategory.PLAYERS, 3f, 0.5f);

        new BukkitRunnable() {
            int tick = 0;

            @Override
            public void run() {
                if (tick >= ULT_DURATION_TICKS) {
                    w.playSound(center, Sound.BLOCK_GLASS_BREAK, SoundCategory.PLAYERS, 2f, 0.6f);
                    cancel();
                    return;
                }
                ThreadLocalRandom rnd = ThreadLocalRandom.current();

                // Snowstorm visuals: snowflakes across the dome + a swirling edge.
                for (int i = 0; i < 60; i++) {
                    double ang = rnd.nextDouble() * Math.PI * 2;
                    double rad = Math.sqrt(rnd.nextDouble()) * ULT_RADIUS;
                    Location l = center.clone().add(Math.cos(ang) * rad, rnd.nextDouble() * 9, Math.sin(ang) * rad);
                    w.spawnParticle(Particle.SNOWFLAKE, l, 1, 0.2, 0.2, 0.2, 0.05);
                }
                double swirl = tick * 0.35;
                for (int i = 0; i < 24; i++) {
                    double a = swirl + i * (Math.PI * 2 / 24);
                    Location l = center.clone().add(Math.cos(a) * ULT_RADIUS, 0.3 + (i % 4) * 0.8, Math.sin(a) * ULT_RADIUS);
                    w.spawnParticle(Particle.CLOUD, l, 1, 0.1, 0.1, 0.1, 0.0);
                }
                if (tick % 20 == 0) {
                    w.playSound(center, Sound.ENTITY_BREEZE_WIND_BURST, SoundCategory.PLAYERS, 1.5f, 0.6f);
                }

                // Heavily slow every enemy in the storm (Slowness III, refreshed).
                if (tick % 10 == 0) {
                    for (LivingEntity t : enemiesInStorm()) {
                        t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 30, 2, false, true, true));
                        t.setFreezeTicks(Math.min(t.getMaxFreezeTicks(), t.getFreezeTicks() + 40));
                    }
                }

                // Ice spikes erupt beneath enemies at 0.5s, 2.5s, 4.5s, 6.5s.
                if (tick % 40 == 10) {
                    for (LivingEntity t : enemiesInStorm()) {
                        eruptSpike(p, t);
                    }
                }
                tick++;
            }

            private List<LivingEntity> enemiesInStorm() {
                return w.getNearbyEntities(center, ULT_RADIUS, ULT_RADIUS, ULT_RADIUS).stream()
                        .filter(en -> isValidTarget(p, en))
                        .filter(en -> en.getLocation().distanceSquared(center) <= ULT_RADIUS * ULT_RADIUS)
                        .map(en -> (LivingEntity) en)
                        .toList();
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private void eruptSpike(Player caster, LivingEntity target) {
        Location l = target.getLocation();
        World w = l.getWorld();

        BlockDisplay spike = w.spawn(l, BlockDisplay.class, bd -> {
            bd.setBlock(Material.PACKED_ICE.createBlockData());
            bd.setPersistent(false);
            bd.setTransformation(new Transformation(new Vector3f(-0.3f, 0f, -0.3f), new AxisAngle4f(),
                    new Vector3f(0.6f, 0.1f, 0.6f), new AxisAngle4f()));
        });
        // Animate the spike shooting upward.
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!spike.isValid()) return;
            spike.setInterpolationDelay(0);
            spike.setInterpolationDuration(4);
            spike.setTransformation(new Transformation(new Vector3f(-0.3f, 0f, -0.3f), new AxisAngle4f(),
                    new Vector3f(0.6f, 2.8f, 0.6f), new AxisAngle4f()));
        }, 1L);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (spike.isValid()) spike.remove();
        }, 24L);

        w.playSound(l, Sound.BLOCK_GLASS_BREAK, SoundCategory.PLAYERS, 1f, 0.8f);
        w.playSound(l, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, SoundCategory.PLAYERS, 1.2f, 0.6f);
        w.spawnParticle(Particle.BLOCK, l.clone().add(0, 0.3, 0), 40, 0.3, 0.4, 0.3, 0.0,
                Material.PACKED_ICE.createBlockData());
        w.spawnParticle(Particle.SNOWFLAKE, l.clone().add(0, 1, 0), 30, 0.3, 0.8, 0.3, 0.1);

        dealDamage(caster, target, SPIKE_DAMAGE);
        target.setVelocity(target.getVelocity().setY(0.55));
    }

    // =====================================================================
    // Helpers
    // =====================================================================
    private void dealDamage(Player source, LivingEntity target, double amount) {
        internalDamage = true;
        try {
            target.setNoDamageTicks(0);
            target.damage(amount, source);
        } finally {
            internalDamage = false;
        }
    }

    /** Roots an entity in place (no walking, no jumping, no AI) for the given duration. */
    private void freeze(LivingEntity target, int ticks) {
        AttributeInstance speed = target.getAttribute(Attribute.MOVEMENT_SPEED);
        AttributeInstance jump = target.getAttribute(Attribute.JUMP_STRENGTH);
        boolean lockedSpeed = lock(speed);
        boolean lockedJump = lock(jump);

        boolean hadAwareness = false;
        if (target instanceof Mob mob && mob.isAware()) {
            hadAwareness = true;
            mob.setAware(false);
        }
        final boolean restoreAware = hadAwareness;

        target.setFreezeTicks(target.getMaxFreezeTicks());
        target.getWorld().spawnParticle(Particle.BLOCK, target.getLocation().add(0, target.getHeight() / 2, 0),
                30, 0.3, target.getHeight() / 2, 0.3, 0.0, Material.ICE.createBlockData());

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (lockedSpeed && speed != null) speed.removeModifier(freezeKey);
            if (lockedJump && jump != null) jump.removeModifier(freezeKey);
            if (restoreAware && target instanceof Mob m) m.setAware(true);
        }, ticks);
    }

    private boolean lock(AttributeInstance attr) {
        if (attr == null || attr.getModifier(freezeKey) != null) return false;
        attr.addTransientModifier(new AttributeModifier(freezeKey, -1.0, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
        return true;
    }

    private boolean isValidTarget(Player caster, Entity ent) {
        if (ent.equals(caster)) return false;
        if (!(ent instanceof LivingEntity le) || ent instanceof ArmorStand) return false;
        if (le.isDead() || le.isInvulnerable()) return false;
        if (ent instanceof Player other
                && (other.getGameMode() == GameMode.CREATIVE || other.getGameMode() == GameMode.SPECTATOR)) {
            return false;
        }
        if (ent instanceof Tameable pet && caster.equals(pet.getOwner())) return false;
        return true;
    }

    private boolean isOnCooldown(Map<UUID, Long> map, Player p) {
        return map.getOrDefault(p.getUniqueId(), 0L) > System.currentTimeMillis();
    }

    private boolean isOnCooldownMsg(Map<UUID, Long> map, Player p, String name) {
        long remaining = map.getOrDefault(p.getUniqueId(), 0L) - System.currentTimeMillis();
        if (remaining > 0) {
            p.sendActionBar(Component.text(name + " is on cooldown: " + (long) Math.ceil(remaining / 1000.0) + "s",
                    NamedTextColor.RED));
            return true;
        }
        return false;
    }

    private void startCooldown(Map<UUID, Long> map, Player p, int seconds) {
        map.put(p.getUniqueId(), System.currentTimeMillis() + seconds * 1000L);
    }
}
