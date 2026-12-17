package live.azurenw.anticheat;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class TomatoCeremony {

    private final AzureAntiCheat plugin;
    private final Set<Entity> activeEntities = ConcurrentHashMap.newKeySet();
    private final Map<UUID, BukkitTask> activeTasks = new ConcurrentHashMap<>();
    private final Map<UUID, List<CloneNpc>> activeClones = new ConcurrentHashMap<>();
    private final Map<UUID, Set<BukkitTask>> activeTomatoTasks = new ConcurrentHashMap<>();
    private final Map<UUID, Set<Entity>> activePlayerEntities = new ConcurrentHashMap<>();

    private record CloneNpc(Location baseLoc, Vector rightVec, Vector fwdVec, Mannequin npc, TextDisplay tag) {}

    public TomatoCeremony(AzureAntiCheat plugin) {
        this.plugin = plugin;
    }

    public void cleanupAll() {
        activeTasks.values().forEach(BukkitTask::cancel);
        activeTasks.clear();
        activeTomatoTasks.values().forEach(s -> s.forEach(BukkitTask::cancel));
        activeTomatoTasks.clear();
        activeClones.clear();
        activePlayerEntities.clear();
        for (Entity e : activeEntities) {
            if (e != null && e.isValid()) {
                e.remove();
            }
        }
        activeEntities.clear();
    }

    public void stopForPlayer(UUID targetUuid) {
        BukkitTask mainTask = activeTasks.remove(targetUuid);
        if (mainTask != null) {
            mainTask.cancel();
        }

        Set<BukkitTask> tomatoTasks = activeTomatoTasks.remove(targetUuid);
        if (tomatoTasks != null) {
            for (BukkitTask t : tomatoTasks) {
                if (t != null) {
                    t.cancel();
                }
            }
        }

        activeClones.remove(targetUuid);
        Set<Entity> entities = activePlayerEntities.remove(targetUuid);
        if (entities != null) {
            for (Entity e : entities) {
                if (e != null) {
                    activeEntities.remove(e);
                    if (e.isValid()) {
                        e.remove();
                    }
                }
            }
        }
    }

    private <T extends Entity> T track(UUID targetUuid, T entity) {
        activeEntities.add(entity);
        activePlayerEntities.computeIfAbsent(targetUuid, k -> ConcurrentHashMap.newKeySet()).add(entity);
        return entity;
    }

    private void untrack(UUID targetUuid, Entity entity) {
        if (entity == null) return;
        activeEntities.remove(entity);
        Set<Entity> set = activePlayerEntities.get(targetUuid);
        if (set != null) {
            set.remove(entity);
        }
        if (entity.isValid()) {
            entity.remove();
        }
    }

    private List<Player> pickThreeRandomPlayers(Player target) {
        List<Player> pool = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.getUniqueId().equals(target.getUniqueId())) {
                pool.add(p);
            }
        }
        Collections.shuffle(pool);
        if (pool.isEmpty()) {
            pool.add(target);
        }
        List<Player> chosen = new ArrayList<>(3);
        for (int i = 0; i < 3; i++) {
            chosen.add(pool.get(i % pool.size()));
        }
        return chosen;
    }

    private CloneNpc spawnClone(UUID targetUuid, Location loc, Location targetLoc, Player donor) {
        World w = loc.getWorld();
        double dx = targetLoc.getX() - loc.getX();
        double dz = targetLoc.getZ() - loc.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));

        Vector fwd = new Vector(dx, 0, dz).normalize();
        Vector right = new Vector(-fwd.getZ(), 0, fwd.getX()).normalize();

        Location spawnLoc = loc.clone();
        spawnLoc.setYaw(yaw);
        spawnLoc.setPitch(-8f);

        Mannequin npc = track(targetUuid, w.spawn(spawnLoc, Mannequin.class, m -> {
            m.setProfile(ResolvableProfile.resolvableProfile(donor.getPlayerProfile()));
            m.setGravity(false);
            m.setSilent(true);
            m.setInvulnerable(true);
            m.setImmovable(true);
            m.setCustomNameVisible(false);
            m.setRotation(yaw, -8f);
        }));

        TextDisplay tag = track(targetUuid, w.spawn(loc.clone().add(0, 2.15, 0), TextDisplay.class, td -> {
            td.setBillboard(Display.Billboard.CENTER);
            td.setSeeThrough(true);
            td.setBrightness(new Display.Brightness(15, 15));
            td.text(plugin.getLegacy().deserialize("&e&l" + donor.getName() + " &c🍅"));
        }));

        return new CloneNpc(loc, right, fwd, npc, tag);
    }

    private void launchSmoothTomato(UUID targetUuid, CloneNpc cf, Player target, Location targetLoc) {
        World w = targetLoc.getWorld();
        if (w == null) return;

        if (cf.npc().isValid()) {
            cf.npc().swingMainHand();
        }

        Location start = cf.baseLoc().clone()
                .add(cf.rightVec().clone().multiply(0.32))
                .add(cf.fwdVec().clone().multiply(0.45))
                .add(0, 1.45, 0);
        Location end = targetLoc.clone().add(0, 1.35, 0);

        w.playSound(start, Sound.ENTITY_SNOWBALL_THROW, 1.0f, 0.85f);
        ItemDisplay tomato = track(targetUuid, w.spawn(start, ItemDisplay.class, id -> {
            id.setItemStack(new ItemStack(Material.APPLE));
            id.setBillboard(Display.Billboard.CENTER);
            id.setBrightness(new Display.Brightness(15, 15));
            id.setInterpolationDelay(0);
            id.setInterpolationDuration(2);
            id.setTransformation(new Transformation(
                    new Vector3f(),
                    new AxisAngle4f(),
                    new Vector3f(0.55f, 0.55f, 0.55f),
                    new AxisAngle4f()
            ));
        }));

        Particle.DustOptions redTrail = new Particle.DustOptions(Color.fromRGB(0xDC2626), 1.35f);
        Set<BukkitTask> taskSet = activeTomatoTasks.computeIfAbsent(targetUuid, k -> ConcurrentHashMap.newKeySet());
        final BukkitTask[] taskRef = new BukkitTask[1];

        BukkitRunnable runnable = new BukkitRunnable() {
            int step = 0;

            @Override
            public void run() {
                if (!tomato.isValid() || !target.isOnline() || !plugin.isPunished(targetUuid)) {
                    untrack(targetUuid, tomato);
                    if (taskRef[0] != null) taskSet.remove(taskRef[0]);
                    cancel();
                    return;
                }
                step++;
                double t = Math.min(1.0, step / 6.0);
                double arcY = Math.sin(t * Math.PI) * 0.42;
                Location cur = start.clone().add(end.toVector().subtract(start.toVector()).multiply(t)).add(0, arcY, 0);

                tomato.setInterpolationDelay(0);
                tomato.setInterpolationDuration(2);
                tomato.teleport(cur);
                w.spawnParticle(Particle.DUST, cur, 2, 0.04, 0.04, 0.04, 0, redTrail);

                if (step >= 6) {
                    w.spawnParticle(Particle.DUST, end, 24, 0.35, 0.4, 0.35, 0,
                            new Particle.DustOptions(Color.fromRGB(0xB91C1C), 1.75f));
                    w.spawnParticle(Particle.ITEM, end, 14, 0.25, 0.35, 0.25, 0.08,
                            new ItemStack(Material.RED_DYE));
                    w.playSound(end, Sound.ENTITY_SLIME_SQUISH, 1.15f, 1.1f);
                    target.sendHurtAnimation(0f);

                    untrack(targetUuid, tomato);
                    if (taskRef[0] != null) taskSet.remove(taskRef[0]);
                    cancel();
                }
            }
        };
        BukkitTask scheduled = runnable.runTaskTimer(plugin, 0L, 1L);
        taskRef[0] = scheduled;
        if (!scheduled.isCancelled()) {
            taskSet.add(scheduled);
        }
    }

    public void play(Player target, Location freezeLoc, Runnable onFinish) {
        play(target, freezeLoc, false, onFinish);
    }

    public void play(Player target, Location freezeLoc, boolean infinite, Runnable onFinish) {
        UUID uuid = target.getUniqueId();
        stopForPlayer(uuid);

        List<Player> donors = pickThreeRandomPlayers(target);
        List<CloneNpc> clones = new ArrayList<>(3);
        double baseAngle = Math.toRadians(freezeLoc.getYaw());

        for (int i = 0; i < 3; i++) {
            double ang = baseAngle + Math.toRadians(i * 120.0);
            Location cLoc = freezeLoc.clone().add(Math.cos(ang) * 3.1, 0, Math.sin(ang) * 3.1);
            cLoc.setY(freezeLoc.getY());
            clones.add(spawnClone(uuid, cLoc, freezeLoc, donors.get(i)));
            if (freezeLoc.getWorld() != null) {
                freezeLoc.getWorld().spawnParticle(Particle.CLOUD, cLoc.clone().add(0, 0.9, 0), 14, 0.35, 0.5, 0.35, 0.03);
            }
        }
        activeClones.put(uuid, clones);
        if (freezeLoc.getWorld() != null) {
            freezeLoc.getWorld().playSound(freezeLoc, Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, 1.2f, 1.1f);
        }

        BukkitTask task = new BukkitRunnable() {
            int tick = 0;

            @Override
            public void run() {
                if (!target.isOnline() || !plugin.isPunished(uuid)) {
                    stopForPlayer(uuid);
                    if (onFinish != null) onFinish.run();
                    cancel();
                    return;
                }

                target.teleport(freezeLoc);

                if (tick >= 10 && (infinite || tick <= 185)) {
                    for (int i = 0; i < clones.size(); i++) {
                        if ((tick + i * 7) % 21 == 0) {
                            launchSmoothTomato(uuid, clones.get(i), target, freezeLoc);
                        }
                    }
                }

                if (!infinite && tick >= 198) {
                    stopForPlayer(uuid);
                    if (onFinish != null) onFinish.run();
                    cancel();
                }
                tick += 2;
            }
        }.runTaskTimer(plugin, 0L, 2L);

        activeTasks.put(uuid, task);
    }
}
