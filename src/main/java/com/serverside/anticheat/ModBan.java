package com.serverside.anticheat;

import com.github.retrooper.packetevents.PacketEvents;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class ModBan extends JavaPlugin {

    private Signatures signatures;
    private ClientChecker checker;

    /** Translation key -> names of the banned mods that have it. Replaced as a whole, never changed. */
    private volatile Map<String, Set<String>> bannedKeys = Map.of();
    private volatile List<String> bannedBrands = List.of();
    private volatile List<String> bannedChannels = List.of();

    @Override
    public void onEnable() {
        importOldConfig();
        saveDefaultConfig();
        signatures = new Signatures(this);
        checker = new ClientChecker(this);
        reload();

        PacketEvents.getAPI().getEventManager().registerListener(checker);
        getServer().getPluginManager().registerEvents(checker, this);
        ModBanCommand command = new ModBanCommand(this);
        PluginCommand modban = getCommand("modban");
        modban.setExecutor(command);
        modban.setTabCompleter(command);

        if (getServer().getPluginManager().getPlugin("ServerSideAntiCheat") != null) {
            getLogger().warning("The old ServerSideAntiCheat jar is still in your plugins folder. Mod-BAN replaces it, so please delete it.");
        }
    }

    @Override
    public void onDisable() {
        if (checker != null) PacketEvents.getAPI().getEventManager().unregisterListener(checker);
    }

    /** 1.0 was called ServerSideAntiCheat, so its settings are in another folder. */
    private void importOldConfig() {
        File config = new File(getDataFolder(), "config.yml");
        File old = new File(getDataFolder().getParentFile(), "ServerSideAntiCheat/config.yml");
        if (config.exists() || !old.exists()) return;
        try {
            Files.createDirectories(getDataFolder().toPath());
            Files.copy(old.toPath(), config.toPath());
            getLogger().info("Copied your settings from the ServerSideAntiCheat folder.");
        } catch (IOException e) {
            getLogger().warning("Could not copy your old settings: " + e.getMessage());
        }
    }

    /** Reads the config, and looks up mods that aren't known yet in the background. */
    public void reload() {
        reloadConfig();
        bannedBrands = lower(getConfig().getStringList("banned-brands"));
        bannedChannels = lower(getConfig().getStringList("banned-channels"));
        rebuildKeys();
        lookUp(signatures.missing(getBannedMods()), null);
    }

    private static List<String> lower(List<String> list) {
        List<String> result = new ArrayList<>();
        for (String s : list) if (!s.isBlank()) result.add(s.trim().toLowerCase(Locale.ROOT));
        return List.copyOf(result);
    }

    /** Looks mods up on Modrinth off the main thread, then runs whenDone on the main thread. */
    public void lookUp(Collection<String> ids, Runnable whenDone) {
        if (ids.isEmpty()) {
            if (whenDone != null) whenDone.run();
            return;
        }
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            for (String id : ids) {
                String problem = signatures.fetch(id);
                if (problem != null) getLogger().warning("Can't detect '" + id + "': " + problem);
            }
            if (!isEnabled()) return;
            Bukkit.getScheduler().runTask(this, () -> {
                signatures.save();
                rebuildKeys();
                if (whenDone != null) whenDone.run();
            });
        });
    }

    private void rebuildKeys() {
        Map<String, Set<String>> keys = new LinkedHashMap<>();
        for (String id : getBannedMods()) {
            for (String key : signatures.keys(id)) {
                // Mods built on each other share keys: say "Freecam", not "Freecam, Freecam+"
                String name = signatures.name(id);
                Set<String> names = keys.computeIfAbsent(key, k -> new LinkedHashSet<>());
                if (names.stream().noneMatch(name::startsWith)) {
                    names.removeIf(other -> other.startsWith(name));
                    names.add(name);
                }
            }
        }
        // Settings from 1.0 don't have this list yet, so they get the default one
        ConfigurationSection other = (getConfig().isSet("other-mods") || getConfig().getDefaults() == null
                ? getConfig() : getConfig().getDefaults()).getConfigurationSection("other-mods");
        if (other != null) {
            for (String name : other.getKeys(false)) {
                String key = other.getString(name, "");
                if (Signatures.usable(key)) {
                    keys.computeIfAbsent(key, k -> new LinkedHashSet<>()).add(name);
                } else {
                    getLogger().warning("other-mods: '" + name + "' needs a translation key of 5 to 45 characters.");
                }
            }
        }
        bannedKeys = keys;
    }

    public List<String> getBannedMods() {
        return new ArrayList<>(new LinkedHashSet<>(lower(getConfig().getStringList("banned-mod-ids"))));
    }

    public void setBannedMods(List<String> ids) {
        getConfig().set("banned-mod-ids", ids);
        saveConfig();
        rebuildKeys();
    }

    public Signatures getSignatures() { return signatures; }
    public ClientChecker getChecker() { return checker; }
    public Map<String, Set<String>> getBannedKeys() { return bannedKeys; }
    public List<String> getBannedBrands() { return bannedBrands; }
    public List<String> getBannedChannels() { return bannedChannels; }

    /** Acts on what was found. Main thread only. */
    public void punish(Player player, Collection<String> found) {
        if (!player.isOnline() || player.hasPermission("modban.bypass")) return;
        String reason = String.join(", ", found);
        boolean kick = !"alert".equalsIgnoreCase(getConfig().getString("action", "kick"));
        alert(player.getName() + (kick ? " was kicked for: " : " is using: ") + reason);
        if (kick) {
            String message = getConfig().getString("kick-message", "&cPlease remove this mod to play here: &e%reason%");
            player.kickPlayer(ChatColor.translateAlternateColorCodes('&', message.replace("%reason%", reason)));
        }
    }

    public void alert(String text) {
        getLogger().info(text);
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (staff.hasPermission("modban.alerts")) staff.sendMessage("§c[Mod-BAN] §f" + text);
        }
    }
}
