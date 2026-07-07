package com.rvcvc.library;

import com.rvcvc.RvcVoiceChat;
import com.rvcvc.setup.Downloads;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The online voice catalogs. Each catalog ("source") is a plain {@code index.json}:
 * <pre>
 * {
 *   "formatVersion": 1,
 *   "name": "My voices",
 *   "voices": [
 *     {"id": "villager", "name": "Villager", "author": "...",
 *      "url": "https://.../villager.zip", "sha256": "...", "size": 111222333}
 *   ]
 * }
 * </pre>
 *
 * <p>Default sources are baked into the mod; players can add their own catalog URLs, which
 * persist in {@code config/rvcvc/voice_sources.json} (a JSON array of URLs). Voice ids are
 * restricted to {@code [a-z0-9_-]} because they become folder names under {@code voices/}.
 */
public final class VoiceLibrary {

    /** Baked-in catalogs (see voice-dist/README.md for how they are published). */
    private static final List<String> DEFAULT_SOURCES = List.of(
            "https://huggingface.co/SarusM/rvcvc-voices/resolve/main/index-official.json",
            "https://huggingface.co/SarusM/rvcvc-voices/resolve/main/index-community.json");

    private static final int MAX_INDEX_BYTES = 2 * 1024 * 1024;
    private static final Gson GSON = new Gson();

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "RVC-VoiceLibrary");
        t.setDaemon(true);
        return t;
    });

    private static volatile List<RemoteVoice> voices = List.of();
    private static volatile boolean loading;
    private static volatile int okSources;
    private static volatile int failedSources;

    private VoiceLibrary() {}

    public static List<RemoteVoice> voices() {
        return voices;
    }

    public static boolean isLoading() {
        return loading;
    }

    public static int okSources() {
        return okSources;
    }

    public static int failedSources() {
        return failedSources;
    }

    /** Baked-in defaults plus the player's own catalog URLs, deduplicated, in order. */
    public static List<String> sources() {
        Set<String> all = new LinkedHashSet<>(DEFAULT_SOURCES);
        try {
            Path file = sourcesFile();
            if (Files.isRegularFile(file)) {
                JsonArray arr = GSON.fromJson(Files.readString(file), JsonArray.class);
                if (arr != null) {
                    for (JsonElement e : arr) {
                        if (e.isJsonPrimitive()) {
                            all.add(e.getAsString());
                        }
                    }
                }
            }
        } catch (Exception e) {
            RvcVoiceChat.LOGGER.warn("[RVC] Ignoring malformed voice_sources.json", e);
        }
        return List.copyOf(all);
    }

    /** Persist a player-added catalog URL. Returns false when the URL is obviously invalid. */
    public static synchronized boolean addSource(String url) {
        url = url == null ? "" : url.trim();
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            return false;
        }
        List<String> user = new ArrayList<>(sources());
        user.removeAll(DEFAULT_SOURCES);
        if (user.contains(url)) {
            return true;
        }
        user.add(url);
        JsonArray arr = new JsonArray();
        user.forEach(arr::add);
        try {
            Files.createDirectories(sourcesFile().getParent());
            Files.writeString(sourcesFile(), GSON.toJson(arr));
        } catch (Exception e) {
            RvcVoiceChat.LOGGER.warn("[RVC] Failed to write voice_sources.json", e);
            return false;
        }
        return true;
    }

    /** Re-fetch every catalog off-thread; poll {@link #isLoading()} and {@link #voices()}. */
    public static void refresh() {
        if (loading) {
            return;
        }
        loading = true;
        EXEC.submit(() -> {
            List<RemoteVoice> collected = new ArrayList<>();
            int ok = 0;
            int failed = 0;
            for (String source : sources()) {
                try {
                    parseIndex(Downloads.readString(source, MAX_INDEX_BYTES), collected);
                    ok++;
                } catch (Exception e) {
                    failed++;
                    RvcVoiceChat.LOGGER.warn("[RVC] Voice catalog {} failed: {}", source, e.getMessage());
                }
            }
            okSources = ok;
            failedSources = failed;
            voices = List.copyOf(collected);
            loading = false;
        });
    }

    private static void parseIndex(String json, List<RemoteVoice> out) {
        JsonObject root = GSON.fromJson(json, JsonObject.class);
        String catalogName = root.has("name") ? root.get("name").getAsString() : "";
        if (!(root.get("voices") instanceof JsonArray arr)) {
            throw new IllegalArgumentException("no 'voices' array");
        }
        for (JsonElement e : arr) {
            if (!(e instanceof JsonObject v)) {
                continue;
            }
            String id = v.has("id") ? v.get("id").getAsString().toLowerCase(Locale.ROOT) : "";
            // The id becomes a folder name under voices/ — reject anything path-unsafe.
            if (!id.matches("[a-z0-9_-]{1,64}") || !v.has("url") || !v.has("sha256") || !v.has("size")) {
                RvcVoiceChat.LOGGER.warn("[RVC] Skipping malformed catalog entry '{}'", id);
                continue;
            }
            out.add(new RemoteVoice(id,
                    v.has("name") ? v.get("name").getAsString() : id,
                    v.has("author") ? v.get("author").getAsString() : "",
                    v.get("url").getAsString(),
                    v.get("sha256").getAsString(),
                    v.get("size").getAsLong(),
                    catalogName));
        }
    }

    private static Path sourcesFile() {
        return RvcVoiceChat.configDir().resolve("voice_sources.json");
    }
}
