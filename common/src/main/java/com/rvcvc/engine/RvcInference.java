package com.rvcvc.engine;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import com.rvcvc.dsp.PitchEstimator;
import com.rvcvc.dsp.Resampler;
import com.rvcvc.voice.VoiceConfig;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The actual RVC voice-conversion math for one audio block. Runs on the inference worker.
 *
 * <p>Pipeline: PCM(48k) -> resample 16k -> ContentVec (content features) + RMVPE (pitch)
 * -> generator -> PCM(model SR) -> resample 48k.
 *
 * <p><b>IMPORTANT — tensor IO is export-specific.</b> The code below matches the common
 * w-okada RVC ONNX export (generator inputs {@code feats,p_len,pitch,pitchf,sid}; ContentVec
 * takes a single {@code [1,1,L]} waveform; RMVPE takes a single waveform and returns per-frame
 * f0 in Hz). We read each model's own input names, and only feed generator inputs that exist,
 * so many exports "just work". If yours differs (extra inputs, transposed shapes, mel input for
 * RMVPE), adjust the three helper methods here and/or the {@code generator*} names in voice.json.
 */
final class RvcInference {

    // RVC coarse-pitch quantization range (standard constants).
    private static final double F0_MIN = 50.0;
    private static final double F0_MAX = 1100.0;
    private static final double F0_MEL_MIN = 1127.0 * Math.log(1 + F0_MIN / 700.0);
    private static final double F0_MEL_MAX = 1127.0 * Math.log(1 + F0_MAX / 700.0);

    private RvcInference() {}

    static short[] convertBlock(OrtEnvironment env, OrtSession contentVec, OrtSession rmvpe,
                                RvcVoiceSession voice, VoiceConfig cfg, short[] pcm48k) throws OrtException {

        float[] f48 = Resampler.shortToFloat(pcm48k);
        float[] f16 = Resampler.resample(f48, RvcEngine.SVC_SAMPLE_RATE, RvcEngine.CONTENT_SAMPLE_RATE);

        // 1) Content features [1, N, 768] from ContentVec, then upsample 2x (HuBERT is 50 fps,
        //    RVC generators run at 100 fps — feed pitch at the same rate or tempo/pitch is halved).
        float[][][] feats = upsample2x(extractContentFeatures(env, contentVec, f16));
        int n = feats[0].length;

        // 2) Pitch via YIN (rmvpe.onnx would need a mel spectrogram + salience decode we skip).
        float[] pitchf = new float[n];
        long[] pitchCoarse = new long[n];
        if (cfg.f0) {
            float[] rawF0 = PitchEstimator.estimate(f16, 160, 1024); // ~100 fps
            float[] f0 = interpolateTo(rawF0, n);
            double factor = Math.pow(2.0, cfg.transpose / 12.0);
            for (int i = 0; i < f0.length; i++) {
                if (f0[i] > 0) {
                    f0[i] *= factor;
                }
            }
            pitchf = f0;
            pitchCoarse = coarsePitch(f0);
        }

        // 3) Generator — feed only inputs the model declares.
        float[] audio = runGenerator(env, voice.generator, cfg, feats, n, pitchCoarse, pitchf);

        // 4) Back to 48 kHz for Simple Voice Chat.
        float[] out48k = Resampler.resample(audio, cfg.sampleRate, RvcEngine.SVC_SAMPLE_RATE);
        return Resampler.floatToShort(out48k);
    }

    // ------------------------------------------------------------------

    private static float[][][] extractContentFeatures(OrtEnvironment env, OrtSession contentVec, float[] wave16k)
            throws OrtException {
        String inName = contentVec.getInputNames().iterator().next();
        // Shape [1, 1, L].
        try (OnnxTensor src = OnnxTensor.createTensor(env, new float[][][]{{wave16k}});
             OrtSession.Result r = contentVec.run(Map.of(inName, src))) {
            OnnxValue v = r.get(0);
            Object value = v.getValue();
            if (value instanceof float[][][] feats) {
                return feats;
            }
            throw new IllegalStateException("ContentVec output not [1,N,D] float; got " + value.getClass());
        }
    }

    /** Nearest-neighbour 2x upsample of [1, N, D] content features along the time axis. */
    private static float[][][] upsample2x(float[][][] feats) {
        float[][] frames = feats[0];
        int n = frames.length;
        float[][] out = new float[n * 2][];
        for (int i = 0; i < n; i++) {
            out[i * 2] = frames[i];
            out[i * 2 + 1] = frames[i];
        }
        return new float[][][]{out};
    }

    private static float[] runGenerator(OrtEnvironment env, OrtSession generator, VoiceConfig cfg,
                                        float[][][] feats, int n, long[] pitchCoarse, float[] pitchf)
            throws OrtException {
        Set<String> inNames = generator.getInputNames();
        Map<String, OnnxTensor> inputs = new HashMap<>();
        List<OnnxTensor> toClose = new ArrayList<>();
        try {
            put(env, inputs, toClose, inNames, cfg.generatorInputFeats, feats);
            put(env, inputs, toClose, inNames, cfg.generatorInputPlen, new long[]{n});
            if (cfg.f0) {
                put(env, inputs, toClose, inNames, cfg.generatorInputPitch, new long[][]{pitchCoarse});
                put(env, inputs, toClose, inNames, cfg.generatorInputPitchf, new float[][]{pitchf});
            }
            put(env, inputs, toClose, inNames, cfg.generatorInputSid, new long[]{cfg.speakerId});

            try (OrtSession.Result r = generator.run(inputs)) {
                OnnxValue out = (cfg.generatorOutput != null && r.get(cfg.generatorOutput).isPresent())
                        ? r.get(cfg.generatorOutput).get()
                        : r.get(0);
                return flattenFloat(out.getValue());
            }
        } finally {
            for (OnnxTensor t : toClose) {
                t.close();
            }
        }
    }

    private static void put(OrtEnvironment env, Map<String, OnnxTensor> inputs, List<OnnxTensor> toClose,
                            Set<String> declared, String name, Object javaArray) throws OrtException {
        if (name == null || !declared.contains(name)) {
            return; // model doesn't use this input
        }
        OnnxTensor t = OnnxTensor.createTensor(env, javaArray);
        inputs.put(name, t);
        toClose.add(t);
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /** Standard RVC mel-scale coarse pitch (1..255, 0 = unvoiced). */
    private static long[] coarsePitch(float[] f0) {
        long[] out = new long[f0.length];
        for (int i = 0; i < f0.length; i++) {
            double f = f0[i];
            if (f <= 0) {
                out[i] = 0;
                continue;
            }
            double mel = 1127.0 * Math.log(1 + f / 700.0);
            double v = (mel - F0_MEL_MIN) * 254.0 / (F0_MEL_MAX - F0_MEL_MIN) + 1.0;
            long iv = Math.round(v);
            out[i] = Math.max(1, Math.min(255, iv));
        }
        return out;
    }

    private static float[] interpolateTo(float[] in, int outLen) {
        if (in.length == outLen || in.length == 0) {
            return in.length == outLen ? in : new float[outLen];
        }
        float[] out = new float[outLen];
        double ratio = (double) (in.length - 1) / Math.max(1, outLen - 1);
        for (int i = 0; i < outLen; i++) {
            double pos = i * ratio;
            int i0 = (int) Math.floor(pos);
            int i1 = Math.min(i0 + 1, in.length - 1);
            double frac = pos - i0;
            // Pitch is discontinuous at voiced/unvoiced edges — don't interpolate across a zero.
            out[i] = (in[i0] == 0 || in[i1] == 0)
                    ? in[i0]
                    : (float) (in[i0] * (1 - frac) + in[i1] * frac);
        }
        return out;
    }

    /** Flatten float[], float[][], or float[][][] into a 1-D array (row-major). */
    private static float[] flattenFloat(Object value) {
        if (value instanceof float[] a) {
            return a;
        }
        if (value instanceof float[][] a) {
            int total = 0;
            for (float[] row : a) {
                total += row.length;
            }
            float[] out = new float[total];
            int k = 0;
            for (float[] row : a) {
                System.arraycopy(row, 0, out, k, row.length);
                k += row.length;
            }
            return out;
        }
        if (value instanceof float[][][] a) {
            List<Float> list = new ArrayList<>();
            for (float[][] m : a) {
                for (float[] row : m) {
                    for (float x : row) {
                        list.add(x);
                    }
                }
            }
            float[] out = new float[list.size()];
            for (int i = 0; i < out.length; i++) {
                out[i] = list.get(i);
            }
            return out;
        }
        throw new IllegalStateException("Unexpected tensor output type: " + value.getClass());
    }
}
