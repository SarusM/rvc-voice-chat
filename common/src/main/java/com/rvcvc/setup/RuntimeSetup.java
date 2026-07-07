package com.rvcvc.setup;

import com.rvcvc.RvcVoiceChat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * Tracks whether the AI runtime (ONNX Runtime natives + CUDA libraries + base models) is
 * present on disk, and flips the native-loading switches once it is.
 *
 * <p>The mod jar carries only ONNX Runtime's pure-Java API classes. Before anything touches
 * {@code ai.onnxruntime.OrtEnvironment}, {@link #bootstrap} must have pointed the loader at
 * the downloaded natives via the {@code onnxruntime.native.path} system property and, on
 * Windows, preloaded the CUDA/cuDNN DLLs so the provider's imports resolve. That is why
 * everything that can reach {@code RvcEngine.get()} first checks {@link #isReady()}.
 *
 * <p>Dev runs keep the full onnxruntime_gpu jar on the classpath (see the loaders'
 * build.gradle), which this class detects and treats as "installed" — no downloads in dev.
 */
public final class RuntimeSetup {

    public enum State {
        /** Some components are missing — open the setup screen to download them. */
        NOT_READY,
        /** All files present; native libraries are being wired up on a background thread. */
        BOOTSTRAPPING,
        READY,
        /** Natives present but failed to load — see the log. */
        FAILED,
        /** Not Windows/Linux x64 — the ORT GPU package has no natives for this platform. */
        UNSUPPORTED
    }

    private static final Object LOCK = new Object();
    private static volatile State state;   // null until first evaluated
    private static volatile String error;

    private RuntimeSetup() {}

    public static State state() {
        State s = state;
        return s != null ? s : evaluate();
    }

    public static boolean isReady() {
        return state() == State.READY;
    }

    public static String error() {
        return error;
    }

    public static Path baseDir() {
        return RvcVoiceChat.configDir().resolve("base");
    }

    /** Extracted ONNX Runtime natives. */
    public static Path runtimeDir() {
        return baseDir().resolve("runtime");
    }

    /** Extracted CUDA/cuDNN DLLs (Windows). */
    public static Path cudaDir() {
        return baseDir().resolve("cuda");
    }

    /** In-progress {@code <id>.part} downloads. */
    public static Path downloadsDir() {
        return baseDir().resolve("downloads");
    }

    /** Components not yet installed, in download order. */
    public static List<SetupComponent> missingComponents() {
        if (!SetupManifest.osSupported()) {
            return List.of();
        }
        List<SetupComponent> missing = new ArrayList<>();
        for (SetupComponent c : SetupManifest.components()) {
            if (!installed(c)) {
                missing.add(c);
            }
        }
        return missing;
    }

    public static boolean installed(SetupComponent c) {
        return switch (c.kind()) {
            // In dev the classpath jar provides the natives and the run config provides
            // CUDA via PATH, so both count as installed.
            case ORT_JAR -> classpathNatives() || ortNativesPresent();
            case NVIDIA_ZIP -> classpathNatives() || nvidiaMarkersPresent(c.id());
            case MODEL -> {
                Path f = baseDir().resolve(c.targetName());
                try {
                    yield Files.isRegularFile(f) && Files.size(f) == c.size();
                } catch (IOException e) {
                    yield false;
                }
            }
        };
    }

    /** Called after downloads finish (or files changed on disk) to re-check and re-arm. */
    public static void refresh() {
        synchronized (LOCK) {
            if (state != State.READY) {
                state = null;
                error = null;
            }
        }
        state();
    }

    // ------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------

    /** The native library file names the engine needs, in this OS's naming. */
    static String[] ortLibs() {
        return new String[] {
                System.mapLibraryName("onnxruntime"),
                System.mapLibraryName("onnxruntime4j_jni"),
                System.mapLibraryName("onnxruntime_providers_shared"),
                System.mapLibraryName("onnxruntime_providers_cuda"),
        };
    }

    /** True when the full ORT jar (with bundled natives) is on the classpath — dev runs. */
    private static boolean classpathNatives() {
        String resource = "/ai/onnxruntime/native/" + SetupManifest.osNativeDir() + "/"
                + System.mapLibraryName("onnxruntime");
        return RuntimeSetup.class.getResource(resource) != null;
    }

    private static boolean ortNativesPresent() {
        for (String lib : ortLibs()) {
            if (!Files.isRegularFile(runtimeDir().resolve(lib))) {
                return false;
            }
        }
        return true;
    }

    private static boolean nvidiaMarkersPresent(String id) {
        return switch (id) {
            case "cudart" -> hasCudaDll("cudart64_12.dll");
            case "cublas" -> hasCudaDll("cublas64_12.dll") && hasCudaDll("cublasLt64_12.dll");
            case "nvjitlink" -> hasCudaDll("nvJitLink_120_0.dll");
            case "cufft" -> hasCudaDll("cufft64_11.dll");
            case "cudnn" -> hasCudaDll("cudnn64_9.dll") && hasCudaDll("cudnn_graph64_9.dll");
            default -> false;
        };
    }

    private static boolean hasCudaDll(String name) {
        return Files.isRegularFile(cudaDir().resolve(name));
    }

    private static State evaluate() {
        synchronized (LOCK) {
            if (state != null) {
                return state;
            }
            if (!SetupManifest.osSupported()) {
                return state = State.UNSUPPORTED;
            }
            if (!missingComponents().isEmpty()) {
                return state = State.NOT_READY;
            }
            // Everything on disk (or on the dev classpath). Wire the natives off-thread:
            // preloading ~15 DLLs takes long enough to hitch the render thread.
            state = State.BOOTSTRAPPING;
            Thread t = new Thread(RuntimeSetup::bootstrap, "RVC-Bootstrap");
            t.setDaemon(true);
            t.start();
            return State.BOOTSTRAPPING;
        }
    }

    private static void bootstrap() {
        try {
            if (!classpathNatives()) {
                // Must happen before the first touch of OrtEnvironment: its static init
                // reads this property to find onnxruntime + the JNI lib, and addCUDA()
                // falls back to the same directory for the provider libraries.
                System.setProperty("onnxruntime.native.path", runtimeDir().toAbsolutePath().toString());
                if (SetupManifest.isWindows()) {
                    preloadCudaDlls();
                }
            }
            state = State.READY;
            RvcVoiceChat.LOGGER.info("[RVC] AI runtime ready ({})",
                    classpathNatives() ? "classpath natives" : runtimeDir());
        } catch (Throwable t) {
            error = String.valueOf(t);
            state = State.FAILED;
            RvcVoiceChat.LOGGER.error("[RVC] AI runtime bootstrap failed", t);
        }
    }

    /**
     * The dependency-ordered load list for {@code base/cuda/}. Order is load-bearing: each
     * DLL must enter the process BEFORE anything that imports it. If a dependency is not
     * yet loaded, the Windows loader searches the system PATH for its name — and a machine
     * with its own CUDA/cuDNN install (common among AI users) then supplies a DIFFERENT
     * version under the same module name. Our copy can never displace it afterwards, and
     * cuDNN dies with SUBLIBRARY_VERSION_MISMATCH. Loading leaves-first keeps every name
     * resolving to our pinned copies; the shim {@code cudnn64_9.dll} goes last since it
     * lazy-loads all sublibraries by name at runtime.
     */
    private static final String[] CUDA_LOAD_ORDER = {
            "cudart64_12.dll",
            "nvJitLink_120_0.dll",
            "cublasLt64_12.dll",
            "cublas64_12.dll",
            "nvblas64_12.dll",
            "cufft64_11.dll",
            "cufftw64_11.dll",
            "cudnn_graph64_9.dll",
            "cudnn_ops64_9.dll",
            "cudnn_cnn64_9.dll",
            "cudnn_adv64_9.dll",
            "cudnn_engines_runtime_compiled64_9.dll",
            "cudnn_engines_precompiled64_9.dll",
            "cudnn_heuristic64_9.dll",
            "cudnn64_9.dll",
    };

    /**
     * Load every DLL in {@code base/cuda/} into the process so the CUDA provider's imports
     * resolve by module name regardless of the process PATH: known DLLs in explicit
     * dependency order first, then anything unlisted in multi-pass (a DLL whose dependency
     * hasn't been loaded yet fails, and succeeds on a later pass once the dependency is in).
     */
    private static void preloadCudaDlls() throws IOException {
        if (!Files.isDirectory(cudaDir())) {
            return;
        }
        List<Path> remaining = new ArrayList<>();
        for (String name : CUDA_LOAD_ORDER) {
            Path dll = cudaDir().resolve(name);
            if (Files.isRegularFile(dll)) {
                remaining.add(dll);
            }
        }
        try (var stream = Files.list(cudaDir())) {
            stream.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".dll"))
                    .filter(p -> !remaining.contains(p))
                    .sorted()
                    .forEach(remaining::add);
        }
        int total = remaining.size();
        UnsatisfiedLinkError lastError = null;
        boolean progress = true;
        while (progress && !remaining.isEmpty()) {
            progress = false;
            Iterator<Path> it = remaining.iterator();
            while (it.hasNext()) {
                Path dll = it.next();
                try {
                    System.load(dll.toAbsolutePath().toString());
                    it.remove();
                    progress = true;
                } catch (UnsatisfiedLinkError e) {
                    lastError = e;
                }
            }
        }
        if (remaining.isEmpty()) {
            RvcVoiceChat.LOGGER.info("[RVC] Preloaded {} CUDA/cuDNN DLLs", total);
        } else {
            // Not fatal: the engine falls back to CPU if the CUDA provider can't load.
            RvcVoiceChat.LOGGER.warn("[RVC] {}/{} CUDA DLLs failed to preload (GPU may fall back to CPU); last error: {}",
                    remaining.size(), total, lastError != null ? lastError.getMessage() : "?");
        }
    }
}
