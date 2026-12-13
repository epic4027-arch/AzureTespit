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

    private final Map<UUID, Long> lastTotemPop = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> awaitingTotemRefill = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastTotemFlagTime = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastMoveTime = new ConcurrentHashMap<>();
    private final Map<UUID, Double> lastMoveDist = new ConcurrentHashMap<>();

    private final Map<UUID, Long> lastCrystalPlace = new ConcurrentHashMap<>();
    private final Map<UUID, Long> prevCrystalInterval = new ConcurrentHashMap<>();

    private final Map<UUID, Long> lastAnchorPlace = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastAnchorCharge = new ConcurrentHashMap<>();
    private final Map<UUID, Long> prevAnchorInterval = new ConcurrentHashMap<>();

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

        // Her 1 tick'te (50ms) offhand slotunu kontrol et; hilelerin paket bazli totem yenilemesini aninda yakalar
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long now = System.currentTimeMillis();
            for (Player p : Bukkit.getOnlinePlayers()) {
                UUID uuid = p.getUniqueId();
                if (!awaitingTotemRefill.getOrDefault(uuid, false)) continue;

                long popTime = lastTotemPop.getOrDefault(uuid, 0L);
                long elapsed = now - popTime;

                if (elapsed > 2000L) {
                    awaitingTotemRefill.put(uuid, false);
                    continue;
                }

                ItemStack offhand = p.getInventory().getItemInOffHand();
                if (offhand.getType() == Material.TOTEM_OF_UNDYING) {
                    awaitingTotemRefill.put(uuid, false);
                    if (elapsed <= 265L && (now - lastTotemFlagTime.getOrDefault(uuid, 0L)) > 400L) {
                        lastTotemFlagTime.put(uuid, now);
                        plugin.flag(p, "AutoTotem", elapsed + "ms otomatik yenileme");
                    }
                }
            }
        }, 1L, 1L);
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
            long now = System.currentTimeMillis();
            long sincePop = now - lastTotemPop.getOrDefault(uuid, 0L);
            if (sincePop >= 0 && sincePop <= 230L && (now - lastTotemFlagTime.getOrDefault(uuid, 0L)) > 400L) {
                lastTotemFlagTime.put(uuid, now);
                plugin.flag(p, "AutoTotem", sincePop + "ms hizli el degisimi");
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

        if (!involvedTotem && e.getClick() == ClickType.SWAP_OFFHAND && e.getHotbarButton() >= 0) {
            ItemStack hotbarItem = p.getInventory().getItem(e.getHotbarButton());
            involvedTotem = hotbarItem != null && hotbarItem.getType() == Material.TOTEM_OF_UNDYING;
        }
        if (!involvedTotem) return;

        long now = System.currentTimeMillis();
        long sincePop = now - lastTotemPop.getOrDefault(uuid, 0L);

        // Hareket halindeyken envanterden totem cekme
        long sinceMove = now - lastMoveTime.getOrDefault(uuid, 0L);
        double moveDist = lastMoveDist.getOrDefault(uuid, 0.0);
        if (sinceMove < 70L && moveDist > 0.12 && p.isOnGround() && (now - lastVelocityGrace.getOrDefault(uuid, 0L)) > 1200L) {
            if ((now - lastTotemFlagTime.getOrDefault(uuid, 0L)) > 400L) {
                lastTotemFlagTime.put(uuid, now);
                plugin.flag(p, "AutoTotem", "Yururken envanter totemi");
            }
            return;
        }

        if (e.getSlot() == 40 || e.getClick() == ClickType.SWAP_OFFHAND || e.getClick() == ClickType.QUICK_MOVE) {
            awaitingTotemRefill.put(uuid, false);
            if (sincePop >= 0 && sincePop <= 265L && (now - lastTotemFlagTime.getOrDefault(uuid, 0L)) > 400L) {
                lastTotemFlagTime.put(uuid, now);
                plugin.flag(p, "AutoTotem", sincePop + "ms envanter makrosu");
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAnchorPlace(BlockPlaceEvent e) {
        if (e.getBlockPlaced().getType() == Material.RESPAWN_ANCHOR) {
            lastAnchorPlace.put(e.getPlayer().getUniqueId(), System.currentTimeMillis());
        }
                                            }
    
