package com.vaanidub.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vaanidub.app.ai.audio.AudioDspUtils
import com.vaanidub.app.domain.model.BackgroundPreservationMode
import com.vaanidub.app.domain.model.DialogueSegment
import com.vaanidub.app.media.FfmpegMediaProcessor
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DubbingPipelineIntegrationTest {

    @Test
    fun audioExtractionAndDuckingFilterBuildCorrectlyOnDevice() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val tmpWav = File(ctx.cacheDir, "integration_sine.wav")
        val sr = 16000
        val samples = FloatArray(sr) { i -> (0.25f * kotlin.math.sin(2.0 * Math.PI * 220.0 * i / sr).toFloat()) }
        AudioDspUtils.writeFloatWav16Bit(tmpWav, samples, sr)

        val meta = AudioDspUtils.readWavMetadata(tmpWav)
        assertTrue(meta.durationMs in 900L..1100L)

        val duckFilter = FfmpegMediaProcessor.buildDuckingFilterChain(
            segments = listOf(
                DialogueSegment(
                    projectId = "p",
                    segmentIndex = 0,
                    startMs = 100L,
                    endMs = 800L,
                    speakerId = 0,
                    englishText = "Test",
                    hindiText = "परीक्षण",
                    assignedVoiceId = "piper-hi-rohan-int8"
                )
            ),
            bgMode = BackgroundPreservationMode.ADAPTIVE_DUCKING,
            bgVolume = 0.4f
        )
        assertTrue(duckFilter.contains("between(t,"))
        tmpWav.delete()
    }
}
