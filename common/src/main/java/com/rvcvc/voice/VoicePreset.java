package com.rvcvc.voice;

import net.minecraft.client.resources.language.I18n;

import java.nio.file.Path;

/** One non-AI effect preset: {@code presets/<id>/preset.json} + optional icon.png. */
public final class VoicePreset implements Voice {

    public final String id;
    public final Path directory;
    public final PresetConfig config;

    public VoicePreset(String id, Path directory, PresetConfig config) {
        this.id = id;
        this.directory = directory;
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
        return false;
    }

    @Override
    public String displayName() {
        // An explicit name in preset.json always wins, so player renames stick. Built-in
        // presets ship with no name and resolve through the language files instead.
        if (config.name != null && !config.name.isBlank()) {
            return config.name;
        }
        String key = "preset.rvcvc." + id;
        return I18n.exists(key) ? I18n.get(key) : id;
    }

    @Override
    public String toString() {
        return "VoicePreset[" + id + "]";
    }
}
