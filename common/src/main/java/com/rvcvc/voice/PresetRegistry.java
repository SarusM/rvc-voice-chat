package com.rvcvc.voice;

import com.rvcvc.RvcVoiceChat;
import com.google.gson.Gson;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Scans {@code config/rvcvc/presets/} for non-AI effect presets. Each folder must contain a
 * {@code preset.json}; {@code icon.png} is optional. On the very first run the bundled
 * built-in presets are extracted here, so players see ready-made examples they can copy.
 */
public final class PresetRegistry {

    private static final Gson GSON = new Gson();
    private static final List<VoicePreset> PRESETS = new ArrayList<>();

    /** Built-ins bundled in the mod jar under assets/rvcvc/presets/. */
    private static final List<String> BUILTINS = List.of(
            "helium", "chipmunk", "deep", "demon", "robot", "telephone", "cave", "megaphone");

    private PresetRegistry() {}

    public static synchronized List<VoicePreset> presets() {
        return List.copyOf(PRESETS);
    }

    public static synchronized void reload() {
        PRESETS.clear();
        Path base = RvcVoiceChat.configDir().resolve("presets");
        ensureBuiltins(base);
        try (Stream<Path> dirs = Files.list(base)) {
            dirs.filter(Files::isDirectory).sorted().forEach(PresetRegistry::tryLoad);
        } catch (IOException e) {
            RvcVoiceChat.LOGGER.error("[RVC] Failed listing presets in {}", base, e);
        }
        RvcVoiceChat.LOGGER.info("[RVC] Loaded {} preset(s): {}",
                PRESETS.size(), PRESETS.stream().map(VoicePreset::displayName).toList());
    }

    private static void tryLoad(Path dir) {
        Path cfgPath = dir.resolve("preset.json");
        if (!Files.isRegularFile(cfgPath)) {
            RvcVoiceChat.LOGGER.warn("[RVC] Skipping preset '{}' — no preset.json", dir.getFileName());
            return;
        }
        PresetConfig config = new PresetConfig();
        try (Reader r = Files.newBufferedReader(cfgPath)) {
            PresetConfig parsed = GSON.fromJson(r, PresetConfig.class);
            if (parsed != null) {
                config = parsed;
            }
        } catch (Exception e) {
            RvcVoiceChat.LOGGER.error("[RVC] Bad preset.json in '{}' — using defaults",
                    dir.getFileName(), e);
        }
        PRESETS.add(new VoicePreset(dir.getFileName().toString(), dir, config));
    }

    /** First run only: extract the bundled presets so the folder starts populated. */
    private static void ensureBuiltins(Path base) {
        if (Files.isDirectory(base)) {
            return;
        }
        try {
            Files.createDirectories(base);
        } catch (IOException e) {
            RvcVoiceChat.LOGGER.error("[RVC] Cannot create presets dir {}", base, e);
            return;
        }
        for (String id : BUILTINS) {
            copyResource("/assets/rvcvc/presets/" + id + "/preset.json",
                    base.resolve(id).resolve("preset.json"));
            copyResource("/assets/rvcvc/presets/" + id + "/icon.png",
                    base.resolve(id).resolve("icon.png"));
        }
        RvcVoiceChat.LOGGER.info("[RVC] Extracted {} built-in presets to {}", BUILTINS.size(), base);
    }

    private static void copyResource(String resource, Path target) {
        try (InputStream in = PresetRegistry.class.getResourceAsStream(resource)) {
            if (in == null) {
                RvcVoiceChat.LOGGER.warn("[RVC] Missing bundled resource {}", resource);
                return;
            }
            Files.createDirectories(target.getParent());
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            RvcVoiceChat.LOGGER.error("[RVC] Failed to extract {}", resource, e);
        }
    }
}
