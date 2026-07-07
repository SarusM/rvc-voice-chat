package com.rvcvc.dsp;

/**
 * Time-domain F0 (pitch) estimation via the YIN algorithm.
 *
 * <p>Used instead of RVC's rmvpe.onnx, which is a "bare" model expecting a 128-bin mel
 * spectrogram and emitting a 360-class salience map — both of which would need extra DSP.
 * YIN works directly on the 16 kHz waveform and returns f0 in Hz (0 = unvoiced). Quality is
 * a bit below RMVPE but perfectly usable; can be upgraded later.
 */
public final class PitchEstimator {

    public static final int SAMPLE_RATE = 16_000;
    private static final float F0_MIN = 50f;
    private static final float F0_MAX = 1100f;
    private static final float THRESHOLD = 0.15f; // YIN absolute threshold

    private PitchEstimator() {}

    /** Per-frame f0 in Hz (0 = unvoiced), one value every {@code hop} samples. */
    public static float[] estimate(float[] x, int hop, int win) {
        int frames = Math.max(1, (x.length - win) / hop + 1);
        float[] f0 = new float[frames];
        for (int i = 0; i < frames; i++) {
            int start = i * hop;
            if (start + win > x.length) {
                f0[i] = (i > 0) ? f0[i - 1] : 0f;
            } else {
                f0[i] = yin(x, start, win);
            }
        }
        return f0;
    }

    private static float yin(float[] x, int start, int win) {
        int tauMax = win / 2;
        float[] cmnd = new float[tauMax]; // cumulative mean normalized difference
        cmnd[0] = 1f;
        float running = 0f;
        for (int tau = 1; tau < tauMax; tau++) {
            float sum = 0f;
            for (int j = 0; j < tauMax; j++) {
                float diff = x[start + j] - x[start + j + tau];
                sum += diff * diff;
            }
            running += sum;
            cmnd[tau] = (running > 0f) ? sum * tau / running : 1f;
        }

        int tau = 2;
        while (tau < tauMax && cmnd[tau] >= THRESHOLD) {
            tau++;
        }
        if (tau >= tauMax) {
            return 0f; // unvoiced
        }
        // walk down to the local minimum
        while (tau + 1 < tauMax && cmnd[tau + 1] < cmnd[tau]) {
            tau++;
        }
        // parabolic interpolation for sub-sample accuracy
        float better = tau;
        if (tau > 0 && tau + 1 < tauMax) {
            float s0 = cmnd[tau - 1];
            float s1 = cmnd[tau];
            float s2 = cmnd[tau + 1];
            float denom = 2f * (2f * s1 - s2 - s0);
            if (denom != 0f) {
                better = tau + (s2 - s0) / denom;
            }
        }
        float f0 = SAMPLE_RATE / better;
        return (f0 >= F0_MIN && f0 <= F0_MAX) ? f0 : 0f;
    }
}
