package com.rvcvc.setup;

/**
 * One downloadable piece of the AI runtime. {@code sha256} and {@code size} describe the
 * file exactly as downloaded (before extraction).
 */
public record SetupComponent(String id, Kind kind, String url, String sha256, long size, String targetName) {

    public enum Kind {
        /** The onnxruntime_gpu jar from Maven Central: natives are extracted, the jar deleted. */
        ORT_JAR,
        /** An NVIDIA redistributable zip: {@code bin/*.dll} entries are extracted, the zip deleted. */
        NVIDIA_ZIP,
        /** A plain file moved into {@code base/} under {@link #targetName}. */
        MODEL
    }

    public String translationKey() {
        return "gui.rvcvc.setup.comp." + id;
    }
}
