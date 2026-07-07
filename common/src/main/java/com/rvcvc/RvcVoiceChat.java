package com.rvcvc;

import com.rvcvc.voice.PresetRegistry;
import com.rvcvc.voice.VoiceRegistry;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.nio.file.Path;

/**
 * RVC Voice Chat — real-time AI voice changer add-on for Simple Voice Chat.
 *
 * <p>Client-side only: we hook Simple Voice Chat's {@code ClientSoundEvent} (raw PCM,
 * before Opus encoding), run RVC voice-conversion via ONNX Runtime (CUDA), and replace
 * the outgoing microphone audio. See {@link RvcVoiceChatPlugin}.
 *
 * <p>This class is loader-agnostic; the NeoForge and Fabric entry points call
 * {@link #init} before anything else touches the mod.
 */
public final class RvcVoiceChat {

    public static final String MODID = "rvcvc";
    public static final Logger LOGGER = LogUtils.getLogger();

    private static volatile Path configDir;

    private RvcVoiceChat() {}

    /** Called once from each loader's entry point with the game's config directory. */
    public static void init(Path gameConfigDir) {
        configDir = gameConfigDir.resolve(MODID);
        LOGGER.info("[RVC] Initializing RVC Voice Chat");
        // Scan the voices/presets folders up front (cheap: just reads json metadata).
        VoiceRegistry.reload();
        PresetRegistry.reload();
    }

    /** {@code config/rvcvc/} — base models live in {@code base/}, user voices in {@code voices/}. */
    public static Path configDir() {
        Path dir = configDir;
        if (dir == null) {
            throw new IllegalStateException("RvcVoiceChat.init() has not run yet");
        }
        return dir;
    }
}
