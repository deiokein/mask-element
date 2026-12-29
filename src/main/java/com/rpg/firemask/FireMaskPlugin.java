package com.rpg.firemask;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class FireMaskPlugin extends JavaPlugin implements Listener {

    // ====== PENGATURAN SKILL ======
    static final NamespacedKey MASK_MODEL = new NamespacedKey("rpg", "fire_mask");
    static final int DASH_COOLDOWN = 12 * 20;   // 12 detik (20 tick = 1 detik)
    static final int DOUBLE_CLICK_TICKS = 8;    // klik kanan ke-2 dalam 400 ms
    static final int DASH_TICKS = 14;           // durasi meluncur
    static final double DASH_SPEED = 2.2;       // kecepatan luncur
    static final double DASH_DAMAGE = 6.0;      // damage per musuh (sekali per dash)
    static final double DASH_RADIUS = 2.5;      // radius api berputar

    // ====== STATE ======
    private final Map<UUID, Long> lastClick = new HashMap<>();
    private final Map<UUID, Long> cooldownUntil = new HashMap<>();
    private final Map<UUID, Dash> dashing = new HashMap<>();
    private final Set<UUID> wearing = new HashSet<>();
    private long tick = 0;

    private static class Dash {
        int ticks = DASH_TICKS;
        double angle = 0;
        final Set<UUID> hit = new HashSet<>();
    }

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::mainLoop, 1L, 1L);
        getLogger().info("FireMask aktif.");
    }

    // ====== ITEM ======
    public static ItemStack createMask() {
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text("Topeng Api RPG", NamedTextColor.GOLD));
        meta.setItemModel(MASK_MODEL); // model dari resource pack
        item.setItemMeta(meta);
        return item;
    }

    static boolean isMask(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();
        return meta.hasItemModel() && MASK_MODEL.equals(meta.getItemModel());
    }

    static boolean isWearing(Player p) {
        return isMask(p.getInventory().getHelmet());
    }

    // /firemask give [player]
    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!cmd.getName().equalsIgnoreCase("firemask")) return false;
        if (args.length < 1 || !args[0].equalsIgnoreCase("give")) {
            sender.sendMessage("Pakai: /firemask give [player]");
            return true;
        }
        Player target = null;
        if (args.length >= 2) {
            target = getServer().getPlayer(args[1]);
        } else if (sender instanceof Player self) {
            target = self;
        }
        if (target == null) {
            sender.sendMessage("Player tidak ditemukan.");
            return true;
        }
        target.getInventory().setHelmet(createMask());
        sender.sendMessage("Topeng Api diberikan ke " + target.getName());
        return true;
    }

    // ====== INPUT KLIK KANAN 2X ======
    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR) return;
        if (e.getHand() != EquipmentSlot.HAND) return;

        Player p = e.getPlayer();
        if (!isWearing(p)) return;

        UUID id = p.getUniqueId();

        long cd = cooldownUntil.getOrDefault(id, 0L);
        if (tick < cd) {
            long sisa = (cd - tick + 19) / 20;
            p.sendActionBar(Component.text("Cooldown: " + sisa + " detik", NamedTextColor.RED));
            return;
        }

        long last = lastClick.getOrDefault(id, -999L);
        if (tick - last <= DOUBLE_CLICK_TICKS) {
            lastClick.remove(id);
            dash(p);
            cooldownUntil.put(id, tick + DASH_COOLDOWN);
        } else {
            lastClick.put(id, tick);
        }
    }

    // ====== SKILL: LUNCUR KE ARAH BIDIKAN ======
    private void dash(Player p) {
        // getDirection() mengikuti arah pandang (kursor), termasuk naik/turun
        Vector v = p.getLocation().getDirection().normalize().multiply(DASH_SPEED);
        p.setVelocity(v);
        dashing.put(p.getUniqueId(), new Dash());
        p.getWorld().playSound(p.getLocation(), Sound.ITEM_FIRECHARGE_USE, 1f, 1f);
    }

    private void updateDash(Player p, Dash d) {
        d.ticks--;
        Location base = p.getLocation();
        World world = base.getWorld();

        // Api berputar cepat di sekeliling player
        for (int i = 0; i < 3; i++) {
            double a = d.angle + i * (2 * Math.PI / 3);
            Location l = base.clone().add(
                    Math.cos(a) * DASH_RADIUS * 0.4, 1.0, Math.sin(a) * DASH_RADIUS * 0.4);
            world.spawnParticle(Particle.FLAME, l, 1, 0, 0, 0, 0);
        }
        d.angle += 0.9;

        // Damage musuh di sekitar (sekali per musuh per dash)
        for (Entity en : p.getNearbyEntities(DASH_RADIUS, DASH_RADIUS, DASH_RADIUS)) {
            if (!(en instanceof LivingEntity le)) continue;
            if (le.getUniqueId().equals(p.getUniqueId())) continue;
            if (le.getLocation().distance(base) > DASH_RADIUS) continue;
            if (!d.hit.add(le.getUniqueId())) continue;
            le.damage(DASH_DAMAGE, p);
            le.setFireTicks(60);
        }

        if (d.ticks <= 0) dashing.remove(p.getUniqueId());
    }

    // ====== EFEK KEJUT SAAT TOPENG DIPASANG ======
    // Partikel turun dari atas ke bawah, di tanah menyebar menjauhi player
    private void startShockwave(Player p) {
        new BukkitRunnable() {
            int step = 0;

            @Override
            public void run() {
                if (!p.isOnline() || !isWearing(p)) {
                    cancel();
                    return;
                }
                Location base = p.getLocation();
                World world = base.getWorld();

                // Fase 1: partikel jatuh (tick 0-10)
                if (step <= 10) {
                    for (int i = 0; i < 6; i++) {
                        double a = Math.random() * Math.PI * 2;
                        double r = Math.random() * 1.2;
                        double h = 3 - step * 0.3;
                        Location l = base.clone().add(Math.cos(a) * r, h, Math.sin(a) * r);
                        world.spawnParticle(Particle.FLAME, l, 1, 0, 0, 0, 0);
                    }
                }

                // Fase 2: gelombang menyebar di tanah (mulai tick 8)
                if (step >= 8) {
                    double radius = (step - 8) * 0.5;
                    if (radius <= 6) {
                        for (int i = 0; i < 24; i++) {
                            double a = (i / 24.0) * Math.PI * 2;
                            Location l = base.clone().add(
                                    Math.cos(a) * radius, 0.2, Math.sin(a) * radius);
                            world.spawnParticle(Particle.LAVA, l, 1, 0, 0, 0, 0);
                        }
                    }
                }

                step++;
                if (step > 24) cancel();
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    // ====== LOOP UTAMA (tiap tick) ======
    private void mainLoop() {
        tick++;
        for (Player p : getServer().getOnlinePlayers()) {
            UUID id = p.getUniqueId();

            if (!isWearing(p)) {
                wearing.remove(id);
                dashing.remove(id);
                continue;
            }

            // Efek kejut saat baru dipasang
            if (wearing.add(id)) startShockwave(p);

            // Tahan panas: fire resistance diperbarui tiap 10 tick
            if (tick % 10 == 0) {
                p.addPotionEffect(new PotionEffect(
                        PotionEffectType.FIRE_RESISTANCE, 60, 0, false, false, false));
            }

            Dash d = dashing.get(id);
            if (d != null) updateDash(p, d);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        wearing.remove(id);
        dashing.remove(id);
        lastClick.remove(id);
    }
}
