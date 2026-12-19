package com.vaanidub.app.media

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import com.vaanidub.app.ai.audio.AudioDspUtils
import com.vaanidub.app.domain.model.BackgroundPreservationMode
import com.vaanidub.app.domain.model.DialogueSegment
import com.vaanidub.app.domain.model.MediaProbeInfo
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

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
            when (s.type?.lowercase()) {
                "video" -> {
                    val codec = s.codec?.lowercase().orEmpty()
                    // Ignore embedded album art cover streams in MP3/M4A files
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
                    audioCodec = s.codec?.lowercase().orEmpty()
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
            containerFormat = info?.format?.lowercase().orEmpty()
        )
    }

    fun extract16kMonoWav(inputFile: File, outputWav: File): Boolean {
        outputWav.parentFile?.mkdirs()
        val cmd = listOf(
            "-y",
            "-i", q(inputFile.absolutePath),
            "-vn",
            "-acodec", "pcm_s16le",
            "-ar", "16000",
            "-ac", "1",
            q(outputWav.absolutePath)
        ).joinToString(" ")
        val session = FFmpegKit.execute(cmd)
        return ReturnCode.isSuccess(session.returnCode) && outputWav.exists() && outputWav.length() > 44L
    }

    fun extract44kMonoWav(inputFile: File, outputWav: File): Boolean {
        outputWav.parentFile?.mkdirs()
        val cmd = listOf(
            "-y",
            "-i", q(inputFile.absolutePath),
            "-vn",
            "-acodec", "pcm_s16le",
            "-ar", MIX_SAMPLE_RATE.toString(),
            "-ac", "1",
            q(outputWav.absolutePath)
        ).joinToString(" ")
        val session = FFmpegKit.execute(cmd)
        return ReturnCode.isSuccess(session.returnCode) && outputWav.exists() && outputWav.length() > 44L
    }

    fun resampleWavTo44kMono(inputWav: File, outputWav: File, extraTempo: Float = 1.0f): Boolean {
        outputWav.parentFile?.mkdirs()
        val safeTempo = extraTempo.coerceIn(0.75f, 1.45f)
        val filterArg = if (abs(safeTempo - 1.0f) >= 0.03f) {
            "-af \"aresample=resampler=soxr,atempo=$safeTempo\""
        } else {
            "-af \"aresample=resampler=soxr\""
        }
        val cmd = listOf(
            "-y",
            "-i", q(inputWav.absolutePath),
            filterArg,
            "-acodec", "pcm_s16le",
            "-ar", MIX_SAMPLE_RATE.toString(),
            "-ac", "1",
            q(outputWav.absolutePath)
        ).joinToString(" ")
        val session = FFmpegKit.execute(cmd)
        return ReturnCode.isSuccess(session.returnCode) && outputWav.exists() && outputWav.length() > 44L
    }

    /**
     * Assembles all synthesized Hindi dialogue WAVs onto a single 44.1 kHz mono timeline WAV
     * using streaming disk writes so memory stays tiny regardless of video length or segment count.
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

        outputTimelineWav.parentFile?.mkdirs()
        RandomAccessFile(outputTimelineWav, "rw").use { raf ->
            raf.setLength(0L)
            writeWavHeader(raf, MIX_SAMPLE_RATE, 1, dataBytes)

            // Pre-fill silence in 256 KB chunks so random segment seeks never leave uninitialized gaps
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

                val resampledWav = File(workDir, "aligned_${seg.segmentIndex}.wav")
                val ok = resampleWavTo44kMono(rawWav, resampledWav, extraTempo)
                if (!ok) continue

                val segSamples = AudioDspUtils.readWavSlice16kFloat(resampledWav, 0L, 600_000L)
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

                for (i in 0 until maxWritable) {
                    val prev = existingBb.short / 32768f
                    val sum = (prev + segSamples[i]).coerceIn(-0.98f, 0.98f)
                    mixedBb.putShort((sum * 32767f).toInt().toShort())
                }
                raf.seek(fileOffset)
                raf.write(mixedBytes)
                resampledWav.delete()
            }
        }
        return outputTimelineWav
    }

    /**
     * Mixes background audio (separated residual or adaptive ducked original audio)
     * with the assembled Hindi dialogue timeline and muxes into final MP4 (or M4A for audio-only).
     */
    fun renderFinalDubbedMedia(
        sourceMediaFile: File,
        probeInfo: MediaProbeInfo,
        dialogueTimelineWav: File,
        backgroundWav: File?,
        segments: List<DialogueSegment>,
        bgMode: BackgroundPreservationMode,
        voiceVolume: Float,
        backgroundVolume: Float,
        outputFile: File
    ): Pair<Boolean, String> {
        outputFile.parentFile?.mkdirs()

        val safeVoiceVol = voiceVolume.coerceIn(0.2f, 2.0f)
        val safeBgVol = backgroundVolume.coerceIn(0.0f, 1.5f)
        val includeBackground = bgMode != BackgroundPreservationMode.OFF &&
            backgroundWav != null && backgroundWav.exists() && backgroundWav.length() > 44L &&
            safeBgVol > 0.01f

        val cmd = if (!probeInfo.hasVideo) {
            buildAudioOnlyMixCommand(
                dialogueTimelineWav = dialogueTimelineWav,
                backgroundWav = if (includeBackground) backgroundWav else null,
                segments = segments,
                bgMode = bgMode,
                voiceVolume = safeVoiceVol,
                bgVolume = safeBgVol,
                outputFile = outputFile
            )
        } else {
            buildVideoMuxCommand(
                sourceVideoFile = sourceMediaFile,
                probeInfo = probeInfo,
                dialogueTimelineWav = dialogueTimelineWav,
                backgroundWav = if (includeBackground) backgroundWav else null,
                segments = segments,
                bgMode = bgMode,
                voiceVolume = safeVoiceVol,
                bgVolume = safeBgVol,
                outputFile = outputFile
            )
        }

        val session = FFmpegKit.execute(cmd)
        val success = ReturnCode.isSuccess(session.returnCode) && outputFile.exists() && outputFile.length() > 1024L
        val log = session.allLogsAsString ?: ""
        return success to log
    }

    private fun buildAudioOnlyMixCommand(
        dialogueTimelineWav: File,
        backgroundWav: File?,
        segments: List<DialogueSegment>,
        bgMode: BackgroundPreservationMode,
        voiceVolume: Float,
        bgVolume: Float,
        outputFile: File
    ): String {
        if (backgroundWav == null) {
            return listOf(
                "-y",
                "-i", q(dialogueTimelineWav.absolutePath),
                "-af", q("volume=$voiceVolume,alimiter=limit=0.95"),
                "-c:a", "aac",
                "-b:a", "192k",
                q(outputFile.absolutePath)
            ).joinToString(" ")
        }

        val duckExpr = buildDuckingFilterChain(segments, bgMode, bgVolume)
        val filter = "[0:a]volume=$voiceVolume[voice];[1:a]$duckExpr[bg];[voice][bg]amix=inputs=2:duration=first:normalize=0,alimiter=limit=0.95[aout]"
        return listOf(
            "-y",
            "-i", q(dialogueTimelineWav.absolutePath),
            "-i", q(backgroundWav.absolutePath),
            "-filter_complex", q(filter),
            "-map", "[aout]",
            "-c:a", "aac",
            "-b:a", "192k",
            q(outputFile.absolutePath)
        ).joinToString(" ")
    }

    private fun buildVideoMuxCommand(
        sourceVideoFile: File,
        probeInfo: MediaProbeInfo,
        dialogueTimelineWav: File,
        backgroundWav: File?,
        segments: List<DialogueSegment>,
        bgMode: BackgroundPreservationMode,
        voiceVolume: Float,
        bgVolume: Float,
        outputFile: File
    ): String {
        val canCopyVideo = probeInfo.videoCodec in setOf("h264", "hevc", "h265", "av1", "vp9", "mpeg4")
        val videoArgs = if (canCopyVideo) {
            listOf("-c:v", "copy")
        } else {
            val targetFps = probeInfo.fps.coerceIn(15.0, 60.0)
            listOf("-c:v", "libopenh264", "-r", String.format("%.2f", targetFps), "-b:v", "4M")
        }

        return if (backgroundWav == null) {
            listOf(
                "-y",
                "-i", q(sourceVideoFile.absolutePath),
                "-i", q(dialogueTimelineWav.absolutePath),
                "-map", "0:v:0",
                "-map", "1:a:0",
                "-af", q("volume=$voiceVolume,alimiter=limit=0.95"),
                *videoArgs.toTypedArray(),
                "-c:a", "aac",
                "-b:a", "192k",
                "-movflags", "+faststart",
                "-shortest",
                q(outputFile.absolutePath)
            ).joinToString(" ")
        } else {
            val duckExpr = buildDuckingFilterChain(segments, bgMode, bgVolume)
            val filter = "[1:a]volume=$voiceVolume[voice];[2:a]$duckExpr[bg];[voice][bg]amix=inputs=2:duration=first:normalize=0,alimiter=limit=0.95[aout]"
            listOf(
                "-y",
                "-i", q(sourceVideoFile.absolutePath),
                "-i", q(dialogueTimelineWav.absolutePath),
                "-i", q(backgroundWav.absolutePath),
                "-filter_complex", q(filter),
                "-map", "0:v:0",
                "-map", "[aout]",
                *videoArgs.toTypedArray(),
                "-c:a", "aac",
                "-b:a", "192k",
                "-movflags", "+faststart",
                "-shortest",
                q(outputFile.absolutePath)
            ).joinToString(" ")
        }
    }

    /**
     * Builds an FFmpeg audio ducking filter chain that suppresses residual original dialogue
     * during active Hindi segments while smoothly restoring background music & SFX in pauses.
     */
    internal fun buildDuckingFilterChain(
        segments: List<DialogueSegment>,
        bgMode: BackgroundPreservationMode,
        bgVolume: Float
    ): String {
        val activeMultiplier = when (bgMode) {
            BackgroundPreservationMode.OFF -> 0f
            BackgroundPreservationMode.ADAPTIVE_DUCKING -> (bgVolume * 0.22f).coerceIn(0.03f, 0.4f)
            BackgroundPreservationMode.GTCRN_RESIDUAL_DUCKING -> (bgVolume * 0.65f).coerceIn(0.08f, 0.9f)
        }

        // Keep filter expression concise even on long videos by capping explicit time clauses
        val windows = segments.take(120)
        if (windows.isEmpty()) {
            return "volume=$bgVolume"
        }

        val betweenClauses = windows.joinToString("+") { seg ->
            val s = String.format("%.2f", (seg.startMs - 80L).coerceAtLeast(0L) / 1000.0)
            val e = String.format("%.2f", (seg.endMs + 100L) / 1000.0)
            "between(t,$s,$e)"
        }
        return "volume='if(gt($betweenClauses,0),$activeMultiplier,$bgVolume)':eval=frame"
    }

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

    private fun q(pathOrExpr: String): String = "\"$pathOrExpr\""
}
