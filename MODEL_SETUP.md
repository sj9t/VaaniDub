# Offline AI Model Setup Guide

VaaniDub includes an in-app **Models** manager that downloads, extracts, verifies, and stores all AI models locally under `filesDir/ai_models/`. You can also download the files manually and import them via the **Import** button inside the Models tab.

## Recommended Starter Pack (~176 MB total)

| Model | Size | Peak RAM | License | Direct Source |
| --- | --- | --- | --- | --- |
| **Whisper Tiny English (Q8_0)** | 43 MB | ~220 MB | MIT | [ggml-tiny.en-q8_0.bin](https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny.en-q8_0.bin) |
| **OPUS-MT EN→HI (INT8 ONNX)** | 110 MB | ~420 MB | Apache-2.0 | [Xenova/opus-mt-en-hi](https://huggingface.co/Xenova/opus-mt-en-hi) (`onnx/encoder_model_quantized.onnx`, `onnx/decoder_model_quantized.onnx`, `source.spm`, `vocab.json`, `config.json`) |
| **Piper Rohan Hindi Male (INT8)** | 21 MB | ~140 MB | MIT + IITM IndicTTS | [vits-piper-hi_IN-rohan-medium-int8.tar.bz2](https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-hi_IN-rohan-medium-int8.tar.bz2) |
| **Silero VAD v5** | 0.6 MB | ~30 MB | MIT | [silero_vad.onnx](https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx) |
| **GTCRN Speech Separator** | 0.5 MB | ~45 MB | MIT | [gtcrn_simple.onnx](https://github.com/k2-fsa/sherpa-onnx/releases/download/speech-enhancement-models/gtcrn_simple.onnx) |

## Optional Models (Multi-Speaker, Higher Accuracy, Extra Voices)

- **Whisper Base English (Q5_1)** — 60 MB, ~360 MB RAM ([ggml-base.en-q5_1.bin](https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.en-q5_1.bin))
- **Whisper Tiny / Base Multilingual (Q8_0 / Q5_1)** — auto-detects English in mixed-language clips
- **Piper Priyamvada Hindi Female (INT8)** — 21 MB ([vits-piper-hi_IN-priyamvada-medium-int8.tar.bz2](https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-hi_IN-priyamvada-medium-int8.tar.bz2))
- **Piper Pratham Hindi Male Crisp (INT8)** — 21 MB ([vits-piper-hi_IN-pratham-medium-int8.tar.bz2](https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-hi_IN-pratham-medium-int8.tar.bz2))
- **Pyannote Segmentation 3.0 (INT8)** — 7 MB ([sherpa-onnx-pyannote-segmentation-3-0.tar.bz2](https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-segmentation-models/sherpa-onnx-pyannote-segmentation-3-0.tar.bz2))
- **3D-Speaker ERes2Net Embedding** — 26 MB ([3dspeaker_speech_eres2net_sv_en_voxceleb_16k.onnx](https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_eres2net_sv_en_voxceleb_16k.onnx))
