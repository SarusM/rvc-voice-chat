package com.rvcvc.setup;

import com.rvcvc.RvcVoiceChat;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Downloads the {@link SetupManifest} components into {@code config/rvcvc/base/}, driven by
 * the AI setup screen. One background thread, components processed in order.
 *
 * <p>Downloads land in {@code base/downloads/<id>.part} and survive a pause or a crash:
 * the next start resumes with an HTTP Range request. Every file is SHA-256-verified before
 * it is unpacked or moved into place, so a corrupted or tampered download fails loudly and
 * is deleted rather than half-installed. Archives are deleted after extraction.
 */
public final class DownloadManager {

    public enum Status { PENDING, DOWNLOADING, VERIFYING, EXTRACTING, DONE, ERROR }

    /** Progress of one component in the current session; read from the render thread. */
    public static final class Item {
        public final SetupComponent component;
        private volatile Status status = Status.PENDING;
        private volatile long bytesDone;

        Item(SetupComponent component) {
            this.component = component;
        }

        public Status status() {
            return status;
        }

        public long bytesDone() {
            return bytesDone;
        }
    }

    /** Thrown from the transfer loop when the user hits pause. */
    private static final class PausedException extends IOException {}

    private static final int MAX_ATTEMPTS = 3;

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "RVC-Setup");
        t.setDaemon(true);
        return t;
    });

    private static volatile List<Item> items = List.of();
    private static volatile boolean running;
    private static volatile boolean pauseRequested;
    private static volatile String error;

    private DownloadManager() {}

    public static boolean isRunning() {
        return running;
    }

    public static String error() {
        return error;
    }

    public static List<Item> items() {
        return items;
    }

    public static long totalBytes() {
        long sum = 0;
        for (Item i : items) {
            sum += i.component.size();
        }
        return sum;
    }

    public static long doneBytes() {
        long sum = 0;
        for (Item i : items) {
            sum += i.status == Status.DONE ? i.component.size() : Math.min(i.bytesDone, i.component.size());
        }
        return sum;
    }

    public static synchronized void start() {
        if (running) {
            return;
        }
        List<SetupComponent> missing = RuntimeSetup.missingComponents();
        if (missing.isEmpty()) {
            RuntimeSetup.refresh();
            return;
        }
        error = null;
        pauseRequested = false;
        try {
            Files.createDirectories(RuntimeSetup.downloadsDir());
            Files.createDirectories(RuntimeSetup.runtimeDir());
            Files.createDirectories(RuntimeSetup.cudaDir());
        } catch (IOException e) {
            error = "cannot create " + RuntimeSetup.baseDir() + ": " + e.getMessage();
            return;
        }
        // Peak usage = remaining downloads + the largest archive unpacked before deletion.
        long need = missing.stream().mapToLong(SetupComponent::size).sum() + 2_000_000_000L;
        long usable = RuntimeSetup.baseDir().toFile().getUsableSpace();
        if (usable > 0 && usable < need) {
            error = String.format(Locale.ROOT, "not enough disk space: %.1f GB free, ~%.1f GB needed",
                    usable / 1e9, need / 1e9);
            return;
        }
        items = missing.stream().map(Item::new).toList();
        running = true;
        EXEC.submit(DownloadManager::run);
    }

    /** Stops after the current buffer; finished bytes are kept and resumed next time. */
    public static void pause() {
        pauseRequested = true;
    }

    private static void run() {
        try {
            for (Item item : items) {
                if (pauseRequested) {
                    break;
                }
                try {
                    process(item);
                    item.status = Status.DONE;
                } catch (PausedException e) {
                    item.status = Status.PENDING;
                    break;
                } catch (Exception e) {
                    item.status = Status.ERROR;
                    error = item.component.id() + ": " + e.getMessage();
                    RvcVoiceChat.LOGGER.error("[RVC] Setup component '{}' failed", item.component.id(), e);
                    break;
                }
            }
        } finally {
            running = false;
            if (error == null && !pauseRequested) {
                RuntimeSetup.refresh(); // everything installed -> bootstraps the engine
            }
        }
    }

    private static void process(Item item) throws IOException {
        SetupComponent c = item.component;
        Path part = RuntimeSetup.downloadsDir().resolve(c.id() + ".part");
        download(item, part);
        verify(item, part);
        install(item, part);
    }

    private static void download(Item item, Path part) throws IOException {
        SetupComponent c = item.component;
        long have = Files.isRegularFile(part) ? Files.size(part) : 0;
        if (have > c.size()) {
            Files.delete(part); // stale leftover from a manifest change
            have = 0;
        }
        item.bytesDone = have;
        if (have == c.size()) {
            return; // fully downloaded earlier, verification pending
        }
        item.status = Status.DOWNLOADING;

        IOException lastFailure = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                have = transfer(item, part, have);
                if (have == c.size()) {
                    return;
                }
                lastFailure = new IOException("connection closed at " + have + "/" + c.size() + " bytes");
            } catch (PausedException e) {
                throw e;
            } catch (IOException e) {
                lastFailure = e;
                RvcVoiceChat.LOGGER.warn("[RVC] '{}' download attempt {}/{} failed: {}",
                        c.id(), attempt, MAX_ATTEMPTS, e.getMessage());
            }
        }
        throw lastFailure;
    }

    /** One HTTP attempt; returns the new byte count in {@code part}. */
    private static long transfer(Item item, Path part, long have) throws IOException {
        SetupComponent c = item.component;
        HttpURLConnection conn = Downloads.open(c.url(), have);
        try {
            int code = conn.getResponseCode();
            boolean append = code == HttpURLConnection.HTTP_PARTIAL && have > 0;
            if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                throw new IOException("HTTP " + code + " from " + conn.getURL().getHost());
            }
            if (!append) {
                have = 0; // server ignored the Range header — start over
                item.bytesDone = 0;
            }
            try (InputStream in = conn.getInputStream();
                 OutputStream out = Files.newOutputStream(part, StandardOpenOption.CREATE,
                         StandardOpenOption.WRITE,
                         append ? StandardOpenOption.APPEND : StandardOpenOption.TRUNCATE_EXISTING)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    if (pauseRequested) {
                        throw new PausedException();
                    }
                    out.write(buf, 0, n);
                    have += n;
                    item.bytesDone = have;
                }
            }
            return have;
        } finally {
            conn.disconnect();
        }
    }

    private static void verify(Item item, Path part) throws IOException {
        SetupComponent c = item.component;
        item.status = Status.VERIFYING;
        String actual = Downloads.sha256(part);
        if (!actual.equalsIgnoreCase(c.sha256())) {
            Files.delete(part);
            item.bytesDone = 0;
            throw new IOException("checksum mismatch (got " + actual.substring(0, 12)
                    + "…, expected " + c.sha256().substring(0, 12) + "…) — download deleted, try again");
        }
    }

    private static void install(Item item, Path part) throws IOException {
        SetupComponent c = item.component;
        item.status = Status.EXTRACTING;
        switch (c.kind()) {
            case ORT_JAR -> {
                try (ZipFile zip = new ZipFile(part.toFile())) {
                    String prefix = "ai/onnxruntime/native/" + SetupManifest.osNativeDir() + "/";
                    for (String lib : RuntimeSetup.ortLibs()) {
                        ZipEntry entry = zip.getEntry(prefix + lib);
                        if (entry == null) {
                            throw new IOException("missing " + prefix + lib + " inside the ONNX Runtime jar");
                        }
                        extractEntry(zip, entry, RuntimeSetup.runtimeDir().resolve(lib));
                    }
                }
                Files.delete(part);
            }
            case NVIDIA_ZIP -> {
                try (ZipFile zip = new ZipFile(part.toFile())) {
                    Enumeration<? extends ZipEntry> entries = zip.entries();
                    while (entries.hasMoreElements()) {
                        ZipEntry entry = entries.nextElement();
                        String name = entry.getName().replace('\\', '/');
                        String file = name.substring(name.lastIndexOf('/') + 1);
                        if (entry.isDirectory() || !name.contains("/bin/")
                                || !file.toLowerCase(Locale.ROOT).endsWith(".dll")) {
                            continue;
                        }
                        extractEntry(zip, entry, RuntimeSetup.cudaDir().resolve(file));
                    }
                }
                Files.delete(part);
            }
            case MODEL -> {
                Files.createDirectories(RuntimeSetup.baseDir());
                Files.move(part, RuntimeSetup.baseDir().resolve(c.targetName()),
                        StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private static void extractEntry(ZipFile zip, ZipEntry entry, Path target) throws IOException {
        try (InputStream in = zip.getInputStream(entry)) {
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
