package com.rvcvc.engine;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Minimal streaming WAV writer (48 kHz mono 16-bit) used to monitor the converted output
 * for debugging — you can't hear your own outgoing voice in voice chat, so we dump it here.
 * The RIFF/data sizes are patched after every append so the file is always playable.
 */
public final class WavRecorder implements AutoCloseable {

    private static final int SAMPLE_RATE = RvcEngine.SVC_SAMPLE_RATE;

    private final RandomAccessFile raf;
    private int dataBytes = 0;

    public WavRecorder(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        raf = new RandomAccessFile(file.toFile(), "rw");
        raf.setLength(0);
        raf.seek(0);
        raf.writeBytes("RIFF");
        writeIntLE(36);              // chunk size (patched later)
        raf.writeBytes("WAVE");
        raf.writeBytes("fmt ");
        writeIntLE(16);              // fmt chunk size
        writeShortLE(1);             // PCM
        writeShortLE(1);             // channels = mono
        writeIntLE(SAMPLE_RATE);
        writeIntLE(SAMPLE_RATE * 2); // byte rate = rate * channels * 2
        writeShortLE(2);             // block align
        writeShortLE(16);            // bits per sample
        raf.writeBytes("data");
        writeIntLE(0);               // data size (patched later)
    }

    public synchronized void append(short[] pcm) throws IOException {
        raf.seek(44 + dataBytes);
        byte[] buf = new byte[pcm.length * 2];
        for (int i = 0; i < pcm.length; i++) {
            buf[i * 2] = (byte) (pcm[i] & 0xff);
            buf[i * 2 + 1] = (byte) ((pcm[i] >> 8) & 0xff);
        }
        raf.write(buf);
        dataBytes += buf.length;

        raf.seek(4);
        writeIntLE(36 + dataBytes);
        raf.seek(40);
        writeIntLE(dataBytes);
    }

    private void writeIntLE(int v) throws IOException {
        raf.write(v & 0xff);
        raf.write((v >> 8) & 0xff);
        raf.write((v >> 16) & 0xff);
        raf.write((v >> 24) & 0xff);
    }

    private void writeShortLE(int v) throws IOException {
        raf.write(v & 0xff);
        raf.write((v >> 8) & 0xff);
    }

    @Override
    public synchronized void close() throws IOException {
        raf.close();
    }
}
