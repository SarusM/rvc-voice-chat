package com.rvcvc.library;

/**
 * One downloadable voice from a catalog: a zip (model.onnx + voice.json + icon.png at the
 * root) installed into {@code config/rvcvc/voices/<id>/}. {@code sha256}/{@code size}
 * describe the zip. {@code source} is the catalog's display name, for attribution in the GUI.
 */
public record RemoteVoice(String id, String name, String author, String url,
                          String sha256, long size, String source) {

    public String displayName() {
        return name == null || name.isBlank() ? id : name;
    }
}
