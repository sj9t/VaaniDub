# Third-Party Libraries & AI Model Licenses

VaaniDub's source code is licensed under the **Apache License 2.0** (`LICENSE`). Each integrated open-source library and downloadable AI model remains governed by its respective license:

## Runtime Libraries & Native Engines

| Component | Repository / Artifact | License |
| --- | --- | --- |
| **whisper.cpp (v1.9.6)** | `ggml-org/whisper.cpp` | MIT |
| **ONNX Runtime Android (1.22.0)** | `com.microsoft.onnxruntime:onnxruntime-android` | MIT |
| **Sherpa-ONNX (v2.0.4)** | `k2-fsa/sherpa-onnx` (`sherpa-onnx-static-link-onnxruntime-2.0.4.aar`) | Apache-2.0 |
| **Piper Phonemize (v1.6.1)** | `csukuangfj/piper-phonemize` (wraps eSpeak-NG) | MIT / GPL-3.0 (eSpeak-NG data) |
| **FFmpeg-Kit 16KB (6.1.1)** | `com.moizhassan.ffmpeg:ffmpeg-kit-16kb` | LGPL-3.0 |
| **AndroidX Jetpack Compose / Media3 / Room / Work** | Google AndroidX | Apache-2.0 |
| **OkHttp (4.12.0)** | `com.squareup.okhttp3:okhttp` | Apache-2.0 |
| **Apache Commons Compress (1.27.1)** | `org.apache.commons:commons-compress` | Apache-2.0 |

## Downloadable Offline AI Models

| Model | Source | License & Attribution |
| --- | --- | --- |
| **Whisper Tiny / Base GGML Quantized** | `ggerganov/whisper.cpp` | MIT — OpenAI Whisper & Georgi Gerganov |
| **OPUS-MT English → Hindi ONNX** | `Helsinki-NLP/opus-mt-en-hi` (`Xenova/opus-mt-en-hi`) | Apache-2.0 — University of Helsinki NLP |
| **Piper Hindi Voices (`rohan`, `priyamvada`, `pratham`)** | `rhasspy/piper-voices` / `k2-fsa/sherpa-onnx` | MIT + IIT Madras IndicTTS dataset attribution |
| **Silero VAD v5** | `snakers4/silero-vad` / `k2-fsa/sherpa-onnx` | MIT — Silero Team |
| **GTCRN Speech Denoiser** | `Xiaobin-Rong/gtcrn` / `k2-fsa/sherpa-onnx` | MIT |
| **Pyannote Segmentation 3.0** | `pyannote/segmentation-3.0` / `k2-fsa/sherpa-onnx` | MIT |
| **3D-Speaker ERes2Net** | `alibaba-damo-academy/3D-Speaker` | Apache-2.0 |
