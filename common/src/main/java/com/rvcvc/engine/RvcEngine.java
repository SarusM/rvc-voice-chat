package com.rvcvc.engine;

import ai.onnxruntime.NodeInfo;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;
import ai.onnxruntime.ValueInfo;
import com.rvcvc.RvcVoiceChat;
import com.rvcvc.voice.VoiceModel;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Owns the ONNX runtime and drives the real-time pipeline.
 *
 * <p>Threading model: {@link #process} runs on Simple Voice Chat's audio thread and must be
 * fast, so it only shuffles frames between queues. The heavy inference runs on a dedicated
 * worker thread. This adds a fixed latency of roughly one hop plus inference time. While
 * models load, the pipeline warms up, or inference falls behind, {@code process} outputs
 * SILENCE — never the raw microphone signal, which would leak the real voice.
 *
 * <p><b>Base models</b> (shared by every voice) live in {@code config/rvcvc/base/}:
 * {@code contentvec.onnx} and {@code rmvpe.onnx}.
 */
public final class RvcEngine {

    // ---- Simple Voice Chat audio contract ----
    public static final int SVC_SAMPLE_RATE = 48_000;
    public static final int FRAME_SAMPLES = 960;      // 20 ms mono @ 48 kHz
    public static final int CONTENT_SAMPLE_RATE = 16_000;

    // Windowed streaming: each inference sees CONTEXT ms of lookback + HOP ms of new audio;
    // consecutive outputs are crossfaded so block seams don't garble the speech.
    private static final int HOP_FRAMES = 16;          // 320 ms advance per inference
    private static final int CONTEXT_FRAMES = 24;      // 480 ms lookback for stable content features
    private static final int WINDOW_FRAMES = HOP_FRAMES + CONTEXT_FRAMES;
    private static final int CROSSFADE_SAMPLES = 1920; // 40 ms @ 48 kHz overlap-add
    private static final int HOP_OUT_SAMPLES = HOP_FRAMES * FRAME_SAMPLES;

    // A silence gap longer than this between input frames means the mic closed (push-to-talk /
    // voice activation released) — the stream is not contiguous audio and the pipeline resets.
    private static final long GAP_RESET_NANOS = 100_000_000L; // 100 ms

    private static final short[] SILENCE = new short[FRAME_SAMPLES];

    private static volatile RvcEngine instance;

    private final OrtEnvironment env = OrtEnvironment.getEnvironment();

    // Base models (lazy). state: 0=unloaded 1=loading 2=ready 3=failed
    private volatile int baseState = 0;
    private OrtSession contentVec;
    private OrtSession rmvpe;

    private final Map<String, RvcVoiceSession> voiceSessions = new ConcurrentHashMap<>();
    private final Set<String> loadingVoices = ConcurrentHashMap.newKeySet();

    // Pipeline buffers.
    private final Deque<short[]> history = new ArrayDeque<>();                 // audio-thread: last WINDOW_FRAMES
    private int newFrames = 0;                                                 // audio-thread: frames since last run
    private long lastFrameNanos = 0;                                           // audio-thread: gap detection
    private short[] prevTail;                                                  // worker-thread: crossfade overlap
    private int prevTailEpoch = -1;                                            // worker-thread: tail validity
    private final Deque<short[]> outputFrames = new ConcurrentLinkedDeque<>(); // worker -> audio
    private final AtomicBoolean workerBusy = new AtomicBoolean(false);
    private final AtomicBoolean loggedInferenceError = new AtomicBoolean(false);
    private volatile String currentVoiceId = null;

    // Bumped (audio thread only) on every pipeline reset; a worker run whose captured epoch
    // no longer matches discards its output instead of polluting the new stream.
    private volatile int epoch = 0;

    // Debug: dump converted audio to config/rvcvc/debug/monitor.wav so you can hear
    // the result solo (you can't hear your own outgoing voice in voice chat). Keep FALSE
    // in releases — recording the player's voice to disk unasked is a privacy problem.
    private static final boolean DEBUG_MONITOR = false;
    private volatile WavRecorder monitor;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "RVC-Inference");
        t.setDaemon(true);
        return t;
    });
    private final ExecutorService loader = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "RVC-Loader");
        t.setDaemon(true);
        return t;
    });

    private RvcEngine() {}

    public static RvcEngine get() {
        if (instance == null) {
            synchronized (RvcEngine.class) {
                if (instance == null) {
                    instance = new RvcEngine();
                }
            }
        }
        return instance;
    }

    /**
     * Feed one 20 ms input frame, get back one converted frame (delayed by roughly one hop
     * plus inference time). Never blocks on inference. While warming up, loading models or
     * falling behind real time this returns {@link #SILENCE}, never the raw input.
     */
    public short[] process(VoiceModel voice, short[] frame) {
        long now = System.nanoTime();
        boolean gap = lastFrameNanos != 0 && now - lastFrameNanos > GAP_RESET_NANOS;
        lastFrameNanos = now;

        if (!ensureReady(voice)) {
            return SILENCE; // stay silent while loading — never leak the real voice
        }

        // Reset on voice switch and on transmission gaps (mic closed between utterances):
        // frames on either side of a gap are not contiguous audio and must not share a window.
        if (gap || !voice.id.equals(currentVoiceId)) {
            currentVoiceId = voice.id;
            epoch++;
            history.clear();
            outputFrames.clear();
            newFrames = 0;
        }

        history.addLast(frame);
        while (history.size() > WINDOW_FRAMES) {
            history.removeFirst();
        }
        newFrames++;

        if (newFrames >= HOP_FRAMES && workerBusy.compareAndSet(false, true)) {
            newFrames = 0;
            short[] window = flattenHistory();
            RvcVoiceSession session = voiceSessions.get(voice.id);
            int myEpoch = epoch;
            worker.submit(() -> runWindow(voice, session, window, myEpoch));
        }

        short[] out = outputFrames.pollFirst();
        return out != null ? out : SILENCE;
    }

    private short[] flattenHistory() {
        short[] buf = new short[history.size() * FRAME_SAMPLES];
        int pos = 0;
        for (short[] f : history) {
            System.arraycopy(f, 0, buf, pos, Math.min(f.length, FRAME_SAMPLES));
            pos += FRAME_SAMPLES;
        }
        return buf;
    }

    /**
     * Convert one overlapping window and emit exactly one hop (HOP_FRAMES frames) of output,
     * taken from the END of the converted audio and crossfaded with the previous window's
     * held-back tail.
     *
     * <p>End-anchoring matters twice. First, the model output is slightly shorter than the
     * input window (ContentVec trims a frame or two at the edges), but consecutive windows
     * advance by exactly one hop of input, so end-anchored regions stay aligned across
     * windows — anchoring to a fixed offset from the start drifts by that trim amount every
     * window. Second, emitting exactly HOP_FRAMES frames keeps the output queue fed 1:1 with
     * the input; any shortfall would starve the queue and insert silence mid-speech.
     */
    private void runWindow(VoiceModel voice, RvcVoiceSession session, short[] window, int myEpoch) {
        try {
            short[] converted = RvcInference.convertBlock(env, contentVec, rmvpe, session, voice.config, window);

            // Last (hop + crossfade) samples, front-padded with zeros while warming up.
            int need = HOP_OUT_SAMPLES + CROSSFADE_SAMPLES;
            short[] region = new short[need];
            int copy = Math.min(need, converted.length);
            System.arraycopy(converted, converted.length - copy, region, need - copy, copy);

            // Crossfade the leading samples with the previous window's held-back tail.
            short[] tail = prevTailEpoch == myEpoch ? prevTail : null;
            if (tail != null) {
                for (int i = 0; i < CROSSFADE_SAMPLES; i++) {
                    float w = (float) i / CROSSFADE_SAMPLES;
                    region[i] = (short) (tail[i] * (1f - w) + region[i] * w);
                }
            }
            // Emit the hop; hold the trailing crossfade back for the next window.
            prevTail = new short[CROSSFADE_SAMPLES];
            System.arraycopy(region, HOP_OUT_SAMPLES, prevTail, 0, CROSSFADE_SAMPLES);
            prevTailEpoch = myEpoch;

            if (epoch != myEpoch) {
                return; // pipeline was reset while we were computing — output is stale
            }
            short[] emit = new short[HOP_OUT_SAMPLES];
            System.arraycopy(region, 0, emit, 0, HOP_OUT_SAMPLES);
            writeMonitor(emit);
            SelfMonitor.write(emit);
            for (int off = 0; off < emit.length; off += FRAME_SAMPLES) {
                short[] f = new short[FRAME_SAMPLES];
                System.arraycopy(emit, off, f, 0, FRAME_SAMPLES);
                outputFrames.addLast(f);
            }
        } catch (Throwable t) {
            if (loggedInferenceError.compareAndSet(false, true)) {
                RvcVoiceChat.LOGGER.error("[RVC] Inference failed (further errors suppressed this session)", t);
            }
        } finally {
            workerBusy.set(false);
        }
    }

    private void writeMonitor(short[] converted) {
        if (!DEBUG_MONITOR) {
            return;
        }
        try {
            if (monitor == null) {
                monitor = new WavRecorder(RvcVoiceChat.configDir().resolve("debug/monitor.wav"));
                RvcVoiceChat.LOGGER.info("[RVC] monitor recording -> {}",
                        RvcVoiceChat.configDir().resolve("debug/monitor.wav"));
            }
            monitor.append(converted);
        } catch (Exception e) {
            RvcVoiceChat.LOGGER.warn("[RVC] monitor write failed", e);
        }
    }

    /** Logs each ONNX session's input/output names + shapes so we can match tensor ranks. */
    private static void logIO(String tag, OrtSession s) {
        try {
            for (var e : s.getInputInfo().entrySet()) {
                RvcVoiceChat.LOGGER.info("[RVC] {} IN  '{}' {}", tag, e.getKey(), describe(e.getValue()));
            }
            for (var e : s.getOutputInfo().entrySet()) {
                RvcVoiceChat.LOGGER.info("[RVC] {} OUT '{}' {}", tag, e.getKey(), describe(e.getValue()));
            }
        } catch (OrtException ex) {
            RvcVoiceChat.LOGGER.warn("[RVC] introspect {} failed", tag, ex);
        }
    }

    private static String describe(NodeInfo info) {
        ValueInfo vi = info.getInfo();
        if (vi instanceof TensorInfo ti) {
            return java.util.Arrays.toString(ti.getShape()) + " " + ti.type;
        }
        return String.valueOf(vi);
    }

    // ------------------------------------------------------------------
    // Model loading
    // ------------------------------------------------------------------

    private boolean ensureReady(VoiceModel voice) {
        if (baseState == 0) {
            startBaseLoad();
        }
        if (baseState != 2) {
            return false;
        }
        if (voiceSessions.containsKey(voice.id)) {
            return true;
        }
        if (loadingVoices.add(voice.id)) {
            startVoiceLoad(voice);
        }
        return false;
    }

    private synchronized void startBaseLoad() {
        if (baseState != 0) {
            return;
        }
        baseState = 1;
        loader.submit(() -> {
            try {
                Path base = RvcVoiceChat.configDir().resolve("base");
                Path cv = base.resolve("contentvec.onnx");
                Path pitch = base.resolve("rmvpe.onnx");
                if (!Files.isRegularFile(cv) || !Files.isRegularFile(pitch)) {
                    RvcVoiceChat.LOGGER.error("[RVC] Missing base models in {} (need contentvec.onnx + rmvpe.onnx)", base);
                    baseState = 3;
                    return;
                }
                OrtSession.SessionOptions opts = newSessionOptions();
                contentVec = env.createSession(cv.toString(), opts);
                logIO("contentvec", contentVec);
                rmvpe = env.createSession(pitch.toString(), newSessionOptions());
                logIO("rmvpe", rmvpe);
                baseState = 2;
                RvcVoiceChat.LOGGER.info("[RVC] Base models loaded");
            } catch (Throwable t) {
                RvcVoiceChat.LOGGER.error("[RVC] Failed to load base models", t);
                baseState = 3;
            }
        });
    }

    private void startVoiceLoad(VoiceModel voice) {
        loader.submit(() -> {
            try {
                RvcVoiceSession s = new RvcVoiceSession(env, newSessionOptions(), voice.modelPath);
                logIO("generator[" + voice.id + "]", s.generator);
                voiceSessions.put(voice.id, s);
                RvcVoiceChat.LOGGER.info("[RVC] Loaded voice '{}'", voice.displayName());
            } catch (Throwable t) {
                RvcVoiceChat.LOGGER.error("[RVC] Failed to load voice '{}'", voice.id, t);
            } finally {
                loadingVoices.remove(voice.id);
            }
        });
    }

    private OrtSession.SessionOptions newSessionOptions() throws OrtException {
        OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
        try {
            opts.addCUDA(0); // GPU device 0; requires CUDA + cuDNN on the machine
            RvcVoiceChat.LOGGER.info("[RVC] CUDA execution provider enabled");
        } catch (OrtException e) {
            RvcVoiceChat.LOGGER.warn("[RVC] CUDA unavailable, using CPU: {}", e.getMessage());
        }
        opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
        return opts;
    }
}
