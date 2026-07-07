package com.rvcvc.setup;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Small HTTP + hashing helpers shared by the runtime setup and the voice library. */
public final class Downloads {

    private Downloads() {}

    /** Open a GET connection; {@code rangeStart > 0} asks the server to resume from that byte. */
    public static HttpURLConnection open(String url, long rangeStart) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
        conn.setConnectTimeout(15_000);
        conn.setReadTimeout(30_000);
        conn.setRequestProperty("User-Agent", "rvcvc-minecraft-mod");
        if (rangeStart > 0) {
            conn.setRequestProperty("Range", "bytes=" + rangeStart + "-");
        }
        return conn;
    }

    /** Fetch a small text resource (an index.json), capped at {@code maxBytes}. */
    public static String readString(String url, int maxBytes) throws IOException {
        HttpURLConnection conn = open(url, 0);
        try {
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + code + " from " + conn.getURL().getHost());
            }
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    out.write(buf, 0, n);
                    if (out.size() > maxBytes) {
                        throw new IOException("index larger than " + maxBytes + " bytes");
                    }
                }
                return out.toString(StandardCharsets.UTF_8);
            }
        } finally {
            conn.disconnect();
        }
    }

    public static String sha256(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buf = new byte[1 << 20];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    digest.update(buf, 0, n);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e); // SHA-256 is mandatory in every JRE
        }
    }
}
