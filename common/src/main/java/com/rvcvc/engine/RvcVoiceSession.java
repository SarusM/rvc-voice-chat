package com.rvcvc.engine;

import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

import java.nio.file.Path;

/** ONNX session for a single voice's RVC generator. */
public final class RvcVoiceSession implements AutoCloseable {

    public final OrtSession generator;

    public RvcVoiceSession(OrtEnvironment env, OrtSession.SessionOptions opts, Path modelPath)
            throws OrtException {
        this.generator = env.createSession(modelPath.toString(), opts);
    }

    @Override
    public void close() throws OrtException {
        generator.close();
    }
}
