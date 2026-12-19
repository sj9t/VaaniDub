package com.vaanidub.app

import com.vaanidub.app.ai.audio.AudioDspUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.PI
import kotlin.math.sin

class AudioDspUtilsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `wav write and slice round trip preserves duration and signal`() {
        val sr = 16000
        val totalSamples = sr * 3 // 3 seconds
        val samples = FloatArray(totalSamples) { i ->
            if (i in sr until (2 * sr)) {
                (0.5 * sin(2.0 * PI * 440.0 * i / sr)).toFloat()
            } else {
                0f
            }
        }
        val wavFile = tempFolder.newFile("test_speech.wav")
        AudioDspUtils.writeFloatWav16Bit(wavFile, samples, sr)

        val meta = AudioDspUtils.readWavMetadata(wavFile)
        assertEquals(16000, meta.sampleRate)
        assertEquals(3000L, meta.durationMs)

        val windows = AudioDspUtils.detectSpeechWindowsEnergyFallback(wavFile)
        assertTrue("Expected at least one detected speech window", windows.isNotEmpty())
        assertTrue(windows.first().startMs <= 1100L)
        assertTrue(windows.first().endMs >= 1900L)
    }

    @Test
    fun `duration speed matching clamps within natural bounds`() {
        // Very long Hindi line -> clamped to 1.38x max
        assertEquals(
            1.38f,
            AudioDspUtils.computeSyncedSpeedRatio(
                synthesizedDurationMs = 5000L,
                targetSlotDurationMs = 2000L,
                baseSpeed = 1.0f,
                autoMatchDuration = true
            ),
            0.001f
        )

        // Very short Hindi line -> clamped to 0.82x min
        assertEquals(
            0.82f,
            AudioDspUtils.computeSyncedSpeedRatio(
                synthesizedDurationMs = 1000L,
                targetSlotDurationMs = 5000L,
                baseSpeed = 1.0f,
                autoMatchDuration = true
            ),
            0.001f
        )
    }

    @Test
    fun `speech subtraction suppresses vocal component cleanly`() {
        val mix = floatArrayOf(0.8f, -0.6f, 0.3f)
        val speech = floatArrayOf(0.5f, -0.4f, 0.0f)
        val residual = AudioDspUtils.subtractSpeechFromMix(mix, speech, subtractionGain = 1.0f)
        assertEquals(0.3f, residual[0], 0.01f)
        assertEquals(-0.2f, residual[1], 0.01f)
        assertEquals(0.3f, residual[2], 0.01f)
    }
}
