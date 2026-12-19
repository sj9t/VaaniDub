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
import java.util.Locale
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

    fun resampleWavTo44kMono(inputWav: File, outputWav: File, extraTempo: Float = 1.0f): Boolean {
        outputWav.parentFile?.mkdirs()
        val safeTempo = extraTempo.coerceIn(0.75f, 1.45f)
        val tempoStr = String.format(Locale.US, "%.3f", safeTempo)
        val filterArg = if (abs(safeTempo - 1.0f) >= 0.03f) {
            "aresample=resampler=soxr,atempo=$tempoStr"
        } else {
            "aresample=resampler=soxr"
        }
        val args = arrayOf(
            "-y",
            "-i", inputWav.absolutePath,
            "-af", filterArg,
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

                val resampledMeta = AudioDspUtils.readWavMetadata(resampledWav)
                val segSamples = AudioDspUtils.readWavSliceByFrameRange(
                    wavFile = resampledWav,
                    meta = resampledMeta,
                    startFrame = 0L,
                    endFrame = resampledMeta.totalSamplesPerChannel
                )
                resampledWav.delete()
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
            }
        }
        return outputTimelineWav
    }

    /**
     * Mixes background audio (separated residual or sidechain-ducked stereo original audio)
     * with the assembled Hindi dialogue timeline and muxes into final MP4 (or M4A for audio-only).
     */
    fun renderFinalDubbedMedia(
        sourceMediaFile: File,
        probeInfo: MediaProbeInfo,
        dialogueTimelineWav: File,
        backgroundWav: File?,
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

        val bgOrNull = if (includeBackground) backgroundWav else null

        if (!probeInfo.hasVideo) {
            val args = buildAudioOnlyArgs(
                dialogueTimelineWav = dialogueTimelineWav,
                backgroundWav = bgOrNull,
                bgMode = bgMode,
                voiceVolume = safeVoiceVol,
                bgVolume = safeBgVol,
                outputFile = outputFile
            )
            val session = FFmpegKit.executeWithArguments(args)
            val ok = ReturnCode.isSuccess(session.returnCode) && outputFile.exists() && outputFile.length() > 1024L
            return ok to (session.allLogsAsString ?: "")
        }

        // Video: prefer lossless -c:v copy for compatible codecs; fallback to libopenh264 if container mux rejects stream copy
        val canTryCopy = probeInfo.videoCodec in setOf("h264", "hevc", "h265", "av1", "vp9", "mpeg4")
        if (canTryCopy) {
            val copyArgs = buildVideoMuxArgs(
                sourceVideoFile = sourceMediaFile,
                probeInfo = probeInfo,
                dialogueTimelineWav = dialogueTimelineWav,
                backgroundWav = bgOrNull,
                bgMode = bgMode,
                voiceVolume = safeVoiceVol,
                bgVolume = safeBgVol,
                outputFile = outputFile,
                forceTranscode = false
            )
            val copySession = FFmpegKit.executeWithArguments(copyArgs)
            if (ReturnCode.isSuccess(copySession.returnCode) && outputFile.exists() && outputFile.length() > 1024L) {
                return true to (copySession.allLogsAsString ?: "")
            }
            outputFile.delete()
        }

        val transcodeArgs = buildVideoMuxArgs(
            sourceVideoFile = sourceMediaFile,
            probeInfo = probeInfo,
            dialogueTimelineWav = dialogueTimelineWav,
            backgroundWav = bgOrNull,
            bgMode = bgMode,
            voiceVolume = safeVoiceVol,
            bgVolume = safeBgVol,
            outputFile = outputFile,
            forceTranscode = true
        )
        val transcodeSession = FFmpegKit.executeWithArguments(transcodeArgs)
        val ok = ReturnCode.isSuccess(transcodeSession.returnCode) && outputFile.exists() && outputFile.length() > 1024L
        if (!ok) outputFile.delete()
        return ok to (transcodeSession.allLogsAsString ?: "")
    }

    private fun buildAudioOnlyArgs(
        dialogueTimelineWav: File,
        backgroundWav: File?,
        bgMode: BackgroundPreservationMode,
        voiceVolume: Float,
        bgVolume: Float,
        outputFile: File
    ): Array<String> {
        val voiceVolStr = String.format(Locale.US, "%.3f", voiceVolume)
        if (backgroundWav == null) {
            return arrayOf(
                "-y",
                "-i", dialogueTimelineWav.absolutePath,
                "-af", "pan=stereo|c0=c0|c1=c0,volume=$voiceVolStr,alimiter=limit=0.95",
                "-c:a", "aac",
                "-b:a", "192k",
                outputFile.absolutePath
            )
        }

        val filter = buildSidechainMixFilter(
            voiceInputIndex = 0,
            bgInputIndex = 1,
            bgMode = bgMode,
            voiceVolume = voiceVolume,
            bgVolume = bgVolume
        )
        return arrayOf(
            "-y",
            "-i", dialogueTimelineWav.absolutePath,
            "-i", backgroundWav.absolutePath,
            "-filter_complex", filter,
            "-map", "[aout]",
            "-c:a", "aac",
            "-b:a", "192k",
            outputFile.absolutePath
        )
    }

    private fun buildVideoMuxArgs(
        sourceVideoFile: File,
        probeInfo: MediaProbeInfo,
        dialogueTimelineWav: File,
        backgroundWav: File?,
        bgMode: BackgroundPreservationMode,
        voiceVolume: Float,
        bgVolume: Float,
        outputFile: File,
        forceTranscode: Boolean
    ): Array<String> {
        val videoArgs = if (!forceTranscode) {
            listOf("-c:v", "copy")
        } else {
            val targetFps = String.format(Locale.US, "%.2f", probeInfo.fps.coerceIn(15.0, 60.0))
            listOf(
                "-c:v", "libopenh264",
                "-pix_fmt", "yuv420p",
                "-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2",
                "-r", targetFps,
                "-b:v", "4M"
            )
        }

        val voiceVolStr = String.format(Locale.US, "%.3f", voiceVolume)
        val args = ArrayList<String>()
        args.addAll(listOf("-y", "-i", sourceVideoFile.absolutePath, "-i", dialogueTimelineWav.absolutePath))

        if (backgroundWav == null) {
            args.addAll(
                listOf(
                    "-map", "0:v:0",
                    "-map", "1:a:0",
                    "-af", "pan=stereo|c0=c0|c1=c0,volume=$voiceVolStr,alimiter=limit=0.95"
                )
            )
        } else {
            args.addAll(listOf("-i", backgroundWav.absolutePath))
            val filter = buildSidechainMixFilter(
                voiceInputIndex = 1,
                bgInputIndex = 2,
                bgMode = bgMode,
                voiceVolume = voiceVolume,
                bgVolume = bgVolume
            )
            args.addAll(
                listOf(
                    "-filter_complex", filter,
                    "-map", "0:v:0",
                    "-map", "[aout]"
                )
            )
        }

        args.addAll(videoArgs)
        args.addAll(
            listOf(
                "-c:a", "aac",
                "-b:a", "192k",
                "-movflags", "+faststart",
                "-shortest",
                outputFile.absolutePath
            )
        )
        return args.toTypedArray()
    }

    /**
     * Builds an FFmpeg sidechain-ducking filtergraph that preserves stereo background music/SFX
     * across any number of dialogue segments without filter length limits or locale comma bugs.
     */
    internal fun buildSidechainMixFilter(
        voiceInputIndex: Int,
        bgInputIndex: Int,
        bgMode: BackgroundPreservationMode,
        voiceVolume: Float,
        bgVolume: Float
    ): String {
        val vVol = String.format(Locale.US, "%.3f", voiceVolume.coerceIn(0.2f, 2.0f))
        val bVol = String.format(Locale.US, "%.3f", bgVolume.coerceIn(0.0f, 1.5f))
        val ratio = when (bgMode) {
            BackgroundPreservationMode.OFF -> "20"
            BackgroundPreservationMode.ADAPTIVE_DUCKING -> "6"
            BackgroundPreservationMode.GTCRN_RESIDUAL_DUCKING -> "2.5"
        }
        return "[$voiceInputIndex:a]aresample=44100,aformat=sample_fmts=fltp:sample_rates=44100:channel_layouts=stereo,volume=$vVol,asplit=2[v_mix][v_sc];" +
            "[$bgInputIndex:a]aresample=44100,aformat=sample_fmts=fltp:sample_rates=44100:channel_layouts=stereo,volume=$bVol[bg_lvl];" +
            "[bg_lvl][v_sc]sidechaincompress=threshold=0.018:ratio=$ratio:attack=35:release=350:makeup=1[bg_duck];" +
            "[v_mix][bg_duck]amix=inputs=2:duration=first:normalize=0,alimiter=limit=0.95[aout]"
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
}
