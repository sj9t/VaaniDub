package com.vaanidub.app

import com.vaanidub.app.domain.model.BackgroundPreservationMode
import com.vaanidub.app.media.FfmpegMediaProcessor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class FfmpegFilterTest {

    @Test
    fun `sidechain filter always uses US dot decimals regardless of JVM locale`() {
        val prev = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            val filter = FfmpegMediaProcessor.buildSidechainMixFilter(
                voiceInputIndex = 1,
                bgInputIndex = 2,
                bgMode = BackgroundPreservationMode.ADAPTIVE_DUCKING,
                voiceVolume = 1.25f,
                bgVolume = 0.35f
            )
            assertTrue(filter.contains("volume=1.250"))
            assertTrue(filter.contains("volume=0.350"))
            assertFalse(filter.contains("1,250"))
            assertTrue(filter.contains("sidechaincompress"))
            assertTrue(filter.contains("channel_layouts=stereo"))
        } finally {
            Locale.setDefault(prev)
        }
    }
}
