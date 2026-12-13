package live.azurenw.anticheat;

import com.destroystokyo.paper.profile.PlayerProfile;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Quaternionf;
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
    private final Set<Display> activeDisplays = ConcurrentHashMap.newKeySet();
    private final Map<UUID, BukkitTask> activeTasks = new ConcurrentHashMap<>();
    private final Map<UUID, List<CloneFigure>> activeClones = new ConcurrentHashMap<>();
    private final Map<UUID, Set<BukkitTask>> activeTomatoTasks = new ConcurrentHashMap<>();
    private final Map<UUID, Set<Display>> activePlayerDisplays = new ConcurrentHashMap<>();

    private record CloneFigure(
            Location baseLoc,
            float faceYaw,
            Vector rightVec,
            Vector fwdVec,
            ItemDisplay head,
            ItemDisplay chestArmor,
            BlockDisplay torsoCore,
            BlockDisplay leftArm,
            BlockDisplay rightArm,
            BlockDisplay leftLeg,
            BlockDisplay rightLeg,
            TextDisplay nameTag
    ) {}

    public TomatoCeremony(AzureAntiCheat plugin) {
        this.plugin = plugin;
    }

    public void cleanupAll() {
        activeTasks.values().forEach(BukkitTask::cancel);
        activeTasks.clear();

        for (Set<BukkitTask> set : activeTomatoTasks.values()) {
            set.forEach(BukkitTask::cancel);
        }
        activeTomatoTasks.clear();

        activeClones.clear();
        activePlayerDisplays.clear();

        for (Display d : activeDisplays) {
            if (d != null && d.isValid()) {
                d.remove();
            }
        }
        activeDisplays.clear();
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

        List<CloneFigure> clones = activeClones.remove(targetUuid);
        if (clones != null) {
            for (CloneFigure cf : clones) {
                if (cf.baseLoc().getWorld() != null) {
                    cf.baseLoc().getWorld().spawnParticle(
                            Particle.CLOUD,
                            cf.baseLoc().clone().add(0, 0.8, 0),
                            10, 0.3, 0.4, 0.3, 0.02
                    );
                }
                removeClone(cf);
            }
        }

        Set<Display> playerDisplays = activePlayerDisplays.remove(targetUuid);
        if (playerDisplays != null) {
            for (Display d : playerDisplays) {
                if (d != null) {
                    activeDisplays.remove(d);
                    if (d.isValid()) {
                        d.remove();
                    }
                }
            }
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

    private ItemStack buildSkinnedHead(Player donor) {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        if (head.getItemMeta() instanceof SkullMeta meta) {
            PlayerProfile profile = donor.getPlayerProfile();
            meta.setPlayerProfile(profile);
            head.setItemMeta(meta);
        }
        return head;
    }

    private ItemStack buildTunic(Color color) {
        ItemStack tunic = new ItemStack(Material.LEATHER_CHESTPLATE);
        if (tunic.getItemMeta() instanceof LeatherArmorMeta meta) {
            meta.setColor(color);
            tunic.setItemMeta(meta);
        }
        return tunic;
    }

    private <T extends Display> T track(UUID targetUuid, T entity) {
        entity.setBrightness(new Display.Brightness(15, 15));
        entity.setInterpolationDelay(0);
        entity.setInterpolationDuration(3);
        activeDisplays.add(entity);
        activePlayerDisplays.computeIfAbsent(targetUuid, k -> ConcurrentHashMap.newKeySet()).add(entity);
        return entity;
    }

    private void untrack(UUID targetUuid, Display entity) {
        if (entity == null) return;
        activeDisplays.remove(entity);
        Set<Display> set = activePlayerDisplays.get(targetUuid);
        if (set != null) {
            set.remove(entity);
        }
        if (entity.isValid()) {
            entity.remove();
        }
            }
        private CloneFigure spawnClone(UUID targetUuid, Location loc, Location targetLoc, Player donor, int colorIndex) {
        World w = loc.getWorld();
        double dx = targetLoc.getX() - loc.getX();
        double dz = targetLoc.getZ() - loc.getZ();
        float faceYaw = (float) Math.atan2(-dx, -dz);

        Vector fwd = new Vector(dx, 0, dz).normalize();
        Vector right = new Vector(-fwd.getZ(), 0, fwd.getX()).normalize();

        Color shirtColor = switch (colorIndex) {
            case 0 -> Color.fromRGB(0x0EA5E9);
            case 1 -> Color.fromRGB(0x10B981);
            default -> Color.fromRGB(0xF59E0B);
        };
        Material shirtCoreMat = switch (colorIndex) {
            case 0 -> Material.LIGHT_BLUE_CONCRETE_POWDER;
            case 1 -> Material.LIME_CONCRETE_POWDER;
            default -> Material.YELLOW_CONCRETE_POWDER;
        };

        ItemStack skull = buildSkinnedHead(donor);
        ItemDisplay head = track(targetUuid, w.spawn(loc.clone().add(0, 1.44, 0), ItemDisplay.class, id -> {
            id.setItemStack(skull);
            id.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.HEAD);
            id.setTransformation(new Transformation(
                    new Vector3f(0f, 0.24f, 0f),
                    new AxisAngle4f(faceYaw, 0f, 1f, 0f),
                    new Vector3f(0.01f, 0.01f, 0.01f),
                    new AxisAngle4f()
            ));
        }));

        ItemStack tunic = buildTunic(shirtColor);
        ItemDisplay chestArmor = track(targetUuid, w.spawn(loc.clone().add(0, 1.12, 0), ItemDisplay.class, id -> {
            id.setItemStack(tunic);
            id.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            id.setTransformation(new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    new AxisAngle4f(faceYaw, 0f, 1f, 0f),
                    new Vector3f(0.01f, 0.01f, 0.01f),
                    new AxisAngle4f()
            ));
        }));

        BlockDisplay torsoCore = track(targetUuid, w.spawn(loc.clone().add(0, 0.74, 0), BlockDisplay.class, bd -> {
            bd.setBlock(shirtCoreMat.createBlockData());
            bd.setTransformation(new Transformation(
                    new Vector3f(-0.22f, 0f, -0.11f),
                    new AxisAngle4f(faceYaw, 0f, 1f, 0f),
                    new Vector3f(0.01f, 0.01f, 0.01f),
                    new AxisAngle4f()
            ));
        }));

        Location lArmLoc = loc.clone().add(right.clone().multiply(-0.33)).add(0, 1.40, 0);
        BlockDisplay leftArm = track(targetUuid, w.spawn(lArmLoc, BlockDisplay.class, bd -> {
            bd.setBlock(Material.TERRACOTTA.createBlockData());
            bd.setTransformation(new Transformation(
                    new Vector3f(-0.09f, -0.64f, -0.09f),
                    new AxisAngle4f(faceYaw, 0f, 1f, 0f),
                    new Vector3f(0.01f, 0.01f, 0.01f),
                    new AxisAngle4f()
            ));
        }));

        Location rArmLoc = loc.clone().add(right.clone().multiply(0.33)).add(0, 1.40, 0);
        BlockDisplay rightArm = track(targetUuid, w.spawn(rArmLoc, BlockDisplay.class, bd -> {
            bd.setBlock(Material.TERRACOTTA.createBlockData());
            bd.setTransformation(new Transformation(
                    new Vector3f(-0.09f, -0.64f, -0.09f),
                    new AxisAngle4f(faceYaw, 0f, 1f, 0f),
                    new Vector3f(0.01f, 0.01f, 0.01f),
                    new AxisAngle4f()
            ));
        }));

        Location lLegLoc = loc.clone().add(right.clone().multiply(-0.12)).add(0, 0.74, 0);
        BlockDisplay leftLeg = track(targetUuid, w.spawn(lLegLoc, BlockDisplay.class, bd -> {
            bd.setBlock(Material.CYAN_TERRACOTTA.createBlockData());
            bd.setTransformation(new Transformation(
                    new Vector3f(-0.10f, -0.74f, -0.10f),
                    new AxisAngle4f(faceYaw, 0f, 1f, 0f),
                    new Vector3f(0.01f, 0.01f, 0.01f),
                    new AxisAngle4f()
            ));
        }));

        Location rLegLoc = loc.clone().add(right.clone().multiply(0.12)).add(0, 0.74, 0);
        BlockDisplay rightLeg = track(targetUuid, w.spawn(rLegLoc, BlockDisplay.class, bd -> {
            bd.setBlock(Material.CYAN_TERRACOTTA.createBlockData());
            bd.setTransformation(new Transformation(
                    new Vector3f(-0.10f, -0.74f, -0.10f),
                    new AxisAngle4f(faceYaw, 0f, 1f, 0f),
                    new Vector3f(0.01f, 0.01f, 0.01f),
                    new AxisAngle4f()
            ));
        }));

        TextDisplay tag = track(targetUuid, w.spawn(loc.clone().add(0, 2.15, 0), TextDisplay.class, td -> {
            td.setBillboard(Display.Billboard.CENTER);
            td.setSeeThrough(true);
            td.text(plugin.getLegacy().deserialize("&e&l" + donor.getName() + " &c🍅"));
        }));

        return new CloneFigure(loc, faceYaw, right, fwd, head, chestArmor, torsoCore, leftArm, rightArm, leftLeg, rightLeg, tag);
    }

    private void applyPose(CloneFigure cf, float scale, float armPitchRad) {
        if (cf.head().isValid()) {
            cf.head().setInterpolationDelay(0);
            cf.head().setInterpolationDuration(3);
            cf.head().setTransformation(new Transformation(
                    new Vector3f(0f, 0.24f * scale, 0f),
                    new AxisAngle4f(cf.faceYaw(), 0f, 1f, 0f),
                    new Vector3f(0.54f * scale, 0.54f * scale, 0.54f * scale),
                    new AxisAngle4f()
            ));
        }
        if (cf.chestArmor().isValid()) {
            cf.chestArmor().setInterpolationDelay(0);
            cf.chestArmor().setInterpolationDuration(3);
            cf.chestArmor().setTransformation(new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    new Quaternionf().rotateY(cf.faceYaw() + (float) Math.PI),
                    new Vector3f(0.88f * scale, 0.88f * scale, 0.88f * scale),
                    new Quaternionf()
            ));
        }
        if (cf.torsoCore().isValid()) {
            cf.torsoCore().setInterpolationDelay(0);
            cf.torsoCore().setInterpolationDuration(3);
            cf.torsoCore().setTransformation(new Transformation(
                    new Vector3f(-0.22f * scale, 0f, -0.11f * scale),
                    new AxisAngle4f(cf.faceYaw(), 0f, 1f, 0f),
                    new Vector3f(0.44f * scale, 0.68f * scale, 0.22f * scale),
                    new AxisAngle4f()
            ));
        }
        if (cf.leftArm().isValid()) {
            cf.leftArm().setInterpolationDelay(0);
            cf.leftArm().setInterpolationDuration(3);
            cf.leftArm().setTransformation(new Transformation(
                    new Vector3f(-0.09f * scale, -0.64f * scale, -0.09f * scale),
                    new Quaternionf().rotateY(cf.faceYaw()).rotateX(-0.15f),
                    new Vector3f(0.18f * scale, 0.66f * scale, 0.18f * scale),
                    new Quaternionf()
            ));
        }
        if (cf.rightArm().isValid()) {
            cf.rightArm().setInterpolationDelay(0);
            cf.rightArm().setInterpolationDuration(3);
            cf.rightArm().setTransformation(new Transformation(
                    new Vector3f(-0.09f * scale, -0.64f * scale, -0.09f * scale),
                    new Quaternionf().rotateY(cf.faceYaw()).rotateX(armPitchRad),
                    new Vector3f(0.18f * scale, 0.66f * scale, 0.18f * scale),
                    new Quaternionf()
            ));
        }
        if (cf.leftLeg().isValid()) {
            cf.leftLeg().setInterpolationDelay(0);
            cf.leftLeg().setInterpolationDuration(3);
            cf.leftLeg().setTransformation(new Transformation(
                    new Vector3f(-0.10f * scale, -0.74f * scale, -0.10f * scale),
                    new AxisAngle4f(cf.faceYaw(), 0f, 1f, 0f),
                    new Vector3f(0.20f * scale, 0.74f * scale, 0.20f * scale),
                    new AxisAngle4f()
            ));
        }
        if (cf.rightLeg().isValid()) {
            cf.rightLeg().setInterpolationDelay(0);
            cf.rightLeg().setInterpolationDuration(3);
            cf.rightLeg().setTransformation(new Transformation(
                    new Vector3f(-0.10f * scale, -0.74f * scale, -0.10f * scale),
                    new AxisAngle4f(cf.faceYaw(), 0f, 1f, 0f),
                    new Vector3f(0.20f * scale, 0.74f * scale, 0.20f * scale),
                    new AxisAngle4f()
            ));
        }
    }

    private void removeClone(CloneFigure cf) {
        Display[] parts = {
                cf.head(), cf.chestArmor(), cf.torsoCore(),
                cf.leftArm(), cf.rightArm(), cf.leftLeg(), cf.rightLeg(), cf.nameTag()
        };
        for (Display d : parts) {
            if (d != null) {
                activeDisplays.remove(d);
                if (d.isValid()) {
                    d.remove();
                }
            }
        }
    }

    private void launchSmoothTomato(UUID targetUuid, CloneFigure cf, Player target, Location targetLoc) {
        World w = targetLoc.getWorld();
        if (w == null) return;

        Location start = cf.baseLoc().clone()
                .add(cf.rightVec().clone().multiply(0.35))
                .add(cf.fwdVec().clone().multiply(0.45))
                .add(0, 1.45, 0);
        Location end = targetLoc.clone().add(0, 1.35, 0);

        w.playSound(start, Sound.ENTITY_SNOWBALL_THROW, 1.0f, 0.85f);
        ItemDisplay tomato = track(targetUuid, w.spawn(start, ItemDisplay.class, id -> {
            id.setItemStack(new ItemStack(Material.APPLE));
            id.setBillboard(Display.Billboard.CENTER);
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

        BukkitRunnable runnable = new BukkitRunnable() {
            int step = 0;

            @Override
            public void run() {
                if (!tomato.isValid() || !target.isOnline() || !plugin.isPunished(targetUuid)) {
                    untrack(targetUuid, tomato);
                    taskSet.remove(this);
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
                    taskSet.remove(this);
                    cancel();
                }
            }
        };

        BukkitTask spawnedTask = runnable.runTaskTimer(plugin, 0L, 1L);
        taskSet.add(spawnedTask);
    }

    public void play(Player target, Location freezeLoc, Runnable onFinish) {
        play(target, freezeLoc, false, onFinish);
    }

    public void play(Player target, Location freezeLoc, boolean infinite, Runnable onFinish) {
        UUID uuid = target.getUniqueId();
        stopForPlayer(uuid);

        List<Player> donors = pickThreeRandomPlayers(target);
        List<CloneFigure> clones = new ArrayList<>(3);
        double baseAngle = Math.toRadians(freezeLoc.getYaw());

        for (int i = 0; i < 3; i++) {
            double ang = baseAngle + Math.toRadians(i * 120.0);
            Location cLoc = freezeLoc.clone().add(Math.cos(ang) * 3.1, 0, Math.sin(ang) * 3.1);
            cLoc.setY(freezeLoc.getY());
            clones.add(spawnClone(uuid, cLoc, freezeLoc, donors.get(i), i));
            if (freezeLoc.getWorld() != null) {
                freezeLoc.getWorld().spawnParticle(Particle.CLOUD, cLoc.clone().add(0, 0.8, 0), 14, 0.35, 0.5, 0.35, 0.03);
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

                if (tick == 2) {
                    for (CloneFigure cf : clones) {
                        applyPose(cf, 1.0f, 0.0f);
                    }
                }

                if (tick >= 12 && (infinite || tick <= 185)) {
                    for (int i = 0; i < clones.size(); i++) {
                        int cycle = (tick + i * 7) % 21;
                        CloneFigure cf = clones.get(i);
                        if (cycle == 0) {
                            applyPose(cf, 1.0f, (float) Math.toRadians(135));
                        } else if (cycle == 6) {
                            applyPose(cf, 1.0f, (float) Math.toRadians(-65));
                            launchSmoothTomato(uuid, cf, target, freezeLoc);
                        } else if (cycle == 12) {
                            applyPose(cf, 1.0f, 0.0f);
                        }
                    }
                }

                if (!infinite) {
                    if (tick == 192) {
                        for (CloneFigure cf : clones) {
                            applyPose(cf, 0.05f, 0.0f);
                            if (freezeLoc.getWorld() != null) {
                                freezeLoc.getWorld().spawnParticle(Particle.CLOUD, cf.baseLoc().clone().add(0, 0.8, 0), 10, 0.3, 0.4, 0.3, 0.02);
                            }
                        }
                    }
                    if (tick >= 198) {
                        stopForPlayer(uuid);
                        if (onFinish != null) onFinish.run();
                        cancel();
                    }
                }
                tick += 2;
            }
        }.runTaskTimer(plugin, 0L, 2L);

        activeTasks.put(uuid, task);
    }
                            }
                    
