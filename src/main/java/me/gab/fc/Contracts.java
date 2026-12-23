package me.gab.fc;

import static me.gab.fc.Main.icon;
import static me.gab.fc.Main.msg;
import static me.gab.fc.Main.pretty;
import static net.kyori.adventure.text.format.NamedTextColor.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.ShulkerBox;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MenuType;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.view.AnvilView;

final class Contracts implements Listener {
    static final class Delivery {
        UUID seller;
        String name;
        List<ItemStack> items;
        Delivery(UUID seller, String name, List<ItemStack> items) {
            this.seller = seller; this.name = name; this.items = items;
        }
    }

    static final class Contract {
        String id, ownerName, note = "";
        UUID owner;
        Material material;
        int amount;
        long price, expires;
        boolean shared; // Public Contract: price is the whole budget
        int filled;
        long unit() { return price / amount; }
        long left() { return shared ? price - filled * unit() : price; }
        final List<Delivery> deliveries = new ArrayList<>();
    }

    private record Past(Material material, int amount, long price, String note, boolean shared) {}

    private record Prompt(AnvilView view, BiConsumer<Player, String> done) {}

    private final Main plugin;
    private final Map<String, Contract> contracts = new LinkedHashMap<>();
    private final Map<UUID, List<ItemStack>> returns = new HashMap<>();
    private final Map<UUID, Prompt> prompts = new HashMap<>();
    private final Map<UUID, List<String>> inbox = new HashMap<>();
    private final Map<UUID, List<Past>> history = new HashMap<>();

    Contracts(Main plugin) throws Exception {
        this.plugin = plugin;
        load();
    }

    // ---------- storage ----------

    private void load() throws Exception {
        YamlConfiguration yaml = plugin.load("contracts.yml");
        ConfigurationSection all = yaml.getConfigurationSection("contracts");
        if (all != null) for (String id : all.getKeys(false)) {
            ConfigurationSection s = Objects.requireNonNull(all.getConfigurationSection(id));
            Contract c = new Contract();
            c.id = id;
            c.owner = UUID.fromString(s.getString("owner", ""));
            c.ownerName = s.getString("ownerName", "?");
            c.note = s.getString("note", "");
            c.material = Objects.requireNonNull(Material.matchMaterial(s.getString("material", "")), "material in " + id);
            c.amount = s.getInt("amount");
            c.price = s.getLong("price");
            c.expires = s.getLong("expires");
            c.shared = s.getBoolean("public");
            c.filled = s.getInt("filled");
            ConfigurationSection ds = s.getConfigurationSection("deliveries");
            if (ds != null) for (String seller : ds.getKeys(false)) {
                c.deliveries.add(new Delivery(UUID.fromString(seller), ds.getString(seller + ".name", "?"),
                        items(ds.getList(seller + ".items"))));
            }
            contracts.put(id, c);
        }
        ConfigurationSection rs = yaml.getConfigurationSection("returns");
        if (rs != null) for (String id : rs.getKeys(false)) returns.put(UUID.fromString(id), items(rs.getList(id)));
        ConfigurationSection in = yaml.getConfigurationSection("inbox");
        if (in != null) for (String id : in.getKeys(false)) inbox.put(UUID.fromString(id), new ArrayList<>(in.getStringList(id)));
        ConfigurationSection hs = yaml.getConfigurationSection("history");
        if (hs != null) for (String id : hs.getKeys(false)) {
            List<Past> list = new ArrayList<>();
            for (String line : hs.getStringList(id)) {
                String[] s = line.split(";", 4);
                boolean shared = s[0].startsWith("*"); // * marks a Public Contract
                Material m = Material.matchMaterial(shared ? s[0].substring(1) : s[0]);
                if (m != null) list.add(new Past(m, Integer.parseInt(s[1]), Long.parseLong(s[2]), s[3], shared));
            }
            history.put(UUID.fromString(id), list);
        }
    }

    private static List<ItemStack> items(List<?> raw) {
        List<ItemStack> out = new ArrayList<>();
        if (raw != null) for (Object o : raw) {
            if (!(o instanceof ItemStack item)) throw new IllegalStateException("Unreadable item: " + o);
            out.add(item);
        }
        return out;
    }

    private void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (Contract c : contracts.values()) {
            String k = "contracts." + c.id + ".";
            yaml.set(k + "owner", c.owner.toString());
            yaml.set(k + "ownerName", c.ownerName);
            yaml.set(k + "note", c.note);
            yaml.set(k + "material", c.material.name());
            yaml.set(k + "amount", c.amount);
            yaml.set(k + "price", c.price);
            yaml.set(k + "expires", c.expires);
            yaml.set(k + "public", c.shared);
            yaml.set(k + "filled", c.filled);
            for (Delivery d : c.deliveries) {
                yaml.set(k + "deliveries." + d.seller + ".name", d.name);
                yaml.set(k + "deliveries." + d.seller + ".items", d.items);
            }
        }
        returns.forEach((id, list) -> { if (!list.isEmpty()) yaml.set("returns." + id, list); });
        inbox.forEach((id, list) -> yaml.set("inbox." + id, list));
        history.forEach((id, list) -> yaml.set("history." + id, list.stream()
                .map(h -> (h.shared() ? "*" : "") + h.material().name() + ";" + h.amount() + ";" + h.price() + ";" + h.note()).toList()));
        plugin.save(yaml, "contracts.yml");
    }

    // ---------- helpers ----------

    private long setting(String key, long fallback) { return plugin.getConfig().getLong("contracts." + key, fallback); }

    private String money(long value) { return value + " Aurel"; }

    /** Posting fee, rounded up. It is not refunded. */
    private long fee(long price) {
        long percent = Math.max(0, setting("fee-percent", 10));
        return (price * percent + 99) / 100;
    }

    private void giveBack(UUID id, List<ItemStack> list) {
        returns.computeIfAbsent(id, k -> new ArrayList<>()).addAll(list);
    }

    private void notify(UUID id, String message) { notify(id, message, "returns"); }

    /** Sends a clickable notice, or keeps it for the next join. target is a /contracts argument. */
    private void notify(UUID id, String message, String target) {
        Player p = Bukkit.getPlayer(id);
        if (p != null) {
            p.sendMessage(Theme.message(message, Theme.WHITE)
                    .append(Theme.button("VIEW", "/contracts " + target, "Click to open")));
            return;
        }
        List<String> list = inbox.computeIfAbsent(id, k -> new ArrayList<>());
        list.add(message);
        if (list.size() > 10) list.remove(0);
        Menu.later(this::save);
    }

    private void remember(Contract c) {
        List<Past> list = history.computeIfAbsent(c.owner, k -> new ArrayList<>());
        Past past = new Past(c.material, c.amount, c.price, c.note, c.shared);
        list.remove(past);
        list.add(0, past);
        if (list.size() > 9) list.remove(9);
    }

    void command(Player p, String[] args) {
        expire();
        if (args.length > 0 && args[0].equals("returns")) { openReturns(p, 0); return; }
        if (args.length > 1 && args[0].equals("view")) {
            Contract c = contracts.get(args[1]);
            if (c != null) {
                if (c.owner.equals(p.getUniqueId())) review(p, c);
                else deliver(p, c);
                return;
            }
            msg(p, "That contract is no longer open.", RED);
        }
        openMain(p);
    }

    /** Returns the contract only if it is still open. */
    private Contract live(Player p, Contract c) {
        if (contracts.get(c.id) == c && System.currentTimeMillis() < c.expires) return c;
        msg(p, "That contract is no longer open.", RED);
        openMain(p);
        return null;
    }

    private boolean refund(Contract c) {
        EconomyResponse r = plugin.economy.depositPlayer(Bukkit.getOfflinePlayer(c.owner), c.left());
        if (!r.transactionSuccess()) plugin.getLogger().warning("Refund failed for " + c.ownerName + ": " + r.errorMessage);
        return r.transactionSuccess();
    }

    /** Refunds the owner and sends every delivery back to its seller. */
    private boolean close(Contract c, String reason) {
        if (!refund(c)) return false;
        remember(c);
        contracts.remove(c.id);
        for (Delivery d : c.deliveries) {
            giveBack(d.seller, d.items);
            notify(d.seller, "A contract you delivered to " + reason + ". Claim your items in Returns.");
        }
        save();
        notify(c.owner, "Your " + pretty(c.material.name()) + " contract " + reason + ". " + money(c.left()) + " refunded.");
        return true;
    }

    void expire() {
        long now = System.currentTimeMillis();
        for (Contract c : List.copyOf(contracts.values())) if (now >= c.expires) close(c, "expired");
    }

    private ItemStack contractIcon(Contract c, String hint) {
        long hours = Math.max(0, (c.expires - System.currentTimeMillis()) / 3_600_000);
        return icon(c.material, c.amount + "x " + pretty(c.material.name()), AQUA,
                "✎ Note: " + (c.note.isEmpty() ? "-" : c.note),
                c.shared ? "PUBLIC CONTRACT" : "SOLO CONTRACT", "By: " + c.ownerName,
                c.shared ? money(c.unit()) + " per block" : "Pays: " + money(c.price),
                c.shared ? "Budget left: " + money(c.left()) + " of " + money(c.price) : "One seller fills it all",
                c.shared ? "Still needed: " + (c.amount - c.filled) + " of " + c.amount : "Owner must accept",
                "Deliveries: " + c.deliveries.size(), "Ends in: " + hours + "h", hint);
    }

    private <T> void paged(Player p, String title, List<T> list, int page, java.util.function.Function<T, ItemStack> view,
                           Consumer<T> pick, Runnable back, Consumer<Menu> extra) {
        int last = Math.max(0, (list.size() - 1) / 45);
        int now = Math.min(Math.max(page, 0), last);
        Menu m = new Menu(54, title);
        for (int i = now * 45; i < Math.min(list.size(), now * 45 + 45); i++) {
            T t = list.get(i);
            m.button(i - now * 45, view.apply(t), click -> pick.accept(t));
        }
        if (now > 0) m.button(45, icon(Material.ARROW, "Previous page", YELLOW), c -> paged(p, title, list, now - 1, view, pick, back, extra));
        if (now < last) m.button(53, icon(Material.ARROW, "Next page", YELLOW), c -> paged(p, title, list, now + 1, view, pick, back, extra));
        m.button(49, icon(Material.BARRIER, "Back", RED), c -> back.run());
        extra.accept(m);
        m.open(p);
    }

    // ---------- menus ----------

    void openMain(Player p) {
        expire();
        Menu m = new Menu(27, "✦ FRIENDLY: NEW ERA");
        m.button(4, icon(Material.NETHER_STAR, "Your Profile", AQUA, "♟ " + p.getName()), null);
        m.button(10, icon(Material.WRITABLE_BOOK, "New Contract", GREEN), c -> chooseType(p));
        m.button(12, icon(Material.CHEST, "Contract Board", AQUA, "Deliver to other players"), c -> browse(p));
        m.button(14, icon(Material.NAME_TAG, "My Contracts", GOLD, "Review deliveries"), c -> mine(p));
        int waiting = returns.getOrDefault(p.getUniqueId(), List.of()).size();
        m.button(16, icon(Material.ENDER_CHEST, "Returns", LIGHT_PURPLE, waiting + " stack(s) waiting"), c -> openReturns(p, 0));
        m.open(p);
    }

    private static final String[] SORTS = {"Newest", "Highest price", "Ending soon"};

    private static int held(Player p, Material m) {
        return p.getInventory().all(m).values().stream().mapToInt(ItemStack::getAmount).sum();
    }

    private void browse(Player p) { browse(p, 0, ""); }

    private void browse(Player p, int sort, String query) {
        List<Contract> list = new ArrayList<>(contracts.values().stream()
                .filter(c -> !c.owner.equals(p.getUniqueId()) && c.material.name().contains(query)).toList());
        if (sort == 0) list.sort(Comparator.comparingLong((Contract c) -> c.expires).reversed());
        if (sort == 1) list.sort(Comparator.comparingLong((Contract c) -> c.price).reversed());
        if (sort == 2) list.sort(Comparator.comparingLong((Contract c) -> c.expires));
        paged(p, "Contract Board", list, 0, c -> {
            int have = held(p, c.material);
            return contractIcon(c, (have >= (c.shared ? 1 : c.amount) ? "✔ " : "") + "You have: " + have + "/" + c.amount);
        }, c -> deliver(p, c), () -> openMain(p), m -> {
            m.button(47, icon(Material.HOPPER, "Sort: " + SORTS[sort], AQUA, "Click to change"),
                    x -> browse(p, (sort + 1) % SORTS.length, query));
            m.button(51, icon(Material.SPYGLASS, "Search", AQUA,
                    query.isEmpty() ? "Find by item name" : "Showing: " + pretty(query), "Right-click to clear"), x -> {
                if (x.isRightClick()) browse(p, sort, "");
                else prompt(p, "Search item", (pl, in) ->
                        browse(pl, sort, in.trim().toUpperCase(java.util.Locale.ROOT).replace(' ', '_')));
            });
        });
    }

    private void mine(Player p) {
        List<Contract> list = contracts.values().stream().filter(c -> c.owner.equals(p.getUniqueId())).toList();
        paged(p, "My Contracts", list, 0, c -> contractIcon(c, "Click to review"), c -> review(p, c), () -> openMain(p),
                m -> m.button(51, icon(Material.CLOCK, "Repost", AQUA, "Your past contracts"), x -> past(p)));
    }

    private void past(Player p) {
        paged(p, "Repost", history.getOrDefault(p.getUniqueId(), List.of()), 0,
                h -> icon(h.material(), h.amount() + "x " + pretty(h.material().name()), AQUA,
                        h.shared() ? "Public Contract" : "Solo Contract", "Pays: " + money(h.price()), "Click to repost"),
                h -> {
                    Contract c = new Contract();
                    c.material = h.material();
                    c.amount = h.amount();
                    c.price = h.price();
                    c.note = h.note();
                    c.shared = h.shared();
                    confirmCreate(p, c);
                }, () -> mine(p), m -> {});
    }

    private boolean atLimit(Player p) {
        long max = setting("max-per-player", 5);
        if (contracts.values().stream().filter(c -> c.owner.equals(p.getUniqueId())).count() < max) return false;
        msg(p, "You already have " + max + " open contracts.", RED);
        return true;
    }

    private void chooseType(Player p) {
        if (atLimit(p)) return;
        Menu m = new Menu(27, "New Contract");
        m.button(11, icon(Material.PLAYER_HEAD, "Solo Contract", AQUA,
                "One seller delivers everything", "You accept or reject it"), x -> create(p, false));
        m.button(15, icon(Material.BELL, "Public Contract", AQUA,
                "Many sellers can chip in", "You set a total budget",
                "Example: 1000 Aurel for 500 Dirt", "= 2 Aurel per block",
                "Sellers are paid instantly"), x -> create(p, true));
        m.button(22, icon(Material.BARRIER, "Back", RED), x -> openMain(p));
        m.open(p);
    }

    private void create(Player p, boolean shared) {
        if (atLimit(p)) return;
        prompt(p, "Item you want", (pl, input) -> {
            String q = input.trim().toUpperCase(java.util.Locale.ROOT).replace(' ', '_');
            List<Material> found = Arrays.stream(Material.values())
                    .filter(x -> !x.name().startsWith("LEGACY_") && x.isItem() && !x.isAir() && x.name().contains(q))
                    .sorted(Comparator.comparing((Material x) -> !x.name().equals(q)).thenComparing(Enum::name))
                    .toList();
            if (q.isEmpty() || found.isEmpty()) {
                msg(pl, "No item matches that.", RED);
                openMain(pl);
                return;
            }
            paged(pl, "Pick the item", found, 0, x -> icon(x, pretty(x.name()), WHITE), x -> {
                Contract c = new Contract();
                c.material = x;
                c.shared = shared;
                askAmount(pl, c);
            }, () -> openMain(pl), menu -> {});
        });
    }

    private void askAmount(Player p, Contract c) {
        prompt(p, "Amount (1-2304)", (pl, in) -> {
            long n = number(in);
            if (n < 1 || n > 2304) { msg(pl, "Enter a number from 1 to 2304.", RED); askAmount(pl, c); return; }
            c.amount = (int) n;
            askPrice(pl, c);
        });
    }

    private void askPrice(Player p, Contract c) {
        prompt(p, c.shared ? "Budget in Aurel" : "Price in Aurel", (pl, in) -> {
            long n = number(in);
            long min = setting("min-price", 1), max = setting("max-price", 1_000_000);
            if (n < min || n > max) { msg(pl, "Price must be " + min + " to " + max + ".", RED); askPrice(pl, c); return; }
            if (c.shared && n % c.amount != 0) {
                msg(pl, "Budget must divide evenly by " + c.amount + ", e.g. " + c.amount * 2L + ".", RED);
                askPrice(pl, c);
                return;
            }
            c.price = n;
            confirmCreate(pl, c);
        });
    }

    private static long number(String s) {
        try { return Long.parseLong(s.trim()); } catch (NumberFormatException e) { return -1; }
    }

    private void confirmCreate(Player p, Contract c) {
        long fee = fee(c.price), total = c.price + fee;
        Menu m = new Menu(27, "Confirm contract");
        m.button(13, icon(c.material, c.amount + "x " + pretty(c.material.name()), AQUA,
                "✎ Note: " + (c.note.isEmpty() ? "-" : c.note),
                c.shared ? "PUBLIC CONTRACT" : "SOLO CONTRACT",
                (c.shared ? "Budget: " : "Pays: ") + money(c.price),
                c.shared ? money(c.unit()) + " per block" : "One seller fills it all"), null);
        m.button(11, icon(Material.LIME_CONCRETE, "Post contract", GREEN, "Takes " + money(total) + " now",
                "Includes " + money(fee) + " fee", "The fee is NOT refunded"), x -> {
            if (atLimit(p) || c.id != null) return;
            if (!plugin.economy.has(p, total) || !plugin.economy.withdrawPlayer(p, total).transactionSuccess()) {
                msg(p, "You need " + money(total) + " (includes the fee).", RED);
                return;
            }
            c.id = UUID.randomUUID().toString();
            c.owner = p.getUniqueId();
            c.ownerName = p.getName();
            c.expires = System.currentTimeMillis() + setting("expire-days", 3) * 86_400_000L;
            contracts.put(c.id, c);
            save();
            msg(p, "Contract posted. Fee paid: " + money(fee), GREEN);
            announce(c);
            openMain(p);
        });
        m.button(15, icon(Material.PAPER, "Add a note", YELLOW), x -> prompt(p, "Note", (pl, in) -> {
            c.note = in.trim();
            confirmCreate(pl, c);
        }));
        m.button(22, icon(Material.BARRIER, "Cancel", RED), x -> openMain(p));
        m.open(p);
    }

    private static Delivery deliveryOf(Contract c, UUID seller) {
        return c.deliveries.stream().filter(d -> d.seller.equals(seller)).findFirst().orElse(null);
    }

    private void announce(Contract c) {
        String text = c.ownerName + " wants " + c.amount + "x " + pretty(c.material.name())
                + (c.shared ? ", " + money(c.unit()) + " per block" : " for " + money(c.price));
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other.getUniqueId().equals(c.owner)) continue;
            other.sendMessage(Theme.message(text, Theme.WHITE)
                    .append(Theme.button("VIEW", "/contracts view " + c.id, "Click to open")));
        }
    }

    /** Public Contract: plain items only, paid instantly, no review. */
    private void supply(Player p, Contract c) {
        Menu m = new Menu(54, "Public Contract");
        m.deposit = true;
        for (int i = 45; i < 54; i++) m.button(i, Menu.pane(i == 45 || i == 53), null);
        m.button(46, icon(Material.OAK_SIGN, "Order Note", AQUA,
                "✎ " + (c.note.isEmpty() ? "-" : c.note),
                "Wanted: " + (c.amount - c.filled) + "x " + pretty(c.material.name()),
                money(c.unit()) + " per block", "Budget left: " + money(c.left())), null);
        m.button(48, icon(Material.LIME_CONCRETE, "Sell items", GREEN,
                "Paid instantly", "Extra or damaged items come back"), x -> {
            if (live(p, c) == null) return;
            ItemStack plain = new ItemStack(c.material);
            List<ItemStack> sold = new ArrayList<>(), back = new ArrayList<>();
            int count = 0;
            for (ItemStack item : take(m.getInventory())) {
                int use = item.isSimilar(plain) ? Math.min(item.getAmount(), c.amount - c.filled - count) : 0;
                if (use > 0) {
                    ItemStack part = item.clone();
                    part.setAmount(use);
                    sold.add(part);
                    count += use;
                }
                if (use < item.getAmount()) {
                    ItemStack rest = item.clone();
                    rest.setAmount(item.getAmount() - use);
                    back.add(rest);
                }
            }
            long pay = count * c.unit();
            EconomyResponse r = count == 0 ? null : plugin.economy.depositPlayer(p, pay);
            if (r == null || !r.transactionSuccess()) {
                back.addAll(sold);
                hand(p, back);
                msg(p, count == 0 ? "Put in plain " + pretty(c.material.name()) + " first." : "Payment failed.", RED);
                p.closeInventory();
                return;
            }
            c.filled += count;
            giveBack(c.owner, sold);
            boolean done = c.filled >= c.amount;
            if (done) {
                remember(c);
                contracts.remove(c.id);
            }
            hand(p, back);
            save();
            p.saveData();
            p.closeInventory();
            msg(p, "Sold " + count + " for " + money(pay) + ".", GREEN);
            notify(c.owner, p.getName() + " sold you " + count + "x " + pretty(c.material.name())
                    + (done ? ". Contract complete!" : " (" + c.filled + "/" + c.amount + ")."));
        });
        m.button(50, icon(Material.BARRIER, "Cancel", RED), x -> p.closeInventory());
        m.onClose = pl -> hand(pl, take(m.getInventory()));
        m.open(p);
    }

    private void deliver(Player p, Contract target) {
        Contract c = live(p, target);
        if (c == null) return;
        if (c.shared) { supply(p, c); return; }
        Delivery old = deliveryOf(c, p.getUniqueId());
        if (old != null) {
            Menu m = new Menu(27, "Your delivery is waiting");
            m.button(11, icon(Material.HOPPER, "Withdraw delivery", YELLOW, "Items go to Returns"), x -> {
                if (live(p, c) == null || !c.deliveries.remove(old)) return;
                giveBack(p.getUniqueId(), old.items);
                save();
                openReturns(p, 0);
            });
            m.button(15, icon(Material.ARROW, "Back", GRAY), x -> browse(p));
            m.open(p);
            return;
        }
        if (c.deliveries.size() >= Math.min(45, setting("max-deliveries", 45))) {
            msg(p, "This contract has too many deliveries.", RED);
            return;
        }
        Menu m = new Menu(54, "Solo Contract");
        m.deposit = true;
        for (int i = 45; i < 54; i++) m.button(i, Menu.pane(i == 45 || i == 53), null);
        m.button(46, icon(Material.OAK_SIGN, "Order Note", AQUA,
                "✎ " + (c.note.isEmpty() ? "-" : c.note),
                "Wanted: " + c.amount + "x " + pretty(c.material.name()), "Pays: " + money(c.price)), null);
        m.button(48, icon(Material.LIME_CONCRETE, "Confirm delivery", GREEN, "Pays " + money(c.price) + " if accepted"), x -> {
            if (live(p, c) == null || deliveryOf(c, p.getUniqueId()) != null) return;
            if (c.deliveries.size() >= Math.min(45, setting("max-deliveries", 45))) return;
            List<ItemStack> put = take(m.getInventory());
            if (put.isEmpty()) { msg(p, "Put items in first.", RED); return; }
            c.deliveries.add(new Delivery(p.getUniqueId(), p.getName(), put));
            save();
            p.saveData();
            p.closeInventory();
            msg(p, "Delivered. Waiting for " + c.ownerName + " to accept.", GREEN);
            notify(c.owner, p.getName() + " delivered to your " + c.amount + "x " + pretty(c.material.name()) + " contract.",
                    "view " + c.id);
        });
        m.button(50, icon(Material.BARRIER, "Cancel", RED), x -> p.closeInventory());
        // Anything still in the GUI when it closes goes straight back.
        m.onClose = pl -> hand(pl, take(m.getInventory()));
        m.open(p);
    }

    private static List<ItemStack> take(Inventory inv) {
        List<ItemStack> out = new ArrayList<>();
        for (int i = 0; i < 45; i++) {
            ItemStack item = inv.getItem(i);
            if (item != null && !item.getType().isAir()) out.add(item.clone());
            inv.setItem(i, null);
        }
        return out;
    }

    /** Puts items in the player's inventory; whatever can't fit goes to Returns. */
    private void hand(Player p, List<ItemStack> list) {
        if (list.isEmpty()) return;
        List<ItemStack> left = new ArrayList<>();
        for (ItemStack item : list) {
            if (p.isDead()) left.add(item);
            else left.addAll(p.getInventory().addItem(item.clone()).values());
        }
        if (!left.isEmpty()) {
            giveBack(p.getUniqueId(), left);
            save();
            msg(p, "Some items were moved to Returns.", YELLOW);
        }
    }

    private void review(Player p, Contract target) {
        Contract c = live(p, target);
        if (c == null) return;
        Menu m = new Menu(54, "My Contracts");
        if (c.shared) m.button(22, contractIcon(c, "Bought items go to Returns"), null);
        for (int i = 0; i < Math.min(45, c.deliveries.size()); i++) {
            Delivery d = c.deliveries.get(i);
            int count = d.items.stream().mapToInt(ItemStack::getAmount).sum();
            m.button(i, icon(Material.CHEST, d.name, AQUA, count + " item(s)", "Click to inspect"), x -> inspect(p, c, d));
        }
        m.button(47, icon(Material.TNT, "Cancel contract", RED, "Shift-click to confirm"), x -> {
            if (x.isShiftClick() && live(p, c) != null && close(c, "was cancelled")) openMain(p);
        });
        m.button(49, icon(Material.ARROW, "Back", GRAY), x -> mine(p));
        m.open(p);
    }

    /** True if this exact delivery is still on the open contract (blocks swap scams). */
    private boolean stillThere(Player p, Contract c, Delivery d) {
        if (live(p, c) == null) return false;
        if (c.deliveries.contains(d)) return true;
        msg(p, "That delivery was withdrawn.", RED);
        review(p, c);
        return false;
    }

    private static List<ItemStack> contents(ItemStack item) {
        List<ItemStack> out = new ArrayList<>();
        if (item.getItemMeta() instanceof BlockStateMeta meta && meta.getBlockState() instanceof ShulkerBox box) {
            for (ItemStack i : box.getInventory().getContents()) if (i != null) out.add(i);
        } else if (item.getItemMeta() instanceof BundleMeta bundle) {
            out.addAll(bundle.getItems());
        }
        return out;
    }

    private void preview(Player p, List<ItemStack> list, Runnable back) {
        Menu m = new Menu(54, "Contents");
        for (int i = 0; i < Math.min(45, list.size()); i++) {
            ItemStack item = list.get(i);
            List<ItemStack> inner = contents(item);
            m.button(i, item.clone(), inner.isEmpty() ? null : x -> preview(p, inner, () -> preview(p, list, back)));
        }
        m.button(49, icon(Material.ARROW, "Back", GRAY), x -> back.run());
        m.open(p);
    }

    private void inspect(Player p, Contract c, Delivery d) {
        if (!stillThere(p, c, d)) return;
        Menu m = new Menu(54, d.name + "'s delivery");
        for (int i = 0; i < Math.min(45, d.items.size()); i++) {
            ItemStack item = d.items.get(i);
            List<ItemStack> inner = contents(item);
            m.button(i, item.clone(), inner.isEmpty() ? null : x -> preview(p, inner, () -> inspect(p, c, d)));
        }
        m.button(47, icon(Material.LIME_CONCRETE, "Accept", GREEN, "Pay " + d.name + " " + money(c.price)), x -> confirmAccept(p, c, d));
        m.button(49, icon(Material.ARROW, "Back", GRAY), x -> review(p, c));
        m.button(51, icon(Material.RED_CONCRETE, "Reject", RED), x -> reject(p, c, d));
        m.open(p);
    }

    private void confirmAccept(Player p, Contract c, Delivery d) {
        if (!stillThere(p, c, d)) return;
        Menu m = new Menu(27, "Accept this delivery?");
        m.button(11, icon(Material.LIME_CONCRETE, "Yes, pay " + money(c.price), GREEN, "Seller: " + d.name), x -> {
            if (!stillThere(p, c, d)) return;
            EconomyResponse r = plugin.economy.depositPlayer(Bukkit.getOfflinePlayer(d.seller), c.price);
            if (!r.transactionSuccess()) { msg(p, "Payment failed: " + r.errorMessage, RED); return; }
            remember(c);
            contracts.remove(c.id);
            for (Delivery other : c.deliveries) {
                if (other == d) continue;
                giveBack(other.seller, other.items);
                notify(other.seller, "Another delivery was chosen. Claim your items in Returns.");
            }
            // Items are saved to the owner's Returns first, so a crash can't lose them.
            giveBack(p.getUniqueId(), d.items);
            save();
            notify(d.seller, p.getName() + " accepted your delivery. +" + money(c.price));
            claim(p, d.items.size(), returns.get(p.getUniqueId()).size() - d.items.size());
            p.closeInventory();
            msg(p, "Accepted. Anything that didn't fit is in Returns.", GREEN);
        });
        m.button(15, icon(Material.ARROW, "Back", GRAY), x -> inspect(p, c, d));
        m.open(p);
    }

    private void reject(Player p, Contract c, Delivery d) {
        if (!stillThere(p, c, d)) return;
        Menu m = new Menu(27, "Reject: pick a reason");
        String[] reasons = {"Wrong item", "Not enough", "Bad condition", "Other"};
        for (int i = 0; i < reasons.length; i++) {
            String reason = reasons[i];
            m.button(10 + i, icon(Material.PAPER, reason, RED), x -> {
                if (!stillThere(p, c, d) || !c.deliveries.remove(d)) return;
                giveBack(d.seller, d.items);
                save();
                notify(d.seller, "Delivery rejected (" + reason + "). Claim your items in Returns.");
                review(p, c);
            });
        }
        m.button(16, icon(Material.ARROW, "Back", GRAY), x -> inspect(p, c, d));
        m.open(p);
    }

    /** Moves up to `count` return stacks, starting at `from`, into the inventory. */
    private void claim(Player p, int count, int from) {
        List<ItemStack> list = returns.get(p.getUniqueId());
        if (list == null || p.isDead()) return;
        int index = from;
        for (int i = 0; i < count && index < list.size(); i++) {
            Map<Integer, ItemStack> left = p.getInventory().addItem(list.get(index).clone());
            if (left.isEmpty()) list.remove(index);
            else list.set(index++, left.values().iterator().next());
        }
        save();
        p.saveData();
    }

    private void openReturns(Player p, int page) {
        List<ItemStack> list = returns.getOrDefault(p.getUniqueId(), List.of());
        int last = Math.max(0, (list.size() - 1) / 45);
        int now = Math.min(page, last);
        Menu m = new Menu(54, "Returns");
        for (int i = now * 45; i < Math.min(list.size(), now * 45 + 45); i++) {
            int index = i;
            m.button(i - now * 45, list.get(i).clone(), x -> { claim(p, 1, index); openReturns(p, now); });
        }
        if (now > 0) m.button(45, icon(Material.ARROW, "Previous page", YELLOW), x -> openReturns(p, now - 1));
        if (now < last) m.button(53, icon(Material.ARROW, "Next page", YELLOW), x -> openReturns(p, now + 1));
        m.button(48, icon(Material.HOPPER, "Claim all", GREEN), x -> { claim(p, list.size(), 0); openReturns(p, 0); });
        m.button(50, icon(Material.BARRIER, "Back", RED), x -> openMain(p));
        m.open(p);
    }

    // ---------- anvil text input ----------

    private void prompt(Player p, String title, BiConsumer<Player, String> done) {
        AnvilView view = MenuType.ANVIL.create(p, Theme.title(title));
        view.getTopInventory().setItem(0, icon(Material.PAPER, " ", WHITE));
        p.openInventory(view);
        prompts.put(p.getUniqueId(), new Prompt(view, done));
    }

    private boolean isPrompt(UUID id, Inventory top) {
        Prompt prompt = prompts.get(id);
        return prompt != null && prompt.view().getTopInventory().equals(top);
    }

    @EventHandler
    public void anvilPrepare(PrepareAnvilEvent e) {
        UUID id = e.getView().getPlayer().getUniqueId();
        if (!isPrompt(id, e.getInventory())) return;
        String typed = e.getView().getRenameText();
        e.setResult(icon(Material.PAPER, typed == null || typed.isBlank() ? " " : typed, GREEN, "Click to confirm"));
        e.getView().setRepairCost(0);
    }

    @EventHandler
    public void anvilClick(InventoryClickEvent e) {
        UUID id = e.getWhoClicked().getUniqueId();
        if (!isPrompt(id, e.getView().getTopInventory())) return;
        e.setCancelled(true);
        if (e.getRawSlot() != 2) return;
        Prompt prompt = prompts.remove(id);
        String typed = prompt.view().getRenameText();
        String value = typed == null ? "" : typed.trim();
        Player p = (Player) e.getWhoClicked();
        prompt.view().getTopInventory().clear();
        Menu.later(() -> prompt.done().accept(p, value));
    }

    @EventHandler
    public void anvilDrag(InventoryDragEvent e) {
        if (isPrompt(e.getWhoClicked().getUniqueId(), e.getView().getTopInventory())) e.setCancelled(true);
    }

    @EventHandler
    public void anvilClose(InventoryCloseEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        if (!isPrompt(id, e.getInventory())) return;
        prompts.remove(id);
        e.getInventory().clear(); // stops the paper placeholder reaching the player
    }

    @EventHandler
    public void join(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        // Wait two seconds so the summary isn't buried under join messages.
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            List<String> news = inbox.remove(p.getUniqueId());
            if (news != null) {
                msg(p, "While you were away:", AQUA);
                news.forEach(line -> p.sendMessage(net.kyori.adventure.text.Component.text("  ▸ " + line, Theme.SOFT)));
                save();
            }
            if (!returns.getOrDefault(p.getUniqueId(), List.of()).isEmpty()) {
                p.sendMessage(Theme.message("You have items in Returns.", Theme.WHITE)
                        .append(Theme.button("CLAIM", "/contracts returns", "Open Returns")));
            }
        }, 40L);
    }

    void shutdown() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            Inventory top = p.getOpenInventory().getTopInventory();
            if (top.getHolder(false) instanceof Menu m) {
                if (m.deposit) hand(p, take(top));
                p.closeInventory();
            } else if (isPrompt(p.getUniqueId(), top)) {
                top.clear();
                p.closeInventory();
            }
        }
        save();
    }
}
