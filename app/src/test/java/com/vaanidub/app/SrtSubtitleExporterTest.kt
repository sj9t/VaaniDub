package com.vaanidub.app

import com.vaanidub.app.domain.model.DialogueSegment
import com.vaanidub.app.media.SrtSubtitleExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SrtSubtitleExporterTest {

    @Test
    fun `formats srt timestamps with zero padding`() {
        assertEquals("00:00:00,000", SrtSubtitleExporter.formatTimestamp(0L))
        assertEquals("00:01:05,250", SrtSubtitleExporter.formatTimestamp(65_250L))
        assertEquals("01:02:03,009", SrtSubtitleExporter.formatTimestamp(3_723_009L))
    }

    @Test
    fun `exports hindi and bilingual srt sorted by start time`() {
        val segs = listOf(
            DialogueSegment(
                id = 2,
                projectId = "p1",
                segmentIndex = 1,
                startMs = 4000L,
                endMs = 6200L,
                speakerId = 1,
                englishText = "How are you?",
                hindiText = "आप कैसे हैं?",
                assignedVoiceId = "piper-hi-priyamvada-int8"
            ),
            DialogueSegment(
                id = 1,
                projectId = "p1",
                segmentIndex = 0,
                startMs = 500L,
                endMs = 2500L,
                speakerId = 0,
                englishText = "Hello friends.",
                hindiText = "नमस्ते दोस्तों।",
                assignedVoiceId = "piper-hi-rohan-int8"
            )
        )

        val hindiSrt = SrtSubtitleExporter.formatHindiSrt(segs)
        assertTrue(hindiSrt.startsWith("1\n00:00:00,500 --> 00:00:02,500\nनमस्ते दोस्तों।"))
        assertTrue(hindiSrt.contains("2\n00:00:04,000 --> 00:00:06,200\nआप कैसे हैं?"))

        val bilingualSrt = SrtSubtitleExporter.formatBilingualSrt(segs)
        assertTrue(bilingualSrt.contains("नमस्ते दोस्तों।\nHello friends."))
    }
}
