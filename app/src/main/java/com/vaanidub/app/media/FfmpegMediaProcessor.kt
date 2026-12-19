package com.vaanidub.app.media

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import com.vaanidub.app.ai.audio.AudioDspUtils
import com.vaanidub.app.domain.model.BackgroundPreservationMode
import com.vaanidub.app.domain.model.DialogueSegment
import com.vaanidub.app.domain.model.MediaProbeInfo
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.tanh

object FfmpegMediaProcessor {

    private const val MIX_SAMPLE_RATE = 44100

    fun probeMedia(mediaFile: File): MediaProbeInfo {
        val session = FFprobeKit.getMediaInformation(mediaFile.absolutePath)
        val info = session.mediaInformation
        val durationSec = info?.duration?.toDoubleOrNull() ?: 0.0
        val durationMs = (durationSec * 1000.0).toLong().coerceAtLeast(0L)

        var width = 0
        var height = 0
        var fps = 30.0
        var hasVideo = false
        var hasAudio = false
        var sampleRate = 44100
        var channels = 2
        var videoCodec = ""
        var audioCodec = ""

        val streams = info?.streams ?: emptyList()
        for (s in streams) {
            when (s.type?.lowercase(Locale.US)) {
                "video" -> {
                    val codec = s.codec?.lowercase(Locale.US).orEmpty()
                    if (codec !in setOf("mjpeg", "png", "bmp", "webp")) {
                        hasVideo = true
                        width = s.width?.toInt() ?: 0
                        height = s.height?.toInt() ?: 0
                        videoCodec = codec
                        fps = parseFrameRate(s.averageFrameRate ?: s.realFrameRate) ?: 30.0
                    }
                }
                "audio" -> {
                    hasAudio = true
                    audioCodec = s.codec?.lowercase(Locale.US).orEmpty()
                    sampleRate = s.sampleRate?.toIntOrNull() ?: 44100
                    channels = (s.allProperties?.optInt("channels", 2) ?: 2).coerceIn(1, 8)
                }
            }
        }

        return MediaProbeInfo(
            durationMs = durationMs,
            width = width,
            height = height,
            fps = fps,
            hasVideo = hasVideo,
            hasAudio = hasAudio,
            audioSampleRate = sampleRate,
            audioChannels = channels,
            videoCodec = videoCodec,
            audioCodec = audioCodec,
            containerFormat = info?.format?.lowercase(Locale.US).orEmpty()
        )
    }

    fun extract16kMonoWav(inputFile: File, outputWav: File): Boolean {
        outputWav.parentFile?.mkdirs()
        val args = arrayOf(
            "-y",
            "-i", inputFile.absolutePath,
            "-vn",
            "-acodec", "pcm_s16le",
            "-ar", "16000",
            "-ac", "1",
            outputWav.absolutePath
        )
        val session = FFmpegKit.executeWithArguments(args)
        return ReturnCode.isSuccess(session.returnCode) && outputWav.exists() && outputWav.length() > 44L
    }

    fun extract44kStereoWav(inputFile: File, outputWav: File): Boolean {
        outputWav.parentFile?.mkdirs()
        val args = arrayOf(
            "-y",
            "-i", inputFile.absolutePath,
            "-vn",
            "-acodec", "pcm_s16le",
            "-ar", MIX_SAMPLE_RATE.toString(),
            "-ac", "2",
            outputWav.absolutePath
        )
        val session = FFmpegKit.executeWithArguments(args)
        return ReturnCode.isSuccess(session.returnCode) && outputWav.exists() && outputWav.length() > 44L
    }

    private fun tryTempoAdjustWav(inputWav: File, outputWav: File, extraTempo: Float): Boolean {
        outputWav.parentFile?.mkdirs()
        val safeTempo = extraTempo.coerceIn(0.75f, 1.45f)
        val tempoStr = String.format(Locale.US, "%.3f", safeTempo)
        val args = arrayOf(
            "-y",
            "-i", inputWav.absolutePath,
            "-af", "atempo=$tempoStr",
            "-acodec", "pcm_s16le",
            "-ar", MIX_SAMPLE_RATE.toString(),
            "-ac", "1",
            outputWav.absolutePath
        )
        val session = FFmpegKit.executeWithArguments(args)
        return ReturnCode.isSuccess(session.returnCode) && outputWav.exists() && outputWav.length() > 44L
    }

    /**
     * Assembles all synthesized Hindi dialogue WAVs onto a single 44.1 kHz mono timeline WAV
     * using pure-Kotlin resampling fallback so segments are never silently dropped.
     */
    fun assembleDialogueTimelineWav(
        segments: List<DialogueSegment>,
        totalDurationMs: Long,
        workDir: File,
        outputTimelineWav: File
    ): File {
        val sorted = segments.sortedBy { it.startMs }
        val maxEndMs = maxOf(
            totalDurationMs,
            sorted.maxOfOrNull { it.endMs + 1500L } ?: 1000L
        )
        val totalSamples = ((maxEndMs * MIX_SAMPLE_RATE) / 1000L).coerceAtLeast(MIX_SAMPLE_RATE.toLong())
        val dataBytes = totalSamples * 2L

        var writtenSegments = 0
        var maxPeakAmplitude = 0f

        outputTimelineWav.parentFile?.mkdirs()
        RandomAccessFile(outputTimelineWav, "rw").use { raf ->
            raf.setLength(0L)
            writeWavHeader(raf, MIX_SAMPLE_RATE, 1, dataBytes)

            val zeroChunk = ByteArray(256 * 1024)
            var remaining = dataBytes
            while (remaining > 0L) {
                val toWrite = minOf(remaining, zeroChunk.size.toLong()).toInt()
                raf.write(zeroChunk, 0, toWrite)
                remaining -= toWrite
            }

            for (idx in sorted.indices) {
                val seg = sorted[idx]
                val rawPath = seg.ttsAudioPath ?: continue
                val rawWav = File(rawPath)
                if (!rawWav.exists() || rawWav.length() <= 44L) continue

                val nextStartMs = sorted.getOrNull(idx + 1)?.startMs ?: maxEndMs
                val availableGapMs = (nextStartMs - seg.startMs - 80L).coerceAtLeast(450L)

                val meta = AudioDspUtils.readWavMetadata(rawWav)
                val segDurMs = meta.durationMs
                val extraTempo = if (segDurMs > availableGapMs && segDurMs > 0L) {
                    (segDurMs.toFloat() / availableGapMs.toFloat()).coerceIn(1.0f, 1.35f)
                } else {
                    1.0f
                }

                var adjustedSamples: FloatArray? = null
                if (abs(extraTempo - 1.0f) >= 0.04f) {
                    val tempOut = File(workDir, "aligned_${seg.segmentIndex}.wav")
                    if (tryTempoAdjustWav(rawWav, tempOut, extraTempo)) {
                        val tMeta = AudioDspUtils.readWavMetadata(tempOut)
                        adjustedSamples = AudioDspUtils.readWavSliceByFrameRange(
                            wavFile = tempOut,
                            meta = tMeta,
                            startFrame = 0L,
                            endFrame = tMeta.totalSamplesPerChannel
                        )
                    }
                    tempOut.delete()
                }

                val segSamples: FloatArray = if (adjustedSamples != null && adjustedSamples.isNotEmpty()) {
                    adjustedSamples
                } else {
                    val rawSamples = AudioDspUtils.readWavSliceByFrameRange(
                        wavFile = rawWav,
                        meta = meta,
                        startFrame = 0L,
                        endFrame = meta.totalSamplesPerChannel
                    )
                    AudioDspUtils.resampleLinearMono(rawSamples, meta.sampleRate, MIX_SAMPLE_RATE)
                }

                if (segSamples.isEmpty()) continue
                applySmoothFadeEdges(segSamples, MIX_SAMPLE_RATE, fadeMs = 12)

                val startSample = ((seg.startMs * MIX_SAMPLE_RATE) / 1000L)
                    .coerceIn(0L, (totalSamples - 1L).coerceAtLeast(0L))
                val maxWritable = (totalSamples - startSample).toInt().coerceAtMost(segSamples.size)
                if (maxWritable <= 0) continue

                val fileOffset = 44L + startSample * 2L
                val existingBytes = ByteArray(maxWritable * 2)
                raf.seek(fileOffset)
                raf.readFully(existingBytes)

                val existingBb = ByteBuffer.wrap(existingBytes).order(ByteOrder.LITTLE_ENDIAN)
                val mixedBytes = ByteArray(maxWritable * 2)
                val mixedBb = ByteBuffer.wrap(mixedBytes).order(ByteOrder.LITTLE_ENDIAN)

                var segPeak = 0f
                for (i in 0 until maxWritable) {
                    val s = segSamples[i]
                    if (abs(s) > segPeak) segPeak = abs(s)
                    val prev = existingBb.short / 32768f
                    val sum = (prev + s).coerceIn(-0.98f, 0.98f)
                    mixedBb.putShort((sum * 32767f).toInt().toShort())
                }
                raf.seek(fileOffset)
                raf.write(mixedBytes)

                if (segPeak > maxPeakAmplitude) maxPeakAmplitude = segPeak
                if (segPeak > 0.002f) writtenSegments++
            }
        }

        if (writtenSegments == 0 || maxPeakAmplitude < 0.002f) {
            throw IOException("Assembled Hindi voice track contains no audible audio (segments=$writtenSegments, peak=$maxPeakAmplitude).")
        }
        return outputTimelineWav
    }

    /**
     * Mixes the assembled 44.1 kHz mono Hindi dialogue track with optional stereo/mono background audio
     * in streaming 1-second chunks into a 44.1 kHz stereo WAV, applying smooth ducking during dialogue.
     */
    fun mixDialogueAndBackgroundWav(
        dialogue44kMonoWav: File,
        backgroundWav: File?,
        segments: List<DialogueSegment>,
        bgMode: BackgroundPreservationMode,
        voiceVolume: Float,
        backgroundVolume: Float,
        outputStereo44kWav: File
    ): File {
        val dlgMeta = AudioDspUtils.readWavMetadata(dialogue44kMonoWav)
        val totalFrames = dlgMeta.totalSamplesPerChannel.coerceAtLeast(1L)
        val safeVoiceVol = voiceVolume.coerceIn(0.2f, 2.0f)
        val safeBgVol = backgroundVolume.coerceIn(0.0f, 1.5f)
        val useBg = bgMode != BackgroundPreservationMode.OFF &&
            backgroundWav != null && backgroundWav.exists() && backgroundWav.length() > 44L &&
            safeBgVol > 0.01f

        val bgMeta = if (useBg) AudioDspUtils.readWavMetadata(backgroundWav!!) else null
        val duckTargetFactor = when (bgMode) {
            BackgroundPreservationMode.OFF -> 0f
            BackgroundPreservationMode.ADAPTIVE_DUCKING -> 0.10f
            BackgroundPreservationMode.GTCRN_RESIDUAL_DUCKING -> 0.48f
        }

        val activeWindows = segments
            .filter { it.hindiText.isNotBlank() }
            .map { (it.startMs - 60L).coerceAtLeast(0L) to (it.endMs + 120L) }
            .sortedBy { it.first }

        val dataBytes = totalFrames * 4L // 16-bit stereo = 4 bytes/frame
        outputStereo44kWav.parentFile?.mkdirs()

        RandomAccessFile(outputStereo44kWav, "rw").use { outRaf ->
            outRaf.setLength(0L)
            writeWavHeader(outRaf, MIX_SAMPLE_RATE, 2, dataBytes)

            val chunkFrames = MIX_SAMPLE_RATE // 1 second per streaming chunk
            var cursorFrame = 0L
            var currentDuckGain = 1.0f
            val rampStep = 1.0f / (MIX_SAMPLE_RATE * 0.05f) // 50 ms smooth ramp
            var windowHint = 0

            while (cursorFrame < totalFrames) {
                val endFrame = minOf(totalFrames, cursorFrame + chunkFrames)
                val count = (endFrame - cursorFrame).toInt()
                val dlgSamples = AudioDspUtils.readWavSliceByFrameRange(
                    dialogue44kMonoWav, dlgMeta, cursorFrame, endFrame
                )

                val bgStereo: FloatArray? = if (useBg && bgMeta != null && backgroundWav != null) {
                    val bgTotal = bgMeta.totalSamplesPerChannel
                    val bgStart = ((cursorFrame * bgMeta.sampleRate) / MIX_SAMPLE_RATE).coerceIn(0L, bgTotal)
                    val bgEnd = ((endFrame * bgMeta.sampleRate) / MIX_SAMPLE_RATE).coerceIn(bgStart, bgTotal)
                    val rawStereo = AudioDspUtils.readWavSliceStereoByFrameRange(backgroundWav, bgMeta, bgStart, bgEnd)
                    if (bgMeta.sampleRate == MIX_SAMPLE_RATE && rawStereo.size == count * 2) {
                        rawStereo
                    } else {
                        resampleStereoInterleaved(rawStereo, count)
                    }
                } else {
                    null
                }

                val outBytes = ByteArray(count * 4)
                val outBb = ByteBuffer.wrap(outBytes).order(ByteOrder.LITTLE_ENDIAN)

                for (i in 0 until count) {
                    val globalFrame = cursorFrame + i
                    val timeMs = (globalFrame * 1000L) / MIX_SAMPLE_RATE

                    while (windowHint < activeWindows.size && activeWindows[windowHint].second < timeMs) {
                        windowHint++
                    }
                    val inSpeech = windowHint < activeWindows.size &&
                        timeMs >= activeWindows[windowHint].first &&
                        timeMs <= activeWindows[windowHint].second

                    val targetGain = if (inSpeech) duckTargetFactor else 1.0f
                    currentDuckGain = when {
                        currentDuckGain < targetGain -> minOf(targetGain, currentDuckGain + rampStep)
                        currentDuckGain > targetGain -> maxOf(targetGain, currentDuckGain - rampStep)
                        else -> targetGain
                    }

                    val v = (if (i < dlgSamples.size) dlgSamples[i] else 0f) * safeVoiceVol
                    val bgL = if (bgStereo != null && i * 2 < bgStereo.size) bgStereo[i * 2] * safeBgVol * currentDuckGain else 0f
                    val bgR = if (bgStereo != null && i * 2 + 1 < bgStereo.size) bgStereo[i * 2 + 1] * safeBgVol * currentDuckGain else 0f

                    val mixL = softLimit(v + bgL)
                    val mixR = softLimit(v + bgR)
                    outBb.putShort((mixL * 32767f).toInt().toShort())
                    outBb.putShort((mixR * 32767f).toInt().toShort())
                }
                outRaf.write(outBytes)
                cursorFrame = endFrame
            }
        }
        return outputStereo44kWav
    }

    /**
     * Muxes the final pre-mixed 44.1 kHz stereo Hindi+BGM WAV directly with the original video
     * (or encodes to M4A AAC for audio-only media).
     */
    fun renderFinalDubbedMedia(
        sourceMediaFile: File,
        probeInfo: MediaProbeInfo,
        finalMixStereoWav: File,
        outputFile: File
    ): Pair<Boolean, String> {
        outputFile.parentFile?.mkdirs()

        if (!probeInfo.hasVideo) {
            val args = arrayOf(
                "-y",
                "-i", finalMixStereoWav.absolutePath,
                "-c:a", "aac",
                "-b:a", "192k",
                "-movflags", "+faststart",
                outputFile.absolutePath
            )
            val session = FFmpegKit.executeWithArguments(args)
            val ok = ReturnCode.isSuccess(session.returnCode) && outputFile.exists() && outputFile.length() > 1024L
            return ok to (session.allLogsAsString ?: "")
        }

        val canTryCopy = probeInfo.videoCodec in setOf("h264", "hevc", "h265", "av1", "vp9", "mpeg4")
        if (canTryCopy) {
            val copyArgs = arrayOf(
                "-y",
                "-i", sourceMediaFile.absolutePath,
                "-i", finalMixStereoWav.absolutePath,
                "-map", "0:v:0",
                "-map", "1:a:0",
                "-c:v", "copy",
                "-c:a", "aac",
                "-b:a", "192k",
                "-movflags", "+faststart",
                "-shortest",
                outputFile.absolutePath
            )
            val copySession = FFmpegKit.executeWithArguments(copyArgs)
            if (ReturnCode.isSuccess(copySession.returnCode) && outputFile.exists() && outputFile.length() > 1024L) {
                return true to (copySession.allLogsAsString ?: "")
            }
            outputFile.delete()
        }

        val targetFps = String.format(Locale.US, "%.2f", probeInfo.fps.coerceIn(15.0, 60.0))
        for (encoderArgs in listOf(
            listOf("-c:v", "libopenh264", "-pix_fmt", "yuv420p", "-b:v", "4M"),
            listOf("-c:v", "mpeg4", "-pix_fmt", "yuv420p", "-q:v", "4")
        )) {
            val transcodeArgs = buildList {
                addAll(listOf("-y", "-i", sourceMediaFile.absolutePath, "-i", finalMixStereoWav.absolutePath))
                addAll(listOf("-map", "0:v:0", "-map", "1:a:0"))
                addAll(encoderArgs)
                addAll(listOf("-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2", "-r", targetFps))
                addAll(listOf("-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart", "-shortest"))
                add(outputFile.absolutePath)
            }.toTypedArray()
            val transcodeSession = FFmpegKit.executeWithArguments(transcodeArgs)
            if (ReturnCode.isSuccess(transcodeSession.returnCode) && outputFile.exists() && outputFile.length() > 1024L) {
                return true to (transcodeSession.allLogsAsString ?: "")
            }
            outputFile.delete()
        }
        return false to "FFmpeg video transcode failed for libopenh264 and mpeg4"
    }

    private fun resampleStereoInterleaved(src: FloatArray, dstFrames: Int): FloatArray {
        val out = FloatArray(dstFrames * 2)
        val srcFrames = src.size / 2
        if (srcFrames <= 0 || dstFrames <= 0) return out
        val ratio = srcFrames.toDouble() / dstFrames.toDouble()
        val last = srcFrames - 1
        for (i in 0 until dstFrames) {
            val pos = i * ratio
            val i0 = pos.toInt().coerceIn(0, last)
            val i1 = (i0 + 1).coerceAtMost(last)
            val f = (pos - i0).toFloat()
            out[i * 2] = src[i0 * 2] * (1f - f) + src[i1 * 2] * f
            out[i * 2 + 1] = src[i0 * 2 + 1] * (1f - f) + src[i1 * 2 + 1] * f
        }
        return out
    }

    private fun softLimit(x: Float): Float =
        if (abs(x) <= 0.90f) x else (0.98f * tanh(x.toDouble())).toFloat()

    private fun applySmoothFadeEdges(samples: FloatArray, sampleRate: Int, fadeMs: Int) {
        val fadeSamples = ((sampleRate * fadeMs) / 1000).coerceAtMost(samples.size / 4)
        if (fadeSamples <= 1) return
        for (i in 0 until fadeSamples) {
            val g = i.toFloat() / fadeSamples.toFloat()
            samples[i] *= g
            val tailIdx = samples.lastIndex - i
            samples[tailIdx] *= g
        }
    }

    private fun writeWavHeader(raf: RandomAccessFile, sampleRate: Int, channels: Int, dataBytes: Long) {
        val totalDataLen = (dataBytes + 36L).toInt()
        val byteRate = sampleRate * channels * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(totalDataLen)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort((channels * 2).toShort())
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataBytes.toInt())
        }.array()
        raf.write(header)
    }

    private fun parseFrameRate(raw: String?): Double? {
        if (raw.isNullOrBlank()) return null
        if (raw.contains('/')) {
            val parts = raw.split('/')
            val num = parts.getOrNull(0)?.toDoubleOrNull() ?: return null
            val den = parts.getOrNull(1)?.toDoubleOrNull() ?: return null
            if (den <= 0.0) return null
            return num / den
        }
        return raw.toDoubleOrNull()
    }
}
