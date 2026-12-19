package com.vaanidub.app

import com.vaanidub.app.ai.audio.AudioDspUtils
import com.vaanidub.app.domain.model.BackgroundPreservationMode
import com.vaanidub.app.domain.model.DialogueSegment
import com.vaanidub.app.media.FfmpegMediaProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class FfmpegFilterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `timeline assembly and stereo ducked mixing preserve hindi voice and duck background`() {
        val ttsWav = tempFolder.newFile("tts_22k.wav")
        val sr22k = 22050
        val ttsSamples = FloatArray(sr22k) { i ->
            (0.6f * sin(2.0 * PI * 300.0 * i / sr22k)).toFloat()
        }
        AudioDspUtils.writeFloatWav16Bit(ttsWav, ttsSamples, sr22k)

        val bgWav = tempFolder.newFile("bg_16k.wav")
        val sr16k = 16000
        val bgSamples = FloatArray(sr16k * 2) { i ->
            (0.4f * sin(2.0 * PI * 120.0 * i / sr16k)).toFloat()
        }
        AudioDspUtils.writeFloatWav16Bit(bgWav, bgSamples, sr16k)

        val segments = listOf(
            DialogueSegment(
                id = 1,
                projectId = "p1",
                segmentIndex = 0,
                startMs = 200L,
                endMs = 1200L,
                speakerId = 0,
                englishText = "Hello friends",
                hindiText = "नमस्ते दोस्तों",
                assignedVoiceId = "piper-hi-rohan-int8",
                ttsAudioPath = ttsWav.absolutePath,
                ttsDurationMs = 1000L,
                isTranslated = true,
                isSynthesized = true
            )
        )

        val dialogueOut = tempFolder.newFile("dialogue_44k.wav")
        FfmpegMediaProcessor.assembleDialogueTimelineWav(
            segments = segments,
            totalDurationMs = 2000L,
            workDir = tempFolder.newFolder("work"),
            outputTimelineWav = dialogueOut
        )

        val dlgMeta = AudioDspUtils.readWavMetadata(dialogueOut)
        assertEquals(44100, dlgMeta.sampleRate)
        assertEquals(1, dlgMeta.channels)
        val activeSlice = AudioDspUtils.readWavSliceByFrameRange(dlgMeta.let { dialogueOut }, dlgMeta, 22050L, 44100L)
        val peakHindi = activeSlice.maxOfOrNull { abs(it) } ?: 0f
        assertTrue("Hindi voice slice should be loud, got $peakHindi", peakHindi > 0.35f)

        val finalStereo = tempFolder.newFile("final_stereo.wav")
        FfmpegMediaProcessor.mixDialogueAndBackgroundWav(
            dialogue44kMonoWav = dialogueOut,
            backgroundWav = bgWav,
            segments = segments,
            bgMode = BackgroundPreservationMode.ADAPTIVE_DUCKING,
            voiceVolume = 1.1f,
            backgroundVolume = 0.3f,
            outputStereo44kWav = finalStereo
        )

        val finalMeta = AudioDspUtils.readWavMetadata(finalStereo)
        assertEquals(44100, finalMeta.sampleRate)
        assertEquals(2, finalMeta.channels)
        val stereoSamples = AudioDspUtils.readWavSliceStereoByFrameRange(finalStereo, finalMeta, 22050L, 44100L)
        val finalPeak = stereoSamples.maxOfOrNull { abs(it) } ?: 0f
        assertTrue("Final mixed stereo track should contain strong Hindi audio, got $finalPeak", finalPeak > 0.4f)
    }
}
