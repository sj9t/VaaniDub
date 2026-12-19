package com.vaanidub.app

import com.vaanidub.app.ai.translation.HindiConversationalPostProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HindiConversationalPostProcessorTest {

    @Test
    fun `normalizes formal phrases and danda punctuation`() {
        val input = "  परंतु यह अत्यंत अच्छा है . "
        val refined = HindiConversationalPostProcessor.refine(input, "However this is very good.")
        assertTrue(refined.contains("लेकिन"))
        assertTrue(refined.contains("बहुत"))
        assertTrue(refined.endsWith("।"))
    }

    @Test
    fun `preserves trailing question mark when english asked a question`() {
        val refined = HindiConversationalPostProcessor.refine("क्या आप आ रहे हैं", "Are you coming?")
        assertEquals("क्या आप आ रहे हैं?", refined)
    }

    @Test
    fun `piper preparation converts danda to ascii period`() {
        val ttsText = HindiConversationalPostProcessor.prepareForPiperTts("नमस्ते। कैसे हैं आप?")
        assertEquals("नमस्ते. कैसे हैं आप?", ttsText)
    }
}
