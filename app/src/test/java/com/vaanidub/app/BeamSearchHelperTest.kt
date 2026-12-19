package com.vaanidub.app

import com.vaanidub.app.ai.pipeline.DubbingPipelineOrchestrator
import com.vaanidub.app.ai.translation.BeamSearchHelper
import com.vaanidub.app.domain.model.DialogueSegment
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BeamSearchHelperTest {

    @Test
    fun `beam search emits expected sequence and stops on eos`() {
        // Vocab: 0 = EOS, 1 = UNK, 2 = Namaste, 3 = Dosto, 4 = Pad
        val result = BeamSearchHelper.runBeamSearch(
            initialPrefix = intArrayOf(4),
            eosTokenId = 0,
            padTokenId = 4,
            badTokenIds = intArrayOf(1, 4),
            maxNewTokens = 6,
            numBeams = 2,
            isCancelled = { false },
            onStepProgress = { _, _ -> },
            nextLogits = { tokens ->
                val logits = FloatArray(5) { -10f }
                when (tokens.size) {
                    1 -> logits[2] = 5f
                    2 -> logits[3] = 5f
                    else -> logits[0] = 5f
                }
                logits
            }
        )

        assertArrayEquals(intArrayOf(2, 3, 0), result.primaryTokens)
    }

    @Test
    fun `beam search masks pad and bad tokens`() {
        val result = BeamSearchHelper.runBeamSearch(
            initialPrefix = intArrayOf(4),
            eosTokenId = 0,
            padTokenId = 4,
            badTokenIds = intArrayOf(1),
            maxNewTokens = 3,
            numBeams = 1,
            isCancelled = { false },
            onStepProgress = { _, _ -> },
            nextLogits = {
                // Make pad (4) and bad (1) highest raw logits; helper must mask them
                floatArrayOf(-1f, 100f, 3f, 2f, 99f)
            }
        )

        assertFalse(result.primaryTokens.contains(1))
        assertFalse(result.primaryTokens.contains(4))
    }

    @Test
    fun `beam search ignores partial NaN logits cleanly`() {
        val result = BeamSearchHelper.runBeamSearch(
            initialPrefix = intArrayOf(4),
            eosTokenId = 0,
            padTokenId = 4,
            badTokenIds = intArrayOf(1, 4),
            maxNewTokens = 3,
            numBeams = 2,
            isCancelled = { false },
            onStepProgress = { _, _ -> },
            nextLogits = { tokens ->
                if (tokens.size == 1) {
                    floatArrayOf(0f, Float.NaN, 4f, Float.POSITIVE_INFINITY, 0f)
                } else {
                    floatArrayOf(5f, -1f, -2f, -3f, -4f)
                }
            }
        )

        assertArrayEquals(intArrayOf(2, 0), result.primaryTokens)
    }

    @Test
    fun `beam search fails loudly when all logits are NaN`() {
        assertThrows(IllegalStateException::class.java) {
            BeamSearchHelper.runBeamSearch(
                initialPrefix = intArrayOf(4),
                eosTokenId = 0,
                padTokenId = 4,
                badTokenIds = intArrayOf(1, 4),
                maxNewTokens = 3,
                numBeams = 1,
                isCancelled = { false },
                onStepProgress = { _, _ -> },
                nextLogits = { FloatArray(5) { Float.NaN } }
            )
        }
    }

    @Test
    fun `translation filter retries segments marked translated with blank hindi`() {
        val segments = listOf(
            DialogueSegment(
                projectId = "p1", segmentIndex = 0, startMs = 0L, endMs = 1000L,
                speakerId = 0, englishText = "Hello world", hindiText = "",
                assignedVoiceId = "piper-hi-rohan-int8", isTranslated = true
            ),
            DialogueSegment(
                projectId = "p1", segmentIndex = 1, startMs = 1000L, endMs = 2000L,
                speakerId = 0, englishText = "How are you", hindiText = "आप कैसे हैं",
                assignedVoiceId = "piper-hi-rohan-int8", isTranslated = true
            ),
            DialogueSegment(
                projectId = "p1", segmentIndex = 2, startMs = 2000L, endMs = 3000L,
                speakerId = 0, englishText = "   ", hindiText = "",
                assignedVoiceId = "piper-hi-rohan-int8", isTranslated = false
            )
        )
        val pending = DubbingPipelineOrchestrator.segmentsRequiringTranslation(segments)
        assertEquals(1, pending.size)
        assertEquals(0, pending.first().segmentIndex)
        assertTrue(pending.first().hindiText.isBlank())
    }
}
