package com.rvcvc.voice;

import com.rvcvc.RvcVoiceChat;
import com.google.gson.Gson;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Scans {@code config/rvcvc/voices/} for voice folders. Each folder must contain a
 * {@code model.onnx}; {@code voice.json} is optional metadata.
 */
public final class VoiceRegistry {

    private static final Gson GSON = new Gson();
    private static final List<VoiceModel> VOICES = new ArrayList<>();

    private VoiceRegistry() {}

    public static synchronized List<VoiceModel> voices() {
        return List.copyOf(VOICES);
    }

    public static synchronized void reload() {
        VOICES.clear();
        Path base = RvcVoiceChat.configDir().resolve("voices");
        try {
            Files.createDirectories(base);
        } catch (IOException e) {
            RvcVoiceChat.LOGGER.error("[RVC] Cannot create voices dir {}", base, e);
            return;
        }
        try (Stream<Path> dirs = Files.list(base)) {
            dirs.filter(Files::isDirectory).sorted().forEach(VoiceRegistry::tryLoad);
        } catch (IOException e) {
            RvcVoiceChat.LOGGER.error("[RVC] Failed listing voices in {}", base, e);
        }
        RvcVoiceChat.LOGGER.info("[RVC] Loaded {} voice(s): {}",
                VOICES.size(), VOICES.stream().map(VoiceModel::displayName).toList());
    }

    private static void tryLoad(Path dir) {
        Path model = dir.resolve("model.onnx");
        if (!Files.isRegularFile(model)) {
            RvcVoiceChat.LOGGER.warn("[RVC] Skipping '{}' — no model.onnx", dir.getFileName());
            return;
        }

        VoiceConfig config = new VoiceConfig();
        Path cfg = dir.resolve("voice.json");
        if (Files.isRegularFile(cfg)) {
            try (Reader r = Files.newBufferedReader(cfg)) {
                VoiceConfig parsed = GSON.fromJson(r, VoiceConfig.class);
                if (parsed != null) {
                    config = parsed;
                }
            } catch (Exception e) {
                RvcVoiceChat.LOGGER.error("[RVC] Bad voice.json in '{}' — using defaults",
                        dir.getFileName(), e);
            }
        }

        String id = dir.getFileName().toString();
        VOICES.add(new VoiceModel(id, dir, model, config));
    }
}
