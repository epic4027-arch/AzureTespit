package live.azurenw.anticheat;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Boat;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class CombatAndMoveChecks implements Listener {

    private final AzureAntiCheat plugin;

    private final Map<UUID, Long> lastTotemPop = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastCrystalPlace = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastCrystalBreak = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> fastCrystalStreak = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastAnchorPlace = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastAnchorCharge = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> lastAttackTarget = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastAttackTime = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastDamageTaken = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> airTicks = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> flyBuffer = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> boatAirTicks = new ConcurrentHashMap<>();

    public CombatAndMoveChecks(AzureAntiCheat plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTotemPop(EntityResurrectEvent e) {
        if (e.getEntity() instanceof Player p) {
            lastTotemPop.put(p.getUniqueId(), System.currentTimeMillis());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        UUID uuid = p.getUniqueId();
        if (plugin.isPunished(uuid)) return;

        ItemStack current = e.getCurrentItem();
        ItemStack cursor = e.getCursor();

        boolean involvedTotem = (current != null && current.getType() == Material.TOTEM_OF_UNDYING)
                || (cursor != null && cursor.getType() == Material.TOTEM_OF_UNDYING);
        if (!involvedTotem) return;

        long now = System.currentTimeMillis();
        long sincePop = now - lastTotemPop.getOrDefault(uuid, 0L);

        if (e.getSlot() == 40 || e.getClick() == ClickType.SWAP_OFFHAND) {
            if (sincePop > 0 && sincePop < 130) {
                plugin.flag(p, "AutoTotem", sincePop + "ms tepki");
            }
        }
        if (p.isSprinting() && e.getRawSlot() >= 9 && e.getRawSlot() <= 35) {
            plugin.flag(p, "AutoTotem", "Koşarken envanter totemi");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAnchorPlace(BlockPlaceEvent e) {
        if (e.getBlockPlaced().getType() == Material.RESPAWN_ANCHOR) {
            lastAnchorPlace.put(e.getPlayer().getUniqueId(), System.currentTimeMillis());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        Player p = e.getPlayer();
        UUID uuid = p.getUniqueId();
        if (plugin.isPunished(uuid)) return;

        Block block = e.getClickedBlock();
        long now = System.currentTimeMillis();

        ItemStack item = e.getItem();
        if (item != null && item.getType() == Material.END_CRYSTAL
                && (block.getType() == Material.OBSIDIAN || block.getType() == Material.BEDROCK)) {
            lastCrystalPlace.put(uuid, now);
        }

        if (block.getType() == Material.RESPAWN_ANCHOR) {
            Vector toAnchor = block.getLocation().add(0.5, 0.5, 0.5).toVector()
                    .subtract(p.getEyeLocation().toVector());
            if (toAnchor.lengthSquared() > 1e-6) {
                toAnchor.normalize();
                double angle = Math.toDegrees(p.getEyeLocation().getDirection().angle(toAnchor));
                if (angle > 70.0) {
                    plugin.flag(p, "AnchorAura", String.format(Locale.US, "%.1f° bakış dışı", angle));
                }
            }

            if (item != null && item.getType() == Material.GLOWSTONE) {
                lastAnchorCharge.put(uuid, now);
                long sincePlace = now - lastAnchorPlace.getOrDefault(uuid, 0L);
                if (sincePlace > 0 && sincePlace < 45) {
                    plugin.flag(p, "AnchorMacro", sincePlace + "ms şarj");
                }
            } else {
                long sinceCharge = now - lastAnchorCharge.getOrDefault(uuid, 0L);
                if (sinceCharge > 0 && sinceCharge < 55) {
                    plugin.flag(p, "AnchorMacro", sinceCharge + "ms patlatma");
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent e) {
        if (e.getEntity() instanceof Player victim) {
            lastDamageTaken.put(victim.getUniqueId(), System.currentTimeMillis());
        }
        if (!(e.getDamager() instanceof Player attacker)) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;

        UUID uuid = attacker.getUniqueId();
        if (plugin.isPunished(uuid)) return;
        long now = System.currentTimeMillis();

        if (e.getEntity() instanceof EnderCrystal crystal) {
            long sincePlace = now - lastCrystalPlace.getOrDefault(uuid, 0L);
            if (sincePlace >= 0 && sincePlace < 45) {
                plugin.flag(attacker, "CrystalMacro", sincePlace + "ms kombo");
            }

            long sinceLastBreak = now - lastCrystalBreak.getOrDefault(uuid, 0L);
            lastCrystalBreak.put(uuid, now);
            if (sinceLastBreak > 0 && sinceLastBreak < 70) {
                int streak = fastCrystalStreak.getOrDefault(uuid, 0) + 1;
                fastCrystalStreak.put(uuid, streak);
                if (streak >= 4) {
                    fastCrystalStreak.put(uuid, 0);
                    plugin.flag(attacker, "CrystalMacro", "Otomatik kristal döngüsü");
                }
            } else {
                fastCrystalStreak.put(uuid, 0);
            }

            Location cCenter = crystal.getLocation().add(0, 0.5, 0);
            Vector toCrystal = cCenter.toVector().subtract(attacker.getEyeLocation().toVector());
            if (toCrystal.lengthSquared() > 1e-6) {
                toCrystal.normalize();
                double angle = Math.toDegrees(attacker.getEyeLocation().getDirection().angle(toCrystal));
                if (angle > 64.0) {
                    plugin.flag(attacker, "CrystalAura", String.format(Locale.US, "%.1f° açı", angle));
                }
            }
            double dist = attacker.getEyeLocation().distance(cCenter);
            if (attacker.getGameMode() == GameMode.SURVIVAL && dist > 3.65) {
                plugin.flag(attacker, "CrystalAura", String.format(Locale.US, "%.2fm mesafe", dist));
            }
            return;
        }

        if (e.getEntity() instanceof LivingEntity target) {
            UUID prevTarget = lastAttackTarget.put(uuid, target.getUniqueId());
            long prevTime = lastAttackTime.getOrDefault(uuid, 0L);
            lastAttackTime.put(uuid, now);

            if (prevTarget != null && !prevTarget.equals(target.getUniqueId()) && (now - prevTime) < 65) {
                plugin.flag(attacker, "KillAura", "Çoklu hedef (" + (now - prevTime) + "ms)");
            }

            Location targetCenter = target.getLocation().add(0, target.getHeight() * 0.55, 0);
            Vector toTarget = targetCenter.toVector().subtract(attacker.getEyeLocation().toVector());
            if (toTarget.lengthSquared() > 1e-6) {
                toTarget.normalize();
                double angle = Math.toDegrees(attacker.getEyeLocation().getDirection().angle(toTarget));
                double horizDist = Math.hypot(
                        target.getLocation().getX() - attacker.getLocation().getX(),
                        target.getLocation().getZ() - attacker.getLocation().getZ()
                );
                if (angle > 68.0 && horizDist > 1.25) {
                    plugin.flag(attacker, "KillAura", String.format(Locale.US, "%.1f° açı", angle));
                }
            }

            if (attacker.getGameMode() == GameMode.SURVIVAL) {
                BoundingBox box = target.getBoundingBox();
                Vector eye = attacker.getEyeLocation().toVector();
                double cx = Math.max(box.getMinX(), Math.min(eye.getX(), box.getMaxX()));
                double cy = Math.max(box.getMinY(), Math.min(eye.getY(), box.getMaxY()));
                double cz = Math.max(box.getMinZ(), Math.min(eye.getZ(), box.getMaxZ()));
                double reach = eye.distance(new Vector(cx, cy, cz));
                if (reach > 3.38) {
                    plugin.flag(attacker, "KillAura", String.format(Locale.US, "%.2fm reach", reach));
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (!e.hasChangedPosition()) return;
        Player p = e.getPlayer();
        UUID uuid = p.getUniqueId();
        if (plugin.isPunished(uuid)) return;

        Location from = e.getFrom();
        Location to = e.getTo();
        double dy = to.getY() - from.getY();

        if (p.getVehicle() instanceof Boat boat) {
            boolean supported = boat.isInWater() || isNearSupport(boat.getLocation());
            if (!supported && dy >= -0.01) {
                int bTicks = boatAirTicks.getOrDefault(uuid, 0) + 1;
                boatAirTicks.put(uuid, bTicks);
                if (bTicks >= 8) {
                    boatAirTicks.put(uuid, 0);
                    plugin.flag(p, "BoatFly", String.format(Locale.US, "Havada tekne (dy: %.2f)", dy));
                }
            } else {
                boatAirTicks.put(uuid, 0);
            }
            return;
        } else {
            boatAirTicks.remove(uuid);
        }

        if (p.getAllowFlight() || p.isFlying() || p.isGliding() || p.isInsideVehicle()
                || p.hasPotionEffect(PotionEffectType.LEVITATION)
                || p.hasPotionEffect(PotionEffectType.SLOW_FALLING)) {
            airTicks.put(uuid, 0);
            flyBuffer.put(uuid, 0);
            return;
        }

        if ((System.currentTimeMillis() - lastDamageTaken.getOrDefault(uuid, 0L)) < 1500) {
            airTicks.put(uuid, 0);
            return;
        }

        if (isNearSupport(to)) {
            airTicks.put(uuid, 0);
            flyBuffer.put(uuid, 0);
        } else {
            int air = airTicks.getOrDefault(uuid, 0) + 1;
            airTicks.put(uuid, air);
            if (air > 14 && dy >= -0.02) {
                int buf = flyBuffer.getOrDefault(uuid, 0) + 1;
                flyBuffer.put(uuid, buf);
                if (buf >= 6) {
                    flyBuffer.put(uuid, 0);
                    plugin.flag(p, "Fly", String.format(Locale.US, "Havada kalma (dy: %.2f)", dy));
                }
            } else if (dy < -0.06) {
                flyBuffer.put(uuid, Math.max(0, flyBuffer.getOrDefault(uuid, 0) - 1));
            }
        }
    }

    private boolean isNearSupport(Location loc) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (double dy : new double[]{-0.15, -0.85, 0.2}) {
                    Block b = loc.clone().add(dx * 0.45, dy, dz * 0.45).getBlock();
                    Material type = b.getType();
                    if (type.isSolid() || b.isLiquid() || type == Material.LADDER
                            || type == Material.VINE || type == Material.COBWEB || type == Material.SCAFFOLDING) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID uuid = e.getPlayer().getUniqueId();
        lastTotemPop.remove(uuid);
        lastCrystalPlace.remove(uuid);
        lastCrystalBreak.remove(uuid);
        fastCrystalStreak.remove(uuid);
        lastAnchorPlace.remove(uuid);
        lastAnchorCharge.remove(uuid);
        lastAttackTarget.remove(uuid);
        lastAttackTime.remove(uuid);
        lastDamageTaken.remove(uuid);
        airTicks.remove(uuid);
        flyBuffer.remove(uuid);
        boatAirTicks.remove(uuid);
    }
                    }
          
