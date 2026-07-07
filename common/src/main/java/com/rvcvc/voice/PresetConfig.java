package com.rvcvc.voice;

/**
 * Parsed {@code preset.json} — parameters of a non-AI DSP effect chain.
 * Every field has a neutral default, so a partial file works. The chain order is:
 * pitch -> ring-mod (robot) -> high-pass -> low-pass -> distortion -> echo -> gain.
 */
public class PresetConfig {

    /** Display name in the GUI. Falls back to the folder name if null/blank. */
    public String name;

    /** Pitch shift in semitones (-12..+12). 0 = off. */
    public double pitch = 0;

    /** Ring-modulator carrier in Hz for the classic robot sound. 0 = off. */
    public double robotHz = 0;

    /** Soft-clip drive, 0..1. 0 = off. */
    public double distortion = 0;

    /** Echo delay in milliseconds (0 = off, max 1000). */
    public int echoDelayMs = 0;

    /** Echo feedback, 0..0.9. */
    public double echoFeedback = 0.3;

    /** Echo wet level, 0..1. */
    public double echoMix = 0.5;

    /** High-pass cutoff in Hz (cuts lows; e.g. 350 for telephone). 0 = off. */
    public int highpassHz = 0;

    /** Low-pass cutoff in Hz (cuts highs; e.g. 3200 for telephone). 0 = off. */
    public int lowpassHz = 0;

    /** Output gain, 0.5..2. */
    public double gain = 1.0;
}
