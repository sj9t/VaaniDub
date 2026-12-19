package com.vaanidub.app.ai.tts

import android.content.Context
import com.github.csukuangfj.piper.phonemize.piperPhonemizeInitialize
import com.github.csukuangfj.piper.phonemize.piperPhonemizeText
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import com.vaanidub.app.ai.audio.AudioDspUtils
import com.vaanidub.app.ai.translation.HindiConversationalPostProcessor
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

data class TtsSynthesisResult(
    val wavFile: File,
    val durationMs: Long,
    val appliedSpeed: Float,
    val sampleRate: Int
)

/**
 * Offline Piper Hindi Neural TTS engine using sherpa-onnx + piper-phonemize (`hi`).
 * Supports duration-matched two-pass synthesis so Hindi dialogue aligns naturally
 * with the original English speech slot.
 */
class PiperHindiTtsEngine(
    context: Context,
    modelDir: File,
    onnxModelFile: File,
    tokensFile: File,
    lowRamMode: Boolean
) : Closeable {

    private val tts: OfflineTts

    init {
        ensurePhonemizerInitialized(context.applicationContext)
        require(onnxModelFile.exists() && tokensFile.exists()) {
            "Missing Piper TTS files in ${modelDir.absolutePath}"
        }

        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = onnxModelFile.absolutePath,
                    tokens = tokensFile.absolutePath,
                    noiseScale = 0.55f,
                    noiseScaleW = 0.35f,
                    lengthScale = 1.0f
                ),
                numThreads = if (lowRamMode) 1 else 2,
                debug = false,
                provider = "cpu"
            ),
            maxNumSentences = 2,
            silenceScale = 0.15f
        )
        tts = OfflineTts(assetManager = null, config = config)
    }

    @Synchronized
    fun synthesizeMatched(
        hindiText: String,
        outputWavFile: File,
        targetSlotDurationMs: Long,
        baseSpeed: Float,
        autoMatchDuration: Boolean
    ): TtsSynthesisResult {
        val cleanText = HindiConversationalPostProcessor.prepareForPiperTts(hindiText)
        if (cleanText.isBlank()) {
            val sr = tts.sampleRate().coerceAtLeast(22050)
            val silence = FloatArray((sr * 0.2f).toInt())
            AudioDspUtils.writeFloatWav16Bit(outputWavFile, silence, sr)
            return TtsSynthesisResult(outputWavFile, 200L, baseSpeed, sr)
        }

        val phonemes = phonemizeHindi(cleanText)
        if (phonemes.isEmpty() || phonemes.all { it.isEmpty() }) {
            val sr = tts.sampleRate().coerceAtLeast(22050)
            val silence = FloatArray((sr * 0.25f).toInt())
            AudioDspUtils.writeFloatWav16Bit(outputWavFile, silence, sr)
            return TtsSynthesisResult(outputWavFile, 250L, baseSpeed, sr)
        }

        // Pass 1: Synthesize at user base speed
        val pass1Speed = baseSpeed.coerceIn(0.75f, 1.50f)
        val pass1 = generateAudio(phonemes, pass1Speed)
        val sr = pass1.sampleRate.coerceAtLeast(22050)
        if (pass1.samples.isEmpty()) {
            val silence = FloatArray((sr * 0.25f).toInt())
            AudioDspUtils.writeFloatWav16Bit(outputWavFile, silence, sr)
            return TtsSynthesisResult(outputWavFile, 250L, pass1Speed, sr)
        }
        val pass1DurMs = ((pass1.samples.size * 1000L) / sr).coerceAtLeast(1L)

        // Pass 2: If auto duration matching is enabled and drift > 12%, re-synthesize with
        // natural VITS speed adaptation so prosody stays natural without FFmpeg pitch glitches.
        var finalSamples = pass1.samples
        var finalDurMs = pass1DurMs
        var finalSpeed = pass1Speed

        if (autoMatchDuration && targetSlotDurationMs > 300L) {
            val desiredRatio = AudioDspUtils.computeSyncedSpeedRatio(
                synthesizedDurationMs = pass1DurMs,
                targetSlotDurationMs = targetSlotDurationMs,
                baseSpeed = pass1Speed,
                autoMatchDuration = true
            )
            if (abs(desiredRatio - pass1Speed) >= 0.09f) {
                val pass2 = generateAudio(phonemes, desiredRatio)
                val p2Dur = ((pass2.samples.size * 1000L) / sr).coerceAtLeast(1L)
                if (p2Dur > 0L) {
                    finalSamples = pass2.samples
                    finalDurMs = p2Dur
                    finalSpeed = desiredRatio
                }
            }
        }

        val trimmed = trimLeadingTrailingSilence(finalSamples, sr)
        val outSamples = if (trimmed.isNotEmpty()) trimmed else finalSamples
        val outDurMs = ((outSamples.size * 1000L) / sr).coerceAtLeast(1L)
        AudioDspUtils.writeFloatWav16Bit(outputWavFile, outSamples, sr)

        return TtsSynthesisResult(
            wavFile = outputWavFile,
            durationMs = outDurMs,
            appliedSpeed = finalSpeed,
            sampleRate = sr
        )
    }

    private fun generateAudio(phonemes: Array<IntArray>, speed: Float) =
        tts.generateWithConfig(
            text = "",
            config = GenerationConfig(
                silenceScale = 0.15f,
                speed = speed.coerceIn(0.70f, 1.50f),
                sid = 0,
                phonemeCodepoints = phonemes
            )
        )

    private fun phonemizeHindi(text: String): Array<IntArray> {
        val voice = tts.lang().ifBlank { "hi" }
        val result = piperPhonemizeText(text, voice)
            ?: throw IllegalStateException("piperPhonemizeText returned null for voice=$voice")
        try {
            return Array(result.numSentences) { i -> result.getPhonemes(i) }
        } finally {
            result.close()
        }
    }

    private fun trimLeadingTrailingSilence(samples: FloatArray, sampleRate: Int): FloatArray {
        if (samples.isEmpty()) return samples
        val threshold = 0.008f
        val padSamples = (sampleRate * 0.03f).toInt()
        var start = 0
        while (start < samples.size && abs(samples[start]) < threshold) start++
        var end = samples.lastIndex
        while (end > start && abs(samples[end]) < threshold) end--
        if (start >= end) return samples
        val safeStart = (start - padSamples).coerceAtLeast(0)
        val safeEnd = (end + padSamples).coerceAtMost(samples.lastIndex)
        return samples.copyOfRange(safeStart, safeEnd + 1)
    }

    override fun close() {
        runCatching { tts.free() }
    }

    companion object {
        private val phonemizerReady = AtomicBoolean(false)

        fun ensurePhonemizerInitialized(appContext: Context) {
            if (phonemizerReady.compareAndSet(false, true)) {
                try {
                    piperPhonemizeInitialize(appContext)
                } catch (t: Throwable) {
                    phonemizerReady.set(false)
                    throw t
                }
            }
        }
    }
}
