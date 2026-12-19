package com.vaanidub.app.ai.translation

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.vaanidub.app.ai.tokenizer.SentencePieceUnigramTokenizer
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.LongBuffer

/**
 * Core MarianMT ONNX EN->HI engine shared between Android production code and JVM real-model tests.
 */
class OpusMtCoreEngine(
    modelDir: File,
    private val env: OrtEnvironment,
    private val encoderSession: OrtSession,
    private val decoderSession: OrtSession
) : Closeable {

    val tokenizer: SentencePieceUnigramTokenizer

    init {
        val spmFile = File(modelDir, "source.spm")
        val vocabFile = File(modelDir, "vocab.json")
        val configFile = File(modelDir, "config.json")

        require(spmFile.exists() && spmFile.length() > 100L) {
            "Missing or empty OPUS-MT source.spm in ${modelDir.absolutePath}"
        }
        require(vocabFile.exists() && vocabFile.length() > 20L) {
            "Missing or empty OPUS-MT vocab.json in ${modelDir.absolutePath}"
        }
        tokenizer = SentencePieceUnigramTokenizer(spmFile, vocabFile, configFile)
    }

    @Synchronized
    fun translateToNaturalHindi(
        englishText: String,
        numBeams: Int = 2,
        maxNewTokens: Int = 180,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): String {
        val trimmed = englishText.trim()
        if (trimmed.isEmpty()) return ""

        val clauses = splitLongEnglishText(trimmed)
        val translatedParts = ArrayList<String>(clauses.size)

        for ((idx, clause) in clauses.withIndex()) {
            if (isCancelled()) break
            val hasSpeakable = clause.any { it.isLetterOrDigit() }

            var rawHindi = translateSingleClause(
                clause = clause,
                numBeams = numBeams,
                maxNewTokens = maxNewTokens,
                repetitionPenalty = 1.15f,
                isCancelled = isCancelled,
                onProgress = { sub ->
                    onProgress(((idx + sub) / clauses.size.coerceAtLeast(1)).coerceIn(0f, 1f))
                }
            )
            var polished = HindiConversationalPostProcessor.refine(rawHindi, clause)
            var validation = TranslationValidator.validate(clause, polished)

            // Chunk-level retry with greedy decoding and neutral repetition penalty if beam search faltered
            if (!validation.isValid && hasSpeakable && !isCancelled()) {
                rawHindi = translateSingleClause(
                    clause = clause,
                    numBeams = 1,
                    maxNewTokens = maxNewTokens,
                    repetitionPenalty = 1.0f,
                    isCancelled = isCancelled,
                    onProgress = {}
                )
                polished = HindiConversationalPostProcessor.refine(rawHindi, clause)
                validation = TranslationValidator.validate(clause, polished)
            }

            if (!validation.isValid && hasSpeakable && !isCancelled()) {
                throw IOException("OPUS-MT translation invalid for \"${clause.take(48)}\": ${validation.failureReason}")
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
            val estMax = (inputIds.size * 2 + 24).coerceIn(32, maxNewTokens)

            val beamResult = BeamSearchHelper.runBeamSearch(
                initialPrefix = intArrayOf(tokenizer.decoderStartTokenId),
                eosTokenId = tokenizer.eosTokenId,
                padTokenId = tokenizer.padTokenId,
                badTokenIds = intArrayOf(tokenizer.padTokenId, tokenizer.unkTokenId),
                maxNewTokens = estMax,
                numBeams = numBeams.coerceAtLeast(1),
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
                            LOGITS_ONLY_OUTPUT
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

    override fun close() {
        runCatching { encoderSession.close() }
        runCatching { decoderSession.close() }
    }

    companion object {
        private val SENTENCE_BOUNDARY_REGEX = Regex("(?<=[.!?])\\s+")
        private val CLAUSE_BOUNDARY_REGEX = Regex("(?<=[,;:])\\s+")
        private val LOGITS_ONLY_OUTPUT = setOf("logits")

        fun splitLongEnglishText(text: String, maxChunkChars: Int = 160): List<String> {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return emptyList()
            if (trimmed.length <= maxChunkChars) return listOf(trimmed)

            val raw = trimmed.split(SENTENCE_BOUNDARY_REGEX)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (raw.isEmpty()) return listOf(trimmed)

            val normalizedParts = ArrayList<String>(raw.size)
            for (part in raw) {
                if (part.length <= maxChunkChars) {
                    normalizedParts.add(part)
                } else {
                    splitOverlongClause(part, maxChunkChars, normalizedParts)
                }
            }

            val chunks = ArrayList<String>()
            val current = StringBuilder()
            for (part in normalizedParts) {
                if (current.isNotEmpty() && current.length + part.length + 1 > maxChunkChars) {
                    chunks.add(current.toString().trim())
                    current.clear()
                }
                if (current.isNotEmpty()) current.append(' ')
                current.append(part)
            }
            if (current.isNotEmpty()) chunks.add(current.toString().trim())
            return chunks
        }

        private fun splitOverlongClause(
            clause: String,
            maxChunkChars: Int,
            out: MutableList<String>
        ) {
            val subClauses = clause.split(CLAUSE_BOUNDARY_REGEX)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            for (sub in subClauses) {
                if (sub.length <= maxChunkChars) {
                    out.add(sub)
                } else {
                    val words = sub.split(Regex("\\s+")).filter { it.isNotEmpty() }
                    val buf = StringBuilder()
                    for (w in words) {
                        if (buf.isNotEmpty() && buf.length + w.length + 1 > maxChunkChars) {
                            out.add(buf.toString().trim())
                            buf.clear()
                        }
                        if (buf.isNotEmpty()) buf.append(' ')
                        buf.append(w)
                    }
                    if (buf.isNotEmpty()) out.add(buf.toString().trim())
                }
            }
        }
    }
}
