package com.vaanidub.app.ai.translation

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import com.vaanidub.app.ai.tokenizer.SentencePieceUnigramTokenizer
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.LongBuffer

/**
 * Offline English -> Hindi translation engine powered by `Xenova/opus-mt-en-hi`
 * quantized ONNX encoder/decoder models via ONNX Runtime.
 */
class OpusMtTranslator(
    modelDir: File,
    @Suppress("UNUSED_PARAMETER") useNnapi: Boolean,
    lowRamMode: Boolean
) : Closeable {

    private val tokenizer: SentencePieceUnigramTokenizer
    private val encoderSession: OrtSession
    private val decoderSession: OrtSession
    val nnapiActive: Boolean = false

    init {
        val spmFile = File(modelDir, "source.spm")
        val vocabFile = File(modelDir, "vocab.json")
        val configFile = File(modelDir, "config.json")
        val encFile = File(modelDir, "encoder_model_quantized.onnx")
        val decFile = File(modelDir, "decoder_model_quantized.onnx")

        require(spmFile.exists() && vocabFile.exists() && encFile.exists() && decFile.exists()) {
            "Missing OPUS-MT en->hi ONNX model files in ${modelDir.absolutePath}"
        }

        tokenizer = SentencePieceUnigramTokenizer(spmFile, vocabFile, configFile)
        // Dynamic-shape INT8 quantized seq2seq transformers run deterministically and fast on CPU/XNNPACK;
        // device NNAPI drivers frequently fail or yield NaN hidden states on variable seqLen.
        val (enc, _) = OnnxSessionFactory.createSession(encFile, useNnapi = false, lowRamMode = lowRamMode)
        val (dec, _) = OnnxSessionFactory.createSession(decFile, useNnapi = false, lowRamMode = lowRamMode)
        encoderSession = enc
        decoderSession = dec
    }

    @Synchronized
    fun translateToNaturalHindi(
        englishText: String,
        numBeams: Int = 2,
        maxNewTokens: Int = 140,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): String {
        val trimmed = englishText.trim()
        if (trimmed.isEmpty()) return ""

        val sentences = splitLongEnglishText(trimmed)
        val translatedParts = ArrayList<String>(sentences.size)

        for ((idx, sentence) in sentences.withIndex()) {
            if (isCancelled()) break
            val hasSpeakable = sentence.any { it.isLetterOrDigit() }
            var rawHindi = translateSingleClause(
                clause = sentence,
                numBeams = numBeams,
                maxNewTokens = maxNewTokens,
                repetitionPenalty = 1.15f,
                isCancelled = isCancelled,
                onProgress = { sub ->
                    onProgress(((idx + sub) / sentences.size.coerceAtLeast(1)).coerceIn(0f, 1f))
                }
            )
            var polished = HindiConversationalPostProcessor.refine(rawHindi, sentence)
            if (hasSpeakable && polished.isBlank() && !isCancelled() && numBeams > 1) {
                rawHindi = translateSingleClause(
                    clause = sentence,
                    numBeams = 1,
                    maxNewTokens = maxNewTokens,
                    repetitionPenalty = 1.0f,
                    isCancelled = isCancelled,
                    onProgress = {}
                )
                polished = HindiConversationalPostProcessor.refine(rawHindi, sentence)
            }
            if (hasSpeakable && polished.isBlank() && !isCancelled()) {
                throw IOException("OPUS-MT produced empty Hindi output for: \"${sentence.take(48)}\"")
            }
            if (polished.isNotBlank()) {
                translatedParts.add(polished)
            }
        }
        onProgress(1f)
        return translatedParts.joinToString(" ").trim()
    }

    private fun translateSingleClause(
        clause: String,
        numBeams: Int,
        maxNewTokens: Int,
        repetitionPenalty: Float,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit
    ): String {
        val inputIds = tokenizer.encode(clause)
        val env = OnnxSessionFactory.env
        val seqLen = inputIds.size.toLong()
        val idsLong = LongArray(inputIds.size) { inputIds[it].toLong() }
        val maskLong = LongArray(inputIds.size) { 1L }

        val encIdsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(idsLong), longArrayOf(1, seqLen))
        val encMaskTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(maskLong), longArrayOf(1, seqLen))

        var encResult: OrtSession.Result? = null
        try {
            val encInputs = mapOf(
                "input_ids" to encIdsTensor,
                "attention_mask" to encMaskTensor
            )
            encResult = encoderSession.run(encInputs)
            val encoderHiddenTensor = encResult[0] as OnnxTensor
            val estMax = (inputIds.size * 2 + 16).coerceIn(24, maxNewTokens)

            val beamResult = BeamSearchHelper.runBeamSearch(
                initialPrefix = intArrayOf(tokenizer.decoderStartTokenId),
                eosTokenId = tokenizer.eosTokenId,
                padTokenId = tokenizer.padTokenId,
                badTokenIds = intArrayOf(tokenizer.padTokenId, tokenizer.unkTokenId),
                maxNewTokens = estMax,
                numBeams = numBeams,
                lengthPenalty = 1.0f,
                repetitionPenalty = repetitionPenalty,
                isCancelled = isCancelled,
                onStepProgress = { step, total ->
                    onProgress((step.toFloat() / total.toFloat()).coerceIn(0f, 0.98f))
                },
                nextLogits = { decTokens ->
                    val decLong = LongArray(decTokens.size) { decTokens[it].toLong() }
                    val decTensor = OnnxTensor.createTensor(
                        env,
                        LongBuffer.wrap(decLong),
                        longArrayOf(1, decLong.size.toLong())
                    )
                    try {
                        decoderSession.run(
                            mapOf(
                                "input_ids" to decTensor,
                                "encoder_hidden_states" to encoderHiddenTensor,
                                "encoder_attention_mask" to encMaskTensor
                            ),
                            setOf("logits")
                        ).use { decOut ->
                            @Suppress("UNCHECKED_CAST")
                            val logits3d = decOut[0].value as Array<Array<FloatArray>>
                            logits3d[0][decTokens.size - 1]
                        }
                    } finally {
                        decTensor.close()
                    }
                }
            )
            return tokenizer.decode(beamResult.primaryTokens)
        } finally {
            encResult?.close()
            encIdsTensor.close()
            encMaskTensor.close()
        }
    }

    private fun splitLongEnglishText(text: String): List<String> {
        if (text.length <= 160) return listOf(text)
        val raw = text.split(SENTENCE_BOUNDARY_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (raw.isEmpty()) return listOf(text)

        val chunks = ArrayList<String>()
        val current = StringBuilder()
        for (part in raw) {
            if (current.isNotEmpty() && current.length + part.length + 1 > 160) {
                chunks.add(current.toString().trim())
                current.clear()
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(part)
        }
        if (current.isNotEmpty()) chunks.add(current.toString().trim())
        return chunks
    }

    override fun close() {
        runCatching { encoderSession.close() }
        runCatching { decoderSession.close() }
    }

    companion object {
        private val SENTENCE_BOUNDARY_REGEX = Regex("(?<=[.!?])\\s+")
    }
}
