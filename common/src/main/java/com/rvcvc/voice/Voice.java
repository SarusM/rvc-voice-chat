package com.rvcvc.voice;

import java.nio.file.Path;

/** Anything the player can speak through: an AI (RVC) voice or a plain DSP effect preset. */
public interface Voice {

    /** Folder name — stable key. */
    String id();

    String displayName();

    /** The voice's folder (may contain an optional icon.png). */
    Path directory();

    /** True for neural RVC voices, false for non-AI DSP presets. */
    boolean isAi();
}
