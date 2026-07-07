package com.rvcvc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Client settings ({@code config/rvcvc/settings.json}), edited via the in-game GUI.
 *
 * <p>Plain gson instead of a loader config API so the same code runs on NeoForge and
 * Fabric. Loaded lazily on first read; every setter persists immediately.
 */
public final class RvcConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static volatile boolean loaded;
    private static volatile boolean showHud = true;

    private RvcConfig() {}

    public static boolean isHudEnabled() {
        load();
        return showHud;
    }

    /** GUI toggle: updates the value and persists it to the config file. */
    public static void setHudEnabled(boolean value) {
        load();
        showHud = value;
        save();
    }

    private static Path file() {
        return RvcVoiceChat.configDir().resolve("settings.json");
    }

    private static synchronized void load() {
        if (loaded) {
            return;
        }
        try {
            Path file = file();
            if (Files.isRegularFile(file)) {
                JsonObject json = GSON.fromJson(Files.readString(file), JsonObject.class);
                if (json != null && json.has("showHudIndicator")) {
                    showHud = json.get("showHudIndicator").getAsBoolean();
                }
            }
        } catch (Exception e) {
            RvcVoiceChat.LOGGER.warn("[RVC] Failed to read settings.json — using defaults", e);
        }
        loaded = true;
    }

    private static synchronized void save() {
        try {
            JsonObject json = new JsonObject();
            json.addProperty("showHudIndicator", showHud);
            Files.createDirectories(file().getParent());
            Files.writeString(file(), GSON.toJson(json));
        } catch (Exception e) {
            RvcVoiceChat.LOGGER.warn("[RVC] Failed to write settings.json", e);
        }
    }
}
