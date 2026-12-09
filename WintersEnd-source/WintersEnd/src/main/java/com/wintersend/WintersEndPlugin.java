package com.wintersend;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class WintersEndPlugin extends JavaPlugin implements TabExecutor {

    private NamespacedKey itemKey;

    @Override
    public void onEnable() {
        itemKey = new NamespacedKey(this, "winters_end");
        getServer().getPluginManager().registerEvents(new WintersEndListener(this), this);
        var cmd = getCommand("wintersend");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
        getLogger().info("Winter's End has awakened.");
    }

    public NamespacedKey getItemKey() {
        return itemKey;
    }

    public boolean isWintersEnd(ItemStack item) {
        if (item == null || item.getType() != Material.NETHERITE_AXE || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(itemKey, PersistentDataType.BYTE);
    }

    private static Component line(String text, TextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    public ItemStack createItem() {
        ItemStack item = new ItemStack(Material.NETHERITE_AXE);
        ItemMeta meta = item.getItemMeta();

        meta.displayName(Component.text("Winter's End", NamedTextColor.AQUA)
                .decoration(TextDecoration.BOLD, true)
                .decoration(TextDecoration.ITALIC, false));

        List<Component> lore = new ArrayList<>();
        lore.add(line("Legendary Weapon", NamedTextColor.GOLD));
        lore.add(Component.empty());
        lore.add(line("An ancient axe forged during the first winter", NamedTextColor.GRAY));
        lore.add(line("of the Rift. Its blade holds an eternal frost", NamedTextColor.GRAY));
        lore.add(line("capable of freezing anything it touches.", NamedTextColor.GRAY));
        lore.add(line("When Winter's End awakens, even the strongest", NamedTextColor.GRAY));
        lore.add(line("warriors will feel the cold.", NamedTextColor.GRAY));
        lore.add(Component.empty());
        lore.add(line("Eternal Frost (Passive)", NamedTextColor.AQUA));
        lore.add(line(" Every 3rd hit applies Slowness II for 3s.", NamedTextColor.DARK_AQUA));
        lore.add(line("Frozen Heart (Passive)", NamedTextColor.AQUA));
        lore.add(line(" Resistance I while held. Below 4 hearts:", NamedTextColor.DARK_AQUA));
        lore.add(line(" Absorption II for 4s. (45s cooldown)", NamedTextColor.DARK_AQUA));
        lore.add(line("Frost Slam (Right Click)", NamedTextColor.AQUA));
        lore.add(line(" Freeze enemies for 2s, 4 damage. (30s cooldown)", NamedTextColor.DARK_AQUA));
        lore.add(line("Absolute Zero (Sneak + Right Click)", NamedTextColor.AQUA));
        lore.add(line(" 15-block snowstorm for 8s, ice spikes deal", NamedTextColor.DARK_AQUA));
        lore.add(line(" 8 damage each. (120s cooldown)", NamedTextColor.DARK_AQUA));
        meta.lore(lore);

        meta.setUnbreakable(true);
        meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE);
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.BYTE, (byte) 1);

        item.setItemMeta(meta);
        return item;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || !args[0].equalsIgnoreCase("give")) {
            sender.sendMessage(Component.text("Usage: /wintersend give [player]", NamedTextColor.RED));
            return true;
        }
        if (!sender.hasPermission("wintersend.give")) {
            sender.sendMessage(Component.text("You don't have permission.", NamedTextColor.RED));
            return true;
        }
        Player target;
        if (args.length >= 2) {
            target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                sender.sendMessage(Component.text("Player not found.", NamedTextColor.RED));
                return true;
            }
        } else if (sender instanceof Player p) {
            target = p;
        } else {
            sender.sendMessage(Component.text("Console must specify a player.", NamedTextColor.RED));
            return true;
        }
        var leftover = target.getInventory().addItem(createItem());
        leftover.values().forEach(i -> target.getWorld().dropItemNaturally(target.getLocation(), i));
        target.sendMessage(Component.text("You have received Winter's End.", NamedTextColor.AQUA));
        if (target != sender) {
            sender.sendMessage(Component.text("Gave Winter's End to " + target.getName() + ".", NamedTextColor.AQUA));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return "give".startsWith(args[0].toLowerCase(Locale.ROOT)) ? List.of("give") : List.of();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("give")) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return Bukkit.getOnlinePlayers().stream().map(Player::getName)
                    .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
        }
        return List.of();
    }
}
