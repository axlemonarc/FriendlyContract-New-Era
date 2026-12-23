package me.gab.fc;

import static me.gab.fc.Main.icon;
import static me.gab.fc.Main.msg;
import static me.gab.fc.Main.pretty;
import static net.kyori.adventure.text.format.NamedTextColor.*;

import io.papermc.paper.event.player.PlayerTradeEvent;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Ageable;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.event.entity.EntityBreedEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.FurnaceExtractEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

final class Missions implements Listener {
    private static final String[] TIERS = {"easy", "medium", "hard"};
    private static final Set<String> TYPES = Set.of("BREAK", "KILL", "FISH", "CRAFT", "SMELT", "BREED", "TRADE");
    private static final Set<Material> CROPS = Set.of(Material.WHEAT, Material.CARROTS, Material.POTATOES,
            Material.BEETROOTS, Material.NETHER_WART);

    private static final class Daily {
        String date;
        final String[] mission = new String[3];
        final int[] progress = new int[3];
        final boolean[] claimed = new boolean[3];
        boolean bonus, rerolled;
    }

    private final Main plugin;
    private final Map<UUID, Daily> players = new HashMap<>();
    private final List<List<String>> pools = new ArrayList<>();
    private final ZoneId zone;
    private final NamespacedKey placedKey;
    private final Random random = new Random();
    private boolean dirty;

    Missions(Main plugin) throws Exception {
        this.plugin = plugin;
        placedKey = new NamespacedKey(plugin, "placed");
        zone = ZoneId.of(plugin.getConfig().getString("missions.timezone", "Asia/Manila"));
        for (String tier : TIERS) {
            List<String> pool = new ArrayList<>();
            for (String line : plugin.getConfig().getStringList("missions." + tier + ".pool")) {
                if (valid(line)) pool.add(line);
                else plugin.getLogger().warning("Skipping bad mission: " + line);
            }
            if (pool.size() < 2) throw new IllegalStateException("Need at least 2 valid " + tier + " missions");
            pools.add(pool);
        }
        YamlConfiguration yaml = plugin.load("missions.yml");
        for (String key : yaml.getKeys(false)) {
            Daily d = new Daily();
            d.date = yaml.getString(key + ".date");
            for (int i = 0; i < 3; i++) {
                d.mission[i] = yaml.getString(key + "." + i + ".mission");
                d.progress[i] = yaml.getInt(key + "." + i + ".progress");
                d.claimed[i] = yaml.getBoolean(key + "." + i + ".claimed");
            }
            d.bonus = yaml.getBoolean(key + ".bonus");
            d.rerolled = yaml.getBoolean(key + ".rerolled");
            players.put(UUID.fromString(key), d);
        }
    }

    private static boolean valid(String line) {
        String[] s = line.split(" ");
        if (s.length != 3 || !TYPES.contains(s[0])) return false;
        try {
            if (Integer.parseInt(s[2]) < 1) return false;
            for (String target : s[1].split(",")) {
                if (s[0].equals("KILL")) EntityType.valueOf(target);
                else if ((s[0].equals("BREAK") || s[0].equals("CRAFT")) && !target.equals("LOGS")
                        && Material.matchMaterial(target) == null) return false;
            }
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    void saveIfDirty() {
        if (!dirty) return;
        YamlConfiguration yaml = new YamlConfiguration();
        players.forEach((id, d) -> {
            yaml.set(id + ".date", d.date);
            for (int i = 0; i < 3; i++) {
                yaml.set(id + "." + i + ".mission", d.mission[i]);
                yaml.set(id + "." + i + ".progress", d.progress[i]);
                yaml.set(id + "." + i + ".claimed", d.claimed[i]);
            }
            yaml.set(id + ".bonus", d.bonus);
            yaml.set(id + ".rerolled", d.rerolled);
        });
        plugin.save(yaml, "missions.yml");
        dirty = false;
    }

    private Daily daily(Player p) {
        String today = LocalDate.now(zone).toString();
        Daily old = players.get(p.getUniqueId());
        if (old != null && today.equals(old.date)) return old;
        boolean yesterday = old != null && LocalDate.now(zone).minusDays(1).toString().equals(old.date);
        Daily d = new Daily();
        d.date = today;
        for (int i = 0; i < 3; i++) {
            List<String> pool = new ArrayList<>(pools.get(i));
            if (yesterday) pool.remove(old.mission[i]);
            d.mission[i] = pool.get(random.nextInt(pool.size()));
        }
        players.put(p.getUniqueId(), d);
        dirty = true;
        return d;
    }

    private static int goal(String mission) { return Integer.parseInt(mission.split(" ")[2]); }

    private static String describe(String mission) {
        String[] s = mission.split(" ");
        String target = s[1].equals("ANY") ? "" : " " + pretty(s[1].split(",")[0]);
        String verb = switch (s[0]) {
            case "BREAK" -> "Collect (break)";
            case "KILL" -> "Kill";
            case "FISH" -> "Catch fish";
            case "CRAFT" -> "Craft";
            case "SMELT" -> "Smelt items";
            case "BREED" -> "Breed animals";
            default -> "Trade with villagers";
        };
        return verb + " " + s[2] + target;
    }

    private void progress(Player p, String type, Predicate<String> target, int amount) {
        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR || amount < 1) return;
        Daily d = daily(p);
        for (int i = 0; i < 3; i++) {
            String[] s = d.mission[i].split(" ");
            int goal = goal(d.mission[i]);
            if (!s[0].equals(type) || d.progress[i] >= goal || Arrays.stream(s[1].split(",")).noneMatch(target)) continue;
            d.progress[i] = Math.min(goal, d.progress[i] + amount);
            dirty = true;
            p.sendActionBar(Theme.gradient("✦ " + describe(d.mission[i]) + "  " + d.progress[i] + "/" + goal));
            if (d.progress[i] == goal) msg(p, "Mission complete! Claim it in /missions", GREEN);
        }
    }

    private boolean pay(Player p, long amount) {
        if (!plugin.economy.depositPlayer(p, amount).transactionSuccess()) {
            msg(p, "Payment failed, try again later.", RED);
            return false;
        }
        msg(p, "+" + amount + " Aurel", GOLD);
        return true;
    }

    private long reward(int tier) { return plugin.getConfig().getLong("missions." + TIERS[tier] + ".reward"); }

    private boolean claim(Player p, Daily d, int i) {
        if (daily(p) != d || d.claimed[i] || d.progress[i] < goal(d.mission[i]) || !pay(p, reward(i))) return false;
        d.claimed[i] = true;
        dirty = true;
        return true;
    }

    private boolean claimBonus(Player p, Daily d) {
        if (daily(p) != d || d.bonus || !(d.claimed[0] && d.claimed[1] && d.claimed[2])
                || !pay(p, plugin.getConfig().getLong("missions.all-done-bonus", 100))) return false;
        d.bonus = true;
        dirty = true;
        return true;
    }

    private void reroll(Player p, Daily d, int i) {
        if (daily(p) != d || d.rerolled || d.progress[i] >= goal(d.mission[i])) return;
        List<String> pool = new ArrayList<>(pools.get(i));
        pool.remove(d.mission[i]);
        if (pool.isEmpty()) return;
        d.mission[i] = pool.get(random.nextInt(pool.size()));
        d.progress[i] = 0;
        d.rerolled = true;
        dirty = true;
    }

    private void refresh(Player p) {
        saveIfDirty();
        open(p);
    }

    void open(Player p) {
        Daily d = daily(p);
        Menu m = new Menu(27, "✦ Daily Missions");
        for (int i = 0; i < 3; i++) {
            int n = i;
            int goal = goal(d.mission[i]);
            boolean done = d.progress[i] >= goal;
            Material mat = d.claimed[i] ? Material.GRAY_DYE : done ? Material.LIME_DYE : Material.LIGHT_BLUE_DYE;
            int filled = d.progress[i] * 10 / goal;
            m.button(11 + i * 2, icon(mat, describe(d.mission[i]), AQUA,
                    pretty(TIERS[i].toUpperCase()), "■".repeat(filled) + "□".repeat(10 - filled),
                    "Progress: " + d.progress[i] + "/" + goal, "Reward: " + reward(i) + " Aurel",
                    d.claimed[i] ? "✔ Claimed" : done ? "Click to claim"
                            : d.rerolled ? "In progress" : "Right-click: free reroll"), x -> {
                if (x.isRightClick()) reroll(p, d, n);
                else claim(p, d, n);
                refresh(p);
            });
        }
        ZonedDateTime now = ZonedDateTime.now(zone);
        long minutes = Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay(zone)).toMinutes();
        m.button(4, icon(Material.CLOCK, "Resets in " + minutes / 60 + "h " + minutes % 60 + "m", AQUA,
                d.rerolled ? "Free reroll used today" : "1 free reroll left"), null);
        boolean all = d.claimed[0] && d.claimed[1] && d.claimed[2];
        m.button(22, icon(Material.NETHER_STAR, "All 3 Bonus", AQUA,
                "Reward: " + plugin.getConfig().getLong("missions.all-done-bonus", 100) + " Aurel",
                d.bonus ? "✔ Claimed" : all ? "Click to claim" : "Claim all 3 missions first"),
                x -> { claimBonus(p, d); refresh(p); });
        m.button(24, icon(Material.EMERALD, "Claim All", AQUA, "Claims everything ready"), x -> {
            for (int i = 0; i < 3; i++) claim(p, d, i);
            claimBonus(p, d);
            refresh(p);
        });
        m.open(p);
    }

    // ---------- player-placed block tracking (stored in the chunk) ----------

    private static long pos(Block b) {
        return (b.getX() & 15) | ((long) (b.getZ() & 15) << 4) | ((long) (b.getY() + 2048) << 8);
    }

    private boolean isPlaced(Block b) {
        long[] a = b.getChunk().getPersistentDataContainer().get(placedKey, PersistentDataType.LONG_ARRAY);
        return a != null && Arrays.stream(a).anyMatch(v -> v == pos(b));
    }

    private void setPlaced(Block b, boolean placed) {
        var data = b.getChunk().getPersistentDataContainer();
        long[] a = data.get(placedKey, PersistentDataType.LONG_ARRAY);
        Set<Long> set = new HashSet<>();
        if (a != null) for (long v : a) set.add(v);
        if (placed ? set.add(pos(b)) : set.remove(pos(b))) {
            data.set(placedKey, PersistentDataType.LONG_ARRAY, set.stream().mapToLong(Long::longValue).toArray());
        }
    }

    private boolean tracked(Material type) {
        if (CROPS.contains(type)) return false;
        boolean log = Tag.LOGS.isTagged(type);
        return pools.stream().flatMap(List::stream).filter(m -> m.startsWith("BREAK "))
                .flatMap(m -> Arrays.stream(m.split(" ")[1].split(",")))
                .anyMatch(t -> t.equals(type.name()) || (log && t.equals("LOGS")));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void place(BlockPlaceEvent e) {
        if (tracked(e.getBlockPlaced().getType())) setPlaced(e.getBlockPlaced(), true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void grow(StructureGrowEvent e) {
        e.getBlocks().forEach(s -> setPlaced(s.getBlock(), false));
    }

    /** Carries "placed" marks along when a piston moves blocks. */
    private void move(List<Block> blocks, Block piston, BlockFace face, boolean pulling) {
        List<Block> marked = blocks.stream().filter(this::isPlaced).toList();
        List<Block> targets = new ArrayList<>();
        for (Block block : marked) {
            Block next = block.getRelative(face);
            // A retracting piston always pulls toward itself.
            if (pulling && next.getLocation().distanceSquared(piston.getLocation())
                    > block.getLocation().distanceSquared(piston.getLocation())) {
                next = block.getRelative(face.getOppositeFace());
            }
            targets.add(next);
        }
        marked.forEach(b -> setPlaced(b, false));
        targets.forEach(b -> setPlaced(b, true));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void extend(BlockPistonExtendEvent e) { move(e.getBlocks(), e.getBlock(), e.getDirection(), false); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void retract(BlockPistonRetractEvent e) { move(e.getBlocks(), e.getBlock(), e.getDirection(), true); }

    // ---------- progress ----------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void broke(BlockBreakEvent e) {
        Block b = e.getBlock();
        Material type = b.getType();
        boolean placed = isPlaced(b);
        if (placed) setPlaced(b, false);
        if (CROPS.contains(type)) {
            if (!(b.getBlockData() instanceof Ageable a) || a.getAge() < a.getMaximumAge()) return;
        } else if (placed) {
            return;
        }
        boolean silk = e.getPlayer().getInventory().getItemInMainHand().containsEnchantment(Enchantment.SILK_TOUCH);
        if (silk && (type.name().endsWith("_ORE") || type == Material.ANCIENT_DEBRIS)) return;
        boolean log = Tag.LOGS.isTagged(type);
        progress(e.getPlayer(), "BREAK", t -> t.equals(type.name()) || (log && t.equals("LOGS")), 1);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void death(EntityDeathEvent e) {
        LivingEntity mob = e.getEntity();
        Player killer = mob.getKiller();
        SpawnReason reason = mob.getEntitySpawnReason();
        if (killer == null || reason == SpawnReason.SPAWNER || reason == SpawnReason.TRIAL_SPAWNER) return;
        progress(killer, "KILL", t -> t.equals(mob.getType().name()), 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void fish(PlayerFishEvent e) {
        if (e.getState() != PlayerFishEvent.State.CAUGHT_FISH || !(e.getCaught() instanceof Item item)) return;
        Material m = item.getItemStack().getType();
        if (m == Material.COD || m == Material.SALMON || m == Material.TROPICAL_FISH || m == Material.PUFFERFISH) {
            progress(e.getPlayer(), "FISH", t -> true, 1);
        }
    }

    private static int count(Player p, Material m) {
        int total = 0;
        for (ItemStack i : p.getInventory().getStorageContents()) if (i != null && i.getType() == m) total += i.getAmount();
        ItemStack cursor = p.getItemOnCursor();
        return cursor.getType() == m ? total + cursor.getAmount() : total;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void craft(CraftItemEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        Material made = e.getRecipe().getResult().getType();
        int before = count(p, made);
        // Compare one tick later so shift-clicks and full inventories count correctly.
        Bukkit.getScheduler().runTask(plugin, () -> progress(p, "CRAFT", t -> t.equals(made.name()), count(p, made) - before));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void smelt(FurnaceExtractEvent e) {
        progress(e.getPlayer(), "SMELT", t -> true, e.getItemAmount());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void breed(EntityBreedEvent e) {
        if (e.getBreeder() instanceof Player p) progress(p, "BREED", t -> true, 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void trade(PlayerTradeEvent e) {
        progress(e.getPlayer(), "TRADE", t -> true, 1);
    }
}
