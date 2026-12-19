package com.vaanidub.app

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.vaanidub.app.ai.tokenizer.SentencePieceUnigramTokenizer
import com.vaanidub.app.ai.translation.HindiConversationalPostProcessor
import com.vaanidub.app.ai.translation.OpusMtCoreEngine
import com.vaanidub.app.ai.translation.TranslationValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OpusMtRealModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `translation validator catches empty, invalid unicode, special tokens, and untranslated english`() {
        assertFalse(TranslationValidator.validate("Hello world today", "").isValid)
        assertFalse(TranslationValidator.validate("Hello world today", "   ").isValid)
        assertFalse(TranslationValidator.validate("Hello world today", "<pad> </s>").isValid)
        assertFalse(TranslationValidator.validate("Hello world today", "नमस्ते \uFFFD").isValid)
        assertFalse(TranslationValidator.validate("Hello world today", "Hello world today").isValid)
        assertFalse(TranslationValidator.validate("How are you doing today", "...").isValid)

        assertTrue(TranslationValidator.validate("", "").isValid)
        assertTrue(TranslationValidator.validate("Hello, how are you?", "नमस्ते, आप कैसे हैं?").isValid)
        assertTrue(TranslationValidator.validate("2025", "2025").isValid)
    }

    @Test
    fun `long unpunctuated english text splits cleanly at word boundaries`() {
        val longRunOn = List(45) { "knowledge" }.joinToString(" ")
        val chunks = OpusMtCoreEngine.splitLongEnglishText(longRunOn, maxChunkChars = 120)
        assertTrue(chunks.size >= 3)
        assertTrue(chunks.all { it.length <= 120 })
        assertEquals(longRunOn, chunks.joinToString(" "))
    }

    @Test
    fun `tokenizer throws informative error on corrupt or missing files`() {
        val dir = tempFolder.newFolder("corrupt_tok")
        val spm = File(dir, "source.spm").apply { writeBytes(ByteArray(0)) }
        val vocab = File(dir, "vocab.json").apply { writeText("{}") }
        val cfg = File(dir, "config.json").apply { writeText("{}") }

        assertThrows(IllegalStateException::class.java) {
            SentencePieceUnigramTokenizer(spm, vocab, cfg)
        }
    }

    @Test
    fun `real opus-mt-en-hi onnx translates short sentences, paragraphs, punctuation, numbers and names into Devanagari Hindi`() {
        val modelPath = System.getenv("VAANIDUB_OPUS_MODEL_DIR")?.takeIf { it.isNotBlank() }
        val requireReal = System.getProperty("vaanidub.requireRealModel") == "true"
        if (requireReal) {
            assertTrue("VAANIDUB_OPUS_MODEL_DIR must point to real Xenova/opus-mt-en-hi model directory", !modelPath.isNullOrBlank())
        } else {
            assumeTrue("Skipping live ONNX test without VAANIDUB_OPUS_MODEL_DIR", !modelPath.isNullOrBlank())
        }

        val dir = File(modelPath!!)
        val encFile = File(dir, "encoder_model_quantized.onnx")
        val decFile = File(dir, "decoder_model_quantized.onnx")
        assertTrue("Missing encoder_model_quantized.onnx", encFile.exists() && encFile.length() > 1_000_000L)
        assertTrue("Missing decoder_model_quantized.onnx", decFile.exists() && decFile.length() > 1_000_000L)

        val env = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        val enc = env.createSession(encFile.absolutePath, opts)
        val dec = env.createSession(decFile.absolutePath, opts)

        OpusMtCoreEngine(dir, env, enc, dec).use { engine ->
            // 1. Short greeting
            val shortHi = engine.translateToNaturalHindi("Hello, how are you today?", numBeams = 2)
            println("REAL OPUS-MT [short]: $shortHi")
            assertTrue("Expected Devanagari Hindi, got: $shortHi", TranslationValidator.containsDevanagari(shortHi))
            assertTrue(TranslationValidator.validate("Hello, how are you today?", shortHi).isValid)

            // 2. Spoken philosophical / Krishnamurti-style dialogue + punctuation
            val spoken = "Wait, is the mind ever quiet when you are trying to force it?"
            val spokenHi = engine.translateToNaturalHindi(spoken, numBeams = 2)
            println("REAL OPUS-MT [spoken]: $spokenHi")
            assertTrue(TranslationValidator.containsDevanagari(spokenHi))
            assertTrue(spokenHi.endsWith("?"))

            // 3. Long paragraph (multi-chunk)
            val para = "Good morning everyone. Today we will talk about how offline artificial intelligence works directly on your mobile phone without needing an internet connection at all."
            val paraHi = engine.translateToNaturalHindi(para, numBeams = 1)
            println("REAL OPUS-MT [paragraph]: $paraHi")
            assertTrue(TranslationValidator.containsDevanagari(paraHi))
            assertTrue(paraHi.length > 35)

            // 4. Numbers and names
            val numName = "In 2025, Rahul visited Delhi 3 times."
            val numNameHi = engine.translateToNaturalHindi(numName, numBeams = 2)
            println("REAL OPUS-MT [numbers/names]: $numNameHi")
            assertTrue(TranslationValidator.containsDevanagari(numNameHi))
            assertTrue("Expected number preservation in $numNameHi", numNameHi.contains("2025") || numNameHi.contains("3"))

            // 5. Empty/whitespace input
            assertEquals("", engine.translateToNaturalHindi("   "))

            // 6. Hindi post-processor check on real model output
            val ttsSafe = HindiConversationalPostProcessor.prepareForPiperTts(paraHi)
            assertFalse(ttsSafe.isBlank())
        }
    }
}
