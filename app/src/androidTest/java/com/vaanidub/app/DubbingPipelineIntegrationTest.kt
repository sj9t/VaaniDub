package com.vaanidub.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vaanidub.app.ai.audio.AudioDspUtils
import com.vaanidub.app.domain.model.BackgroundPreservationMode
import com.vaanidub.app.domain.model.DialogueSegment
import com.vaanidub.app.media.FfmpegMediaProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DubbingPipelineIntegrationTest {

    @Test
    fun audioTimelineAssemblyAndStereoMixingWorkOnDevice() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val ttsWav = File(ctx.cacheDir, "integration_tts.wav")
        val dlgWav = File(ctx.cacheDir, "integration_dlg.wav")
        val mixWav = File(ctx.cacheDir, "integration_mix.wav")
        val workDir = File(ctx.cacheDir, "integration_work").apply { mkdirs() }

        val sr = 22050
        val samples = FloatArray(sr) { i -> (0.4f * kotlin.math.sin(2.0 * Math.PI * 260.0 * i / sr).toFloat()) }
        AudioDspUtils.writeFloatWav16Bit(ttsWav, samples, sr)

        val segs = listOf(
            DialogueSegment(
                projectId = "p",
                segmentIndex = 0,
                startMs = 100L,
                endMs = 1100L,
                speakerId = 0,
                englishText = "Test",
                hindiText = "परीक्षण",
                assignedVoiceId = "piper-hi-rohan-int8",
                ttsAudioPath = ttsWav.absolutePath,
                ttsDurationMs = 1000L,
                isTranslated = true,
                isSynthesized = true
            )
        )

        FfmpegMediaProcessor.assembleDialogueTimelineWav(segs, 1500L, workDir, dlgWav)
        FfmpegMediaProcessor.mixDialogueAndBackgroundWav(
            dialogue44kMonoWav = dlgWav,
            backgroundWav = null,
            segments = segs,
            bgMode = BackgroundPreservationMode.OFF,
            voiceVolume = 1.0f,
            backgroundVolume = 0f,
            outputStereo44kWav = mixWav
        )

        val meta = AudioDspUtils.readWavMetadata(mixWav)
        assertEquals(44100, meta.sampleRate)
        assertEquals(2, meta.channels)
        assertTrue(meta.durationMs >= 1400L)

        ttsWav.delete()
        dlgWav.delete()
        mixWav.delete()
        workDir.deleteRecursively()
    }
}
