package live.azurenw.anticheat;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class AzureAntiCheat extends JavaPlugin implements Listener {

    private final LegacyComponentSerializer legacy = LegacyComponentSerializer.legacyAmpersand();
    private final Map<UUID, Map<String, Integer>> violations = new ConcurrentHashMap<>();
    private final Map<UUID, Location> frozenCheaters = new ConcurrentHashMap<>();
    private TomatoCeremony ceremony;

    @Override
    public void onEnable() {
        this.ceremony = new TomatoCeremony(this);
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getPluginManager().registerEvents(new CombatAndMoveChecks(this), this);

        if (getCommand("tespit") != null) {
            getCommand("tespit").setExecutor(this::onTespitCommand);
            getCommand("tespit").setTabCompleter((s, c, a, args) -> {
                if (args.length == 1) return List.of("test", "bilgi", "temizle");
                if (args.length == 2) return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
                return List.of();
            });
        }

        Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (var map : violations.values()) {
                map.replaceAll((k, v) -> Math.max(0, v - 1));
            }
        }, 900L, 900L);
    }

    @Override
    public void onDisable() {
        if (ceremony != null) {
            ceremony.cleanupAll();
        }
    }

    public LegacyComponentSerializer getLegacy() {
        return legacy;
    }

    public boolean isPunished(UUID uuid) {
        return frozenCheaters.containsKey(uuid);
    }

    public void flag(Player player, String check, String detail) {
        UUID uuid = player.getUniqueId();
        if (isPunished(uuid)) return;

        Map<String, Integer> playerVls = violations.computeIfAbsent(uuid, k -> new ConcurrentHashMap<>());
        int vl = playerVls.getOrDefault(check, 0) + 1;
        playerVls.put(check, vl);

        Component alert = legacy.deserialize(
                "&b&lᴀᴢᴜʀᴇɴᴡ &8» &e" + player.getName() + " &7başarısız oldu: &c" + check
                        + " &8(&e" + vl + "/3&8) &7[" + detail + "]"
        );
        Bukkit.getConsoleSender().sendMessage(alert);
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (staff.hasPermission("azurenw.admin") || staff.isOp()) {
                staff.sendMessage(alert);
            }
        }

        if (vl >= 3) {
            playerVls.clear();
            startPunishment(player, check, false);
        }
    }

    public void startPunishment(Player target, String reason, boolean isTest) {
        UUID uuid = target.getUniqueId();
        if (isPunished(uuid)) return;

        Location freezeLoc = target.getLocation().clone();
        frozenCheaters.put(uuid, freezeLoc);
        target.setGravity(false);
        target.setVelocity(new Vector(0, 0, 0));

        target.showTitle(Title.title(
                legacy.deserialize("&c&lʜɪʟᴇ ᴛᴇꜱᴘɪᴛ ᴇᴅɪʟᴅɪ!"),
                legacy.deserialize("&eSebep: &f" + reason + " &8| &7Sunucu halkı domates fırlatıyor!"),
                Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(10), Duration.ofMillis(400))
        ));

        Bukkit.broadcast(legacy.deserialize(
                "&c&lᴀᴢᴜʀᴇɴᴡ &8» &e" + target.getName() + " &c" + reason
                        + " &7kullandığı için yakalandı! Oyuncular domates yağmuruna tutuyor!"
        ));

        ceremony.play(target, freezeLoc, () -> {
            frozenCheaters.remove(uuid);
            if (!target.isOnline()) return;
            target.setGravity(true);

            if (isTest) {
                target.sendMessage(legacy.deserialize("&a&lᴀᴢᴜʀᴇɴᴡ &8» &7Hile tespit testi tamamlandı (Test olduğu için ban atılmadı)."));
            } else {
                Bukkit.broadcast(legacy.deserialize("&c&lᴀᴢᴜʀᴇɴᴡ &8» &e" + target.getName() + " &7hile sebebiyle sunucudan yasaklandı!"));
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "ban " + target.getName() + " Hile Tespiti (" + reason + ")");
                target.kick(legacy.deserialize("&c&lᴀᴢᴜʀᴇɴᴡ &8- &4&lHİLE TESPİT EDİLDİ\n\n&7Hile: &e" + reason));
            }
        });
              }
      @EventHandler(priority = EventPriority.HIGHEST)
    public void onFrozenMove(PlayerMoveEvent e) {
        if (isPunished(e.getPlayer().getUniqueId()) && e.hasChangedPosition()) {
            e.setTo(frozenCheaters.get(e.getPlayer().getUniqueId()));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onFrozenDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && isPunished(p.getUniqueId())) {
            e.setCancelled(true);
        }
        if (e instanceof EntityDamageByEntityEvent byEnt && byEnt.getDamager() instanceof Player attacker && isPunished(attacker.getUniqueId())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onFrozenCommand(PlayerCommandPreprocessEvent e) {
        if (isPunished(e.getPlayer().getUniqueId())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onFrozenDrop(PlayerDropItemEvent e) {
        if (isPunished(e.getPlayer().getUniqueId())) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID uuid = e.getPlayer().getUniqueId();
        violations.remove(uuid);
        if (frozenCheaters.remove(uuid) != null) {
            Bukkit.broadcast(legacy.deserialize("&c&lᴀᴢᴜʀᴇɴᴡ &8» &e" + e.getPlayer().getName() + " &7hile tespitinde oyundan kaçtığı için yasaklandı!"));
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "ban " + e.getPlayer().getName() + " Hile Tespiti (Oyundan Çıkış)");
        }
    }

    private boolean onTespitCommand(org.bukkit.command.CommandSender sender, org.bukkit.command.Command command, String label, String[] args) {
        if (!sender.hasPermission("azurenw.admin") && !sender.isOp()) {
            sender.sendMessage(legacy.deserialize("&c&lᴀᴢᴜʀᴇɴᴡ &8» &7Bu komut için yetkin yok."));
            return true;
        }

        if (args.length == 0) {
            sender.sendMessage(legacy.deserialize("&eKullanım: &f/tespit <test|bilgi|temizle> [oyuncu]"));
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("test")) {
            Player target = args.length >= 2 ? Bukkit.getPlayer(args[1]) : (sender instanceof Player p ? p : null);
            if (target == null) {
                sender.sendMessage(legacy.deserialize("&cOyuncu bulunamadı!"));
                return true;
            }
            startPunishment(target, "AnchorMacro (Test)", true);
            return true;
        }

        if (sub.equals("bilgi") && args.length >= 2) {
            Player target = Bukkit.getPlayer(args[1]);
            if (target == null) {
                sender.sendMessage(legacy.deserialize("&cOyuncu çevrimiçi değil!"));
                return true;
            }
            var map = violations.getOrDefault(target.getUniqueId(), Map.of());
            sender.sendMessage(legacy.deserialize("&b&lᴀᴢᴜʀᴇɴᴡ &8» &e" + target.getName() + " &7Flag Durumu: &f" + (map.isEmpty() ? "Temiz" : map)));
            return true;
        }

        if (sub.equals("temizle") && args.length >= 2) {
            Player target = Bukkit.getPlayer(args[1]);
            if (target != null) {
                violations.remove(target.getUniqueId());
                sender.sendMessage(legacy.deserialize("&a&lᴀᴢᴜʀᴇɴᴡ &8» &e" + target.getName() + " &7uyarıları sıfırlandı."));
            }
            return true;
        }

        sender.sendMessage(legacy.deserialize("&eKullanım: &f/tespit <test|bilgi|temizle> [oyuncu]"));
        return true;
    }
}
