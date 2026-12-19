package com.vaanidub.app

import com.vaanidub.app.ai.tokenizer.SentencePieceUnigramTokenizer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class SentencePieceUnigramTokenizerTest {

    @Test
    fun `viterbi chooses higher probability unigram pieces over char split`() {
        val scores = mapOf(
            "\u2581hello" to -1.2f,
            "\u2581world" to -1.3f,
            "\u2581h" to -5.0f,
            "e" to -4.0f,
            "l" to -4.0f,
            "o" to -4.0f
        )
        val vocab = mapOf(
            "</s>" to 0,
            "<unk>" to 1,
            "\u2581hello" to 10,
            "\u2581world" to 11
        )

        val encoded = SentencePieceUnigramTokenizer.encodeFromPieceScores(
            text = "  hello   world ",
            scores = scores,
            vocab = vocab,
            eosId = 0,
            unkId = 1
        )
        assertArrayEquals(intArrayOf(10, 11, 0), encoded)
    }

    @Test
    fun `unknown characters map to unk id and always end with eos`() {
        val scores = mapOf("\u2581hi" to -1.0f)
        val vocab = mapOf("</s>" to 0, "<unk>" to 1, "\u2581hi" to 5)

        val encoded = SentencePieceUnigramTokenizer.encodeFromPieceScores(
            text = "hi z",
            scores = scores,
            vocab = vocab
        )
        assertEquals(0, encoded.last())
        assertEquals(5, encoded.first())
    }
}
