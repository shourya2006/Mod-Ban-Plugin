package com.serverside.anticheat;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.UserDisconnectEvent;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.configuration.client.WrapperConfigClientPluginMessage;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientNameItem;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPluginMessage;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerCloseWindow;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerOpenWindow;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWindowItems;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/**
 * Finds banned mods in three ways: the client's brand, the channels it registers, and the
 * translations it knows. For the last one the client is shown an item in an anvil that is
 * opened and closed within one packet burst. The item's name is a translation key of the mod,
 * and the game answers with the text of the name box: the key itself if the mod isn't there,
 * the translated text if it is.
 */
public class ClientChecker extends PacketListenerAbstract implements Listener {

    private static final int WINDOW = 125; // the server itself only uses 1 to 100
    private static final int ANVIL = 8;    // menu type, the same since 1.20.3
    private static final int MAX_TRIES = 3;
    private static final String END_KEY = "modban.end.of.check";

    /** How a check ended. */
    public record Result(boolean answered, Set<String> found) {}

    private static class Client {
        volatile String brand;
        final Set<String> channels = ConcurrentHashMap.newKeySet();
        final Set<String> punishedFor = ConcurrentHashMap.newKeySet();
        volatile Check check;
        volatile Result last;
    }

    private static class Check {
        final String id;
        final List<String> keys;
        final Map<String, Set<String>> names;
        final Set<String> found = new LinkedHashSet<>();
        final Consumer<Result> whenDone;
        int tries;

        Check(Map<String, Set<String>> banned, Consumer<Result> whenDone) {
            this.names = banned;
            this.keys = new ArrayList<>(banned.keySet());
            this.keys.add(END_KEY); // no mod has it, so every client sends it back as it is
            this.whenDone = whenDone;
            ThreadLocalRandom random = ThreadLocalRandom.current();
            this.id = "" + (char) ('A' + random.nextInt(26)) + (char) ('a' + random.nextInt(26));
        }

        String text(int index) {
            return id + (char) ('0' + index / 64) + (char) ('0' + index % 64) + keys.get(index);
        }
    }

    private final ModBan plugin;
    private final Map<UUID, Client> clients = new ConcurrentHashMap<>();

    public ClientChecker(ModBan plugin) {
        this.plugin = plugin;
    }

    private Client client(UUID id) {
        return clients.computeIfAbsent(id, k -> new Client());
    }

    // ------------------------------------------------------------------ packets (network threads)

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        UUID id = event.getUser() == null ? null : event.getUser().getUUID();
        if (id == null) return;
        if (event.getPacketType() == PacketType.Play.Client.NAME_ITEM) {
            Client client = clients.get(id);
            Check check = client == null ? null : client.check;
            if (check != null && answer(id, client, check, new WrapperPlayClientNameItem(event).getItemName())) {
                event.setCancelled(true);
            }
        } else if (event.getPacketType() == PacketType.Configuration.Client.PLUGIN_MESSAGE) {
            WrapperConfigClientPluginMessage message = new WrapperConfigClientPluginMessage(event);
            pluginMessage(id, message.getChannelName(), message.getData());
        } else if (event.getPacketType() == PacketType.Play.Client.PLUGIN_MESSAGE) {
            WrapperPlayClientPluginMessage message = new WrapperPlayClientPluginMessage(event);
            pluginMessage(id, message.getChannelName(), message.getData());
        }
    }

    @Override
    public void onUserDisconnect(UserDisconnectEvent event) {
        if (event.getUser().getUUID() != null) {
            UUID id = event.getUser().getUUID();
            // A player who reconnects quickly may already be back
            if (Bukkit.getPlayer(id) == null) clients.remove(id);
        }
    }

    private void pluginMessage(UUID id, String channel, byte[] data) {
        if (channel.equals("minecraft:brand")) {
            String text = new String(data, StandardCharsets.UTF_8);
            client(id).brand = text.isEmpty() ? "" : text.substring(1); // the first byte is the length
        } else if (channel.equals("minecraft:register")) {
            Client client = client(id);
            for (String name : new String(data, StandardCharsets.UTF_8).split("\0")) {
                if (!name.isEmpty() && name.length() <= 256 && client.channels.size() < 1000) client.channels.add(name.toLowerCase(Locale.ROOT));
            }
        } else {
            return;
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player player = Bukkit.getPlayer(id);
            if (player != null) checkBrandAndChannels(player);
        });
    }

    /** Handles an anvil text. Returns true if it was an answer to our check. */
    private boolean answer(UUID id, Client client, Check check, String text) {
        if (text == null || text.length() < 5 || !text.startsWith(check.id)) return false;
        int index = (text.charAt(2) - '0') * 64 + text.charAt(3) - '0';
        if (index < 0 || index >= check.keys.size() || text.charAt(3) < '0') return false;
        String expected = check.text(index);
        if (check.keys.get(index).equals(END_KEY)) {
            Bukkit.getScheduler().runTask(plugin, () -> finish(id, client, check, true));
        } else if (!expected.startsWith(text)) { // a shortened key is no proof either
            synchronized (check.found) {
                check.found.addAll(check.names.get(check.keys.get(index)));
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ main thread

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        long delay = Math.max(1, Math.min(1200, (long) (plugin.getConfig().getDouble("check.delay-seconds", 2) * 20)));
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline() || player.hasPermission("modban.bypass")) return;
            checkBrandAndChannels(player);
            if (player.isOnline()) check(player, null);
        }, delay);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        clients.remove(event.getPlayer().getUniqueId());
    }

    private void checkBrandAndChannels(Player player) {
        Client client = clients.get(player.getUniqueId());
        if (client == null) return;
        Set<String> found = brandAndChannels(client);
        found.removeIf(reason -> !client.punishedFor.add(reason)); // once per visit
        if (!found.isEmpty()) plugin.punish(player, found);
    }

    private Set<String> brandAndChannels(Client client) {
        Set<String> found = new LinkedHashSet<>();
        String brand = client.brand == null ? "" : client.brand.toLowerCase(Locale.ROOT);
        for (String banned : plugin.getBannedBrands()) if (brand.contains(banned)) found.add("client " + banned);
        for (String banned : plugin.getBannedChannels()) if (client.channels.contains(banned)) found.add("mod channel " + banned);
        return found;
    }

    /** Starts a translation check. The callback, if any, gets the result instead of the player being punished. */
    public void check(Player player, Consumer<Result> whenDone) {
        Client client = client(player.getUniqueId());
        if (plugin.getBannedKeys().isEmpty() || client.check != null) {
            if (whenDone != null) whenDone.accept(client.last);
            return;
        }
        client.check = new Check(plugin.getBannedKeys(), whenDone);
        send(player, client, client.check, 0);
    }

    private void send(Player player, Client client, Check check, int waited) {
        if (client.check != check || !player.isOnline()) return;
        // Don't close a chest the player is looking at; wait up to 30 seconds
        InventoryType open = player.getOpenInventory().getType();
        if (open != InventoryType.CRAFTING && open != InventoryType.CREATIVE && waited < 30) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> send(player, client, check, waited + 1), 20L);
            return;
        }
        check.tries++;
        User user = PacketEvents.getAPI().getPlayerManager().getUser(player);
        if (user == null) return;
        for (int i = 0; i < check.keys.size(); i++) {
            String key = check.keys.get(i);
            Component name = Component.text(check.text(i).substring(0, 4)).append(Component.translatable(key));
            ItemStack item = ItemStack.builder().type(ItemTypes.NAME_TAG).amount(1).component(ComponentTypes.CUSTOM_NAME, name).build();
            user.writePacket(new WrapperPlayServerOpenWindow(WINDOW, ANVIL, Component.empty()));
            user.writePacket(new WrapperPlayServerWindowItems(WINDOW, 0, List.of(item, ItemStack.EMPTY, ItemStack.EMPTY), ItemStack.EMPTY));
            user.writePacket(new WrapperPlayServerCloseWindow(WINDOW));
        }
        user.flushPackets();
        int attempt = check.tries;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (client.check != check || check.tries != attempt) return;
            if (attempt < MAX_TRIES) send(player, client, check, 0);
            else finish(player.getUniqueId(), client, check, false);
        }, 100L);
    }

    private void finish(UUID id, Client client, Check check, boolean answered) {
        if (client.check != check) return;
        client.check = null;
        Set<String> found;
        synchronized (check.found) {
            found = new TreeSet<>(check.found);
        }
        client.last = new Result(answered, found);
        if (check.whenDone != null) {
            check.whenDone.accept(client.last);
            return;
        }
        Player player = Bukkit.getPlayer(id);
        if (player == null) return;
        if (!found.isEmpty()) {
            plugin.punish(player, found);
        } else if (!answered && plugin.getConfig().getBoolean("check.alert-no-answer", false)) {
            plugin.alert(player.getName() + "'s game didn't answer the mod check.");
        }
    }

    public String brand(Player player) {
        Client client = clients.get(player.getUniqueId());
        return client == null || client.brand == null ? "unknown" : client.brand;
    }

    public Collection<String> brandAndChannels(Player player) {
        Client client = clients.get(player.getUniqueId());
        return client == null ? List.of() : brandAndChannels(client);
    }
}
