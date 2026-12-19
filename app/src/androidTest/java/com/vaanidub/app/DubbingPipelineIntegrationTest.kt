package com.vaanidub.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vaanidub.app.ai.audio.AudioDspUtils
import com.vaanidub.app.domain.model.BackgroundPreservationMode
import com.vaanidub.app.media.FfmpegMediaProcessor
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DubbingPipelineIntegrationTest {

    @Test
    fun audioExtractionAndSidechainFilterBuildCorrectlyOnDevice() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val tmpWav = File(ctx.cacheDir, "integration_sine.wav")
        val sr = 16000
        val samples = FloatArray(sr) { i -> (0.25f * kotlin.math.sin(2.0 * Math.PI * 220.0 * i / sr).toFloat()) }
        AudioDspUtils.writeFloatWav16Bit(tmpWav, samples, sr)

        val meta = AudioDspUtils.readWavMetadata(tmpWav)
        assertTrue(meta.durationMs in 900L..1100L)

        val mixFilter = FfmpegMediaProcessor.buildSidechainMixFilter(
            voiceInputIndex = 1,
            bgInputIndex = 2,
            bgMode = BackgroundPreservationMode.ADAPTIVE_DUCKING,
            voiceVolume = 1.0f,
            bgVolume = 0.4f
        )
        assertTrue(mixFilter.contains("sidechaincompress"))
        assertTrue(mixFilter.contains("aresample=44100"))
        tmpWav.delete()
    }
}
