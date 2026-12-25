package com.serverside.anticheat;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

public class ModBanCommand implements TabExecutor {

    private final ModBan plugin;

    public ModBanCommand(ModBan plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String action = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        switch (action) {
            case "list": list(sender); break;
            case "add": add(sender, args); break;
            case "remove": remove(sender, args); break;
            case "check": check(sender, args); break;
            case "update": update(sender); break;
            case "reload":
                plugin.reload();
                sender.sendMessage("§aMod-BAN reloaded.");
                break;
            default:
                sender.sendMessage("§c§lMod-BAN");
                sender.sendMessage("§e/modban list §7- Show the banned mods");
                sender.sendMessage("§e/modban add <modrinth id> §7- Ban a mod");
                sender.sendMessage("§e/modban remove <modrinth id> §7- Allow it again");
                sender.sendMessage("§e/modban check <player> §7- See what a player is using, without kicking");
                sender.sendMessage("§e/modban update §7- Look all banned mods up on Modrinth again");
                sender.sendMessage("§e/modban reload §7- Reload config.yml");
        }
        return true;
    }

    /** Accepts an ID or a pasted page address. */
    private static String id(String text) {
        String id = text.toLowerCase(Locale.ROOT).replaceAll("[?#].*$", "").replaceAll("/+$", "");
        return id.substring(id.lastIndexOf('/') + 1);
    }

    private void list(CommandSender sender) {
        List<String> ids = plugin.getBannedMods();
        sender.sendMessage("§c§lBanned mods §7(" + ids.size() + ")");
        for (String id : ids) {
            boolean ready = !plugin.getSignatures().keys(id).isEmpty();
            sender.sendMessage("§f" + plugin.getSignatures().name(id) + " §7(" + id + ")" + (ready ? "" : " §c- can't be detected, see the console"));
        }
    }

    private void add(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage("§cUsage: /modban add <modrinth id>");
            return;
        }
        String id = id(args[1]);
        if (plugin.getBannedMods().contains(id)) {
            sender.sendMessage("§e" + id + " is already banned.");
            return;
        }
        sender.sendMessage("§7Looking up " + id + " on Modrinth...");
        plugin.lookUp(plugin.getSignatures().missing(List.of(id)), () -> {
            if (plugin.getSignatures().keys(id).isEmpty()) {
                sender.sendMessage("§c" + id + " was not added, because it can't be detected. The console says why.");
                return;
            }
            List<String> ids = plugin.getBannedMods();
            if (!ids.contains(id)) ids.add(id);
            plugin.setBannedMods(ids);
            sender.sendMessage("§a" + plugin.getSignatures().name(id) + " is now banned. §7Players are checked when they join.");
        });
    }

    private void remove(CommandSender sender, String[] args) {
        List<String> ids = plugin.getBannedMods();
        if (args.length < 2 || !ids.remove(id(args[1]))) {
            sender.sendMessage(args.length < 2 ? "§cUsage: /modban remove <modrinth id>" : "§c" + id(args[1]) + " isn't on the list.");
            return;
        }
        plugin.setBannedMods(ids);
        sender.sendMessage("§a" + plugin.getSignatures().name(id(args[1])) + " is allowed again.");
    }

    private void check(CommandSender sender, String[] args) {
        Player player = args.length < 2 ? null : Bukkit.getPlayerExact(args[1]);
        if (player == null) {
            sender.sendMessage(args.length < 2 ? "§cUsage: /modban check <player>" : "§c" + args[1] + " isn't online.");
            return;
        }
        sender.sendMessage("§7Checking " + player.getName() + "...");
        plugin.getChecker().check(player, result -> {
            Set<String> found = new TreeSet<>(plugin.getChecker().brandAndChannels(player));
            if (result != null) found.addAll(result.found());
            sender.sendMessage("§f" + player.getName() + " §7plays with §f" + plugin.getChecker().brand(player));
            sender.sendMessage(!found.isEmpty() ? "§cBanned mods found: " + String.join(", ", found)
                    : result != null && result.answered() ? "§aNo banned mods found."
                    : "§eTheir game didn't answer the check, so mods can't be ruled out.");
        });
    }

    private void update(CommandSender sender) {
        List<String> ids = plugin.getBannedMods();
        sender.sendMessage("§7Looking up " + ids.size() + " mods on Modrinth...");
        plugin.lookUp(ids, () -> sender.sendMessage("§aDone. §7See §e/modban list"));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> options = new ArrayList<>();
        if (args.length == 1) options.addAll(List.of("list", "add", "remove", "check", "update", "reload"));
        else if (args.length == 2 && args[0].equalsIgnoreCase("remove")) options.addAll(plugin.getBannedMods());
        else if (args.length == 2 && args[0].equalsIgnoreCase("check")) Bukkit.getOnlinePlayers().forEach(p -> options.add(p.getName()));
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        options.removeIf(o -> !o.toLowerCase(Locale.ROOT).startsWith(typed));
        return options;
    }
}
