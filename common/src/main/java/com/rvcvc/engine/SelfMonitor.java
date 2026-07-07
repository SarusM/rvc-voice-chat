package com.rvcvc.engine;

/**
 * Global "hear yourself" switch shared by both engines (RVC and DSP presets).
 * Frames written here play on the local output device when enabled.
 */
public final class SelfMonitor {

    private static final MonitorPlayer PLAYER = new MonitorPlayer();
    private static volatile boolean enabled = false;

    private SelfMonitor() {}

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
        if (!value) {
            PLAYER.stop();
        }
    }

    static void write(short[] pcm) {
        if (enabled) {
            PLAYER.write(pcm);
        }
    }
}
