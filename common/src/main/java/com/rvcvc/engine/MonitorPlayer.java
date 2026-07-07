package com.rvcvc.engine;

import com.rvcvc.RvcVoiceChat;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;

/**
 * Plays converted frames on the default output device so the player can hear their own
 * changed voice ("self-monitor"). Runs on the inference worker; writes never block —
 * if the line's buffer is full the excess is dropped (preview quality over stalling
 * real-time inference).
 *
 * <p>Playback lags the microphone by the pipeline latency plus up to a second of line
 * buffer, which is normal for a monitor. Headphones recommended: on speakers the
 * converted voice feeds back into the microphone.
 */
final class MonitorPlayer {

    private static final AudioFormat FORMAT =
            new AudioFormat(RvcEngine.SVC_SAMPLE_RATE, 16, 1, true, false); // 48 kHz mono s16le
    private static final int BUFFER_BYTES = RvcEngine.SVC_SAMPLE_RATE * 2; // 1 s

    private SourceDataLine line;
    private boolean failed;

    synchronized void write(short[] pcm) {
        if (failed) {
            return;
        }
        try {
            if (line == null) {
                line = AudioSystem.getSourceDataLine(FORMAT);
                line.open(FORMAT, BUFFER_BYTES);
                line.start();
                RvcVoiceChat.LOGGER.info("[RVC] self-monitor playback started");
            }
            int samples = Math.min(pcm.length, line.available() / 2);
            if (samples <= 0) {
                return;
            }
            byte[] buf = new byte[samples * 2];
            for (int i = 0; i < samples; i++) {
                buf[i * 2] = (byte) (pcm[i] & 0xff);
                buf[i * 2 + 1] = (byte) ((pcm[i] >> 8) & 0xff);
            }
            line.write(buf, 0, buf.length);
        } catch (Exception e) {
            failed = true; // no audio out — disable quietly for this session
            RvcVoiceChat.LOGGER.warn("[RVC] self-monitor playback unavailable", e);
        }
    }

    /** Stop playback and drop whatever is still buffered. */
    synchronized void stop() {
        if (line != null) {
            line.flush();
            line.stop();
            line.close();
            line = null;
        }
    }
}
