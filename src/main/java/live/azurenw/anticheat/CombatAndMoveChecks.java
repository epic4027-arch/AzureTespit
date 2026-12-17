package live.azurenw.anticheat;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.RespawnAnchor;
import org.bukkit.entity.Boat;
import org.bukkit.entity.ComplexEntityPart;
import org.bukkit.entity.ComplexLivingEntity;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class CombatAndMoveChecks implements Listener {

    private final AzureAntiCheat plugin;

    // Gecmis kayitlari
    private record LookSample(int tick, Vector eyePos, Vector direction) {}
    private record EntityBoxSample(int tick, BoundingBox box) {}

    // Tick bazli ardisik ayni-aralik makro takip sinifi
    private static final class MacroTracker {
        int lastStartTick = -1;
        int lastCycleEndTick = -1;
        int prevIntervalTicks = -1;
        int identicalStreak = 0;

        void reset() {
            lastStartTick = -1;
            lastCycleEndTick = -1;
            prevIntervalTicks = -1;
            identicalStreak = 0;
        }

        void recordStart(int tick) {
            this.lastStartTick = tick;
        }

        int recordEnd(int tick, int maxCycleTicks, int resetTimeoutTicks) {
            if (lastStartTick < 0) return 0;

            int delta = tick - lastStartTick;
            lastStartTick = -1;

            // Ayni tick (0) tek basina asla flag sebebi olamaz
            if (delta <= 0) {
                return 0;
            }
            if (delta > maxCycleTicks) {
                reset();
                return 0;
            }
            if (lastCycleEndTick >= 0 && (tick - lastCycleEndTick) > resetTimeoutTicks) {
                prevIntervalTicks = -1;
                identicalStreak = 0;
            }
            lastCycleEndTick = tick;

            if (prevIntervalTicks == delta) {
                identicalStreak++;
            } else {
                prevIntervalTicks = delta;
                identicalStreak = 1;
            }
            return identicalStreak;
        }
    }

    // Muafiyet / grace sureleri (tick bazli)
    private final Map<UUID, Integer> exemptUntilTick = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> velocityGraceUntilTick = new ConcurrentHashMap<>();

    // Rotasyon ve konum gecmisleri
    private final Map<UUID, Deque<LookSample>> lookHistory = new ConcurrentHashMap<>();
    private final Map<UUID, Deque<EntityBoxSample>> targetBoxHistory = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> nonPlayerLastSeenTick = new ConcurrentHashMap<>();

    // AutoTotem
    private final Map<UUID, Integer> lastTotemPopTick = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> awaitingTotemRefill = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> currentPopFSpamExempt = new ConcurrentHashMap<>();
    private final Map<UUID, Deque<Boolean>> totemPopWindow = new ConcurrentHashMap<>();
    private final Map<UUID, Deque<Integer>> recentSwapTicks = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> autoTotemBuffer = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> autoTotemInvWalkBuffer = new ConcurrentHashMap<>();

    // Hareket izleme (tick bazli)
    private final Map<UUID, Integer> lastMoveTick = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> consecutiveMoveTicks = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> airStartTick = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> lastFlyCheckTick = new ConcurrentHashMap<>();
    private final Map<UUID, Double> lastFlyCheckY = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> flyBuffer = new ConcurrentHashMap<>();

    // BoatFly (VehicleMoveEvent, tick bazli)
    private final Map<UUID, Integer> boatAirStartTick = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> boatLastCheckTick = new ConcurrentHashMap<>();
    private final Map<UUID, Double> boatLastCheckY = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> boatFlyBuffer = new ConcurrentHashMap<>();

    // Anchor / Crystal makro takip
    private final Map<UUID, MacroTracker> anchorChargeTrackers = new ConcurrentHashMap<>();
    private final Map<UUID, MacroTracker> anchorDetonateTrackers = new ConcurrentHashMap<>();
    private final Map<UUID, MacroTracker> crystalMacroTrackers = new ConcurrentHashMap<>();

    // Ayri buffer'lar
    private final Map<UUID, Integer> anchorAuraBuffer = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> anchorMacroBuffer = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> crystalMacroBuffer = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> crystalReachBuffer = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> crystalRayBuffer = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> reachBuffer = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> angleBuffer = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> multiTargetBuffer = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> lastAttackTarget = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> lastAttackTick = new ConcurrentHashMap<>();

    // Floodgate reflection (dogrulanmali: org.geysermc.floodgate.api.FloodgateApi)
    private boolean floodgateChecked = false;
    private Object floodgateInstance = null;
    private Method floodgateIsPlayerMethod = null;

    // minecraft:attack_range reflection (dogrulanmali: Paper 26.1.2 DataComponentTypes.ATTACK_RANGE)
    private boolean attackRangeChecked = false;
    private Object attackRangeComponentType = null;
    private Method itemGetDataMethod = null;
    private Method attackRangeMaxReachMethod = null;

    private int tickCounter = 0;

    public CombatAndMoveChecks(AzureAntiCheat plugin) {
        this.plugin = plugin;

        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            int currentTick = Bukkit.getCurrentTick();
            tickCounter++;

            int maxLookKeep = Math.max(6, plugin.getConfig().getInt("checks.kill-aura-rotation.look-history-ticks", 4) + 2);
            int maxBoxKeep = Math.max(12, plugin.getConfig().getInt("checks.kill-aura-reach.max-lag-compensation-ticks", 10) + 4);

            for (Player p : Bukkit.getOnlinePlayers()) {
                UUID uuid = p.getUniqueId();
                recordLookSample(uuid, p, currentTick, maxLookKeep);
                recordBoxSample(uuid, p.getBoundingBox().clone(), currentTick, maxBoxKeep);

                if (awaitingTotemRefill.getOrDefault(uuid, false)) {
                    int popTick = lastTotemPopTick.getOrDefault(uuid, -1);
                    int elapsedTicks = currentTick - popTick;
                    if (popTick < 0 || elapsedTicks > 40) {
                        awaitingTotemRefill.put(uuid, false);
                        continue;
                    }
                    ItemStack offhand = p.getInventory().getItemInOffHand();
                    if (offhand.getType() == Material.TOTEM_OF_UNDYING) {
                        evaluateTotemRefill(p, elapsedTicks);
                    }
                }
            }

            if (tickCounter % 100 == 0) {
                nonPlayerLastSeenTick.entrySet().removeIf(entry -> {
                    if (currentTick - entry.getValue() > 100) {
                        targetBoxHistory.remove(entry.getKey());
                        return true;
                    }
                    return false;
                });
            }
        }, 1L, 1L);
    }

    // ==================== MUAFIYET & BEDROCK ====================

    private boolean isExempt(Player p, int currentTick) {
        UUID uuid = p.getUniqueId();
        if (plugin.isPunished(uuid) || plugin.hasBypass(p)) return true;

        double minTps = plugin.getConfig().getDouble("exempt.min-tps", 18.0);
        if (plugin.getCurrentTps() < minTps) return true;

        int maxPing = plugin.getConfig().getInt("exempt.max-ping", 250);
        if (p.getPing() > maxPing) return true;

        if (currentTick < exemptUntilTick.getOrDefault(uuid, 0)) return true;

        String bedrockMode = plugin.getConfig().getString("exempt.bedrock-mode", "skip");
        return "skip".equalsIgnoreCase(bedrockMode) && isBedrockPlayer(p);
    }

    private double getToleranceMultiplier(Player p) {
        String bedrockMode = plugin.getConfig().getString("exempt.bedrock-mode", "skip");
        if ("relax".equalsIgnoreCase(bedrockMode) && isBedrockPlayer(p)) {
            return Math.max(1.0, plugin.getConfig().getDouble("exempt.bedrock-relax-multiplier", 1.5));
        }
        return 1.0;
    }

    private void extendExempt(UUID uuid, int untilTick) {
        exemptUntilTick.merge(uuid, untilTick, Math::max);
    }

    private void extendVelocityGrace(UUID uuid, int untilTick) {
        velocityGraceUntilTick.merge(uuid, untilTick, Math::max);
    }

    private boolean isBedrockPlayer(Player p) {
        if (!floodgateChecked) {
            floodgateChecked = true;
            try {
                // Dogrulanmali: Floodgate 2.x API sinif ve metot imzasi
                Class<?> apiClass = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
                floodgateInstance = apiClass.getMethod("getInstance").invoke(null);
                floodgateIsPlayerMethod = apiClass.getMethod("isFloodgatePlayer", UUID.class);
            } catch (Throwable ignored) {
                floodgateInstance = null;
                floodgateIsPlayerMethod = null;
            }
        }
        if (floodgateInstance != null && floodgateIsPlayerMethod != null) {
            try {
                Object res = floodgateIsPlayerMethod.invoke(floodgateInstance, p.getUniqueId());
                if (Boolean.TRUE.equals(res)) return true;
            } catch (Throwable ignored) {
            }
        }
        String prefix = plugin.getConfig().getString("exempt.bedrock-name-prefix", "");
        return !prefix.isEmpty() && p.getName().startsWith(prefix);
    }
    // ==================== GECMIS & GEOMETRI YARDIMCILARI ====================

    private void recordLookSample(UUID uuid, Player p, int tick, int maxKeep) {
        Deque<LookSample> deque = lookHistory.computeIfAbsent(uuid, k -> new ArrayDeque<>());
        Location eye = p.getEyeLocation();
        LookSample sample = new LookSample(tick, eye.toVector(), eye.getDirection());

        if (!deque.isEmpty() && deque.peekLast().tick() == tick) {
            deque.removeLast();
        }
        deque.addLast(sample);
        while (deque.size() > maxKeep) {
            deque.removeFirst();
        }
    }

    private void recordBoxSample(UUID uuid, BoundingBox box, int tick, int maxKeep) {
        Deque<EntityBoxSample> deque = targetBoxHistory.computeIfAbsent(uuid, k -> new ArrayDeque<>());
        if (!deque.isEmpty() && deque.peekLast().tick() == tick) {
            deque.removeLast();
        }
        deque.addLast(new EntityBoxSample(tick, box));
        while (deque.size() > maxKeep) {
            deque.removeFirst();
        }
    }

    private List<LookSample> getRecentLooks(Player p, int currentTick, int lookWindowTicks) {
        List<LookSample> result = new ArrayList<>();
        Location eye = p.getEyeLocation();
        result.add(new LookSample(currentTick, eye.toVector(), eye.getDirection()));

        Deque<LookSample> deque = lookHistory.get(p.getUniqueId());
        if (deque != null) {
            for (LookSample s : deque) {
                if (currentTick - s.tick() <= lookWindowTicks) {
                    result.add(s);
                }
            }
        }
        return result;
    }

    private static double closestPointDistance(Vector eye, BoundingBox box) {
        double cx = Math.max(box.getMinX(), Math.min(eye.getX(), box.getMaxX()));
        double cy = Math.max(box.getMinY(), Math.min(eye.getY(), box.getMaxY()));
        double cz = Math.max(box.getMinZ(), Math.min(eye.getZ(), box.getMaxZ()));
        double dx = eye.getX() - cx;
        double dy = eye.getY() - cy;
        double dz = eye.getZ() - cz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static boolean rayIntersectsAabb(Vector origin, Vector dir, BoundingBox box, double margin, double maxDist) {
        double minX = box.getMinX() - margin;
        double minY = box.getMinY() - margin;
        double minZ = box.getMinZ() - margin;
        double maxX = box.getMaxX() + margin;
        double maxY = box.getMaxY() + margin;
        double maxZ = box.getMaxZ() + margin;

        double tMin = 0.0;
        double tMax = maxDist;

        // X ekseni
        if (Math.abs(dir.getX()) < 1e-8) {
            if (origin.getX() < minX || origin.getX() > maxX) return false;
        } else {
            double inv = 1.0 / dir.getX();
            double t1 = (minX - origin.getX()) * inv;
            double t2 = (maxX - origin.getX()) * inv;
            if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
            if (t1 > tMin) tMin = t1;
            if (t2 < tMax) tMax = t2;
            if (tMin > tMax) return false;
        }

        // Y ekseni
        if (Math.abs(dir.getY()) < 1e-8) {
            if (origin.getY() < minY || origin.getY() > maxY) return false;
        } else {
            double inv = 1.0 / dir.getY();
            double t1 = (minY - origin.getY()) * inv;
            double t2 = (maxY - origin.getY()) * inv;
            if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
            if (t1 > tMin) tMin = t1;
            if (t2 < tMax) tMax = t2;
            if (tMin > tMax) return false;
        }

        // Z ekseni
        if (Math.abs(dir.getZ()) < 1e-8) {
            if (origin.getZ() < minZ || origin.getZ() > maxZ) return false;
        } else {
            double inv = 1.0 / dir.getZ();
            double t1 = (minZ - origin.getZ()) * inv;
            double t2 = (maxZ - origin.getZ()) * inv;
            if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
            if (t1 > tMin) tMin = t1;
            if (t2 < tMax) tMax = t2;
            if (tMin > tMax) return false;
        }

        return tMax >= 0.0 && tMin <= maxDist;
    }

    private double getEntityInteractionRange(Player p) {
        // Dogrulanmali: Paper 1.21.2+ / 26.1.2'de Attribute.ENTITY_INTERACTION_RANGE (GENERIC_ oneksiz)
        AttributeInstance attr = p.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
        return attr != null ? attr.getValue() : 3.0;
    }

    private double resolveItemAttackRange(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) return 0.0;

        if (!attackRangeChecked) {
            attackRangeChecked = true;
            try {
                // Dogrulanmali: Paper 26.1.2 DataComponentTypes.ATTACK_RANGE ve donus tipinin maxReach() metodu
                Class<?> dctClass = Class.forName("io.papermc.paper.datacomponent.DataComponentTypes");
                Field field = dctClass.getField("ATTACK_RANGE");
                attackRangeComponentType = field.get(null);

                for (Method m : ItemStack.class.getMethods()) {
                    if (m.getName().equals("getData") && m.getParameterCount() == 1) {
                        itemGetDataMethod = m;
                        break;
                    }
                }
            } catch (Throwable ignored) {
                attackRangeComponentType = null;
                itemGetDataMethod = null;
            }
        }

        if (attackRangeComponentType != null && itemGetDataMethod != null) {
            try {
                Object comp = itemGetDataMethod.invoke(item, attackRangeComponentType);
                if (comp != null) {
                    if (attackRangeMaxReachMethod == null) {
                        for (String name : List.of("maxReach", "getMaxReach", "maxRange", "getMaxRange")) {
                            try {
                                attackRangeMaxReachMethod = comp.getClass().getMethod(name);
                                break;
                            } catch (NoSuchMethodException ignored) {
                            }
                        }
                    }
                    if (attackRangeMaxReachMethod != null) {
                        Object val = attackRangeMaxReachMethod.invoke(comp);
                        if (val instanceof Number num) {
                            return num.doubleValue();
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        // Yedek: minecraft:attack_range API'si cozulemezse 1.21.11+ mizrak esyalari icin yapilandirilmis menzil
        if (item.getType().name().endsWith("_SPEAR")) {
            return plugin.getConfig().getDouble("checks.kill-aura-reach.default-spear-reach", 4.5);
        }
        return 0.0;
    }

    private void bumpBufferAndMaybeFlag(
            Player p,
            Map<UUID, Integer> bufMap,
            String checkKey,
            String displayName,
            String signalDetail,
            String thresholdDetail,
            int bufThreshold
    ) {
        UUID uuid = p.getUniqueId();
        int buf = bufMap.getOrDefault(uuid, 0) + 1;
        plugin.debugLog(p, displayName, signalDetail, thresholdDetail, buf, bufThreshold);
        if (buf >= bufThreshold) {
            bufMap.put(uuid, 0);
            plugin.flag(p, checkKey, displayName, signalDetail);
        } else {
            bufMap.put(uuid, buf);
        }
    }

    private void decayBuffer(Map<UUID, Integer> bufMap, UUID uuid, int decay) {
        Integer cur = bufMap.get(uuid);
        if (cur != null && cur > 0) {
            int next = cur - decay;
            if (next <= 0) bufMap.remove(uuid);
            else bufMap.put(uuid, next);
        }
    }

    // ==================== BUFFER / GRACE EVENTLERI ====================

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        UUID uuid = e.getPlayer().getUniqueId();
        clearPlayer(uuid);
        extendExempt(uuid, Bukkit.getCurrentTick() + plugin.getConfig().getInt("exempt.join-grace-ticks", 40));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        UUID uuid = e.getPlayer().getUniqueId();
        resetAirState(uuid);
        consecutiveMoveTicks.remove(uuid);
        extendExempt(uuid, Bukkit.getCurrentTick() + plugin.getConfig().getInt("exempt.teleport-grace-ticks", 40));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent e) {
        UUID uuid = e.getPlayer().getUniqueId();
        resetAirState(uuid);
        consecutiveMoveTicks.remove(uuid);
        extendExempt(uuid, Bukkit.getCurrentTick() + plugin.getConfig().getInt("exempt.respawn-grace-ticks", 40));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent e) {
        UUID uuid = e.getPlayer().getUniqueId();
        resetAirState(uuid);
        consecutiveMoveTicks.remove(uuid);
        extendExempt(uuid, Bukkit.getCurrentTick() + plugin.getConfig().getInt("exempt.world-change-grace-ticks", 40));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVelocity(PlayerVelocityEvent e) {
        int ticks = plugin.getConfig().getInt("exempt.velocity-grace-ticks", 55);
        extendVelocityGrace(e.getPlayer().getUniqueId(), Bukkit.getCurrentTick() + ticks);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamageAny(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p) {
            int ticks = plugin.getConfig().getInt("exempt.damage-grace-ticks", 45);
            extendVelocityGrace(p.getUniqueId(), Bukkit.getCurrentTick() + ticks);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onProjectileHit(ProjectileHitEvent e) {
        // Dogrulanmali: WindCharge / BreezeWindCharge entity type adlari Paper 26.1.2'de kontrol edilmeli
        if (!e.getEntity().getType().name().contains("WIND_CHARGE")) return;
        Location hitLoc = e.getEntity().getLocation();
        if (hitLoc.getWorld() == null) return;

        int until = Bukkit.getCurrentTick() + plugin.getConfig().getInt("exempt.wind-charge-grace-ticks", 60);
        for (Player p : hitLoc.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(hitLoc) <= 42.25) { // 6.5 blok
                extendVelocityGrace(p.getUniqueId(), until);
            }
        }
    }

    // ==================== AUTOTOTEM ====================

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTotemPop(EntityResurrectEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        UUID uuid = p.getUniqueId();
        int currentTick = Bukkit.getCurrentTick();

        // Ana elde totem varken pop olursa ana eldeki tuketilir; off-hand'deki totem yenileme degildir
        boolean mainHandTotem = e.getHand() == EquipmentSlot.HAND
                || p.getInventory().getItemInMainHand().getType() == Material.TOTEM_OF_UNDYING;
        if (mainHandTotem) {
            awaitingTotemRefill.put(uuid, false);
            return;
        }

        // Pop oncesi aktif F-spam tespiti
        int fWindow = plugin.getConfig().getInt("checks.auto-totem.f-spam-window-ticks", 10);
        int fMin = plugin.getConfig().getInt("checks.auto-totem.f-spam-min-swaps", 3);
        int swapsBefore = 0;
        Deque<Integer> swaps = recentSwapTicks.get(uuid);
        if (swaps != null) {
            while (!swaps.isEmpty() && currentTick - swaps.peekFirst() > fWindow) {
                swaps.removeFirst();
            }
            swapsBefore = swaps.size();
        }
        currentPopFSpamExempt.put(uuid, swapsBefore >= fMin);
        lastTotemPopTick.put(uuid, currentTick);
        awaitingTotemRefill.put(uuid, true);
    }

    private void evaluateTotemRefill(Player p, int elapsedTicks) {
        UUID uuid = p.getUniqueId();
        awaitingTotemRefill.put(uuid, false);

        if (!plugin.isCheckEnabled("auto-totem") || isExempt(p, Bukkit.getCurrentTick())) return;
        if (Boolean.TRUE.equals(currentPopFSpamExempt.remove(uuid))) return;

        int maxRefillTicks = plugin.getConfig().getInt("checks.auto-totem.max-refill-ticks", 2);
        int windowPops = Math.max(2, plugin.getConfig().getInt("checks.auto-totem.window-pops", 3));
        int requiredFast = Math.max(2, plugin.getConfig().getInt("checks.auto-totem.required-fast-pops", 2));
        int bufThreshold = Math.max(1, plugin.getConfig().getInt("checks.auto-totem.buffer-threshold", 1));

        boolean isFast = elapsedTicks >= 0 && elapsedTicks <= maxRefillTicks;
        Deque<Boolean> window = totemPopWindow.computeIfAbsent(uuid, k -> new ArrayDeque<>());
        window.addLast(isFast);
        while (window.size() > windowPops) {
            window.removeFirst();
        }

        int fastCount = 0;
        for (boolean b : window) {
            if (b) fastCount++;
        }

        if (isFast && fastCount >= requiredFast) {
            window.clear();
            bumpBufferAndMaybeFlag(
                    p, autoTotemBuffer, "auto-totem", "AutoTotem",
                    elapsedTicks + " tick (" + fastCount + "/" + windowPops + " hızlı pop)",
                    "<=" + maxRefillTicks + " tick, " + requiredFast + "/" + windowPops + " pop",
                    bufThreshold
            );
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwapHand(PlayerSwapHandItemsEvent e) {
        Player p = e.getPlayer();
        UUID uuid = p.getUniqueId();
        int currentTick = Bukkit.getCurrentTick();

        Deque<Integer> swaps = recentSwapTicks.computeIfAbsent(uuid, k -> new ArrayDeque<>());
        swaps.addLast(currentTick);
        int fWindow = plugin.getConfig().getInt("checks.auto-totem.f-spam-window-ticks", 10);
        while (!swaps.isEmpty() && currentTick - swaps.peekFirst() > fWindow) {
            swaps.removeFirst();
        }

        if (awaitingTotemRefill.getOrDefault(uuid, false)
                && e.getOffHandItem() != null
                && e.getOffHandItem().getType() == Material.TOTEM_OF_UNDYING) {
            int popTick = lastTotemPopTick.getOrDefault(uuid, -1);
            if (popTick >= 0) {
                evaluateTotemRefill(p, currentTick - popTick);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        UUID uuid = p.getUniqueId();
        int currentTick = Bukkit.getCurrentTick();
        if (isExempt(p, currentTick)) return;

        ItemStack current = e.getCurrentItem();
        ItemStack cursor = e.getCursor();
        boolean involvedTotem = (current != null && current.getType() == Material.TOTEM_OF_UNDYING)
                || (cursor != null && cursor.getType() == Material.TOTEM_OF_UNDYING);

        if (!involvedTotem && e.getClick() == ClickType.SWAP_OFFHAND && e.getHotbarButton() >= 0) {
            ItemStack hotbarItem = p.getInventory().getItem(e.getHotbarButton());
            involvedTotem = hotbarItem != null && hotbarItem.getType() == Material.TOTEM_OF_UNDYING;
        }
        if (!involvedTotem) return;

        // Opsiyonel (varsayilan KAPALI) sadece oyuncunun kendi envanterinde ve buz/itme disi hareket kontrolu
        if (plugin.getConfig().getBoolean("checks.auto-totem.inventory-walk.enabled", false)
                && p.getGameMode() == GameMode.SURVIVAL
                && e.getView().getType() == InventoryType.CRAFTING
                && e.getClickedInventory() != null
                && e.getClickedInventory().getType() == InventoryType.PLAYER
                && currentTick >= velocityGraceUntilTick.getOrDefault(uuid, 0)
                && !isOnSlipperySurface(p.getLocation())) {
            int minMoveTicks = plugin.getConfig().getInt("checks.auto-totem.inventory-walk.min-move-ticks", 3);
            int bufMax = plugin.getConfig().getInt("checks.auto-totem.inventory-walk.buffer-threshold", 2);
            int moved = consecutiveMoveTicks.getOrDefault(uuid, 0);
            if (currentTick - lastMoveTick.getOrDefault(uuid, -100) <= 2 && moved >= minMoveTicks) {
                bumpBufferAndMaybeFlag(
                        p, autoTotemInvWalkBuffer, "auto-totem", "AutoTotem",
                        "Yürürken envanter totemi (" + moved + " ardışık tick)",
                        ">=" + minMoveTicks + " tick hareket",
                        bufMax
                );
            }
        }

        if (awaitingTotemRefill.getOrDefault(uuid, false)
                && (e.getSlot() == 40
                || e.getClick() == ClickType.SWAP_OFFHAND
                || e.getClick() == ClickType.SHIFT_LEFT
                || e.getClick() == ClickType.SHIFT_RIGHT)) {
            int popTick = lastTotemPopTick.getOrDefault(uuid, -1);
            if (popTick >= 0) {
                evaluateTotemRefill(p, currentTick - popTick);
            }
        }
    }
    // ==================== ANCHOR & CRYSTAL YERLESTIRME ====================

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAnchorPlace(BlockPlaceEvent e) {
        if (e.getBlockPlaced().getType() == Material.RESPAWN_ANCHOR) {
            UUID uuid = e.getPlayer().getUniqueId();
            anchorChargeTrackers.computeIfAbsent(uuid, k -> new MacroTracker()).recordStart(Bukkit.getCurrentTick());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityPlace(EntityPlaceEvent e) {
        // Dogrulanmali: Paper 26.1.2'de END_CRYSTAL yerlestirmede EntityPlaceEvent ve getPlayer() tetiklenmesi test edilmeli
        if (e.getEntityType() != EntityType.END_CRYSTAL || e.getPlayer() == null) return;
        UUID uuid = e.getPlayer().getUniqueId();
        crystalMacroTrackers.computeIfAbsent(uuid, k -> new MacroTracker()).recordStart(Bukkit.getCurrentTick());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        if (e.getHand() != EquipmentSlot.HAND) return;

        Player p = e.getPlayer();
        UUID uuid = p.getUniqueId();
        int currentTick = Bukkit.getCurrentTick();
        if (isExempt(p, currentTick)) return;

        Block block = e.getClickedBlock();
        if (block.getType() != Material.RESPAWN_ANCHOR) return;

        double tolMult = getToleranceMultiplier(p);

        // AnchorAura: isin-AABB (e.getInteractionPoint() destekli + son N tick en iyi ornek)
        if (plugin.isCheckEnabled("anchor-aura")) {
            int lookTicks = plugin.getConfig().getInt("checks.anchor-aura.look-history-ticks", 4);
            double margin = plugin.getConfig().getDouble("checks.anchor-aura.ray-margin", 0.25) * tolMult;
            int bufMax = plugin.getConfig().getInt("checks.anchor-aura.buffer-threshold", 4);
            int bufDecay = plugin.getConfig().getInt("checks.anchor-aura.buffer-decay", 1);

            BoundingBox blockBox = new BoundingBox(
                    block.getX(), block.getY(), block.getZ(),
                    block.getX() + 1.0, block.getY() + 1.0, block.getZ() + 1.0
            );
            Location hitPoint = e.getInteractionPoint();
            if (hitPoint != null) {
                blockBox = new BoundingBox(
                        Math.min(blockBox.getMinX(), hitPoint.getX()),
                        Math.min(blockBox.getMinY(), hitPoint.getY()),
                        Math.min(blockBox.getMinZ(), hitPoint.getZ()),
                        Math.max(blockBox.getMaxX(), hitPoint.getX()),
                        Math.max(blockBox.getMaxY(), hitPoint.getY()),
                        Math.max(blockBox.getMaxZ(), hitPoint.getZ())
                );
            }

            List<LookSample> looks = getRecentLooks(p, currentTick, lookTicks);
            boolean hit = false;
            double bestAngle = 180.0;
            Vector refPoint = hitPoint != null ? hitPoint.toVector() : blockBox.getCenter();

            for (LookSample sample : looks) {
                if (rayIntersectsAabb(sample.eyePos(), sample.direction(), blockBox, margin, 6.5)) {
                    hit = true;
                    break;
                }
                Vector toRef = refPoint.clone().subtract(sample.eyePos());
                if (toRef.lengthSquared() > 1e-4) {
                    double ang = Math.toDegrees(sample.direction().angle(toRef.normalize()));
                    if (ang < bestAngle) bestAngle = ang;
                }
            }

            if (!hit) {
                bumpBufferAndMaybeFlag(
                        p, anchorAuraBuffer, "anchor-aura", "AnchorAura",
                        String.format(Locale.US, "Işın ıskalama (en iyi açı: %.1f°)", bestAngle),
                        "margin=" + String.format(Locale.US, "%.2f", margin),
                        bufMax
                );
            } else {
                decayBuffer(anchorAuraBuffer, uuid, bufDecay);
            }
        }

        // AnchorMacro: tick bazli >= 8 ardisik ayni aralik
        if (plugin.isCheckEnabled("anchor-macro") && block.getBlockData() instanceof RespawnAnchor ra) {
            int minIdentical = plugin.getConfig().getInt("checks.anchor-macro.min-identical-cycles", 8);
            int maxCycleTicks = plugin.getConfig().getInt("checks.anchor-macro.max-cycle-ticks", 6);
            int resetTimeout = plugin.getConfig().getInt("checks.anchor-macro.reset-timeout-ticks", 25);
            int bufMax = plugin.getConfig().getInt("checks.anchor-macro.buffer-threshold", 1);
            int bufDecay = plugin.getConfig().getInt("checks.anchor-macro.buffer-decay", 1);

            ItemStack item = e.getItem();
            boolean holdingGlowstone = item != null && item.getType() == Material.GLOWSTONE;

            if (holdingGlowstone && ra.getCharges() < ra.getMaximumCharges()) {
                MacroTracker chargeTracker = anchorChargeTrackers.computeIfAbsent(uuid, k -> new MacroTracker());
                int streak = chargeTracker.recordEnd(currentTick, maxCycleTicks, resetTimeout);
                if (streak >= minIdentical) {
                    chargeTracker.reset();
                    bumpBufferAndMaybeFlag(
                            p, anchorMacroBuffer, "anchor-macro", "AnchorMacro",
                            streak + " ardışık aynı şarj tick aralığı",
                            ">=" + minIdentical + " döngü",
                            bufMax
                    );
                } else if (streak > 0) {
                    decayBuffer(anchorMacroBuffer, uuid, bufDecay);
                }
                anchorDetonateTrackers.computeIfAbsent(uuid, k -> new MacroTracker()).recordStart(currentTick);
            } else if (ra.getCharges() > 0 && !block.getWorld().isRespawnAnchorWorks()) {
                MacroTracker detTracker = anchorDetonateTrackers.computeIfAbsent(uuid, k -> new MacroTracker());
                int streak = detTracker.recordEnd(currentTick, maxCycleTicks, resetTimeout);
                if (streak >= minIdentical) {
                    detTracker.reset();
                    bumpBufferAndMaybeFlag(
                            p, anchorMacroBuffer, "anchor-macro", "AnchorMacro",
                            streak + " ardışık aynı patlatma tick aralığı",
                            ">=" + minIdentical + " döngü",
                            bufMax
                    );
                } else if (streak > 0) {
                    decayBuffer(anchorMacroBuffer, uuid, bufDecay);
                }
            }
        }
    }

    // ==================== SALDIRI: CRYSTAL & KILLAURA ====================

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent e) {
        int currentTick = Bukkit.getCurrentTick();

        if (e.getEntity() instanceof Player victim) {
            extendVelocityGrace(victim.getUniqueId(), currentTick + plugin.getConfig().getInt("exempt.damage-grace-ticks", 45));
        }

        if (!(e.getDamager() instanceof Player attacker)) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (isExempt(attacker, currentTick)) return;

        // Binekte eye location bayattir
        if (attacker.isInsideVehicle()) return;

        Entity target = e.getEntity();

        // Cok parcali (multipart) varliklari atla (Ender Dragon vb.)
        // Dogrulanmali: Paper 26.1.2'de EnderDragonPart -> ComplexEntityPart hiyerarsisi
        if (target instanceof EnderDragon || target instanceof ComplexLivingEntity || target instanceof ComplexEntityPart) {
            return;
        }

        UUID uuid = attacker.getUniqueId();

        if (target instanceof EnderCrystal crystal) {
            if (plugin.isCheckEnabled("crystal-macro")) {
                int minIdentical = plugin.getConfig().getInt("checks.crystal-macro.min-identical-cycles", 8);
                int maxCycleTicks = plugin.getConfig().getInt("checks.crystal-macro.max-cycle-ticks", 6);
                int resetTimeout = plugin.getConfig().getInt("checks.crystal-macro.reset-timeout-ticks", 25);
                int bufMax = plugin.getConfig().getInt("checks.crystal-macro.buffer-threshold", 1);
                int bufDecay = plugin.getConfig().getInt("checks.crystal-macro.buffer-decay", 1);

                MacroTracker tracker = crystalMacroTrackers.computeIfAbsent(uuid, k -> new MacroTracker());
                int streak = tracker.recordEnd(currentTick, maxCycleTicks, resetTimeout);
                if (streak >= minIdentical) {
                    tracker.reset();
                    bumpBufferAndMaybeFlag(
                            attacker, crystalMacroBuffer, "crystal-macro", "CrystalMacro",
                            streak + " ardışık aynı patlatma tick aralığı",
                            ">=" + minIdentical + " döngü",
                            bufMax
                    );
                } else if (streak > 0) {
                    decayBuffer(crystalMacroBuffer, uuid, bufDecay);
                }
            }

            if (plugin.isCheckEnabled("crystal-aura")) {
                checkReachAndRotation(attacker, crystal, true, currentTick);
            }
            return;
        }

        if (target instanceof LivingEntity living) {
            // Varsayilan KAPALI multi-target kontrolu (sadece acilirsa ve tick guvenli)
            if (plugin.isCheckEnabled("kill-aura-multi-target")) {
                UUID prevTarget = lastAttackTarget.put(uuid, living.getUniqueId());
                int prevTick = lastAttackTick.getOrDefault(uuid, -100);
                lastAttackTick.put(uuid, currentTick);
                int deltaTick = currentTick - prevTick;
                if (prevTarget != null && !prevTarget.equals(living.getUniqueId()) && deltaTick == 1) {
                    bumpBufferAndMaybeFlag(
                            attacker, multiTargetBuffer, "kill-aura-multi-target", "KillAura",
                            "Çoklu hedef (1 tick)", "ardışık farklı hedef",
                            plugin.getConfig().getInt("checks.kill-aura-multi-target.buffer-threshold", 5)
                    );
                } else if (deltaTick > 2) {
                    decayBuffer(multiTargetBuffer, uuid, 1);
                }
            }

            checkReachAndRotation(attacker, living, false, currentTick);
        }
    }

    private void checkReachAndRotation(Player attacker, Entity target, boolean isCrystal, int currentTick) {
        UUID aUuid = attacker.getUniqueId();
        UUID tUuid = target.getUniqueId();
        double tolMult = getToleranceMultiplier(attacker);

        String reachKey = isCrystal ? "crystal-aura" : "kill-aura-reach";
        String rayKey = isCrystal ? "crystal-aura" : "kill-aura-rotation";

        int maxLagTicks = plugin.getConfig().getInt("checks." + reachKey + ".max-lag-compensation-ticks", 10);
        double extraTol = plugin.getConfig().getDouble("checks." + reachKey + ".extra-reach-tolerance", 0.55);
        double speedMult = plugin.getConfig().getDouble("checks." + reachKey + ".speed-compensation-multiplier", 1.5);
        int lookWindow = plugin.getConfig().getInt("checks." + rayKey + ".look-history-ticks", 4);
        double rayMargin = plugin.getConfig().getDouble("checks." + rayKey + ".ray-margin", 0.25) * tolMult;

        // Hedef AABB kutularini topla (Crystal: 2x2x2 merkez +1.0)
        BoundingBox currentBox = target.getBoundingBox().clone();
        if (isCrystal && currentBox.getVolume() < 0.01) {
            Location center = target.getLocation().add(0, 1.0, 0);
            currentBox = BoundingBox.of(center, 1.0, 1.0, 1.0);
        }

        List<BoundingBox> targetBoxes = new ArrayList<>();
        targetBoxes.add(currentBox);

        int lagTicks = Math.min(maxLagTicks, Math.max(0, (int) Math.round(attacker.getPing() / 50.0)));
        boolean hasHistory = isCrystal || target instanceof Player;

        double targetSpeed = 0.0;
        if (!isCrystal) {
            Deque<EntityBoxSample> history = targetBoxHistory.get(tUuid);
            if (history != null && !history.isEmpty()) {
                hasHistory = true;
                EntityBoxSample prev = null;
                for (EntityBoxSample sample : history) {
                    int age = currentTick - sample.tick();
                    if (age >= 0 && age <= lagTicks + 2) {
                        targetBoxes.add(sample.box());
                    }
                    if (prev != null && age <= 4) {
                        int dt = Math.max(1, sample.tick() - prev.tick());
                        double spd = sample.box().getCenter().distance(prev.box().getCenter()) / dt;
                        if (spd > targetSpeed) targetSpeed = spd;
                    }
                    prev = sample;
                }
            } else {
                targetSpeed = target.getVelocity().length();
            }
        }
        targetSpeed = Math.min(1.0, targetSpeed);

        List<LookSample> looks = getRecentLooks(attacker, currentTick, lookWindow);
        double attackerSpeed = 0.0;
        for (int i = 1; i < looks.size(); i++) {
            LookSample a = looks.get(i - 1);
            LookSample b = looks.get(i);
            int dt = Math.max(1, Math.abs(b.tick() - a.tick()));
            if (dt <= 3) {
                double spd = b.eyePos().distance(a.eyePos()) / dt;
                if (spd > attackerSpeed) attackerSpeed = spd;
            }
        }
        attackerSpeed = Math.min(1.0, attackerSpeed);

        // Menzil esigi: Math.max(ENTITY_INTERACTION_RANGE, attack_range) + tolerans + hiz payi
        double baseReach = getEntityInteractionRange(attacker);
        double itemReach = resolveItemAttackRange(attacker.getInventory().getItemInMainHand());
        double effectiveBase = itemReach > 0.0 ? Math.max(baseReach, itemReach) : baseReach;
        double speedMargin = Math.min(1.2, (attackerSpeed + targetSpeed) * speedMult);
        double noHistoryExtra = hasHistory ? 0.0 : 0.6;
        double maxReach = effectiveBase + extraTol * tolMult + speedMargin + noHistoryExtra;

        // 1) Reach kontrolu (en yakin AABB noktasi + lag compensation)
        boolean checkReach = (attacker.getGameMode() == GameMode.SURVIVAL || attacker.getGameMode() == GameMode.ADVENTURE)
                && plugin.isCheckEnabled(reachKey);

        if (checkReach) {
            double minDist = Double.MAX_VALUE;
            int eyeLimit = Math.min(looks.size(), 2); // guncel + 1 onceki goz konumu
            for (int i = 0; i < eyeLimit; i++) {
                Vector eye = looks.get(i).eyePos();
                for (BoundingBox box : targetBoxes) {
                    double d = closestPointDistance(eye, box);
                    if (d < minDist) minDist = d;
                }
            }

            int bufMax = plugin.getConfig().getInt("checks." + reachKey + ".buffer-threshold", isCrystal ? 4 : 3);
            int bufDecay = plugin.getConfig().getInt("checks." + reachKey + ".buffer-decay", 1);

            if (minDist > maxReach) {
                bumpBufferAndMaybeFlag(
                        attacker,
                        isCrystal ? crystalReachBuffer : reachBuffer,
                        reachKey,
                        isCrystal ? "CrystalAura" : "KillAura",
                        String.format(Locale.US, "%.2fm reach (eşik %.2fm)", minDist, maxReach),
                        String.format(Locale.US, "<=%.2fm (lag=%dt)", maxReach, lagTicks),
                        bufMax
                );
            } else {
                decayBuffer(isCrystal ? crystalReachBuffer : reachBuffer, aUuid, bufDecay);
            }
        }

        // 2) Rotasyon kontrolu (isin-AABB kesisimi + son N tick en iyi ornek)
        if (plugin.isCheckEnabled(rayKey)) {
            double minHoriz = isCrystal ? 0.0 : plugin.getConfig().getDouble("checks.kill-aura-rotation.min-horiz-dist", 1.65);
            double horizDist = Math.hypot(
                    target.getLocation().getX() - attacker.getLocation().getX(),
                    target.getLocation().getZ() - attacker.getLocation().getZ()
            );

            if (horizDist >= minHoriz) {
                double maxRayDist = Math.max(maxReach + 1.5, 6.5);
                boolean hit = false;
                double bestAngle = 180.0;

                for (LookSample sample : looks) {
                    for (BoundingBox box : targetBoxes) {
                        if (rayIntersectsAabb(sample.eyePos(), sample.direction(), box, rayMargin, maxRayDist)) {
                            hit = true;
                            break;
                        }
                        Vector toCenter = box.getCenter().subtract(sample.eyePos());
                        if (toCenter.lengthSquared() > 1e-4) {
                            double ang = Math.toDegrees(sample.direction().angle(toCenter.normalize()));
                            if (ang < bestAngle) bestAngle = ang;
                        }
                    }
                    if (hit) break;
                }

                int bufMax = plugin.getConfig().getInt("checks." + rayKey + ".buffer-threshold", isCrystal ? 4 : 5);
                int bufDecay = plugin.getConfig().getInt("checks." + rayKey + ".buffer-decay", 1);

                if (!hit) {
                    bumpBufferAndMaybeFlag(
                            attacker,
                            isCrystal ? crystalRayBuffer : angleBuffer,
                            rayKey,
                            isCrystal ? "CrystalAura" : "KillAura",
                            String.format(Locale.US, "Işın ıskalama (en iyi açı: %.1f°)", bestAngle),
                            "margin=" + String.format(Locale.US, "%.2f", rayMargin),
                            bufMax
                    );
                } else {
                    decayBuffer(isCrystal ? crystalRayBuffer : angleBuffer, aUuid, bufDecay);
                }
            }
        }

        // Non-player mob'lari sonraki vuruslarda lag compensation icin kaydet
        if (!isCrystal && !(target instanceof Player)) {
            int maxBoxKeep = Math.max(12, maxLagTicks + 4);
            recordBoxSample(tUuid, currentBox, currentTick, maxBoxKeep);
            nonPlayerLastSeenTick.put(tUuid, currentTick);
        }
    }
    // ==================== HAREKET: FLY ====================

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (!e.hasChangedPosition()) return;
        Player p = e.getPlayer();
        UUID uuid = p.getUniqueId();
        int currentTick = Bukkit.getCurrentTick();

        int prevMoveTick = lastMoveTick.getOrDefault(uuid, -100);
        if (currentTick != prevMoveTick) {
            if (currentTick - prevMoveTick <= 2) {
                consecutiveMoveTicks.merge(uuid, 1, Integer::sum);
            } else {
                consecutiveMoveTicks.put(uuid, 1);
            }
            lastMoveTick.put(uuid, currentTick);
        }

        if (isExempt(p, currentTick) || !plugin.isCheckEnabled("fly")) {
            resetAirState(uuid);
            return;
        }

        if (p.isInsideVehicle()
                || p.getGameMode() == GameMode.CREATIVE
                || p.getGameMode() == GameMode.SPECTATOR
                || p.getAllowFlight()
                || p.isFlying()
                || p.isGliding()
                || p.isRiptiding()
                || p.isSwimming()
                || p.isClimbing()
                || p.hasPotionEffect(PotionEffectType.LEVITATION)
                || p.hasPotionEffect(PotionEffectType.SLOW_FALLING)
                || p.hasPotionEffect(PotionEffectType.JUMP_BOOST)
                || (p.isInWater() && p.hasPotionEffect(PotionEffectType.DOLPHINS_GRACE))) {
            resetAirState(uuid);
            return;
        }

        if (currentTick < velocityGraceUntilTick.getOrDefault(uuid, 0)) {
            resetAirState(uuid);
            return;
        }

        Location to = e.getTo();
        Location from = e.getFrom();

        if (isNearBounceBlock(to) || isNearBounceBlock(from)) {
            extendVelocityGrace(uuid, currentTick + plugin.getConfig().getInt("exempt.velocity-grace-ticks", 55));
            resetAirState(uuid);
            return;
        }

        if (hasCollisionSupport(to, p.getBoundingBox()) || hasCollisionSupport(from, p.getBoundingBox())) {
            resetAirState(uuid);
            decayBuffer(flyBuffer, uuid, plugin.getConfig().getInt("checks.fly.buffer-decay", 1));
            return;
        }

        int startTick = airStartTick.computeIfAbsent(uuid, k -> currentTick);
        int elapsedAirTicks = currentTick - startTick;

        int lastChecked = lastFlyCheckTick.getOrDefault(uuid, -1);
        if (lastChecked == currentTick) return;

        double prevTickY = lastFlyCheckY.getOrDefault(uuid, from.getY());
        double tickDy = to.getY() - prevTickY;
        lastFlyCheckTick.put(uuid, currentTick);
        lastFlyCheckY.put(uuid, to.getY());

        int minAirTicks = plugin.getConfig().getInt("checks.fly.min-air-ticks", 26);
        double maxFallDy = plugin.getConfig().getDouble("checks.fly.max-fall-dy", -0.01);
        int bufMax = plugin.getConfig().getInt("checks.fly.buffer-threshold", 8);
        int bufDecay = plugin.getConfig().getInt("checks.fly.buffer-decay", 1);

        if (elapsedAirTicks > minAirTicks && tickDy >= maxFallDy) {
            bumpBufferAndMaybeFlag(
                    p, flyBuffer, "fly", "Fly",
                    String.format(Locale.US, "Havada kalma (%d tick, dy: %.2f)", elapsedAirTicks, tickDy),
                    String.format(Locale.US, ">%d tick & dy>=%.2f", minAirTicks, maxFallDy),
                    bufMax
            );
        } else if (tickDy < -0.08) {
            decayBuffer(flyBuffer, uuid, bufDecay);
        }
    }

    // ==================== ARAC: BOATFLY (VehicleMoveEvent) ====================

    @EventHandler(priority = EventPriority.MONITOR)
    public void onVehicleMove(VehicleMoveEvent e) {
        // Dogrulanmali: Paper 26.1.2'de Boat/AbstractBoat ve Raft hiyerarsisi kontrol edilmeli
        if (!(e.getVehicle() instanceof Boat boat)) return;
        if (boat.getPassengers().isEmpty() || !(boat.getPassengers().getFirst() instanceof Player driver)) return;

        UUID uuid = driver.getUniqueId();
        int currentTick = Bukkit.getCurrentTick();

        if (isExempt(driver, currentTick) || !plugin.isCheckEnabled("boat-fly")) {
            resetBoatState(uuid);
            return;
        }
        if (currentTick < velocityGraceUntilTick.getOrDefault(uuid, 0)) {
            resetBoatState(uuid);
            return;
        }

        Location to = e.getTo();
        Location from = e.getFrom();
        boolean supported = boat.isInWater()
                || hasCollisionSupport(to, boat.getBoundingBox())
                || hasCollisionSupport(from, boat.getBoundingBox());

        if (supported) {
            resetBoatState(uuid);
            decayBuffer(boatFlyBuffer, uuid, plugin.getConfig().getInt("checks.boat-fly.buffer-decay", 1));
            return;
        }

        int startTick = boatAirStartTick.computeIfAbsent(uuid, k -> currentTick);
        int airTicks = currentTick - startTick;

        int lastChecked = boatLastCheckTick.getOrDefault(uuid, -1);
        if (lastChecked == currentTick) return;

        double prevTickY = boatLastCheckY.getOrDefault(uuid, from.getY());
        double tickDy = to.getY() - prevTickY;
        boatLastCheckTick.put(uuid, currentTick);
        boatLastCheckY.put(uuid, to.getY());

        int minAirTicks = plugin.getConfig().getInt("checks.boat-fly.min-air-ticks", 18);
        double minRiseDy = plugin.getConfig().getDouble("checks.boat-fly.min-rise-dy", 0.02);
        int bufMax = plugin.getConfig().getInt("checks.boat-fly.buffer-threshold", 6);

        if (airTicks > minAirTicks && tickDy >= minRiseDy) {
            bumpBufferAndMaybeFlag(
                    driver, boatFlyBuffer, "boat-fly", "BoatFly",
                    String.format(Locale.US, "Havada tekne (%d tick, dy: %.2f)", airTicks, tickDy),
                    String.format(Locale.US, ">%d tick & dy>=%.2f", minAirTicks, minRiseDy),
                    bufMax
            );
        } else if (tickDy < -0.05) {
            decayBuffer(boatFlyBuffer, uuid, plugin.getConfig().getInt("checks.boat-fly.buffer-decay", 1));
        }
    }

    // ==================== DESTEK & YUZEY KONTROLLERI ====================

    private boolean hasCollisionSupport(Location loc, BoundingBox entityBox) {
        if (loc.getWorld() == null) return true;

        BoundingBox footBox = new BoundingBox(
                entityBox.getMinX() - 0.3,
                loc.getY() - 0.25,
                entityBox.getMinZ() - 0.3,
                entityBox.getMaxX() + 0.3,
                loc.getY() + 0.15,
                entityBox.getMaxZ() + 0.3
        );
        BoundingBox bodyBox = new BoundingBox(
                entityBox.getMinX() - 0.25,
                loc.getY() - 0.25,
                entityBox.getMinZ() - 0.25,
                entityBox.getMaxX() + 0.25,
                entityBox.getMaxY() + 0.15,
                entityBox.getMaxZ() + 0.25
        );

        int minX = (int) Math.floor(footBox.getMinX());
        int maxX = (int) Math.floor(footBox.getMaxX());
        int minZ = (int) Math.floor(footBox.getMinZ());
        int maxZ = (int) Math.floor(footBox.getMaxZ());
        int minY = (int) Math.floor(loc.getY() - 1.0); // cit / duvar ustu icin -1.0
        int maxBodyY = (int) Math.floor(bodyBox.getMaxY());

        for (int bx = minX; bx <= maxX; bx++) {
            for (int bz = minZ; bz <= maxZ; bz++) {
                for (int by = minY; by <= maxBodyY; by++) {
                    Block b = loc.getWorld().getBlockAt(bx, by, bz);
                    Material type = b.getType();
                    if (type.isAir()) continue;

                    // Tirmanilabilir bloklar (cave/weeping/twisting vines, ladder, scaffolding vb.) ve ozel destekler
                    if (b.isLiquid()
                            || Tag.CLIMBABLE.isTagged(type)
                            || type == Material.COBWEB
                            || type == Material.HONEY_BLOCK
                            || type == Material.POWDER_SNOW
                            || type == Material.BUBBLE_COLUMN
                            || type == Material.SWEET_BERRY_BUSH) {
                        return true;
                    }

                    if (by <= (int) Math.floor(loc.getY() + 0.25)) {
                        Collection<BoundingBox> shapes = b.getCollisionShape().getBoundingBoxes();
                        for (BoundingBox localBox : shapes) {
                            BoundingBox worldBox = localBox.clone().shift(bx, by, bz);
                            if (worldBox.overlaps(footBox)) {
                                return true;
                            }
                        }
                    }
                }
            }
        }
        return false;
    }

    private boolean isNearBounceBlock(Location loc) {
        if (loc.getWorld() == null) return false;
        int bx = loc.getBlockX();
        int bz = loc.getBlockZ();
        int by = loc.getBlockY();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = -1; dy <= 0; dy++) {
                    Material type = loc.getWorld().getBlockAt(bx + dx, by + dy, bz + dz).getType();
                    if (type == Material.SLIME_BLOCK
                            || Tag.BEDS.isTagged(type)
                            || type == Material.PISTON_HEAD
                            || type == Material.MOVING_PISTON) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean isOnSlipperySurface(Location loc) {
        if (loc.getWorld() == null) return false;
        Material type = loc.clone().add(0, -0.3, 0).getBlock().getType();
        return Tag.ICE.isTagged(type) || type == Material.SLIME_BLOCK;
    }

    // ==================== TEMIZLIK ====================

    private void resetAirState(UUID uuid) {
        airStartTick.remove(uuid);
        lastFlyCheckTick.remove(uuid);
        lastFlyCheckY.remove(uuid);
    }

    private void resetBoatState(UUID uuid) {
        boatAirStartTick.remove(uuid);
        boatLastCheckTick.remove(uuid);
        boatLastCheckY.remove(uuid);
    }

    public void clearPlayer(UUID uuid) {
        exemptUntilTick.remove(uuid);
        velocityGraceUntilTick.remove(uuid);
        lookHistory.remove(uuid);
        targetBoxHistory.remove(uuid);
        lastTotemPopTick.remove(uuid);
        awaitingTotemRefill.remove(uuid);
        currentPopFSpamExempt.remove(uuid);
        totemPopWindow.remove(uuid);
        recentSwapTicks.remove(uuid);
        autoTotemBuffer.remove(uuid);
        autoTotemInvWalkBuffer.remove(uuid);
        lastMoveTick.remove(uuid);
        consecutiveMoveTicks.remove(uuid);
        resetAirState(uuid);
        flyBuffer.remove(uuid);
        resetBoatState(uuid);
        boatFlyBuffer.remove(uuid);
        anchorChargeTrackers.remove(uuid);
        anchorDetonateTrackers.remove(uuid);
        crystalMacroTrackers.remove(uuid);
        anchorAuraBuffer.remove(uuid);
        anchorMacroBuffer.remove(uuid);
        crystalMacroBuffer.remove(uuid);
        crystalReachBuffer.remove(uuid);
        crystalRayBuffer.remove(uuid);
        reachBuffer.remove(uuid);
        angleBuffer.remove(uuid);
        multiTargetBuffer.remove(uuid);
        lastAttackTarget.remove(uuid);
        lastAttackTick.remove(uuid);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        clearPlayer(e.getPlayer().getUniqueId());
    }
}
