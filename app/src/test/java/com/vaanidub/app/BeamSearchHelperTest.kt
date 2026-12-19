package com.vaanidub.app

import com.vaanidub.app.ai.translation.BeamSearchHelper
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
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
}
