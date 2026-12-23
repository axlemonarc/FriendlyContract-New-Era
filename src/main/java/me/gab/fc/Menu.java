package me.gab.fc;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/** A chest GUI. Locked by default; a deposit menu leaves slots 0-44 free for items. */
final class Menu implements InventoryHolder {
    static Main plugin;
    private final Inventory inventory;
    private final Map<Integer, Consumer<ClickType>> actions = new HashMap<>();
    boolean deposit;
    Consumer<Player> onClose;

    Menu(int size, String title) {
        inventory = Bukkit.createInventory(this, size, Theme.title(title));
    }

    @Override
    public Inventory getInventory() { return inventory; }

    void button(int slot, ItemStack item, Consumer<ClickType> action) {
        inventory.setItem(slot, item);
        if (action != null) actions.put(slot, action);
    }

    void open(Player p) {
        // Small menus get a full backdrop, large ones only a bottom bar.
        int size = inventory.getSize();
        for (int i = size == 27 ? 0 : size - 9; i < size; i++) {
            if (inventory.getItem(i) == null) inventory.setItem(i, pane(i % 9 == 0 || i % 9 == 8));
        }
        p.openInventory(inventory);
    }

    static ItemStack pane(boolean accent) {
        ItemStack item = new ItemStack(accent ? Material.LIGHT_BLUE_STAINED_GLASS_PANE : Material.BLUE_STAINED_GLASS_PANE);
        ItemMeta meta = item.getItemMeta();
        meta.setHideTooltip(true);
        item.setItemMeta(meta);
        return item;
    }

    /** Opens menus one tick later: Bukkit forbids doing it inside a click event. */
    static void later(Runnable task) { Bukkit.getScheduler().runTask(plugin, task); }

    static final class Events implements Listener {
        @EventHandler
        public void click(InventoryClickEvent e) {
            if (!(e.getView().getTopInventory().getHolder(false) instanceof Menu menu)) return;
            int raw = e.getRawSlot();
            int size = menu.inventory.getSize();
            if (menu.deposit && e.getClick() != ClickType.DOUBLE_CLICK && (raw < 45 || raw >= size)) return;
            e.setCancelled(true);
            Consumer<ClickType> action = menu.actions.get(raw);
            if (action == null) return;
            Player p = (Player) e.getWhoClicked();
            ClickType type = e.getClick();
            later(() -> {
                // Ignore a second queued click after the menu was already left.
                if (p.getOpenInventory().getTopInventory().equals(menu.inventory)) action.accept(type);
            });
        }

        @EventHandler
        public void drag(InventoryDragEvent e) {
            if (!(e.getView().getTopInventory().getHolder(false) instanceof Menu menu)) return;
            int size = menu.inventory.getSize();
            if (!menu.deposit || e.getRawSlots().stream().anyMatch(s -> s >= 45 && s < size)) e.setCancelled(true);
        }

        @EventHandler
        public void close(InventoryCloseEvent e) {
            if (e.getInventory().getHolder(false) instanceof Menu menu && menu.onClose != null) {
                menu.onClose.accept((Player) e.getPlayer());
            }
        }
    }
}
