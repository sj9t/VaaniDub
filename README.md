# VaaniDub — Offline English → Hindi AI Video & Audio Dubbing for Android

VaaniDub is a free, open-source, privacy-first Android application that dubs English videos and audio files into **natural conversational Hindi** completely offline on your phone.

- **Zero cloud AI APIs, zero accounts, zero uploads** — once the compact AI models are downloaded inside the app, dubbing works 100% in Airplane Mode.
- **Built for 6–8 GB RAM Android devices** — AI engines load strictly one stage at a time (`Whisper.cpp` → unload → `OPUS-MT ONNX` → unload → `Piper Hindi TTS` → unload → `FFmpeg` render), with chunked streaming audio processing and thermal/battery guards.

## Core Capabilities

1. **Offline English Speech Recognition (`whisper.cpp v1.9.6` C++ JNI)**
   - Quantized Tiny (`43 MB`) and Base (`60 MB`) GGML models with automatic English language detection and millisecond timestamps.
   - Paired with **Silero VAD v5** (`644 KB`) so Whisper skips pure music/silence and stays fast on long clips.
2. **Offline English → Natural Conversational Hindi (`OPUS-MT EN→HI` ONNX)**
   - Quantized `Xenova/opus-mt-en-hi` encoder/decoder running via `onnxruntime-android` with NNAPI acceleration + CPU/XNNPACK fallback.
   - Pure-Kotlin SentencePiece Unigram Viterbi tokenizer (`source.spm` + `vocab.json`) + conversational Hindi normalizer (`HindiConversationalPostProcessor`).
3. **Neural Hindi Text-to-Speech (`Piper hi_IN` via `sherpa-onnx` + `piper-phonemize`)**
   - Multiple offline INT8 Indian Hindi voices (**Rohan** Male, **Priyamvada** Female, **Pratham** Male) derived from IIT Madras IndicTTS.
   - Two-pass natural duration matching (`0.82x–1.38x`) keeps Hindi speech synchronized with original English dialogue slots without robotic distortion.
4. **Background Music & SFX Preservation + Multi-Speaker Diarization**
   - Optional **GTCRN Neural Speech Separator** (`536 KB`) + adaptive dialogue-window ducking preserves background music & sound effects while suppressing English speech.
   - Optional **Pyannote Segmentation 3.0 + 3D-Speaker ERes2Net** diarization detects multiple speakers and lets you assign different Hindi voices per speaker.
5. **FFmpeg Video & Subtitle Export**
   - Supports **MP4, MKV, MOV, AVI, MP3, WAV, M4A**.
   - Stream-copies original H.264/HEVC/AV1/VP9 video (`-c:v copy`) to preserve resolution & FPS, and exports **Hindi `.srt`** and **Bilingual `.srt`** subtitles.
6. **Complete Material 3 Dark-First Studio UI**
   - Home & Batch Queue • Language & BGM Setup • English Transcription • Side-by-Side Hindi Editor • Voice & Volume Studio • Live Foreground Service Progress (Pause / Cancel / Resume) • ExoPlayer A/B Original vs Dubbed Preview • Export & Share • Offline Model Manager.

## Quick Start

1. Install the APK from [GitHub Releases](../../releases) (or build from source below).
2. Open the **Models** tab and tap **Download Starter Pack (~176 MB)**.
3. Once downloaded, turn on Airplane Mode if you like, select any English video or audio file in **Studio**, and tap **Auto-Dub Entire Video to Hindi**.

See [MODEL_SETUP.md](MODEL_SETUP.md) for direct model URLs and manual offline sideloading, and [ARCHITECTURE.md](ARCHITECTURE.md) for the memory-safe pipeline design.

## Building from Source

### Prerequisites
- Android Studio Ladybug / Meerkat or newer (JDK 17, Android SDK 35, Android NDK r26/r27+, CMake 3.22.1+)
- Internet access on first Gradle sync to fetch `whisper.cpp v1.9.6` (CMake `FetchContent`) and `sherpa-onnx-static-link-onnxruntime-2.0.4.aar`.

### Build Commands
```bash
git clone https://github.com/sj9t/VaaniDub.git
cd VaaniDub
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

## License

VaaniDub source code is licensed under the **Apache License 2.0** ([LICENSE](LICENSE)). See [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) for all integrated library and AI model licenses.
