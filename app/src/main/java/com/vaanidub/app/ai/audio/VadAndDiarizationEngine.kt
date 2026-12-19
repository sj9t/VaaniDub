package com.vaanidub.app.ai.audio

import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

/**
 * Runs Silero VAD (chunked streaming so memory stays constant on long videos)
 * and optional Pyannote + 3D-Speaker diarization via sherpa-onnx.
 */
object VadAndDiarizationEngine {

    fun detectSpeechSegments(
        wav16kMonoFile: File,
        sileroVadModelFile: File?,
        lowRamMode: Boolean,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit
    ): List<SpeechWindow> {
        if (sileroVadModelFile == null || !sileroVadModelFile.exists()) {
            onProgress(0.5f)
            val fallback = AudioDspUtils.detectSpeechWindowsEnergyFallback(wav16kMonoFile)
            onProgress(1.0f)
            return fallback
        }

        val meta = AudioDspUtils.readWavMetadata(wav16kMonoFile)
        val totalMs = meta.durationMs
        if (totalMs <= 0L) return emptyList()

        val vadConfig = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = sileroVadModelFile.absolutePath,
                threshold = 0.45f,
                minSilenceDuration = 0.35f,
                minSpeechDuration = 0.25f,
                windowSize = 512,
                maxSpeechDuration = 12.0f
            ),
            sampleRate = 16000,
            numThreads = if (lowRamMode) 1 else 2,
            provider = "cpu",
            debug = false
        )

        val vad = Vad(assetManager = null, config = vadConfig)
        val windows = ArrayList<SpeechWindow>()
        try {
            val totalFrames = meta.totalSamplesPerChannel
            val windowSize = 512
            val chunkFrames = (windowSize * 468).toLong() // exact multiple of 512 => zero sample drift
            var cursorFrame = 0L

            while (cursorFrame < totalFrames) {
                if (isCancelled()) break
                val endFrame = minOf(totalFrames, cursorFrame + chunkFrames)
                val samples = AudioDspUtils.readWavSliceByFrameRange(wav16kMonoFile, meta, cursorFrame, endFrame)
                var offset = 0
                while (offset < samples.size) {
                    val remaining = samples.size - offset
                    val frame = if (remaining >= windowSize) {
                        samples.copyOfRange(offset, offset + windowSize)
                    } else {
                        // Pad final EOF tail to 512 samples cleanly so no speech is lost
                        FloatArray(windowSize).also { padded ->
                            System.arraycopy(samples, offset, padded, 0, remaining)
                        }
                    }
                    vad.acceptWaveform(frame)
                    while (!vad.empty()) {
                        val seg = vad.front()
                        vad.pop()
                        val startSample = seg.start
                        val sMs = ((startSample * 1000L) / 16000L - 120L).coerceAtLeast(0L)
                        val eMs = (((startSample + seg.samples.size) * 1000L) / 16000L + 120L).coerceAtMost(totalMs)
                        if (eMs - sMs >= 220L) {
                            windows.add(SpeechWindow(sMs, eMs))
                        }
                    }
                    offset += windowSize
                }
                cursorFrame = endFrame
                onProgress((cursorFrame.toFloat() / totalFrames.coerceAtLeast(1L).toFloat()).coerceIn(0f, 0.95f))
            }

            vad.flush()
            while (!vad.empty()) {
                val seg = vad.front()
                vad.pop()
                val startSample = seg.start
                val sMs = ((startSample * 1000L) / 16000L - 120L).coerceAtLeast(0L)
                val eMs = (((startSample + seg.samples.size) * 1000L) / 16000L + 120L).coerceAtMost(totalMs)
                if (eMs - sMs >= 220L) {
                    windows.add(SpeechWindow(sMs, eMs))
                }
            }
        } finally {
            vad.release()
        }

        onProgress(1.0f)
        if (windows.isEmpty()) {
            return AudioDspUtils.detectSpeechWindowsEnergyFallback(wav16kMonoFile)
        }
        return AudioDspUtils.mergeAdjacentWindows(windows, mergeGapMs = 300L)
    }

    /**
     * Runs Pyannote Segmentation 3.0 + 3D-Speaker embedding clustering to tag speech windows
     * with speaker IDs. Unloads native resources immediately before returning.
     */
    fun assignSpeakers(
        wav16kMonoFile: File,
        windows: List<SpeechWindow>,
        pyannoteModelFile: File?,
        embeddingModelFile: File?,
        lowRamMode: Boolean,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit
    ): List<SpeechWindow> {
        if (windows.isEmpty() ||
            pyannoteModelFile == null || !pyannoteModelFile.exists() ||
            embeddingModelFile == null || !embeddingModelFile.exists()
        ) {
            onProgress(1f)
            return windows
        }

        val meta = AudioDspUtils.readWavMetadata(wav16kMonoFile)
        // Process in max 10-minute blocks on 6-8 GB RAM devices to prevent OOM on long films
        val blockDurationMs = if (lowRamMode) 240_000L else 600_000L
        val config = OfflineSpeakerDiarizationConfig(
            segmentation = OfflineSpeakerSegmentationModelConfig(
                pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(
                    model = pyannoteModelFile.absolutePath
                ),
                numThreads = if (lowRamMode) 1 else 2,
                debug = false,
                provider = "cpu"
            ),
            embedding = SpeakerEmbeddingExtractorConfig(
                model = embeddingModelFile.absolutePath,
                numThreads = if (lowRamMode) 1 else 2,
                debug = false,
                provider = "cpu"
            ),
            clustering = FastClusteringConfig(
                numClusters = -1,
                threshold = 0.55f
            ),
            minDurationOn = 0.25f,
            minDurationOff = 0.45f
        )

        val diarizer = OfflineSpeakerDiarization(assetManager = null, config = config)
        val diarizedTurns = ArrayList<SpeechWindow>()
        try {
            var blockStart = 0L
            while (blockStart < meta.durationMs) {
                if (isCancelled()) break
                val blockEnd = minOf(meta.durationMs, blockStart + blockDurationMs)
                val samples = AudioDspUtils.readWavSlice16kFloat(wav16kMonoFile, blockStart, blockEnd)
                if (samples.isNotEmpty()) {
                    val segments = diarizer.processWithCallback(
                        samples = samples,
                        callback = { processed, total, _ ->
                            val blockFrac = blockStart.toFloat() / meta.durationMs.coerceAtLeast(1L)
                            val subFrac = if (total > 0) processed.toFloat() / total else 0f
                            val span = (blockEnd - blockStart).toFloat() / meta.durationMs.coerceAtLeast(1L)
                            onProgress((blockFrac + subFrac * span).coerceIn(0f, 0.98f))
                            if (isCancelled()) 1 else 0
                        }
                    )
                    for (seg in segments) {
                        val sMs = blockStart + (seg.start * 1000f).toLong()
                        val eMs = blockStart + (seg.end * 1000f).toLong()
                        diarizedTurns.add(SpeechWindow(sMs, eMs, seg.speaker.coerceIn(0, 5)))
                    }
                }
                blockStart = blockEnd
            }
        } finally {
            diarizer.release()
        }

        onProgress(1.0f)
        if (diarizedTurns.isEmpty()) return windows

        return windows.map { w ->
            var bestSpeaker = 0
            var bestOverlap = 0L
            for (turn in diarizedTurns) {
                val overlap = minOf(w.endMs, turn.endMs) - maxOf(w.startMs, turn.startMs)
                if (overlap > bestOverlap) {
                    bestOverlap = overlap
                    bestSpeaker = turn.speakerId
                }
            }
            w.copy(speakerId = bestSpeaker)
        }
    }
}
