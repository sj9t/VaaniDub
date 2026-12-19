# VaaniDub Technical Architecture

## Sequential Low-RAM Pipeline (6–8 GB Devices)

To prevent out-of-memory crashes on mid-range Android phones, VaaniDub **never** keeps ASR, Translation, TTS, and Diarization models resident in RAM at the same time. `DubbingPipelineOrchestrator` runs inside `DubbingForegroundService` and enforces a strict load → infer → close lifecycle with Room DB checkpoints after every stage and segment.

```mermaid
flowchart LR
    A["Media Input (MP4/MKV/MOV/AVI/MP3/WAV/M4A)"] --> B["Stage 1: FFmpeg 16k/44k WAV Extract"]
    B --> C["Stage 2: Silero VAD v5 (Chunked 15s)"]
    C --> D["Stage 3 (Optional): Pyannote + 3D-Speaker Diarization"]
    D --> E["Stage 4: whisper.cpp v1.9.6 JNI (<=28s Batches) -> Free"]
    E --> F["Stage 5: OPUS-MT EN->HI ONNX (NNAPI/CPU) -> Close"]
    F --> G["Stage 6: Piper Hindi TTS (1 Voice at a Time) -> Free"]
    G --> H["Stage 7: GTCRN BGM Separation + Streaming PCM Timeline + FFmpeg Mux"]
    H --> I["Exported MP4/M4A + Hindi .SRT + Bilingual .SRT"]
```

## Module Breakdown

| Package | Responsibility |
| --- | --- |
| `cpp/whisper_jni.cpp` | JNI bindings to `whisper.cpp v1.9.6` with atomic mid-decode cancellation and UTF-8 byte-safe segment extraction. |
| `ai/asr/WhisperAsrEngine.kt` | Batches VAD windows into ≤28 s chunks, runs Whisper, and merges micro-fragments into natural sentences. |
| `ai/audio/VadAndDiarizationEngine.kt` | Streams Silero VAD v5 (with adaptive RMS fallback) and runs bounded-block Pyannote + 3D-Speaker clustering. |
| `ai/audio/SpeechSeparationEngine.kt` | Runs `gtcrn_simple.onnx` in 20 s chunks to compute residual background music/SFX (`mix - speech`). |
| `ai/tokenizer/SentencePieceUnigramTokenizer.kt` | Pure-Kotlin protobuf parser for `source.spm` + Viterbi DP segmentation + `vocab.json` mapping. |
| `ai/translation/OpusMtTranslator.kt` | Runs quantized `encoder_model_quantized.onnx` + `decoder_model_quantized.onnx` with beam search and conversational Hindi post-processing. |
| `ai/tts/PiperHindiTtsEngine.kt` | Uses `piper-phonemize` (`hi`) + `sherpa-onnx` `OfflineTts` with 2-pass duration matching (`0.82x–1.38x`). |
| `media/FfmpegMediaProcessor.kt` | Probes streams via `FFprobeKit`, assembles a 44.1 kHz timeline WAV via streaming `RandomAccessFile` I/O (~2 MB RAM), builds dynamic FFmpeg volume-ducking chains, and muxes MP4 preserving original video frames (`-c:v copy`). |
| `data/local/DubbingDatabase.kt` | Room persistence for projects, editable dialogue segments, per-speaker voice mappings, and batch queue checkpoints. |
| `service/DubbingForegroundService.kt` | Keeps long dubbing jobs alive under Android background limits with Pause/Cancel notification actions. |
