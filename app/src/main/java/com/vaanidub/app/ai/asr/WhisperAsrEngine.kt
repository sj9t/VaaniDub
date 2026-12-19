package com.vaanidub.app.ai.asr

import com.vaanidub.app.ai.audio.AudioDspUtils
import com.vaanidub.app.ai.audio.SpeechWindow
import java.io.Closeable
import java.io.File
import java.io.IOException

data class TranscriptChunkResult(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val speakerId: Int,
    val detectedLanguage: String
)

/**
 * Memory-safe Whisper.cpp ASR engine that processes speech windows sequentially
 * rather than loading an entire movie PCM buffer into RAM.
 */
class WhisperAsrEngine(
    modelFile: File,
    private val lowRamMode: Boolean
) : Closeable {

    private val stateLock = Any()
    private val transcribeLock = Any()

    @Volatile
    private var handle: Long = WhisperBridge.nativeInitContext(modelFile.absolutePath)

    init {
        if (handle == 0L) {
            throw IOException("Failed to initialize whisper.cpp model: ${modelFile.name}")
        }
    }

    fun abort() {
        synchronized(stateLock) {
            val h = handle
            if (h != 0L) {
                WhisperBridge.nativeRequestAbort(h)
            }
        }
    }

    fun transcribeWindows(
        wav16kMonoFile: File,
        windows: List<SpeechWindow>,
        autoDetectLanguage: Boolean,
        isCancelled: () -> Boolean,
        onWindowProgress: (Int, Int, String) -> Unit
    ): Pair<String, List<TranscriptChunkResult>> = synchronized(transcribeLock) {
        val h = synchronized(stateLock) { handle }
        check(h != 0L) { "WhisperAsrEngine already closed" }

        val threads = if (lowRamMode) {
            2
        } else {
            (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
        }

        // Batch adjacent VAD windows into <= 28-second decode chunks so Whisper preserves
        // natural sentence context while keeping peak audio tensor memory tiny.
        val batched = batchSpeechWindows(windows, maxBatchDurationMs = 28_000L, maxGapMs = 1_800L)
        val outSegments = ArrayList<TranscriptChunkResult>()
        var primaryLanguage = "en"
        val languageParam = if (autoDetectLanguage) "auto" else "en"

        for ((batchIdx, batch) in batched.withIndex()) {
            if (isCancelled()) break
            onWindowProgress(batchIdx, batched.size, "Transcribing speech block ${batchIdx + 1}/${batched.size}")

            val pcm = AudioDspUtils.readWavSlice16kFloat(
                wavFile = wav16kMonoFile,
                startMs = batch.startMs,
                endMs = batch.endMs
            )
            // Skip tiny <250ms glitches that can cause Whisper padding hallucinations
            if (pcm.size < 4000) continue

            WhisperBridge.nativeClearAbort(h)
            val rc = WhisperBridge.nativeTranscribe(
                handle = h,
                numThreads = threads,
                audioSamples = pcm,
                language = languageParam,
                translateToEnglish = false,
                progressCallback = object : WhisperBridge.ProgressCallback {
                    override fun onProgress(progressPercent: Int) {
                        if (isCancelled()) {
                            WhisperBridge.nativeRequestAbort(h)
                        }
                    }
                }
            )
            if (rc != 0) {
                if (isCancelled()) break
                throw IOException("whisper_full failed with error code $rc on batch $batchIdx")
            }

            if (batchIdx == 0) {
                primaryLanguage = WhisperBridge.getDetectedLanguage(h)
            }

            val count = WhisperBridge.nativeGetSegmentCount(h)
            for (i in 0 until count) {
                val rawText = cleanWhisperText(WhisperBridge.getSegmentText(h, i))
                if (rawText.isBlank()) continue

                val relStart = WhisperBridge.nativeGetSegmentStartMs(h, i).coerceAtLeast(0L)
                val relEnd = WhisperBridge.nativeGetSegmentEndMs(h, i).coerceAtLeast(relStart + 200L)
                val absStart = (batch.startMs + relStart).coerceAtMost(batch.endMs)
                val absEnd = (batch.startMs + relEnd).coerceIn(absStart + 250L, batch.endMs + 250L)

                val speakerId = dominantSpeakerForRange(batch.subWindows, absStart, absEnd)
                outSegments.add(
                    TranscriptChunkResult(
                        startMs = absStart,
                        endMs = absEnd,
                        text = rawText,
                        speakerId = speakerId,
                        detectedLanguage = primaryLanguage
                    )
                )
            }
        }

        onWindowProgress(batched.size, batched.size, "Transcription complete")
        return primaryLanguage to mergeTinyFragments(outSegments)
    }

    private data class WindowBatch(
        val startMs: Long,
        val endMs: Long,
        val subWindows: List<SpeechWindow>
    )

    private fun batchSpeechWindows(
        windows: List<SpeechWindow>,
        maxBatchDurationMs: Long,
        maxGapMs: Long
    ): List<WindowBatch> {
        if (windows.isEmpty()) return emptyList()
        val batches = ArrayList<WindowBatch>()
        var curList = mutableListOf(windows.first())
        var curStart = windows.first().startMs
        var curEnd = windows.first().endMs

        for (i in 1 until windows.size) {
            val w = windows[i]
            val gap = w.startMs - curEnd
            val proposedDur = w.endMs - curStart
            if (gap <= maxGapMs && proposedDur <= maxBatchDurationMs) {
                curList.add(w)
                curEnd = maxOf(curEnd, w.endMs)
            } else {
                batches.add(WindowBatch(curStart, curEnd, curList))
                curList = mutableListOf(w)
                curStart = w.startMs
                curEnd = w.endMs
            }
        }
        batches.add(WindowBatch(curStart, curEnd, curList))
        return batches
    }

    private fun dominantSpeakerForRange(
        windows: List<SpeechWindow>,
        startMs: Long,
        endMs: Long
    ): Int {
        var bestSpeaker = 0
        var bestOverlap = -1L
        val counts = HashMap<Int, Long>()
        for (w in windows) {
            val overlap = minOf(endMs, w.endMs) - maxOf(startMs, w.startMs)
            if (overlap > 0L) {
                val total = (counts[w.speakerId] ?: 0L) + overlap
                counts[w.speakerId] = total
                if (total > bestOverlap) {
                    bestOverlap = total
                    bestSpeaker = w.speakerId
                }
            }
        }
        return bestSpeaker
    }

    private fun cleanWhisperText(raw: String): String {
        val stripped = raw
            .replace(NON_SPEECH_TAG_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
        if (stripped.length <= 1 && stripped.none { it.isLetterOrDigit() }) return ""
        return stripped
    }

    private fun mergeTinyFragments(items: List<TranscriptChunkResult>): List<TranscriptChunkResult> {
        if (items.size <= 1) return items
        val out = ArrayList<TranscriptChunkResult>(items.size)
        var current = items.first()
        for (i in 1 until items.size) {
            val next = items[i]
            val gap = next.startMs - current.endMs
            val currentEndsSentence = current.text.endsWith(".") || current.text.endsWith("?") || current.text.endsWith("!")
            val shouldMerge = current.speakerId == next.speakerId &&
                gap in 0..450L &&
                !currentEndsSentence &&
                (current.text.length + next.text.length) <= 130 &&
                (next.endMs - current.startMs) <= 8500L

            current = if (shouldMerge) {
                current.copy(
                    endMs = next.endMs,
                    text = "${current.text} ${next.text}".trim()
                )
            } else {
                out.add(current)
                next
            }
        }
        out.add(current)
        return out
    }

    override fun close() {
        abort()
        synchronized(transcribeLock) {
            synchronized(stateLock) {
                val h = handle
                if (h != 0L) {
                    handle = 0L
                    WhisperBridge.nativeFreeContext(h)
                }
            }
        }
    }

    companion object {
        private val NON_SPEECH_TAG_REGEX = Regex(
            "\\[(?:BLANK_AUDIO|MUSIC|APPLAUSE|LAUGHTER|NOISE|SILENCE|INAUDIBLE)\\]|\\((?:music|applause|laughter|noise)\\)",
            RegexOption.IGNORE_CASE
        )
        private val MULTI_SPACE_REGEX = Regex("\\s+")
    }
}
