package com.vaanidub.app.data.models

import com.vaanidub.app.domain.model.AiModelSpec
import com.vaanidub.app.domain.model.ArchiveType
import com.vaanidub.app.domain.model.ModelCategory
import com.vaanidub.app.domain.model.ModelFileSpec

/**
 * Verified catalog of open-source offline AI models compatible with Android 6-8 GB RAM devices.
 * All URLs resolve directly to public Hugging Face or GitHub Release artifacts.
 */
object ModelCatalog {

    const val MODEL_WHISPER_TINY_EN_Q8 = "whisper-tiny-en-q8"
    const val MODEL_WHISPER_TINY_MULTI_Q8 = "whisper-tiny-multi-q8"
    const val MODEL_WHISPER_BASE_EN_Q5 = "whisper-base-en-q5"
    const val MODEL_WHISPER_BASE_MULTI_Q5 = "whisper-base-multi-q5"

    const val MODEL_OPUS_MT_EN_HI = "opus-mt-en-hi-onnx"

    const val MODEL_PIPER_ROHAN_INT8 = "piper-hi-rohan-int8"
    const val MODEL_PIPER_PRIYAMVADA_INT8 = "piper-hi-priyamvada-int8"
    const val MODEL_PIPER_PRATHAM_INT8 = "piper-hi-pratham-int8"
    const val MODEL_PIPER_ROHAN_FP32 = "piper-hi-rohan-fp32"

    const val MODEL_SILERO_VAD = "silero-vad-v5"
    const val MODEL_GTCRN_DENOISER = "gtcrn-speech-denoiser"
    const val MODEL_DIARIZATION_PYANNOTE = "pyannote-segmentation-3-0"
    const val MODEL_DIARIZATION_EMBEDDING = "3dspeaker-en-eres2net"

    val allModels: List<AiModelSpec> = listOf(
        // --- ASR (Whisper.cpp GGML quantized) ---
        AiModelSpec(
            id = MODEL_WHISPER_TINY_EN_Q8,
            name = "Whisper Tiny English (Q8_0)",
            category = ModelCategory.ASR,
            description = "Fastest English speech-to-text with millisecond timestamps. Ideal default for mobile.",
            totalSizeMb = 43,
            ramRequiredMb = 220,
            qualityLabel = "Fast • Good Accuracy",
            languageLabel = "English",
            licenseName = "MIT",
            attribution = "OpenAI Whisper / whisper.cpp (ggerganov)",
            files = listOf(
                ModelFileSpec(
                    relativePath = "ggml-tiny.en-q8_0.bin",
                    downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny.en-q8_0.bin",
                    approxBytes = 43_600_000L
                )
            ),
            primaryRelativePath = "ggml-tiny.en-q8_0.bin",
            recommendedFor6Gb = true
        ),
        AiModelSpec(
            id = MODEL_WHISPER_TINY_MULTI_Q8,
            name = "Whisper Tiny Multilingual (Q8_0)",
            category = ModelCategory.ASR,
            description = "Auto-detects English speech in mixed-language videos before transcription.",
            totalSizeMb = 44,
            ramRequiredMb = 230,
            qualityLabel = "Fast • Auto-Detect",
            languageLabel = "Auto-Detect (EN)",
            licenseName = "MIT",
            attribution = "OpenAI Whisper / whisper.cpp (ggerganov)",
            files = listOf(
                ModelFileSpec(
                    relativePath = "ggml-tiny-q8_0.bin",
                    downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny-q8_0.bin",
                    approxBytes = 44_000_000L
                )
            ),
            primaryRelativePath = "ggml-tiny-q8_0.bin",
            recommendedFor6Gb = true
        ),
        AiModelSpec(
            id = MODEL_WHISPER_BASE_EN_Q5,
            name = "Whisper Base English (Q5_1)",
            category = ModelCategory.ASR,
            description = "Higher accuracy English ASR for accents, fast dialogue, and technical terms.",
            totalSizeMb = 60,
            ramRequiredMb = 360,
            qualityLabel = "Balanced • High Accuracy",
            languageLabel = "English",
            licenseName = "MIT",
            attribution = "OpenAI Whisper / whisper.cpp (ggerganov)",
            files = listOf(
                ModelFileSpec(
                    relativePath = "ggml-base.en-q5_1.bin",
                    downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.en-q5_1.bin",
                    approxBytes = 60_000_000L
                )
            ),
            primaryRelativePath = "ggml-base.en-q5_1.bin",
            recommendedFor6Gb = true
        ),
        AiModelSpec(
            id = MODEL_WHISPER_BASE_MULTI_Q5,
            name = "Whisper Base Multilingual (Q5_1)",
            category = ModelCategory.ASR,
            description = "Higher accuracy multilingual model with automatic English detection.",
            totalSizeMb = 60,
            ramRequiredMb = 380,
            qualityLabel = "Balanced • Auto-Detect",
            languageLabel = "Auto-Detect (EN)",
            licenseName = "MIT",
            attribution = "OpenAI Whisper / whisper.cpp (ggerganov)",
            files = listOf(
                ModelFileSpec(
                    relativePath = "ggml-base-q5_1.bin",
                    downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base-q5_1.bin",
                    approxBytes = 60_000_000L
                )
            ),
            primaryRelativePath = "ggml-base-q5_1.bin",
            recommendedFor6Gb = true
        ),

        // --- Translation (OPUS-MT EN->HI ONNX Quantized) ---
        AiModelSpec(
            id = MODEL_OPUS_MT_EN_HI,
            name = "OPUS-MT English → Hindi (INT8 ONNX)",
            category = ModelCategory.TRANSLATION,
            description = "Offline MarianMT seq2seq encoder/decoder with SentencePiece Unigram tokenizer.",
            totalSizeMb = 110,
            ramRequiredMb = 420,
            qualityLabel = "Compact • Natural EN→HI",
            languageLabel = "English → Hindi",
            licenseName = "Apache-2.0",
            attribution = "Helsinki-NLP/opus-mt-en-hi (ONNX port by Xenova)",
            files = listOf(
                ModelFileSpec(
                    relativePath = "encoder_model_quantized.onnx",
                    downloadUrl = "https://huggingface.co/Xenova/opus-mt-en-hi/resolve/main/onnx/encoder_model_quantized.onnx",
                    approxBytes = 51_337_630L
                ),
                ModelFileSpec(
                    relativePath = "decoder_model_quantized.onnx",
                    downloadUrl = "https://huggingface.co/Xenova/opus-mt-en-hi/resolve/main/onnx/decoder_model_quantized.onnx",
                    approxBytes = 58_267_786L
                ),
                ModelFileSpec(
                    relativePath = "source.spm",
                    downloadUrl = "https://huggingface.co/Xenova/opus-mt-en-hi/resolve/main/source.spm",
                    approxBytes = 812_240L
                ),
                ModelFileSpec(
                    relativePath = "vocab.json",
                    downloadUrl = "https://huggingface.co/Xenova/opus-mt-en-hi/resolve/main/vocab.json",
                    approxBytes = 2_221_738L
                ),
                ModelFileSpec(
                    relativePath = "config.json",
                    downloadUrl = "https://huggingface.co/Xenova/opus-mt-en-hi/resolve/main/config.json",
                    approxBytes = 1_389L
                )
            ),
            primaryRelativePath = "encoder_model_quantized.onnx",
            recommendedFor6Gb = true
        ),

        // --- Hindi Neural TTS Voices (Piper hi_IN via sherpa-onnx) ---
        AiModelSpec(
            id = MODEL_PIPER_ROHAN_INT8,
            name = "Rohan — Hindi Male (INT8)",
            category = ModelCategory.TTS,
            description = "Warm, balanced Indian Hindi male voice trained on IITM IndicTTS dataset.",
            totalSizeMb = 21,
            ramRequiredMb = 140,
            qualityLabel = "INT8 • 22.05 kHz",
            languageLabel = "Hindi (hi_IN)",
            licenseName = "MIT + IITM IndicTTS",
            attribution = "Rhasspy Piper / IIT Madras IndicTTS / k2-fsa sherpa-onnx",
            archiveType = ArchiveType.TAR_BZ2,
            files = listOf(
                ModelFileSpec(
                    relativePath = "archive.tar.bz2",
                    downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-hi_IN-rohan-medium-int8.tar.bz2",
                    approxBytes = 21_064_499L
                )
            ),
            primaryRelativePath = "vits-piper-hi_IN-rohan-medium-int8/hi_IN-rohan-medium.onnx",
            recommendedFor6Gb = true,
            defaultVoiceGender = "Male"
        ),
        AiModelSpec(
            id = MODEL_PIPER_PRIYAMVADA_INT8,
            name = "Priyamvada — Hindi Female (INT8)",
            category = ModelCategory.TTS,
            description = "Clear conversational Indian Hindi female voice with natural prosody.",
            totalSizeMb = 21,
            ramRequiredMb = 140,
            qualityLabel = "INT8 • 22.05 kHz",
            languageLabel = "Hindi (hi_IN)",
            licenseName = "MIT + IITM IndicTTS",
            attribution = "Rhasspy Piper / IIT Madras IndicTTS / k2-fsa sherpa-onnx",
            archiveType = ArchiveType.TAR_BZ2,
            files = listOf(
                ModelFileSpec(
                    relativePath = "archive.tar.bz2",
                    downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-hi_IN-priyamvada-medium-int8.tar.bz2",
                    approxBytes = 21_097_319L
                )
            ),
            primaryRelativePath = "vits-piper-hi_IN-priyamvada-medium-int8/hi_IN-priyamvada-medium.onnx",
            recommendedFor6Gb = true,
            defaultVoiceGender = "Female"
        ),
        AiModelSpec(
            id = MODEL_PIPER_PRATHAM_INT8,
            name = "Pratham — Hindi Male Crisp (INT8)",
            category = ModelCategory.TTS,
            description = "Crisp, expressive Hindi male voice — great for multi-speaker dialogue differentiation.",
            totalSizeMb = 21,
            ramRequiredMb = 140,
            qualityLabel = "INT8 • 22.05 kHz",
            languageLabel = "Hindi (hi_IN)",
            licenseName = "MIT + IITM IndicTTS",
            attribution = "Rhasspy Piper / IIT Madras IndicTTS / k2-fsa sherpa-onnx",
            archiveType = ArchiveType.TAR_BZ2,
            files = listOf(
                ModelFileSpec(
                    relativePath = "archive.tar.bz2",
                    downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-hi_IN-pratham-medium-int8.tar.bz2",
                    approxBytes = 20_987_965L
                )
            ),
            primaryRelativePath = "vits-piper-hi_IN-pratham-medium-int8/hi_IN-pratham-medium.onnx",
            recommendedFor6Gb = true,
            defaultVoiceGender = "Male"
        ),
        AiModelSpec(
            id = MODEL_PIPER_ROHAN_FP32,
            name = "Rohan — Hindi Male (Studio FP32)",
            category = ModelCategory.TTS,
            description = "Full-precision medium VITS voice for maximum vocal clarity on 8 GB+ phones.",
            totalSizeMb = 65,
            ramRequiredMb = 220,
            qualityLabel = "FP32 • Studio",
            languageLabel = "Hindi (hi_IN)",
            licenseName = "MIT + IITM IndicTTS",
            attribution = "Rhasspy Piper / IIT Madras IndicTTS / k2-fsa sherpa-onnx",
            archiveType = ArchiveType.TAR_BZ2,
            files = listOf(
                ModelFileSpec(
                    relativePath = "archive.tar.bz2",
                    downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-hi_IN-rohan-medium.tar.bz2",
                    approxBytes = 67_221_139L
                )
            ),
            primaryRelativePath = "vits-piper-hi_IN-rohan-medium/hi_IN-rohan-medium.onnx",
            recommendedFor6Gb = false,
            defaultVoiceGender = "Male"
        ),

        // --- Audio AI (VAD, Speech Separation, Speaker Diarization) ---
        AiModelSpec(
            id = MODEL_SILERO_VAD,
            name = "Silero VAD v5",
            category = ModelCategory.AUDIO_AI,
            description = "Tiny neural voice activity detector that isolates speech segments and skips music/silence.",
            totalSizeMb = 1,
            ramRequiredMb = 30,
            qualityLabel = "Ultra-Light • Essential",
            languageLabel = "Universal",
            licenseName = "MIT",
            attribution = "Silero Team / snakers4",
            files = listOf(
                ModelFileSpec(
                    relativePath = "silero_vad.onnx",
                    downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx",
                    approxBytes = 643_854L
                )
            ),
            primaryRelativePath = "silero_vad.onnx",
            recommendedFor6Gb = true
        ),
        AiModelSpec(
            id = MODEL_GTCRN_DENOISER,
            name = "GTCRN Speech Separator",
            category = ModelCategory.AUDIO_AI,
            description = "535 KB neural speech enhancer used to isolate background music/SFX from English dialogue.",
            totalSizeMb = 1,
            ramRequiredMb = 45,
            qualityLabel = "Ultra-Light • BGM Preservation",
            languageLabel = "Universal",
            licenseName = "MIT",
            attribution = "GTCRN / k2-fsa sherpa-onnx",
            files = listOf(
                ModelFileSpec(
                    relativePath = "gtcrn_simple.onnx",
                    downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speech-enhancement-models/gtcrn_simple.onnx",
                    approxBytes = 535_638L
                )
            ),
            primaryRelativePath = "gtcrn_simple.onnx",
            recommendedFor6Gb = true
        ),
        AiModelSpec(
            id = MODEL_DIARIZATION_PYANNOTE,
            name = "Pyannote Segmentation 3.0 (INT8)",
            category = ModelCategory.AUDIO_AI,
            description = "Identifies overlapping speaker turns for multi-speaker Hindi voice assignment.",
            totalSizeMb = 7,
            ramRequiredMb = 160,
            qualityLabel = "Optional • Diarization",
            languageLabel = "Universal",
            licenseName = "MIT",
            attribution = "pyannote.audio / k2-fsa sherpa-onnx",
            archiveType = ArchiveType.TAR_BZ2,
            files = listOf(
                ModelFileSpec(
                    relativePath = "archive.tar.bz2",
                    downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-segmentation-models/sherpa-onnx-pyannote-segmentation-3-0.tar.bz2",
                    approxBytes = 6_958_444L
                )
            ),
            primaryRelativePath = "sherpa-onnx-pyannote-segmentation-3-0/model.int8.onnx",
            recommendedFor6Gb = true
        ),
        AiModelSpec(
            id = MODEL_DIARIZATION_EMBEDDING,
            name = "3D-Speaker ERes2Net Embedding",
            category = ModelCategory.AUDIO_AI,
            description = "Extracts speaker voiceprints to cluster distinct speakers across long videos.",
            totalSizeMb = 26,
            ramRequiredMb = 180,
            qualityLabel = "Optional • Diarization",
            languageLabel = "English / Multi",
            licenseName = "Apache-2.0",
            attribution = "Alibaba 3D-Speaker / k2-fsa sherpa-onnx",
            files = listOf(
                ModelFileSpec(
                    relativePath = "3dspeaker_speech_eres2net_sv_en_voxceleb_16k.onnx",
                    downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_eres2net_sv_en_voxceleb_16k.onnx",
                    approxBytes = 26_485_264L
                )
            ),
            primaryRelativePath = "3dspeaker_speech_eres2net_sv_en_voxceleb_16k.onnx",
            recommendedFor6Gb = true
        )
    )

    fun findById(id: String): AiModelSpec? = allModels.firstOrNull { it.id == id }

    fun modelsByCategory(category: ModelCategory): List<AiModelSpec> =
        allModels.filter { it.category == category }

    fun voiceModels(): List<AiModelSpec> = modelsByCategory(ModelCategory.TTS)

    fun starterBundleIds(): List<String> = listOf(
        MODEL_WHISPER_TINY_EN_Q8,
        MODEL_OPUS_MT_EN_HI,
        MODEL_PIPER_ROHAN_INT8,
        MODEL_SILERO_VAD,
        MODEL_GTCRN_DENOISER
    )
}
