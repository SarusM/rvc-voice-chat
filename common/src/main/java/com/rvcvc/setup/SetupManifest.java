package com.rvcvc.setup;

import com.rvcvc.RvcVoiceChat;
import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The pinned set of files the AI engine needs at runtime. None of them can ship inside the
 * mod jar — Modrinth caps a file at 500 MiB and together they are ~2.5 GB — so they are
 * downloaded once into {@code config/rvcvc/base/} by {@link DownloadManager}.
 *
 * <p>Every URL is an official distribution point (Maven Central, NVIDIA's redistributable
 * CDN, the RVC authors' HuggingFace repos) and every file is pinned by SHA-256, so a
 * compromised or moved upstream turns into a checksum error rather than arbitrary code.
 *
 * <p>Any entry can be overridden without a mod update via {@code config/rvcvc/downloads.json}:
 * <pre>{"rmvpe": {"url": "https://...", "sha256": "...", "size": 123}}</pre>
 */
public final class SetupManifest {

    private static final String MAVEN = "https://repo1.maven.org/maven2/";
    private static final String NV_CUDA = "https://developer.download.nvidia.com/compute/cuda/redist/";
    private static final String NV_CUDNN = "https://developer.download.nvidia.com/compute/cudnn/redist/";
    private static final String HF = "https://huggingface.co/";

    private static volatile List<SetupComponent> cached;

    private SetupManifest() {}

    public static List<SetupComponent> components() {
        List<SetupComponent> list = cached;
        if (list == null) {
            cached = list = build();
        }
        return list;
    }

    private static List<SetupComponent> build() {
        List<SetupComponent> all = new ArrayList<>();

        // ONNX Runtime with the CUDA execution provider. The jar is mostly native libraries
        // (~1.7 GB unpacked incl. debug symbols we skip); we extract 4 of them and delete it.
        all.add(new SetupComponent("ort", SetupComponent.Kind.ORT_JAR,
                MAVEN + "com/microsoft/onnxruntime/onnxruntime_gpu/1.20.0/onnxruntime_gpu-1.20.0.jar",
                "ab70f78259cc730ef27072ca83fd4cea5682e51530081cf12be2ecd2910fa4e4",
                551_497_783L, null));

        if (isWindows()) {
            // CUDA runtime pieces the CUDA provider links against. Versions come from the
            // CUDA 12.6.3 / cuDNN 9.5.1 redistrib manifests; NVIDIA's EULA allows
            // redistributing exactly these runtime archives (this is how PyTorch wheels ship).
            all.add(new SetupComponent("cudart", SetupComponent.Kind.NVIDIA_ZIP,
                    NV_CUDA + "cuda_cudart/windows-x86_64/cuda_cudart-windows-x86_64-12.6.77-archive.zip",
                    "7a313bc0c93b1a50bb03aa9783a199ae70c3b66e2d8084da65e8254a8577b925",
                    2_512_007L, null));
            all.add(new SetupComponent("cublas", SetupComponent.Kind.NVIDIA_ZIP,
                    NV_CUDA + "libcublas/windows-x86_64/libcublas-windows-x86_64-12.6.4.1-archive.zip",
                    "1a87ec80f8c0e5a39badc87010d479930c5b63abd788b3a05bd688a5980a3d07",
                    428_583_217L, null));
            // cublasLt 12.x links nvJitLink, so it must sit next to it.
            all.add(new SetupComponent("nvjitlink", SetupComponent.Kind.NVIDIA_ZIP,
                    NV_CUDA + "libnvjitlink/windows-x86_64/libnvjitlink-windows-x86_64-12.6.85-archive.zip",
                    "035445b0be5f7cf4b7ee26f0a476de9d25322857b728df270bb11f3e61d0623f",
                    153_235_665L, null));
            all.add(new SetupComponent("cufft", SetupComponent.Kind.NVIDIA_ZIP,
                    NV_CUDA + "libcufft/windows-x86_64/libcufft-windows-x86_64-11.3.0.4-archive.zip",
                    "7b3c75e90a907b3a2d215f7c846d67b684c6ddb76369d1bced67d2cdd411014b",
                    197_843_242L, null));
            all.add(new SetupComponent("cudnn", SetupComponent.Kind.NVIDIA_ZIP,
                    NV_CUDNN + "cudnn/windows-x86_64/cudnn-windows-x86_64-9.5.1.17_cuda12-archive.zip",
                    "3a4cecc8b6d6aa7f6777620e6f2c129b76be635357c4506f2c4ccdbe0e2a1641",
                    557_597_538L, null));
        }
        // On Linux the CUDA/cuDNN runtime comes from the distro (nvidia packages); we only
        // fetch what has no system package. CPU inference works without any of it.

        // Base models, shared by every voice. These are the RVC ecosystem's canonical files:
        // rmvpe.onnx from the RVC authors' own repo, ContentVec (768-dim, 12-layer ONNX
        // export) from MoeSS-SUBModel — hashes match the files this mod was developed with.
        all.add(new SetupComponent("contentvec", SetupComponent.Kind.MODEL,
                HF + "NaruseMioShirakana/MoeSS-SUBModel/resolve/main/vec-768-layer-12.onnx",
                "b3886e7dff1495cda514f94f4680a7b1261e05d6929f5c764cdb17934b413c2a",
                377_655_729L, "contentvec.onnx"));
        all.add(new SetupComponent("rmvpe", SetupComponent.Kind.MODEL,
                HF + "lj1995/VoiceConversionWebUI/resolve/main/rmvpe.onnx",
                "5370e71ac80af8b4b7c793d27efd51fd8bf962de3a7ede0766dac0befa3660fd",
                361_688_443L, "rmvpe.onnx"));

        applyOverrides(all);
        return List.copyOf(all);
    }

    /** Merge per-id {url, sha256, size} overrides from config/rvcvc/downloads.json, if present. */
    private static void applyOverrides(List<SetupComponent> all) {
        try {
            Path file = RvcVoiceChat.configDir().resolve("downloads.json");
            if (!Files.isRegularFile(file)) {
                return;
            }
            JsonObject json = new Gson().fromJson(Files.readString(file), JsonObject.class);
            if (json == null) {
                return;
            }
            for (int i = 0; i < all.size(); i++) {
                SetupComponent c = all.get(i);
                if (!(json.get(c.id()) instanceof JsonObject o)) {
                    continue;
                }
                String url = o.has("url") ? o.get("url").getAsString() : c.url();
                String sha = o.has("sha256") ? o.get("sha256").getAsString() : c.sha256();
                long size = o.has("size") ? o.get("size").getAsLong() : c.size();
                all.set(i, new SetupComponent(c.id(), c.kind(), url, sha, size, c.targetName()));
                RvcVoiceChat.LOGGER.info("[RVC] downloads.json overrides component '{}'", c.id());
            }
        } catch (Exception e) {
            RvcVoiceChat.LOGGER.warn("[RVC] Ignoring malformed downloads.json", e);
        }
    }

    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    public static boolean isLinux() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux");
    }

    /** The ORT GPU package ships win-x64 and linux-x64 natives only. */
    public static boolean osSupported() {
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        boolean x64 = arch.equals("amd64") || arch.equals("x86_64");
        return x64 && (isWindows() || isLinux());
    }

    /** Directory name inside the ORT jar's {@code ai/onnxruntime/native/}. */
    public static String osNativeDir() {
        return isWindows() ? "win-x64" : "linux-x64";
    }
}
