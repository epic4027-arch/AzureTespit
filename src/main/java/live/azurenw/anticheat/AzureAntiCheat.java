package live.azurenw.anticheat;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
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
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class AzureAntiCheat extends JavaPlugin implements Listener {

    public static final int MAX_FLAGS = 10;

    private final LegacyComponentSerializer legacy = LegacyComponentSerializer.legacyAmpersand();
    private final Map<UUID, Map<String, Integer>> violations = new ConcurrentHashMap<>();
    private final Map<UUID, Location> frozenCheaters = new ConcurrentHashMap<>();
    private final Map<UUID, BukkitTask> titleTasks = new ConcurrentHashMap<>();
    private final Set<UUID> bypassDisabledOverride = ConcurrentHashMap.newKeySet();
    private final Set<UUID> manualBypassPlayers = ConcurrentHashMap.newKeySet();
    private TomatoCeremony ceremony;

    @Override
    public void onEnable() {
        this.ceremony = new TomatoCeremony(this);
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getPluginManager().registerEvents(new CombatAndMoveChecks(this), this);

        if (getCommand("tespit") != null) {
            getCommand("tespit").setExecutor(this::onTespitCommand);
            getCommand("tespit").setTabCompleter((s, c, a, args) -> {
                if (args.length == 1) return List.of("bypass", "test", "bilgi", "temizle");
                if (args.length == 2) return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
                return List.of();
            });
        }

        Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (var map : violations.values()) {
                map.replaceAll((k, v) -> Math.max(0, v - 1));
                map.entrySet().removeIf(entry -> entry.getValue() <= 0);
            }
        }, 400L, 400L);
    }

    @Override
    public void onDisable() {
        titleTasks.values().forEach(BukkitTask::cancel);
        titleTasks.clear();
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

    public boolean isStaff(Player player) {
        return player.isOp()
                || player.hasPermission("azurenw.admin")
                || player.hasPermission("azurenw.bypass")
                || player.hasPermission("group.kurucu")
                || player.hasPermission("group.admin")
                || player.hasPermission("group.yetkili")
                || player.hasPermission("group.moderator")
                || player.hasPermission("group.mod")
                || player.hasPermission("group.rehber");
    }

    public boolean hasBypass(Player player) {
        UUID uuid = player.getUniqueId();
        if (bypassDisabledOverride.contains(uuid)) {
            return false;
        }
        if (manualBypassPlayers.contains(uuid)) {
            return true;
        }
        if (player.hasPermission("azurenw.bypass")) {
            return true;
        }
        return player.isOp();
    }

    public void flag(Player player, String check, String detail) {
        UUID uuid = player.getUniqueId();
        if (isPunished(uuid) || hasBypass(player)) return;

        Map<String, Integer> playerVls = violations.computeIfAbsent(uuid, k -> new ConcurrentHashMap<>());
        int vl = playerVls.getOrDefault(check, 0) + 1;
        playerVls.put(check, vl);

        Component alert = legacy.deserialize(
                "&b&lᴀᴢᴜʀᴇɴᴡ &8» &e" + player.getName() + " &7başarısız oldu: &c" + check
                        + " &8(&e" + vl + "/" + MAX_FLAGS + "&8) &7[" + detail + "]"
        );
        Bukkit.getConsoleSender().sendMessage(alert);
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (isStaff(staff)) {
                staff.sendMessage(alert);
            }
        }

        if (vl >= MAX_FLAGS) {
            playerVls.clear();
            startPunishment(player, check, false);
        }
                                                     }
        private void notifyStaffUrgent(Player target, String reason) {
        Component line = legacy.deserialize("&8&m----------------------------------------------");
        Component header = legacy.deserialize("&c&l⚠ ʜɪʟᴇ ᴛᴇꜱᴘɪᴛ ᴇᴅɪʟᴅɪ! &8» &e&l" + target.getName() + " &7hile yüzünden flaglandı!");
        Component detail = legacy.deserialize("&7Tespit Edilen Hile: &c" + reason + " &8| &7Durum: &eDonduruldu");

        Component tpButton = legacy.deserialize(" &a&l[TIKLA VE TP AT]")
                .clickEvent(ClickEvent.runCommand("/tp " + target.getName()))
                .hoverEvent(HoverEvent.showText(legacy.deserialize("&e" + target.getName() + " &7yanına ışınlanmak için tıkla!")));

        Component actionLine = legacy.deserialize("&e&l» &fEn yakın sürede oyuncuya &bTP &fatın!").append(tpButton);

        Bukkit.getConsoleSender().sendMessage(header);
        Bukkit.getConsoleSender().sendMessage(detail);

        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (isStaff(staff)) {
                staff.sendMessage(line);
                staff.sendMessage(header);
                staff.sendMessage(detail);
                staff.sendMessage(actionLine);
                staff.sendMessage(line);
                staff.playSound(staff.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 1.2f, 1.35f);
            }
        }
    }

    public void startPunishment(Player target, String reason, boolean isTest) {
        UUID uuid = target.getUniqueId();
        if (isPunished(uuid)) return;

        Location freezeLoc = target.getLocation().clone();
        frozenCheaters.put(uuid, freezeLoc);
        target.setGravity(false);
        target.setVelocity(new Vector(0, 0, 0));

        String subTitle = isTest
                ? "&eSebep: &f" + reason + " &8| &7Test önizlemesi aktif!"
                : "&eSebep: &f" + reason + " &8| &7Yetkili /yasakla bekleniyor...";

        Title title = Title.title(
                legacy.deserialize("&c&lʜɪʟᴇ ᴛᴇꜱᴘɪᴛ ᴇᴅɪʟᴅɪ!"),
                legacy.deserialize(subTitle),
                Title.Times.times(Duration.ofMillis(150), Duration.ofSeconds(4), Duration.ofMillis(200))
        );
        target.showTitle(title);

        if (isTest) {
            Bukkit.broadcast(legacy.deserialize(
                    "&b&lᴀᴢᴜʀᴇɴᴡ &8» &e" + target.getName() + " &7üzerinde hile tespit animasyonu test ediliyor!"
            ));
            ceremony.play(target, freezeLoc, false, () -> {
                frozenCheaters.remove(uuid);
                if (target.isOnline()) {
                    target.setGravity(true);
                    target.sendMessage(legacy.deserialize("&a&lᴀᴢᴜʀᴇɴᴡ &8» &7Hile tespit testi tamamlandı."));
                }
            });
        } else {
            notifyStaffUrgent(target, reason);
            Bukkit.broadcast(legacy.deserialize(
                    "&c&lᴀᴢᴜʀᴇɴᴡ &8» &e" + target.getName() + " &c" + reason
                            + " &7kullandığı için yakalandı! &8(&7Yetkili bekleniyor...&8)"
            ));

            AtomicInteger cycles = new AtomicInteger(0);
            BukkitTask task = Bukkit.getScheduler().runTaskTimer(this, () -> {
                if (!target.isOnline() || !isPunished(uuid)) {
                    BukkitTask t = titleTasks.remove(uuid);
                    if (t != null) t.cancel();
                    return;
                }
                target.showTitle(title);

                if (cycles.incrementAndGet() % 5 == 0) {
                    Component reminder = legacy.deserialize(
                            "&c&l⚠ HATIRLATMA &8» &e" + target.getName() + " &7(&c" + reason + "&7) hala bekliyor! En yakın sürede &bTP &fatın!"
                    ).append(legacy.deserialize(" &a&l[TP AT]")
                            .clickEvent(ClickEvent.runCommand("/tp " + target.getName())));

                    for (Player staff : Bukkit.getOnlinePlayers()) {
                        if (isStaff(staff)) {
                            staff.sendMessage(reminder);
                        }
                    }
                }
            }, 60L, 60L);
            titleTasks.put(uuid, task);

            ceremony.play(target, freezeLoc, true, null);
        }
    }

    public void releaseForBan(UUID uuid) {
        if (frozenCheaters.remove(uuid) != null) {
            BukkitTask t = titleTasks.remove(uuid);
            if (t != null) t.cancel();
            ceremony.stopForPlayer(uuid);

            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline()) {
                p.clearTitle();
                p.setGravity(true);
            }
        }
    }

    private void checkBanCommandAndRelease(String rawCommand) {
        String clean = rawCommand.startsWith("/") ? rawCommand.substring(1).trim() : rawCommand.trim();
        String[] parts = clean.split("\\s+");
        if (parts.length < 2) return;

        String cmd = parts[0].toLowerCase(Locale.ROOT);
        if (cmd.contains(":")) {
            cmd = cmd.substring(cmd.indexOf(':') + 1);
        }
        if (cmd.equals("yasakla") || cmd.equals("ban")) {
            Player target = Bukkit.getPlayerExact(parts[1]);
            if (target != null && isPunished(target.getUniqueId())) {
                releaseForBan(target.getUniqueId());
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBanCommandPlayer(PlayerCommandPreprocessEvent e) {
        checkBanCommandAndRelease(e.getMessage());
        Player p = e.getPlayer();
        if (isPunished(p.getUniqueId())) {
            String raw = e.getMessage().toLowerCase(Locale.ROOT).trim();
            boolean isAdminEscape = isStaff(p)
                    && (raw.startsWith("/tespit") || raw.startsWith("/ac") || raw.startsWith("/anticheat")
                    || raw.startsWith("/yasakla") || raw.startsWith("/ban"));
            if (!isAdminEscape) {
                e.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBanCommandConsole(ServerCommandEvent e) {
        checkBanCommandAndRelease(e.getCommand());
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
    public void onFrozenDrop(PlayerDropItemEvent e) {
        if (isPunished(e.getPlayer().getUniqueId())) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID uuid = e.getPlayer().getUniqueId();
        violations.remove(uuid);
        if (isPunished(uuid)) {
            releaseForBan(uuid);
            Bukkit.broadcast(legacy.deserialize("&c&lᴀᴢᴜʀᴇɴᴡ &8» &e" + e.getPlayer().getName() + " &7hile tespitinde oyundan kaçtığı için yasaklandı!"));
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "ban " + e.getPlayer().getName() + " Hile Tespiti (Oyundan Çıkış)");
        }
    }

    private boolean onTespitCommand(CommandSender sender, Command command, String label, String[] args) {
        if (sender instanceof Player p && !isStaff(p)) {
            sender.sendMessage(legacy.deserialize("&c&lᴀᴢᴜʀᴇɴᴡ &8» &7Bu komut için yetkin yok."));
            return true;
        }

        if (args.length == 0) {
            sender.sendMessage(legacy.deserialize("&eKullanım: &f/tespit <bypass|test|bilgi|temizle> [oyuncu]"));
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("bypass")) {
            Player target = args.length >= 2 ? Bukkit.getPlayer(args[1]) : (sender instanceof Player p ? p : null);
            if (target == null) {
                sender.sendMessage(legacy.deserialize("&cOyuncu bulunamadı!"));
                return true;
            }
            UUID tUuid = target.getUniqueId();
            boolean currentlyBypassed = hasBypass(target);

            if (currentlyBypassed) {
                manualBypassPlayers.remove(tUuid);
                bypassDisabledOverride.add(tUuid);
                if (Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "lp user " + target.getName() + " permission unset azurenw.bypass");
                }
                sender.sendMessage(legacy.deserialize("&c&lᴀᴢᴜʀᴇɴᴡ &8» &e" + target.getName() + " &7için Anti-Cheat bypass &cKAPATILDI&7! Artık flaglanabilir."));
            } else {
                bypassDisabledOverride.remove(tUuid);
                manualBypassPlayers.add(tUuid);
                if (Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "lp user " + target.getName() + " permission set azurenw.bypass true");
                }
                sender.sendMessage(legacy.deserialize("&a&lᴀᴢᴜʀᴇɴᴡ &8» &e" + target.getName() + " &7için Anti-Cheat bypass &aAÇILDI&7!"));
            }
            return true;
        }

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

        if (sub.equals("temizle")) {
            Player target = args.length >= 2 ? Bukkit.getPlayer(args[1]) : (sender instanceof Player p ? p : null);
            if (target != null) {
                violations.remove(target.getUniqueId());
                if (isPunished(target.getUniqueId())) {
                    releaseForBan(target.getUniqueId());
                    sender.sendMessage(legacy.deserialize("&a&lᴀᴢᴜʀᴇɴᴡ &8» &e" + target.getName() + " &7dondurulması kaldırıldı ve uyarıları sıfırlandı."));
                } else {
                    sender.sendMessage(legacy.deserialize("&a&lᴀᴢᴜʀᴇɴᴡ &8» &e" + target.getName() + " &7uyarıları sıfırlandı."));
                }
            } else {
                sender.sendMessage(legacy.deserialize("&cOyuncu bulunamadı!"));
            }
            return true;
        }

        sender.sendMessage(legacy.deserialize("&eKullanım: &f/tespit <bypass|test|bilgi|temizle> [oyuncu]"));
        return true;
    }
                                              }
                                      
