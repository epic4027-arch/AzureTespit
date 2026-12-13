package live.azurenw.anticheat;

import org.bukkit.Bukkit;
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
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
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

    // AutoTotem takibi
    private final Map<UUID, Long> lastTotemPop = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> awaitingTotemRefill = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> fastTotemStreak = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastMoveTime = new ConcurrentHashMap<>();
    private final Map<UUID, Double> lastMoveDist = new ConcurrentHashMap<>();

    // Crystal & Anchor takibi
    private final Map<UUID, Long> lastCrystalPlace = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastCrystalBreak = new ConcurrentHashMap<>();
    private final Map<UUID, Long> prevCrystalInterval = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> crystalMacroBuffer = new ConcurrentHashMap<>();

    private final Map<UUID, Long> lastAnchorPlace = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastAnchorCharge = new ConcurrentHashMap<>();
    private final Map<UUID, Long> prevAnchorInterval = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> anchorMacroBuffer = new ConcurrentHashMap<>();

    // KillAura & Movement bufferlari
    private final Map<UUID, UUID> lastAttackTarget = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastAttackTime = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> reachBuffer = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> angleBuffer = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastVelocityGrace = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> airTicks = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> flyBuffer = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> boatAirTicks = new ConcurrentHashMap<>();

    public CombatAndMoveChecks(AzureAntiCheat plugin) {
        this.plugin = plugin;

        // Her 2 tick'te bir totem yenileme hizini dogrudan slot uzerinden denetle
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long now = System.currentTimeMillis();
            for (Player p : Bukkit.getOnlinePlayers()) {
                UUID uuid = p.getUniqueId();
                if (!awaitingTotemRefill.getOrDefault(uuid, false)) continue;

                long popTime = lastTotemPop.getOrDefault(uuid, 0L);
                long elapsed = now - popTime;

                if (elapsed > 1500L) {
                    awaitingTotemRefill.put(uuid, false);
                    continue;
                }

                ItemStack offhand = p.getInventory().getItemInOffHand();
                if (offhand.getType() == Material.TOTEM_OF_UNDYING) {
                    awaitingTotemRefill.put(uuid, false);
                    if (elapsed <= 145L && hasTotemInMainInventory(p)) {
                        int streak = fastTotemStreak.getOrDefault(uuid, 0) + 1;
                        fastTotemStreak.put(uuid, streak);
                        if (streak >= 2) {
                            fastTotemStreak.put(uuid, 0);
                            plugin.flag(p, "AutoTotem", elapsed + "ms otomatik totem yenileme");
                        }
                    } else if (elapsed > 260L) {
                        fastTotemStreak.put(uuid, 0);
                    }
                }
            }
        }, 2L, 2L);
    }

    private boolean hasTotemInMainInventory(Player p) {
        ItemStack[] contents = p.getInventory().getStorageContents();
        for (int i = 9; i < contents.length; i++) {
            if (contents[i] != null && contents[i].getType() == Material.TOTEM_OF_UNDYING) {
                return true;
            }
        }
        return false;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTotemPop(EntityResurrectEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        UUID uuid = p.getUniqueId();
        lastTotemPop.put(uuid, System.currentTimeMillis());
        awaitingTotemRefill.put(uuid, true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwapHand(PlayerSwapHandItemsEvent e) {
        Player p = e.getPlayer();
        UUID uuid = p.getUniqueId();
        if (plugin.isPunished(uuid)) return;

        if (e.getOffHandItem() != null && e.getOffHandItem().getType() == Material.TOTEM_OF_UNDYING) {
            long sincePop = System.currentTimeMillis() - lastTotemPop.getOrDefault(uuid, 0L);
            if (sincePop > 0 && sincePop < 95L) {
                plugin.flag(p, "AutoTotem", sincePop + "ms el degisimi");
            }
            awaitingTotemRefill.put(uuid, false);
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

        // Envanter acikken aktif olarak yuruyorsa/kosuyorsa (InventoryMove + AutoTotem)
        long sinceMove = now - lastMoveTime.getOrDefault(uuid, 0L);
        double moveDist = lastMoveDist.getOrDefault(uuid, 0.0);
        if (sinceMove < 65L && moveDist > 0.14 && p.isOnGround() && (now - lastVelocityGrace.getOrDefault(uuid, 0L)) > 1500L) {
            plugin.flag(p, "AutoTotem", "Hareket halinde envanter totemi");
            return;
        }

        if (e.getSlot() == 40 || e.getClick() == ClickType.SWAP_OFFHAND) {
            awaitingTotemRefill.put(uuid, false);
            if (sincePop > 0 && sincePop < 140L) {
                plugin.flag(p, "AutoTotem", sincePop + "ms envanter tepkisi");
            }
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
            if (toAnchor.lengthSquared() > 0.25) {
                toAnchor.normalize();
                double angle = Math.toDegrees(p.getEyeLocation().getDirection().angle(toAnchor));
                if (angle > 85.0) {
                    plugin.flag(p, "AnchorAura", String.format(Locale.US, "%.1f° bakis disi", angle));
                }
            }

            // Mobil makrolar 20-25ms yapabildigi icin 18ms alti veya robotik sabit aralik kontrol edilir
            if (item != null && item.getType() == Material.GLOWSTONE) {
                lastAnchorCharge.put(uuid, now);
                long sincePlace = now - lastAnchorPlace.getOrDefault(uuid, 0L);
                if (sincePlace >= 0 && sincePlace < 16L) {
                    int buf = anchorMacroBuffer.getOrDefault(uuid, 0) + 1;
                    anchorMacroBuffer.put(uuid, buf);
                    if (buf >= 2) {
                        anchorMacroBuffer.put(uuid, 0);
                        plugin.flag(p, "AnchorMacro", sincePlace + "ms sarj makrosu");
                    }
                } else {
                    anchorMacroBuffer.put(uuid, Math.max(0, anchorMacroBuffer.getOrDefault(uuid, 0) - 1));
                }
            } else {
                long sinceCharge = now - lastAnchorCharge.getOrDefault(uuid, 0L);
                if (sinceCharge >= 0 && sinceCharge < 18L) {
                    long prev = prevAnchorInterval.getOrDefault(uuid, -1L);
                    prevAnchorInterval.put(uuid, sinceCharge);
                    if (prev >= 0 && Math.abs(sinceCharge - prev) <= 2L) {
                        plugin.flag(p, "AnchorMacro", sinceCharge + "ms sabit patlatma");
                    }
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent e) {
        if (e.getEntity() instanceof Player victim) {
            lastVelocityGrace.put(victim.getUniqueId(), System.currentTimeMillis());
        }
        if (!(e.getDamager() instanceof Player attacker)) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;

        UUID uuid = attacker.getUniqueId();
        if (plugin.isPunished(uuid)) return;
        long now = System.currentTimeMillis();

        if (e.getEntity() instanceof EnderCrystal crystal) {
            long sincePlace = now - lastCrystalPlace.getOrDefault(uuid, 0L);
            long sinceLastBreak = now - lastCrystalBreak.getOrDefault(uuid, 0L);
            lastCrystalBreak.put(uuid, now);

            // Tek seferlik 4ms paket birikmesini es gecer, ardisik veya robotik sabit makro dongusunu yakalar
            if (sincePlace >= 0 && sincePlace < 28L) {
                long prev = prevCrystalInterval.getOrDefault(uuid, -1L);
                prevCrystalInterval.put(uuid, sincePlace);

                int buf = crystalMacroBuffer.getOrDefault(uuid, 0) + 1;
                crystalMacroBuffer.put(uuid, buf);

                if (buf >= 3 || (prev >= 0 && Math.abs(sincePlace - prev) <= 1L && sinceLastBreak < 65L)) {
                    crystalMacroBuffer.put(uuid, 0);
                    plugin.flag(attacker, "CrystalMacro", sincePlace + "ms makro dongusu");
                }
            } else {
                crystalMacroBuffer.put(uuid, Math.max(0, crystalMacroBuffer.getOrDefault(uuid, 0) - 1));
            }

            Location cCenter = crystal.getLocation().add(0, 0.5, 0);
            Vector toCrystal = cCenter.toVector().subtract(attacker.getEyeLocation().toVector());
            if (toCrystal.lengthSquared() > 0.25) {
                toCrystal.normalize();
                double angle = Math.toDegrees(attacker.getEyeLocation().getDirection().angle(toCrystal));
                if (angle > 82.0) {
                    plugin.flag(attacker, "CrystalAura", String.format(Locale.US, "%.1f° aci", angle));
                }
            }
            double dist = attacker.getEyeLocation().distance(cCenter);
            if (attacker.getGameMode() == GameMode.SURVIVAL && dist > 4.25) {
                plugin.flag(attacker, "CrystalAura", String.format(Locale.US, "%.2fm mesafe", dist));
            }
            return;
        }

        if (e.getEntity() instanceof LivingEntity target) {
            UUID prevTarget = lastAttackTarget.put(uuid, target.getUniqueId());
            long prevTime = lastAttackTime.getOrDefault(uuid, 0L);
            lastAttackTime.put(uuid, now);

            if (prevTarget != null && !prevTarget.equals(target.getUniqueId()) && (now - prevTime) < 40L) {
                plugin.flag(attacker, "KillAura", "Coklu hedef (" + (now - prevTime) + "ms)");
            }

            Location targetCenter = target.getLocation().add(0, target.getHeight() * 0.5, 0);
            Vector toTarget = targetCenter.toVector().subtract(attacker.getEyeLocation().toVector());
            if (toTarget.lengthSquared() > 0.25) {
                toTarget.normalize();
                double angle = Math.toDegrees(attacker.getEyeLocation().getDirection().angle(toTarget));
                double horizDist = Math.hypot(
                        target.getLocation().getX() - attacker.getLocation().getX(),
                        target.getLocation().getZ() - attacker.getLocation().getZ()
                );
                if (angle > 84.0 && horizDist > 1.65) {
                    int aBuf = angleBuffer.getOrDefault(uuid, 0) + 1;
                    angleBuffer.put(uuid, aBuf);
                    if (aBuf >= 2) {
                        angleBuffer.put(uuid, 0);
                        plugin.flag(attacker, "KillAura", String.format(Locale.US, "%.1f° aci", angle));
                    }
                } else {
                    angleBuffer.put(uuid, Math.max(0, angleBuffer.getOrDefault(uuid, 0) - 1));
                }
            }

            if (attacker.getGameMode() == GameMode.SURVIVAL) {
                BoundingBox box = target.getBoundingBox();
                Vector eye = attacker.getEyeLocation().toVector();
                double cx = Math.max(box.getMinX(), Math.min(eye.getX(), box.getMaxX()));
                double cy = Math.max(box.getMinY(), Math.min(eye.getY(), box.getMaxY()));
                double cz = Math.max(box.getMinZ(), Math.min(eye.getZ(), box.getMaxZ()));
                double reach = eye.distance(new Vector(cx, cy, cz));

                if (reach > 3.68) {
                    int rBuf = reachBuffer.getOrDefault(uuid, 0) + 1;
                    reachBuffer.put(uuid, rBuf);
                    if (rBuf >= 2) {
                        reachBuffer.put(uuid, 0);
                        plugin.flag(attacker, "KillAura", String.format(Locale.US, "%.2fm reach", reach));
                    }
                } else {
                    reachBuffer.put(uuid, Math.max(0, reachBuffer.getOrDefault(uuid, 0) - 1));
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamageAny(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p) {
            lastVelocityGrace.put(p.getUniqueId(), System.currentTimeMillis());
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
        double horizDist = Math.hypot(to.getX() - from.getX(), to.getZ() - from.getZ());

        lastMoveTime.put(uuid, System.currentTimeMillis());
        lastMoveDist.put(uuid, horizDist);

        if (p.getVehicle() instanceof Boat boat) {
            boolean supported = boat.isInWater() || isNearSupport(boat.getLocation());
            if (!supported && dy >= 0.0) {
                int bTicks = boatAirTicks.getOrDefault(uuid, 0) + 1;
                boatAirTicks.put(uuid, bTicks);
                if (bTicks >= 14) {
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

        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR
                || p.getAllowFlight() || p.isFlying() || p.isGliding() || p.isInsideVehicle()
                || p.isRiptiding() || p.hasPotionEffect(PotionEffectType.LEVITATION)
                || p.hasPotionEffect(PotionEffectType.SLOW_FALLING)
                || p.hasPotionEffect(PotionEffectType.JUMP_BOOST)) {
            airTicks.put(uuid, 0);
            flyBuffer.put(uuid, 0);
            return;
        }

        if ((System.currentTimeMillis() - lastVelocityGrace.getOrDefault(uuid, 0L)) < 2200L) {
            airTicks.put(uuid, 0);
            flyBuffer.put(uuid, 0);
            return;
        }

        if (isNearSupport(to) || isNearSupport(from)) {
            airTicks.put(uuid, 0);
            flyBuffer.put(uuid, 0);
        } else {
            int air = airTicks.getOrDefault(uuid, 0) + 1;
            airTicks.put(uuid, air);
            if (air > 22 && dy >= -0.01) {
                int buf = flyBuffer.getOrDefault(uuid, 0) + 1;
                flyBuffer.put(uuid, buf);
                if (buf >= 8) {
                    flyBuffer.put(uuid, 0);
                    plugin.flag(p, "Fly", String.format(Locale.US, "Havada kalma (dy: %.2f)", dy));
                }
            } else if (dy < -0.08) {
                flyBuffer.put(uuid, Math.max(0, flyBuffer.getOrDefault(uuid, 0) - 1));
            }
        }
    }

    private boolean isNearSupport(Location loc) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (double dy : new double[]{-0.2, -1.0, 0.2}) {
                    Block b = loc.clone().add(dx * 0.55, dy, dz * 0.55).getBlock();
                    Material type = b.getType();
                    if (type.isSolid() || b.isLiquid() || type == Material.LADDER
                            || type == Material.VINE || type == Material.COBWEB
                            || type == Material.SCAFFOLDING || type == Material.SLIME_BLOCK
                            || type == Material.HONEY_BLOCK || type == Material.POWDER_SNOW) {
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
        awaitingTotemRefill.remove(uuid);
        fastTotemStreak.remove(uuid);
        lastMoveTime.remove(uuid);
        lastMoveDist.remove(uuid);
        lastCrystalPlace.remove(uuid);
        lastCrystalBreak.remove(uuid);
        prevCrystalInterval.remove(uuid);
        crystalMacroBuffer.remove(uuid);
        lastAnchorPlace.remove(uuid);
        lastAnchorCharge.remove(uuid);
        prevAnchorInterval.remove(uuid);
        anchorMacroBuffer.remove(uuid);
        lastAttackTarget
