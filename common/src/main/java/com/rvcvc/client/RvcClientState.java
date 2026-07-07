package com.rvcvc.client;

import com.rvcvc.voice.PresetRegistry;
import com.rvcvc.voice.Voice;
import com.rvcvc.voice.VoiceRegistry;

import java.util.ArrayList;
import java.util.List;

/** In-memory client state: whether the changer is on and which voice/preset is active. */
public final class RvcClientState {

    private static volatile boolean enabled = false;
    private static volatile Voice activeVoice = null;

    private RvcClientState() {}

    /** Active only when toggled on AND a voice is selected. */
    public static boolean isEnabled() {
        return enabled && activeVoice != null;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
    }

    public static void toggle() {
        enabled = !enabled;
        // Auto-pick the first option the first time we turn on.
        if (enabled && activeVoice == null) {
            List<Voice> all = allVoices();
            if (!all.isEmpty()) {
                activeVoice = all.get(0);
            }
        }
    }

    public static Voice getActiveVoice() {
        return activeVoice;
    }

    public static void setActiveVoice(Voice voice) {
        activeVoice = voice;
    }

    /** AI voices first, then DSP presets — the order the GUI and cycling use. */
    public static List<Voice> allVoices() {
        List<Voice> all = new ArrayList<>();
        all.addAll(VoiceRegistry.voices());
        all.addAll(PresetRegistry.presets());
        return all;
    }

    /** Cycle to the next available voice/preset (wraps around). */
    public static void cycleVoice() {
        List<Voice> all = allVoices();
        if (all.isEmpty()) {
            activeVoice = null;
            return;
        }
        // Match by id: immutable lists NPE on indexOf(null), and a registry reload
        // replaces the instances, so reference equality would miss too.
        int idx = -1;
        Voice current = activeVoice;
        if (current != null) {
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i).id().equals(current.id()) && all.get(i).isAi() == current.isAi()) {
                    idx = i;
                    break;
                }
            }
        }
        activeVoice = all.get((idx + 1) % all.size());
    }
}
