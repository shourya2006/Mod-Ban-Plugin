package com.serverside.anticheat;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Knows which translation keys belong to which mod. Keys for the default mods come with
 * the plugin; others are read from the mod's own files on Modrinth once and then kept.
 */
public class Signatures {

    private static final String API = "https://api.modrinth.com/v2/project/";
    private static final Pattern LANG = Pattern.compile("assets/([^/]+)/lang/en_us\\.json");
    private static final Set<String> SERVER_SIDE = Set.of("bukkit", "spigot", "paper", "purpur", "folia", "sponge",
            "velocity", "waterfall", "bungeecord", "datapack", "minecraft");
    private static final int MAX_JAR = 60_000_000;

    private record Mod(String name, List<String> keys) {}

    private final ModBan plugin;
    private final File file;
    private final Map<String, Mod> mods = new ConcurrentHashMap<>();

    public Signatures(ModBan plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "signatures.yml");
        InputStream bundled = plugin.getResource("signatures.yml");
        if (bundled != null) read(YamlConfiguration.loadConfiguration(new InputStreamReader(bundled, StandardCharsets.UTF_8)));
        if (file.exists()) read(YamlConfiguration.loadConfiguration(file));
    }

    private void read(YamlConfiguration yaml) {
        for (String id : yaml.getKeys(false)) {
            List<String> keys = new ArrayList<>(yaml.getStringList(id + ".keys"));
            keys.removeIf(key -> !usable(key));
            if (!keys.isEmpty()) mods.put(id, new Mod(yaml.getString(id + ".name", id), keys));
        }
    }

    public void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        mods.forEach((id, mod) -> {
            yaml.set(id + ".name", mod.name());
            yaml.set(id + ".keys", mod.keys());
        });
        try {
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save signatures.yml: " + e.getMessage());
        }
    }

    /** The anvil name box fits 50 characters, and 4 are needed to recognise the answer. */
    public static boolean usable(String key) {
        return key != null && key.length() >= 5 && key.length() <= 45 && key.chars().allMatch(c -> c > 32 && c < 127);
    }

    public List<String> keys(String id) {
        Mod mod = mods.get(id);
        return mod == null ? List.of() : mod.keys();
    }

    public String name(String id) {
        Mod mod = mods.get(id);
        return mod == null ? id : mod.name();
    }

    public List<String> missing(Collection<String> ids) {
        List<String> result = new ArrayList<>(ids);
        result.removeIf(mods::containsKey);
        return result;
    }

    /** Looks a mod up on Modrinth. Returns null if it can now be detected, or else what went wrong. */
    public String fetch(String id) {
        if (!id.matches("[a-z0-9!@$()`.+,_\"-]{2,64}") || id.contains(".")) return "that isn't a Modrinth ID";
        try {
            byte[] project = get(API + id, 5_000_000);
            if (project == null) return "there is no project with this ID on Modrinth";
            String name = JsonParser.parseString(new String(project, StandardCharsets.UTF_8)).getAsJsonObject().get("title").getAsString();
            byte[] list = get(API + id + "/version", 50_000_000);
            if (list == null) return "Modrinth has no versions of it";

            List<Map<String, String>> languages = new ArrayList<>();
            for (String url : pickFiles(JsonParser.parseString(new String(list, StandardCharsets.UTF_8)).getAsJsonArray())) {
                byte[] jar = get(url, MAX_JAR);
                if (jar == null) continue;
                Map<String, String> language = readLanguage(jar);
                if (!language.isEmpty()) languages.add(language);
            }
            List<String> keys = chooseKeys(languages, id);
            if (keys.isEmpty()) return "the mod has no translations to look for";
            mods.put(id, new Mod(name, keys));
            return null;
        } catch (IOException | RuntimeException e) {
            return "Modrinth could not be read (" + e + "). Try /modban update later";
        }
    }

    /** Up to 5 files: the newest for each loader, and some older ones, since players use all kinds of versions. */
    private static List<String> pickFiles(JsonArray versions) {
        List<String> all = new ArrayList<>();
        Map<String, String> newest = new LinkedHashMap<>();
        for (JsonElement element : versions) {
            JsonObject version = element.getAsJsonObject();
            String url = null;
            for (JsonElement f : version.getAsJsonArray("files")) {
                JsonObject candidate = f.getAsJsonObject();
                if (url == null || candidate.get("primary").getAsBoolean()) url = candidate.get("url").getAsString();
            }
            if (url == null) continue;
            boolean client = false;
            for (JsonElement loader : version.getAsJsonArray("loaders")) {
                if (SERVER_SIDE.contains(loader.getAsString())) continue;
                client = true;
                if (newest.size() < 3) newest.putIfAbsent(loader.getAsString(), url);
            }
            if (client) all.add(url);
        }
        List<String> result = new ArrayList<>(new java.util.LinkedHashSet<>(newest.values()));
        for (int i = 1; i <= 2 && !all.isEmpty(); i++) {
            String older = all.get(Math.min(all.size() - 1, all.size() * i / 3));
            if (!result.contains(older)) result.add(older);
        }
        return result;
    }

    private static Map<String, String> readLanguage(byte[] jar) throws IOException {
        Map<String, String> result = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(jar))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                Matcher m = LANG.matcher(entry.getName());
                if (!m.matches() || m.group(1).equals("minecraft")) continue;
                try {
                    JsonObject json = JsonParser.parseString(new String(zip.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
                    for (Map.Entry<String, JsonElement> e : json.entrySet()) {
                        if (e.getValue().isJsonPrimitive()) result.put(e.getKey(), e.getValue().getAsString());
                    }
                } catch (RuntimeException ignored) {
                    // a broken language file; the game can't read it either
                }
            }
        }
        return result;
    }

    /** Picks up to 3 keys that together cover as many of the mod's versions as possible. */
    static List<String> chooseKeys(List<Map<String, String>> languages, String id) {
        String plain = id.replaceAll("[^a-z0-9]", "");
        Set<Integer> open = new HashSet<>();
        for (int i = 0; i < languages.size(); i++) open.add(i);
        List<String> chosen = new ArrayList<>();
        while (!open.isEmpty() && chosen.size() < 3) {
            Map<String, Integer> score = new LinkedHashMap<>();
            for (int i : open) {
                languages.get(i).forEach((key, value) -> {
                    // A translation that equals its key, or can't be typed in an anvil, proves nothing
                    if (usable(key) && value.length() >= 3 && !value.equals(key) && value.chars().allMatch(c -> c >= 32 && c != '§' && c != 127)
                            && !value.contains("%") && key.contains(".")) score.merge(key, 1, Integer::sum);
                });
            }
            if (score.isEmpty()) break;
            String best = score.entrySet().stream().max(Comparator
                    .comparingInt((Map.Entry<String, Integer> e) -> e.getValue())
                    .thenComparing(e -> e.getKey().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "").contains(plain))
                    .thenComparing(e -> -e.getKey().length())
                    .thenComparing(Map.Entry::getKey)).get().getKey();
            chosen.add(best);
            open.removeIf(i -> languages.get(i).containsKey(best));
        }
        return chosen;
    }

    /** Downloads a file, or returns null if it doesn't exist. */
    private static byte[] get(String url, int limit) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(20_000);
        connection.setRequestProperty("User-Agent", "Mod-BAN plugin (modrinth.com/plugin/mod-ban)");
        try {
            int code = connection.getResponseCode();
            if (code == 404) return null;
            if (code != 200) throw new IOException("HTTP " + code);
            try (InputStream in = connection.getInputStream()) {
                byte[] data = in.readNBytes(limit + 1);
                if (data.length > limit) throw new IOException("file is too large");
                return data;
            }
        } finally {
            connection.disconnect();
        }
    }
}
