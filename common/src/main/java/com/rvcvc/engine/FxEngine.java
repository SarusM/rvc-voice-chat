package com.rvcvc.engine;

import com.rvcvc.voice.PresetConfig;
import com.rvcvc.voice.VoicePreset;

import java.util.Arrays;

/**
 * Real-time non-AI voice effects. Cheap per-sample DSP, so unlike {@link RvcEngine} it runs
 * synchronously on Simple Voice Chat's audio thread with (near) zero added latency.
 *
 * <p>Chain: pitch shift -> ring mod ("robot") -> high-pass -> low-pass -> soft clip -> echo
 * -> gain. Parameters are read from the preset config on every frame, so edits in the
 * in-game preset editor are audible immediately.
 *
 * <p>The pitch shifter is the classic dual-tap delay-line ("harmonizer") design: two read
 * taps sweep a short ring buffer at the pitch ratio, offset by half a window and mixed with
 * complementary triangular weights so each tap fades out right where it wraps.
 */
public final class FxEngine {

    private static final int SR = RvcEngine.SVC_SAMPLE_RATE;
    private static final int PITCH_WINDOW = 1920;          // 40 ms sweep window
    private static final int RING_SIZE = 8192;             // power of two > PITCH_WINDOW
    private static final long GAP_RESET_NANOS = 100_000_000L;

    private static volatile FxEngine instance;

    private String currentId;
    private long lastFrameNanos;

    // Pitch shifter state.
    private final float[] ring = new float[RING_SIZE];
    private int ringWrite;
    private double sweep;
    // One-pole filter states (hpLow is the low-passed signal subtracted for the high-pass).
    private double hpLow, lpOut;
    // Ring modulator phase.
    private double robotPhase;
    // Echo buffer (up to 1 s).
    private final float[] echo = new float[SR];
    private int echoPos;

    private FxEngine() {}

    public static FxEngine get() {
        if (instance == null) {
            synchronized (FxEngine.class) {
                if (instance == null) {
                    instance = new FxEngine();
                }
            }
        }
        return instance;
    }

    /** Process one 20 ms frame in place-ish; returns a new frame of the same length. */
    public short[] process(VoicePreset preset, short[] frame) {
        long now = System.nanoTime();
        if (!preset.id.equals(currentId) || now - lastFrameNanos > GAP_RESET_NANOS) {
            reset();
            currentId = preset.id;
        }
        lastFrameNanos = now;

        PresetConfig c = preset.config;
        boolean doPitch = Math.abs(c.pitch) > 0.01;
        double ratio = Math.pow(2, c.pitch / 12.0);
        boolean doRobot = c.robotHz > 0;
        double robotStep = 2 * Math.PI * c.robotHz / SR;
        double hpA = c.highpassHz > 0 ? 1 - Math.exp(-2 * Math.PI * c.highpassHz / SR) : 0;
        double lpA = c.lowpassHz > 0 ? 1 - Math.exp(-2 * Math.PI * c.lowpassHz / SR) : 0;
        double drive = clamp(c.distortion, 0, 1);
        double k = 1 + 24 * drive;
        double tanhK = Math.tanh(k);
        int echoSamples = c.echoDelayMs > 0 ? Math.min(echo.length - 1, c.echoDelayMs * SR / 1000) : 0;
        double feedback = clamp(c.echoFeedback, 0, 0.9);
        double mix = clamp(c.echoMix, 0, 1);
        double gain = clamp(c.gain, 0, 4);

        short[] out = new short[frame.length];
        for (int i = 0; i < frame.length; i++) {
            double x = frame[i] / 32768.0;

            if (doPitch) {
                ring[ringWrite] = (float) x;
                // Sweep so the taps' delay shrinks for pitch-up (reading faster) and grows
                // for pitch-down; wrap within the window.
                sweep += 1 - ratio;
                sweep = ((sweep % PITCH_WINDOW) + PITCH_WINDOW) % PITCH_WINDOW;
                double d2 = sweep + PITCH_WINDOW / 2.0;
                if (d2 >= PITCH_WINDOW) {
                    d2 -= PITCH_WINDOW;
                }
                double w1 = 1 - Math.abs(2 * (sweep / PITCH_WINDOW) - 1);
                x = w1 * tap(sweep) + (1 - w1) * tap(d2);
                ringWrite = (ringWrite + 1) & (RING_SIZE - 1);
            }
            if (doRobot) {
                x *= Math.sin(robotPhase);
                robotPhase += robotStep;
                if (robotPhase > 2 * Math.PI) {
                    robotPhase -= 2 * Math.PI;
                }
            }
            if (hpA > 0) {
                hpLow += hpA * (x - hpLow);
                x -= hpLow;
            }
            if (lpA > 0) {
                lpOut += lpA * (x - lpOut);
                x = lpOut;
            }
            if (drive > 0) {
                x = Math.tanh(k * x) / tanhK;
            }
            if (echoSamples > 0) {
                int rp = echoPos - echoSamples;
                if (rp < 0) {
                    rp += echo.length;
                }
                double e = echo[rp];
                echo[echoPos] = (float) (x + feedback * e);
                echoPos = (echoPos + 1) % echo.length;
                x += mix * e;
            }
            x *= gain;
            out[i] = (short) Math.round(clamp(x, -1, 1) * 32767);
        }

        SelfMonitor.write(out);
        return out;
    }

    /** Interpolated read `delay` samples behind the newest written sample. */
    private double tap(double delay) {
        double pos = ringWrite - delay;
        int i0 = (int) Math.floor(pos);
        double frac = pos - i0;
        float a = ring[i0 & (RING_SIZE - 1)];
        float b = ring[(i0 + 1) & (RING_SIZE - 1)];
        return a + frac * (b - a);
    }

    private void reset() {
        Arrays.fill(ring, 0f);
        Arrays.fill(echo, 0f);
        ringWrite = 0;
        sweep = 0;
        hpLow = 0;
        lpOut = 0;
        robotPhase = 0;
        echoPos = 0;
    }

    private static double clamp(double v, double min, double max) {
        return v < min ? min : Math.min(v, max);
    }
}
