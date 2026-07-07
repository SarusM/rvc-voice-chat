package com.rvcvc.dsp;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minimal mono resampling + PCM conversion.
 *
 * <p>Integer-factor downsampling (the hot path: 48 kHz -> 16 kHz for ContentVec / pitch)
 * runs a windowed-sinc low-pass before decimation — without it everything above the target
 * Nyquist aliases into the band the content encoder and pitch tracker read, garbling the
 * extracted features. Non-integer ratios (e.g. upsampling a 32k/40k model back to 48 kHz)
 * keep the cheap linear interpolation, which is acceptable for upsampling.
 */
public final class Resampler {

    /** Anti-aliasing kernels cached per decimation factor (built on first use). */
    private static final Map<Integer, float[]> KERNELS = new ConcurrentHashMap<>();

    private Resampler() {}

    public static float[] resample(float[] in, int srcRate, int dstRate) {
        if (srcRate == dstRate || in.length == 0) {
            return in.clone();
        }
        if (srcRate % dstRate == 0) {
            return decimate(in, srcRate / dstRate);
        }
        double ratio = (double) dstRate / srcRate;
        int outLen = (int) Math.floor(in.length * ratio);
        float[] out = new float[outLen];
        for (int i = 0; i < outLen; i++) {
            double srcPos = i / ratio;
            int i0 = (int) Math.floor(srcPos);
            int i1 = Math.min(i0 + 1, in.length - 1);
            double frac = srcPos - i0;
            out[i] = (float) (in[i0] * (1.0 - frac) + in[i1] * frac);
        }
        return out;
    }

    /** Low-pass FIR + decimate by an integer factor; edges are clamp-padded. */
    private static float[] decimate(float[] in, int factor) {
        float[] taps = KERNELS.computeIfAbsent(factor, Resampler::designLowpass);
        int half = taps.length / 2;
        float[] out = new float[in.length / factor];
        for (int i = 0; i < out.length; i++) {
            int center = i * factor;
            float acc = 0f;
            for (int t = 0; t < taps.length; t++) {
                int idx = center + t - half;
                if (idx < 0) {
                    idx = 0;
                } else if (idx >= in.length) {
                    idx = in.length - 1;
                }
                acc += in[idx] * taps[t];
            }
            out[i] = acc;
        }
        return out;
    }

    /** Hann-windowed sinc, cutoff at 90% of the post-decimation Nyquist, unity DC gain. */
    private static float[] designLowpass(int factor) {
        int taps = 16 * factor + 1;
        double fc = 0.45 / factor; // cycles per source sample
        float[] h = new float[taps];
        int half = taps / 2;
        double sum = 0;
        for (int n = 0; n < taps; n++) {
            int k = n - half;
            double sinc = k == 0 ? 2 * Math.PI * fc : Math.sin(2 * Math.PI * fc * k) / k;
            double window = 0.5 * (1 + Math.cos(Math.PI * k / half));
            h[n] = (float) (sinc * window);
            sum += h[n];
        }
        for (int n = 0; n < taps; n++) {
            h[n] /= (float) sum;
        }
        return h;
    }

    public static float[] shortToFloat(short[] pcm) {
        float[] f = new float[pcm.length];
        for (int i = 0; i < pcm.length; i++) {
            f[i] = pcm[i] / 32768f;
        }
        return f;
    }

    public static short[] floatToShort(float[] f) {
        short[] s = new short[f.length];
        for (int i = 0; i < f.length; i++) {
            float v = Math.max(-1f, Math.min(1f, f[i]));
            s[i] = (short) Math.round(v * 32767f);
        }
        return s;
    }
}
