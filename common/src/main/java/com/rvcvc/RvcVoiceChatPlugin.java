package com.rvcvc;

import com.rvcvc.client.RvcClientState;
import com.rvcvc.engine.FxEngine;
import com.rvcvc.engine.RvcEngine;
import com.rvcvc.setup.RuntimeSetup;
import com.rvcvc.voice.Voice;
import com.rvcvc.voice.VoiceModel;
import com.rvcvc.voice.VoicePreset;
import de.maxhenkel.voicechat.api.ForgeVoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.ClientSoundEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Simple Voice Chat plugin entry point.
 *
 * <p>The {@code @ForgeVoicechatPlugin} annotation is what SVC scans for on both Forge and
 * NeoForge — there is no separate NeoForge annotation.
 */
@ForgeVoicechatPlugin
public class RvcVoiceChatPlugin implements VoicechatPlugin {

    private static final AtomicBoolean LOGGED_FIRST_FRAME = new AtomicBoolean(false);

    @Override
    public String getPluginId() {
        return RvcVoiceChat.MODID;
    }

    @Override
    public void initialize(VoicechatApi api) {
        RvcVoiceChat.LOGGER.info("[RVC] Simple Voice Chat plugin loaded");
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        // ClientSoundEvent fires on the client BEFORE the audio is Opus-encoded and sent.
        registration.registerEvent(ClientSoundEvent.class, this::onClientSound);
    }

    private void onClientSound(ClientSoundEvent event) {
        if (!RvcClientState.isEnabled()) {
            return; // changer off -> untouched voice
        }
        Voice voice = RvcClientState.getActiveVoice();
        if (voice == null) {
            return;
        }

        // raw = one 20 ms frame: 48 kHz mono 16-bit PCM (960 samples).
        short[] raw = event.getRawAudio();
        if (!LOGGED_FIRST_FRAME.getAndSet(true)) {
            RvcVoiceChat.LOGGER.info("[RVC] first audio frame while enabled (len={}, voice={}) — starting conversion",
                    raw.length, voice.displayName());
        }

        // AI voices run through the buffered ONNX pipeline; DSP presets are cheap enough
        // to process synchronously right here.
        short[] converted;
        if (voice instanceof VoiceModel model) {
            // RvcEngine touches OrtEnvironment, whose natives exist only after the one-time
            // setup download. Until then: silence, never the raw voice (same policy as the
            // engine's own warm-up).
            if (!RuntimeSetup.isReady()) {
                event.setRawAudio(new short[raw.length]);
                return;
            }
            converted = RvcEngine.get().process(model, raw);
        } else if (voice instanceof VoicePreset preset) {
            converted = FxEngine.get().process(preset, raw);
        } else {
            return;
        }

        if (converted != null && converted != raw) {
            event.setRawAudio(converted);
        }
    }
}
