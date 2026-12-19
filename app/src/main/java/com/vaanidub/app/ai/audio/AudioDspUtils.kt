package com.vaanidub.app.ai.audio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tanh

data class SpeechWindow(
    val startMs: Long,
    val endMs: Long,
    val speakerId: Int = 0
)

data class WavMetadata(
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val dataOffset: Long,
    val dataSizeBytes: Long
) {
    val totalSamplesPerChannel: Long
        get() = dataSizeBytes / (channels * (bitsPerSample / 8)).coerceAtLeast(1)

    val durationMs: Long
        get() = (totalSamplesPerChannel * 1000L) / sampleRate.coerceAtLeast(1)
}

object AudioDspUtils {

    private const val MIN_NATURAL_TTS_SPEED = 0.82f
    private const val MAX_NATURAL_TTS_SPEED = 1.38f

    fun readWavMetadata(wavFile: File): WavMetadata {
        RandomAccessFile(wavFile, "r").use { raf ->
            val header = ByteArray(12)
            raf.readFully(header)
            val riff = String(header, 0, 4, Charsets.US_ASCII)
            val wave = String(header, 8, 4, Charsets.US_ASCII)
            require(riff == "RIFF" && wave == "WAVE") {
                "Invalid WAV header in ${wavFile.name}"
            }

            var sampleRate = 16000
            var channels = 1
            var bitsPerSample = 16
            var dataOffset = -1L
            var dataSize = 0L

            val chunkHeader = ByteArray(8)
            while (raf.filePointer + 8 <= raf.length()) {
                raf.readFully(chunkHeader)
                val id = String(chunkHeader, 0, 4, Charsets.US_ASCII)
                val size = ByteBuffer.wrap(chunkHeader, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                if (id == "fmt ") {
                    val fmt = ByteArray(minOf(size.toInt(), 64))
                    raf.readFully(fmt)
                    val bb = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                    bb.short // audioFormat
                    channels = bb.short.toInt() and 0xFFFF
                    sampleRate = bb.int
                    bb.int // byteRate
                    bb.short // blockAlign
                    bitsPerSample = bb.short.toInt() and 0xFFFF
                    val remaining = size - fmt.size
                    if (remaining > 0) raf.seek(raf.filePointer + remaining)
                } else if (id == "data") {
                    dataOffset = raf.filePointer
                    dataSize = minOf(size, raf.length() - dataOffset)
                    break
                } else {
                    val skip = size + (size and 1L)
                    raf.seek((raf.filePointer + skip).coerceAtMost(raf.length()))
                }
            }

            require(dataOffset > 0L) { "No data chunk in ${wavFile.name}" }
            return WavMetadata(sampleRate, channels, bitsPerSample, dataOffset, dataSize)
        }
    }

    /**
     * Reads a [startMs, endMs] slice from a 16-bit PCM WAV as normalized mono float32 samples in [-1, 1].
     */
    fun readWavSlice16kFloat(wavFile: File, startMs: Long, endMs: Long): FloatArray {
        val meta = readWavMetadata(wavFile)
        val totalFrames = meta.totalSamplesPerChannel
        val startFrame = ((startMs * meta.sampleRate) / 1000L).coerceIn(0L, totalFrames)
        val endFrame = ((endMs * meta.sampleRate) / 1000L).coerceIn(startFrame, totalFrames)
        return readWavSliceByFrameRange(wavFile, meta, startFrame, endFrame)
    }

    fun readWavSliceByFrameRange(
        wavFile: File,
        meta: WavMetadata,
        startFrame: Long,
        endFrame: Long
    ): FloatArray {
        val bytesPerFrame = meta.channels * (meta.bitsPerSample / 8)
        if (bytesPerFrame <= 0) return FloatArray(0)

        val totalFrames = meta.dataSizeBytes / bytesPerFrame
        val safeStart = startFrame.coerceIn(0L, totalFrames)
        val safeEnd = endFrame.coerceIn(safeStart, totalFrames)
        val frameCount = (safeEnd - safeStart).toInt()
        if (frameCount <= 0) return FloatArray(0)

        val byteCount = frameCount * bytesPerFrame
        val raw = ByteArray(byteCount)
        RandomAccessFile(wavFile, "r").use { raf ->
            raf.seek(meta.dataOffset + safeStart * bytesPerFrame)
            raf.readFully(raw)
        }

        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val out = FloatArray(frameCount)
        if (meta.channels == 1) {
            for (i in 0 until frameCount) {
                out[i] = bb.short / 32768.0f
            }
        } else {
            for (i in 0 until frameCount) {
                var sum = 0f
                for (c in 0 until meta.channels) {
                    sum += bb.short / 32768.0f
                }
                out[i] = sum / meta.channels
            }
        }
        return out
    }

    /**
     * Linearly resamples mono float32 audio from [srcRate] to [dstRate] in pure Kotlin.
     */
    fun resampleLinearMono(samples: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
        if (samples.isEmpty() || srcRate <= 0 || dstRate <= 0 || srcRate == dstRate) {
            return samples
        }
        val ratio = srcRate.toDouble() / dstRate.toDouble()
        val outLen = ((samples.size.toDouble() * dstRate) / srcRate).toInt().coerceAtLeast(1)
        val out = FloatArray(outLen)
        val lastIdx = samples.lastIndex
        for (i in 0 until outLen) {
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, lastIdx)
            val idx1 = (idx0 + 1).coerceAtMost(lastIdx)
            val frac = (srcPos - idx0).toFloat()
            out[i] = samples[idx0] * (1f - frac) + samples[idx1] * frac
        }
        return out
    }

    /**
     * Reads [startFrame, endFrame) as stereo float32 pairs (interleaved L, R) normalized in [-1, 1].
     */
    fun readWavSliceStereoByFrameRange(
        wavFile: File,
        meta: WavMetadata,
        startFrame: Long,
        endFrame: Long
    ): FloatArray {
        val bytesPerFrame = meta.channels * (meta.bitsPerSample / 8)
        if (bytesPerFrame <= 0) return FloatArray(0)
        val totalFrames = meta.dataSizeBytes / bytesPerFrame
        val safeStart = startFrame.coerceIn(0L, totalFrames)
        val safeEnd = endFrame.coerceIn(safeStart, totalFrames)
        val frameCount = (safeEnd - safeStart).toInt()
        if (frameCount <= 0) return FloatArray(0)

        val raw = ByteArray(frameCount * bytesPerFrame)
        RandomAccessFile(wavFile, "r").use { raf ->
            raf.seek(meta.dataOffset + safeStart * bytesPerFrame)
            raf.readFully(raw)
        }
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val out = FloatArray(frameCount * 2)
        if (meta.channels == 1) {
            for (i in 0 until frameCount) {
                val v = bb.short / 32768.0f
                out[i * 2] = v
                out[i * 2 + 1] = v
            }
        } else {
            for (i in 0 until frameCount) {
                val l = bb.short / 32768.0f
                val r = bb.short / 32768.0f
                for (c in 2 until meta.channels) bb.short
                out[i * 2] = l
                out[i * 2 + 1] = r
            }
        }
        return out
    }

    fun writeFloatWav16Bit(outFile: File, samples: FloatArray, sampleRate: Int) {
        outFile.parentFile?.mkdirs()
        val dataSize = samples.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM chunk size
            putShort(1) // PCM format
            putShort(1) // mono
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()

        val pcmBytes = ByteArray(dataSize)
        val bb = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            val clamped = s.coerceIn(-1.0f, 1.0f)
            bb.putShort((clamped * 32767.0f).toInt().toShort())
        }

        outFile.outputStream().use { out ->
            out.write(header)
            out.write(pcmBytes)
        }
    }

    /**
     * Streams a 16-bit mono WAV in fixed chunks to detect speech activity via adaptive RMS thresholding
     * when neural Silero VAD is not installed.
     */
    fun detectSpeechWindowsEnergyFallback(
        wav16kMonoFile: File,
        minSpeechMs: Long = 350L,
        minSilenceMs: Long = 450L,
        padMs: Long = 180L
    ): List<SpeechWindow> {
        val meta = readWavMetadata(wav16kMonoFile)
        val totalMs = meta.durationMs
        if (totalMs <= 0L) return emptyList()

        val frameMs = 30L
        val samplesPerFrame = ((meta.sampleRate * frameMs) / 1000L).toInt().coerceAtLeast(1)
        val bytesPerFrame = samplesPerFrame * 2

        val frameEnergies = ArrayList<Float>()
        RandomAccessFile(wav16kMonoFile, "r").use { raf ->
            raf.seek(meta.dataOffset)
            val buf = ByteArray(bytesPerFrame)
            var remaining = meta.dataSizeBytes
            while (remaining >= bytesPerFrame) {
                raf.readFully(buf)
                remaining -= bytesPerFrame
                val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
                var sumSq = 0.0
                for (i in 0 until samplesPerFrame) {
                    val s = bb.short / 32768.0
                    sumSq += s * s
                }
                frameEnergies.add(sqrt(sumSq / samplesPerFrame).toFloat())
            }
        }
        if (frameEnergies.isEmpty()) return listOf(SpeechWindow(0L, totalMs))

        val sorted = frameEnergies.sorted()
        val noiseFloor = sorted[(sorted.size * 0.25f).toInt().coerceIn(0, sorted.lastIndex)]
        val threshold = maxOf(0.012f, noiseFloor * 2.6f)

        val windows = ArrayList<SpeechWindow>()
        var inSpeech = false
        var startIdx = 0
        var silenceRun = 0
        val minSilenceFrames = (minSilenceMs / frameMs).toInt().coerceAtLeast(1)

        for (i in frameEnergies.indices) {
            val active = frameEnergies[i] >= threshold
            if (active) {
                if (!inSpeech) {
                    inSpeech = true
                    startIdx = i
                }
                silenceRun = 0
            } else if (inSpeech) {
                silenceRun++
                if (silenceRun >= minSilenceFrames) {
                    val endIdx = i - silenceRun + 1
                    val sMs = (startIdx * frameMs - padMs).coerceAtLeast(0L)
                    val eMs = (endIdx * frameMs + padMs).coerceAtMost(totalMs)
                    if (eMs - sMs >= minSpeechMs) {
                        windows.add(SpeechWindow(sMs, eMs))
                    }
                    inSpeech = false
                    silenceRun = 0
                }
            }
        }
        if (inSpeech) {
            val sMs = (startIdx * frameMs - padMs).coerceAtLeast(0L)
            if (totalMs - sMs >= minSpeechMs) {
                windows.add(SpeechWindow(sMs, totalMs))
            }
        }

        if (windows.isEmpty()) {
            return listOf(SpeechWindow(0L, totalMs))
        }
        return mergeAdjacentWindows(windows, mergeGapMs = 350L)
    }

    fun mergeAdjacentWindows(windows: List<SpeechWindow>, mergeGapMs: Long): List<SpeechWindow> {
        if (windows.size <= 1) return windows
        val sorted = windows.sortedBy { it.startMs }
        val merged = ArrayList<SpeechWindow>(sorted.size)
        var cur = sorted.first()
        for (i in 1 until sorted.size) {
            val next = sorted[i]
            if (next.startMs - cur.endMs <= mergeGapMs && cur.speakerId == next.speakerId) {
                cur = cur.copy(endMs = maxOf(cur.endMs, next.endMs))
            } else {
                merged.add(cur)
                cur = next
            }
        }
        merged.add(cur)
        return merged
    }

    /**
     * Computes natural speaking speed multiplier so Hindi TTS duration matches the original
     * English speech slot without robotic distortion.
     */
    fun computeSyncedSpeedRatio(
        synthesizedDurationMs: Long,
        targetSlotDurationMs: Long,
        baseSpeed: Float,
        autoMatchDuration: Boolean
    ): Float {
        val safeBase = baseSpeed.coerceIn(0.75f, 1.50f)
        if (!autoMatchDuration || synthesizedDurationMs <= 0L || targetSlotDurationMs <= 0L) {
            return safeBase
        }
        val rawRatio = synthesizedDurationMs.toFloat() / targetSlotDurationMs.toFloat()
        val combined = safeBase * rawRatio
        return combined.coerceIn(MIN_NATURAL_TTS_SPEED, MAX_NATURAL_TTS_SPEED)
    }

    /**
     * Computes clean residual background (mix - vocalEstimate) with soft saturation protection.
     */
    fun subtractSpeechFromMix(
        mixSamples: FloatArray,
        cleanSpeechSamples: FloatArray,
        subtractionGain: Float = 0.92f
    ): FloatArray {
        val len = minOf(mixSamples.size, cleanSpeechSamples.size)
        val out = FloatArray(mixSamples.size)
        for (i in 0 until len) {
            val diff = mixSamples[i] - subtractionGain * cleanSpeechSamples[i]
            out[i] = if (abs(diff) > 0.95f) tanh(diff.toDouble()).toFloat() else diff
        }
        for (i in len until mixSamples.size) {
            out[i] = mixSamples[i]
        }
        return out
    }

    /**
     * Linearly resamples mono float32 audio from [srcRate] to [dstRate] in pure Kotlin.
     */
    fun resampleLinearMono(samples: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
        if (samples.isEmpty() || srcRate <= 0 || dstRate <= 0 || srcRate == dstRate) {
            return samples
        }
        val ratio = srcRate.toDouble() / dstRate.toDouble()
        val outLen = ((samples.size.toDouble() * dstRate) / srcRate).toInt().coerceAtLeast(1)
        val out = FloatArray(outLen)
        val lastIdx = samples.lastIndex
        for (i in 0 until outLen) {
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, lastIdx)
            val idx1 = (idx0 + 1).coerceAtMost(lastIdx)
            val frac = (srcPos - idx0).toFloat()
            out[i] = samples[idx0] * (1f - frac) + samples[idx1] * frac
        }
        return out
    }

    /**
     * Reads [startFrame, endFrame) as stereo float32 pairs (interleaved L, R) normalized in [-1, 1].
     */
    fun readWavSliceStereoByFrameRange(
        wavFile: File,
        meta: WavMetadata,
        startFrame: Long,
        endFrame: Long
    ): FloatArray {
        val bytesPerFrame = meta.channels * (meta.bitsPerSample / 8)
        if (bytesPerFrame <= 0) return FloatArray(0)
        val totalFrames = meta.dataSizeBytes / bytesPerFrame
        val safeStart = startFrame.coerceIn(0L, totalFrames)
        val safeEnd = endFrame.coerceIn(safeStart, totalFrames)
        val frameCount = (safeEnd - safeStart).toInt()
        if (frameCount <= 0) return FloatArray(0)

        val raw = ByteArray(frameCount * bytesPerFrame)
        RandomAccessFile(wavFile, "r").use { raf ->
            raf.seek(meta.dataOffset + safeStart * bytesPerFrame)
            raf.readFully(raw)
        }
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val out = FloatArray(frameCount * 2)
        if (meta.channels == 1) {
            for (i in 0 until frameCount) {
                val v = bb.short / 32768.0f
                out[i * 2] = v
                out[i * 2 + 1] = v
            }
        } else {
            for (i in 0 until frameCount) {
                val l = bb.short / 32768.0f
                val r = bb.short / 32768.0f
                for (c in 2 until meta.channels) bb.short
                out[i * 2] = l
                out[i * 2 + 1] = r
            }
        }
        return out
    }
}
