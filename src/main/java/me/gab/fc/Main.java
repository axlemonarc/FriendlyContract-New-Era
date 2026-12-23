package me.gab.fc;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;

public final class Main extends JavaPlugin {
    Economy economy;
    private Contracts contracts;
    private Missions missions;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        RegisteredServiceProvider<Economy> provider = getServer().getServicesManager().getRegistration(Economy.class);
        if (provider == null) {
            getLogger().severe("No Vault economy found (install EssentialsX or another provider). Disabling.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        economy = provider.getProvider();
        try {
            Menu.plugin = this;
            contracts = new Contracts(this);
            missions = new Missions(this);
        } catch (Exception e) {
            // Never run on unreadable data: a later save would overwrite it.
            getLogger().severe("Could not load data, disabling: " + e);
            contracts = null;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(new Menu.Events(), this);
        getServer().getPluginManager().registerEvents(contracts, this);
        getServer().getPluginManager().registerEvents(missions, this);
        getServer().getScheduler().runTaskTimer(this, contracts::expire, 20L, 20L * 60);
        getServer().getScheduler().runTaskTimer(this, missions::saveIfDirty, 600L, 600L);
    }

    @Override
    public void onDisable() {
        if (contracts != null) contracts.shutdown();
        if (missions != null) missions.saveIfDirty();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Players only.");
            return true;
        }
        if (command.getName().equals("missions")) missions.open(player);
        else contracts.command(player, args);
        return true;
    }

    YamlConfiguration load(String name) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        File file = new File(getDataFolder(), name);
        if (file.exists()) yaml.load(file);
        return yaml;
    }

    void save(YamlConfiguration yaml, String name) {
        try {
            File tmp = new File(getDataFolder(), name + ".tmp");
            yaml.save(tmp);
            Files.move(tmp.toPath(), new File(getDataFolder(), name).toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            getLogger().severe("SAVE FAILED for " + name + ": " + e);
        }
    }

    static Component text(String s, NamedTextColor color) {
        return Component.text(s, color).decoration(TextDecoration.ITALIC, false);
    }

    static void msg(Player p, String s, NamedTextColor color) {
        p.sendMessage(Theme.message(s, color));
    }

    static ItemStack icon(Material material, String name, NamedTextColor color, String... lore) {
        return label(new ItemStack(material), name, color, lore);
    }

    static ItemStack label(ItemStack item, String name, NamedTextColor color, String... lore) {
        ItemMeta meta = item.getItemMeta();
        // Red and green stay solid so Accept and Reject are unmistakable.
        meta.displayName(color == NamedTextColor.RED || color == NamedTextColor.GREEN
                ? text(name, color).decoration(TextDecoration.BOLD, true) : Theme.gradient(name));
        meta.lore(List.of(lore).stream().map(l -> Component.text("▸ ", Theme.BLUE)
                .append(Component.text(l, Theme.WHITE)).decoration(TextDecoration.ITALIC, false)).toList());
        item.setItemMeta(meta);
        return item;
    }

    static String pretty(String enumName) {
        StringBuilder out = new StringBuilder();
        for (String word : enumName.toLowerCase().split("_")) {
            if (!out.isEmpty()) out.append(' ');
            out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return out.toString();
    }
}
