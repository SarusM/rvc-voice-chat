package com.rvcvc.library;

import com.rvcvc.RvcVoiceChat;
import com.rvcvc.setup.Downloads;
import com.rvcvc.setup.RuntimeSetup;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Enumeration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Downloads a {@link RemoteVoice} zip, verifies its SHA-256 against the catalog entry, and
 * unpacks it into {@code config/rvcvc/voices/<id>/}. One voice at a time on a background
 * thread; partial downloads resume. Zip entries are flattened to their base file name and
 * filtered to a safe character set, so a malicious catalog cannot escape the voice folder.
 */
public final class VoiceInstaller {

    public enum Status { WAITING, DOWNLOADING, VERIFYING, EXTRACTING, DONE, ERROR }

    public static final class Job {
        private volatile Status status = Status.WAITING;
        private volatile long bytesDone;
        private volatile String error;

        public Status status() {
            return status;
        }

        public long bytesDone() {
            return bytesDone;
        }

        public String error() {
            return error;
        }
    }

    private static final int MAX_ATTEMPTS = 3;

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "RVC-VoiceInstall");
        t.setDaemon(true);
        return t;
    });

    private static final Map<String, Job> JOBS = new ConcurrentHashMap<>();
    private static final AtomicBoolean VOICES_CHANGED = new AtomicBoolean(false);

    private VoiceInstaller() {}

    public static Job job(String id) {
        return JOBS.get(id);
    }

    public static boolean installed(RemoteVoice voice) {
        return Files.isRegularFile(voicesDir().resolve(voice.id()).resolve("model.onnx"));
    }

    /** True once after any install finishes — the GUI reloads the voice registry on it. */
    public static boolean consumeVoicesChanged() {
        return VOICES_CHANGED.getAndSet(false);
    }

    public static void install(RemoteVoice voice) {
        Job existing = JOBS.get(voice.id());
        if (existing != null && existing.status != Status.ERROR && existing.status != Status.DONE) {
            return; // already queued or running
        }
        Job job = new Job();
        JOBS.put(voice.id(), job);
        EXEC.submit(() -> run(voice, job));
    }

    private static void run(RemoteVoice voice, Job job) {
        try {
            Files.createDirectories(RuntimeSetup.downloadsDir());
            Path part = RuntimeSetup.downloadsDir().resolve("voice-" + voice.id() + ".part");
            download(voice, job, part);

            job.status = Status.VERIFYING;
            String actual = Downloads.sha256(part);
            if (!actual.equalsIgnoreCase(voice.sha256())) {
                Files.delete(part);
                throw new IOException("checksum mismatch — corrupted download, try again");
            }

            job.status = Status.EXTRACTING;
            extract(voice, part);
            Files.delete(part);

            job.status = Status.DONE;
            VOICES_CHANGED.set(true);
            RvcVoiceChat.LOGGER.info("[RVC] Installed voice '{}' from catalog '{}'", voice.id(), voice.source());
        } catch (Exception e) {
            job.error = e.getMessage();
            job.status = Status.ERROR;
            RvcVoiceChat.LOGGER.error("[RVC] Voice '{}' install failed", voice.id(), e);
        }
    }

    private static void download(RemoteVoice voice, Job job, Path part) throws IOException {
        long have = Files.isRegularFile(part) ? Files.size(part) : 0;
        if (have > voice.size()) {
            Files.delete(part); // stale leftover from a catalog change
            have = 0;
        }
        job.bytesDone = have;
        if (have == voice.size()) {
            return;
        }
        job.status = Status.DOWNLOADING;

        IOException lastFailure = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                have = transfer(voice, job, part, have);
                if (have == voice.size()) {
                    return;
                }
                lastFailure = new IOException("connection closed at " + have + "/" + voice.size() + " bytes");
            } catch (IOException e) {
                lastFailure = e;
                RvcVoiceChat.LOGGER.warn("[RVC] Voice '{}' download attempt {}/{} failed: {}",
                        voice.id(), attempt, MAX_ATTEMPTS, e.getMessage());
            }
        }
        throw lastFailure;
    }

    private static long transfer(RemoteVoice voice, Job job, Path part, long have) throws IOException {
        HttpURLConnection conn = Downloads.open(voice.url(), have);
        try {
            int code = conn.getResponseCode();
            boolean append = code == HttpURLConnection.HTTP_PARTIAL && have > 0;
            if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                throw new IOException("HTTP " + code + " from " + conn.getURL().getHost());
            }
            if (!append) {
                have = 0; // server ignored the Range header — start over
                job.bytesDone = 0;
            }
            try (InputStream in = conn.getInputStream();
                 OutputStream out = Files.newOutputStream(part, StandardOpenOption.CREATE,
                         StandardOpenOption.WRITE,
                         append ? StandardOpenOption.APPEND : StandardOpenOption.TRUNCATE_EXISTING)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    out.write(buf, 0, n);
                    have += n;
                    job.bytesDone = have;
                }
            }
            return have;
        } finally {
            conn.disconnect();
        }
    }

    private static void extract(RemoteVoice voice, Path zip) throws IOException {
        Path target = voicesDir().resolve(voice.id());
        Files.createDirectories(target);
        boolean gotModel = false;
        try (ZipFile file = new ZipFile(zip.toFile())) {
            Enumeration<? extends ZipEntry> entries = file.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }
                // Flatten to the base name and whitelist its characters: catalog zips are
                // third-party input and must not write outside voices/<id>/.
                String name = entry.getName().replace('\\', '/');
                name = name.substring(name.lastIndexOf('/') + 1);
                if (!name.matches("[A-Za-z0-9._-]{1,128}") || name.startsWith(".")) {
                    continue;
                }
                gotModel |= name.equals("model.onnx");
                try (InputStream in = file.getInputStream(entry)) {
                    Files.copy(in, target.resolve(name), StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
        if (!gotModel) {
            throw new IOException("archive has no model.onnx — not a voice pack");
        }
    }

    private static Path voicesDir() {
        return RvcVoiceChat.configDir().resolve("voices");
    }
}
