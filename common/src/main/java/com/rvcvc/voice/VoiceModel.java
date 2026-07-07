package com.rvcvc.voice;

import java.nio.file.Path;

/** One installed AI voice: {@code voices/<id>/model.onnx} + optional {@code voice.json}. */
public final class VoiceModel implements Voice {

    public final String id;          // folder name, used as a stable key
    public final Path directory;
    public final Path modelPath;     // model.onnx
    public final VoiceConfig config;

    public VoiceModel(String id, Path directory, Path modelPath, VoiceConfig config) {
        this.id = id;
        this.directory = directory;
        this.modelPath = modelPath;
        this.config = config;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public Path directory() {
        return directory;
    }

    @Override
    public boolean isAi() {
        return true;
    }

    @Override
    public String displayName() {
        return (config.name != null && !config.name.isBlank()) ? config.name : id;
    }

    @Override
    public String toString() {
        return "VoiceModel[" + id + "]";
    }
}
