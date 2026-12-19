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

        // Pass 1: Synthesize at user base speed (chunked cleanly for long Hindi paragraphs)
        val pass1Speed = baseSpeed.coerceIn(0.75f, 1.50f)
        val sentences = splitLongHindiText(cleanText)
        val pass1 = generateAudioForSentences(sentences, pass1Speed)
        val sr = pass1.sampleRate.coerceAtLeast(22050)
        if (pass1.samples.isEmpty()) {
            throw IllegalStateException("Piper TTS returned 0 audio samples for: ${cleanText.take(40)}")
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
                val pass2 = generateAudioForSentences(sentences, desiredRatio)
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

    private data class SynthesizedBuffer(
        val samples: FloatArray,
        val sampleRate: Int
    )

    private fun generateAudioForSentences(chunks: List<String>, speed: Float): SynthesizedBuffer {
        if (chunks.size <= 1) {
            val singleText = chunks.firstOrNull().orEmpty()
            val phonemes = phonemizeHindi(singleText)
            if (phonemes.isEmpty() || phonemes.all { it.isEmpty() }) {
                throw IllegalStateException("Hindi phonemizer returned empty phonemes for: ${singleText.take(40)}")
            }
            val audio = generateAudio(phonemes, speed)
            return SynthesizedBuffer(audio.samples, audio.sampleRate)
        }

        val combined = ArrayList<FloatArray>(chunks.size * 2)
        var detectedRate = tts.sampleRate().coerceAtLeast(22050)
        for ((idx, chunk) in chunks.withIndex()) {
            val phonemes = phonemizeHindi(chunk)
            if (phonemes.isEmpty() || phonemes.all { it.isEmpty() }) continue
            val audio = generateAudio(phonemes, speed)
            if (audio.samples.isNotEmpty()) {
                detectedRate = audio.sampleRate.coerceAtLeast(22050)
                combined.add(audio.samples)
                if (idx < chunks.lastIndex) {
                    combined.add(FloatArray((detectedRate * 0.08f).toInt()))
                }
            }
        }
        val totalLen = combined.sumOf { it.size }
        val merged = FloatArray(totalLen)
        var pos = 0
        for (buf in combined) {
            System.arraycopy(buf, 0, merged, pos, buf.size)
            pos += buf.size
        }
        return SynthesizedBuffer(merged, detectedRate)
    }

    private fun splitLongHindiText(text: String, maxChars: Int = 200): List<String> {
        if (text.length <= maxChars) return listOf(text)
        val raw = text.split(Regex("(?<=[.?!])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
        if (raw.isEmpty()) return listOf(text)
        val out = ArrayList<String>()
        val cur = StringBuilder()
        for (part in raw) {
            if (cur.isNotEmpty() && cur.length + part.length + 1 > maxChars) {
                out.add(cur.toString().trim())
                cur.clear()
            }
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(part)
        }
        if (cur.isNotEmpty()) out.add(cur.toString().trim())
        return out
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
        val rawLang = tts.lang().trim()
        val voice = if (rawLang.equals("hi", ignoreCase = true) || rawLang.startsWith("hi-", ignoreCase = true)) {
            rawLang.lowercase()
        } else {
            "hi"
        }
        val result = piperPhonemizeText(text, voice)
            ?: piperPhonemizeText(text, "hi")
            ?: throw IllegalStateException("piperPhonemizeText failed for voice=$voice")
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
