# RVC Voice Chat

Real-time AI **voice changer** add-on for [Simple Voice Chat](https://modrinth.com/mod/simple-voice-chat).
It intercepts your outgoing microphone audio (client-side, before Opus encoding), runs an
**RVC** voice-conversion model on the GPU via **ONNX Runtime (CUDA)**, and sends the converted
voice to the server. Voices install in one click from in-game catalogs — no external app, no Python.

**Download:** [Modrinth](https://modrinth.com/mod/rvc-voice-chat)

- **MC / Loaders:** 1.21.11, **NeoForge** and **Fabric** (two jars from one shared codebase)
- **Engine:** ONNX-in-Java (`onnxruntime_gpu`, CUDA EP), natives downloaded on first use
- **Hook:** `ClientSoundEvent` (`getRawAudio` / `setRawAudio`, 48 kHz mono 16-bit)

---

## Requirements (player side)

- **AI voices:** NVIDIA GPU with a recent driver (CUDA 12 era), Windows/Linux x64,
  ~4 GB of disk for the one-time engine download. **No CUDA Toolkit / cuDNN install needed** —
  the mod downloads the runtime libraries itself (see below).
- **FX presets:** any PC, no GPU.

If the CUDA provider can't initialize, the engine logs a warning and falls back to CPU
(much slower — realtime not guaranteed).

## One-time AI setup (what the mod downloads)

The jar ships only ONNX Runtime's Java API (~260 KB total). The heavy parts are fetched on
first use by `common/.../setup/` (GUI: *Set up AI voices…*), all pinned by SHA-256, with
pause/resume:

| Component | Source |
|-----------|--------|
| ONNX Runtime GPU natives | Maven Central (`onnxruntime_gpu`, MIT) |
| CUDA runtime, cuBLAS, cuFFT, nvJitLink, cuDNN 9 | NVIDIA redistributable CDN |
| `contentvec.onnx` (voice encoder), `rmvpe.onnx` (pitch) | HuggingFace (canonical RVC ecosystem files) |

Everything lands in `config/rvcvc/base/`. URLs can be overridden without a mod update via
`config/rvcvc/downloads.json`. DLLs are preloaded in explicit dependency order so a system-wide
CUDA/cuDNN install (even a mismatched version) cannot poison the process.

## Voice catalogs

Voices are distributed as zips (`model.onnx` + `voice.json` + `icon.png`) referenced by an
`index.json` catalog. Built-in catalogs live in `VoiceLibrary.DEFAULT_SOURCES`; players can add
third-party catalog URLs in the GUI (persisted in `config/rvcvc/voice_sources.json`).
Catalog voices appear directly in the voice picker with a download button.

Publishing tooling lives in [voice-dist/](voice-dist/README.md) — `make_voice_dist.py` packs
voice folders into zips and generates the indexes.

## Folder layout

```
config/rvcvc/
  base/                     <- AI runtime + shared models (auto-downloaded)
  voices/                   <- installed AI voices
    goblin/
      model.onnx            <- the RVC generator
      voice.json            <- optional metadata (see below)
      icon.png              <- optional GUI icon
  presets/                  <- non-AI DSP effect presets (created on first run)
    robot/
      preset.json           <- effect parameters
      icon.png              <- optional GUI icon
```

### voice.json

All fields optional; shown with defaults:

```json
{
  "name": "Goblin",
  "sampleRate": 40000,        // generator output SR: 32000 / 40000 / 48000
  "f0": true,                 // pitch-conditioned model?
  "transpose": 0,             // semitone shift (+12 = octave up)
  "speakerId": 0,             // sid for multi-speaker models

  // ONNX generator input names — defaults match w-okada exports; override only if needed:
  "generatorInputFeats": "feats",
  "generatorInputPlen": "p_len",
  "generatorInputPitch": "pitch",
  "generatorInputPitchf": "pitchf",
  "generatorInputSid": "sid",
  "generatorOutput": null       // null = first output tensor
}
```

## Making your own voices (.pth → .onnx)

Community RVC models ship as PyTorch `.pth` — **Java can't load those**. Convert once to ONNX
with **[w-okada/voice-changer](https://github.com/w-okada/voice-changer)**'s ONNX export or the
RVC WebUI "Export ONNX" option, then drop the folder into `config/rvcvc/voices/` (or publish it
through a catalog).

The FAISS `.index` ("retrieval") step is **not** used — it's pure neural conversion. That's
normal for realtime; timbre lock is slightly weaker than offline RVC.

## Controls

| Key | Action |
|-----|--------|
| `H` | Open the voice picker GUI |
| `]` | Toggle voice changer on/off |
| `[` | Cycle to next installed voice |
| `N` | Reload the `voices/` folder |

There is also an **RVC** button on Simple Voice Chat's main menu (default `V`). While the
changer is ON, a bottom-right HUD indicator shows the active voice; it can be disabled in the
GUI (persisted in `config/rvcvc/settings.json`).

## Effect presets (no AI)

Classic DSP effects — pitch shift, robot (ring mod), distortion, echo, high/low-pass, gain —
run synchronously with no added latency and no GPU. Eight built-in presets extract to
`config/rvcvc/presets/` on first run; their display names come from the language files
(`preset.rvcvc.<id>`), so they localize. **Create preset** in the GUI has a live Test mode;
right-click a preset to edit it.

## Build

Requires JDK 21 (the Gradle 9.5.1 wrapper fetches it automatically via foojay if missing).

All mod code lives in `common/` and is compiled twice — `neoforge/` (ModDevGradle) and
`fabric/` (fabric-loom-remap) contain the thin entry points and loader manifests.

```bash
./gradlew build                    # both jars -> {neoforge,fabric}/build/libs/
./gradlew :neoforge:runClient      # NeoForge dev test (pulls SVC from Modrinth automatically)
./gradlew :fabric:runClient        # Fabric dev test
```

Dev runs keep the full `onnxruntime_gpu` jar on the classpath (nothing is downloaded), but GPU
mode in dev needs a local CUDA 12 + cuDNN 9 install — see the PATH wiring in the loaders'
`build.gradle`.

## Latency / quality tuning

- `RvcEngine.HOP_FRAMES` (320 ms) sets the added latency and how often inference runs;
  `CONTEXT_FRAMES` (480 ms) is the lookback that stabilizes content features. Lower = snappier, rougher.
- Consecutive windows overlap and are joined with a 40 ms crossfade (`CROSSFADE_SAMPLES`).
- While the changer is ON but models are loading / the pipeline warms up / inference falls
  behind, the mod transmits **silence** — the real voice is never leaked.

## Known limitations

- Tensor shapes/names in `RvcInference` assume the w-okada RVC export — verify against your models.
- ContentVec feature-rate vs generator-rate alignment (2× upsample in some exports) is left as-is.
- CUDA auto-download covers Windows only; Linux players use system CUDA packages (CPU works out of the box).

## License

**All Rights Reserved** — the source is published for reference and transparency; see
[LICENSE](LICENSE). Bundled ONNX Runtime Java API classes are MIT © Microsoft.
