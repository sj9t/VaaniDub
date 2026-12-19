package com.vaanidub.app.ai.audio

import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiser
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserGtcrnModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserModelConfig
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Separates clean speech from background music/SFX using GTCRN neural speech enhancement
 * in bounded chunks so long videos stay within 6-8 GB RAM budgets.
 */
object SpeechSeparationEngine {

    /**
     * Generates a 16 kHz mono background-only residual WAV (`mix - cleanSpeech`)
     * by running GTCRN in 20-second slices.
     */
    fun extractBackgroundResidualWav(
        input16kMonoWav: File,
        outputBackgroundWav: File,
        gtcrnModelFile: File,
        lowRamMode: Boolean,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit
    ): Boolean {
        if (!gtcrnModelFile.exists()) return false

        val meta = AudioDspUtils.readWavMetadata(input16kMonoWav)
        val totalMs = meta.durationMs
        if (totalMs <= 0L) return false

        val denoiser = OfflineSpeechDenoiser(
            assetManager = null,
            config = OfflineSpeechDenoiserConfig(
                model = OfflineSpeechDenoiserModelConfig(
                    gtcrn = OfflineSpeechDenoiserGtcrnModelConfig(
                        model = gtcrnModelFile.absolutePath
                    ),
                    numThreads = if (lowRamMode) 1 else 2,
                    debug = false,
                    provider = "cpu"
                )
            )
        )

        val chunkMs = 20_000L
        var totalSamplesWritten = 0L

        try {
            outputBackgroundWav.parentFile?.mkdirs()
            RandomAccessFile(outputBackgroundWav, "rw").use { outRaf ->
                outRaf.setLength(0L)
                outRaf.write(ByteArray(44)) // placeholder WAV header

                var cursorMs = 0L
                while (cursorMs < totalMs) {
                    if (isCancelled()) return false
                    val endMs = minOf(totalMs, cursorMs + chunkMs)
                    val mixChunk = AudioDspUtils.readWavSlice16kFloat(input16kMonoWav, cursorMs, endMs)
                    if (mixChunk.isNotEmpty()) {
                        val denoised = denoiser.run(mixChunk, meta.sampleRate)
                        val bgChunk = AudioDspUtils.subtractSpeechFromMix(
                            mixSamples = mixChunk,
                            cleanSpeechSamples = denoised.samples,
                            subtractionGain = 0.90f
                        )
                        val pcm = ByteArray(bgChunk.size * 2)
                        val bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
                        for (s in bgChunk) {
                            bb.putShort((s.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                        }
                        outRaf.write(pcm)
                        totalSamplesWritten += bgChunk.size
                    }
                    cursorMs = endMs
                    onProgress((cursorMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f))
                }

                // Finalize WAV header with exact byte count
                val dataBytes = (totalSamplesWritten * 2L).toInt()
                outRaf.seek(0L)
                val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put("RIFF".toByteArray(Charsets.US_ASCII))
                    putInt(36 + dataBytes)
                    put("WAVE".toByteArray(Charsets.US_ASCII))
                    put("fmt ".toByteArray(Charsets.US_ASCII))
                    putInt(16)
                    putShort(1)
                    putShort(1)
                    putInt(meta.sampleRate)
                    putInt(meta.sampleRate * 2)
                    putShort(2)
                    putShort(16)
                    put("data".toByteArray(Charsets.US_ASCII))
                    putInt(dataBytes)
                }.array()
                outRaf.write(header)
            }
            return true
        } finally {
            denoiser.release()
        }
    }
}
