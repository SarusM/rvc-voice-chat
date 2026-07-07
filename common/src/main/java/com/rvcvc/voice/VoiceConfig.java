package com.rvcvc.voice;

/**
 * Parsed {@code voice.json}. Every field has a default so a missing/partial file still works.
 *
 * <p>The {@code generator*} fields are ONNX input/output tensor names. Defaults match the
 * common <a href="https://github.com/w-okada/voice-changer">w-okada</a> RVC ONNX export.
 * If your export uses different names, override them here. The engine only feeds inputs that
 * actually exist on the model, so unused fields are harmless.
 */
public class VoiceConfig {

    /** Display name in-game. Falls back to the folder name if null/blank. */
    public String name;

    /** Generator output sample rate (32000 / 40000 / 48000 for typical RVC models). */
    public int sampleRate = 40000;

    /** Whether this model is pitch-conditioned (RVC "f0" models). */
    public boolean f0 = true;

    /** Semitone shift applied to the extracted pitch. +12 = one octave up. */
    public int transpose = 0;

    /** Speaker id for multi-speaker models. */
    public int speakerId = 0;

    // ---- ONNX generator tensor names (see class javadoc) ----
    public String generatorInputFeats = "feats";
    public String generatorInputPlen = "p_len";
    public String generatorInputPitch = "pitch";
    public String generatorInputPitchf = "pitchf";
    public String generatorInputSid = "sid";
    /** Leave null to just take the first output tensor. */
    public String generatorOutput = null;
}
