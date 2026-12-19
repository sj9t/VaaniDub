package com.vaanidub.app.ai.translation

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

/**
 * Seq2seq beam search decoder with length normalization, repetition guard,
 * and 3-gram blocking for MarianMT ONNX models.
 */
object BeamSearchHelper {

    data class BeamResult(
        val primaryTokens: IntArray,
        val alternativeTokens: List<IntArray>
    )

    private data class Hypothesis(
        val tokens: IntArray,
        val score: Float,
        val finished: Boolean
    )

    fun runBeamSearch(
        initialPrefix: IntArray,
        eosTokenId: Int,
        padTokenId: Int,
        badTokenIds: IntArray,
        maxNewTokens: Int,
        numBeams: Int,
        lengthPenalty: Float = 1.0f,
        repetitionPenalty: Float = 1.15f,
        isCancelled: () -> Boolean,
        onStepProgress: (Int, Int) -> Unit,
        nextLogits: (IntArray) -> FloatArray
    ): BeamResult {
        var beams = listOf(Hypothesis(initialPrefix, 0f, false))
        val completed = ArrayList<Hypothesis>()
        val prefixLen = initialPrefix.size

        for (step in 0 until maxNewTokens) {
            if (isCancelled()) break
            onStepProgress(step + 1, maxNewTokens)

            val candidates = ArrayList<Hypothesis>(numBeams * numBeams)
            var activeCount = 0

            for (beam in beams) {
                if (beam.finished) {
                    candidates.add(beam)
                    continue
                }
                activeCount++
                val rawLogits = nextLogits(beam.tokens).clone()
                sanitizeLogitsInPlace(rawLogits)

                if (padTokenId in rawLogits.indices) rawLogits[padTokenId] = Float.NEGATIVE_INFINITY
                for (bad in badTokenIds) {
                    if (bad in rawLogits.indices) rawLogits[bad] = Float.NEGATIVE_INFINITY
                }
                applyRepetitionPenalty(rawLogits, beam.tokens, prefixLen, repetitionPenalty)
                blockRepeatedTrigrams(rawLogits, beam.tokens, prefixLen)

                if (step == 0 && eosTokenId in rawLogits.indices) {
                    rawLogits[eosTokenId] = Float.NEGATIVE_INFINITY
                }

                val logProbs = logSoftmaxInPlace(rawLogits)
                val topIndices = topKIndices(logProbs, numBeams * 2)

                for (tokId in topIndices) {
                    val newScore = beam.score + logProbs[tokId]
                    val newTokens = beam.tokens + tokId
                    val isDone = tokId == eosTokenId
                    val hyp = Hypothesis(newTokens, newScore, isDone)
                    if (isDone) {
                        completed.add(hyp)
                    } else {
                        candidates.add(hyp)
                    }
                }
            }

            if (activeCount == 0 || candidates.isEmpty()) break

            beams = candidates
                .sortedByDescending { normalizedScore(it, prefixLen, lengthPenalty) }
                .take(numBeams)

            if (completed.size >= numBeams &&
                normalizedScore(completed.minBy { normalizedScore(it, prefixLen, lengthPenalty) }, prefixLen, lengthPenalty) >=
                normalizedScore(beams.first(), prefixLen, lengthPenalty)
            ) {
                break
            }
        }

        val allFinal = (completed + beams)
            .sortedByDescending { normalizedScore(it, prefixLen, lengthPenalty) }
            .map { it.tokens.copyOfRange(prefixLen, it.tokens.size) }

        val primary = allFinal.firstOrNull() ?: IntArray(0)
        val alts = allFinal.drop(1).distinctBy { it.contentToString() }.take(3)
        return BeamResult(primary, alts)
    }

    private fun normalizedScore(h: Hypothesis, prefixLen: Int, alpha: Float): Float {
        val genLen = (h.tokens.size - prefixLen).coerceAtLeast(1)
        val penalty = ((5f + genLen) / 6f).pow(alpha)
        return h.score / penalty
    }

    private fun applyRepetitionPenalty(
        logits: FloatArray,
        tokens: IntArray,
        prefixLen: Int,
        penalty: Float
    ) {
        if (penalty <= 1.0f) return
        for (i in prefixLen until tokens.size) {
            val id = tokens[i]
            if (id in logits.indices) {
                logits[id] = if (logits[id] < 0f) logits[id] * penalty else logits[id] / penalty
            }
        }
    }

    private fun blockRepeatedTrigrams(logits: FloatArray, tokens: IntArray, prefixLen: Int) {
        val len = tokens.size
        if (len - prefixLen < 3) return
        val prev1 = tokens[len - 2]
        val prev2 = tokens[len - 1]
        for (i in prefixLen until len - 2) {
            if (tokens[i] == prev1 && tokens[i + 1] == prev2) {
                val blocked = tokens[i + 2]
                if (blocked in logits.indices) {
                    logits[blocked] = Float.NEGATIVE_INFINITY
                }
            }
        }
    }

    private fun sanitizeLogitsInPlace(logits: FloatArray) {
        var finiteCount = 0
        for (i in logits.indices) {
            val v = logits[i]
            if (v.isFinite()) {
                finiteCount++
            } else {
                logits[i] = Float.NEGATIVE_INFINITY
            }
        }
        if (finiteCount == 0) {
            throw IllegalStateException("Decoder returned all non-finite logits (model weights or ONNX session invalid)")
        }
    }

    private fun logSoftmaxInPlace(logits: FloatArray): FloatArray {
        var maxVal = Float.NEGATIVE_INFINITY
        for (v in logits) {
            if (v.isFinite() && v > maxVal) maxVal = v
        }
        if (maxVal == Float.NEGATIVE_INFINITY) return logits
        var sumExp = 0.0
        for (v in logits) {
            if (!v.isFinite()) continue
            val diff = (v - maxVal).toDouble()
            if (diff > -50.0) sumExp += exp(diff)
        }
        val logZ = (maxVal + ln(sumExp.coerceAtLeast(1e-12))).toFloat()
        for (i in logits.indices) {
            val v = logits[i]
            logits[i] = if (v.isFinite()) (v - logZ) else Float.NEGATIVE_INFINITY
        }
        return logits
    }

    private fun topKIndices(values: FloatArray, k: Int): IntArray {
        val safeK = k.coerceIn(1, values.size)
        val bestIdx = IntArray(safeK) { -1 }
        val bestVal = FloatArray(safeK) { Float.NEGATIVE_INFINITY }

        for (i in values.indices) {
            val v = values[i]
            if (!v.isFinite() || v <= bestVal[safeK - 1]) continue
            var pos = safeK - 1
            while (pos > 0 && v > bestVal[pos - 1]) {
                bestVal[pos] = bestVal[pos - 1]
                bestIdx[pos] = bestIdx[pos - 1]
                pos--
            }
            bestVal[pos] = v
            bestIdx[pos] = i
        }
        return bestIdx.filter { it >= 0 }.toIntArray()
    }
}
