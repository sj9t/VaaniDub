package com.vaanidub.app.ai.tokenizer

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer

/**
 * Pure-Kotlin SentencePiece Unigram Viterbi tokenizer + MarianMT vocab.json mapper.
 * Parses `source.spm` (ModelProto binary protobuf) without native C++ SentencePiece dependencies.
 */
class SentencePieceUnigramTokenizer(
    spmFile: File,
    vocabFile: File,
    configFile: File? = null
) {
    private data class PieceScore(val piece: String, val score: Float, val type: Int)

    private val vocab: Map<String, Int>
    private val idToPiece: Array<String?>
    private val pieceToScore: HashMap<String, Float>
    private val maxPieceLength: Int
    private var addDummyPrefix: Boolean = true
    private var removeExtraWhitespaces: Boolean = true

    val eosTokenId: Int
    val unkTokenId: Int
    val padTokenId: Int
    val decoderStartTokenId: Int

    init {
        val vocabJson = Json.parseToJsonElement(vocabFile.readText()).jsonObject
        val mutableVocab = HashMap<String, Int>(vocabJson.size)
        var maxId = 0
        for ((k, v) in vocabJson) {
            val id = v.jsonPrimitive.content.toIntOrNull() ?: continue
            mutableVocab[k] = id
            if (id > maxId) maxId = id
        }
        vocab = mutableVocab
        idToPiece = arrayOfNulls(maxId + 1)
        for ((k, id) in mutableVocab) {
            if (id in idToPiece.indices) idToPiece[id] = k
        }

        val cfg = configFile?.takeIf { it.exists() }?.let {
            Json.parseToJsonElement(it.readText()).jsonObject
        }
        eosTokenId = cfg?.get("eos_token_id")?.jsonPrimitive?.content?.toIntOrNull() ?: (vocab["</s>"] ?: 0)
        unkTokenId = vocab["<unk>"] ?: 1
        padTokenId = cfg?.get("pad_token_id")?.jsonPrimitive?.content?.toIntOrNull() ?: (vocab["<pad>"] ?: maxId)
        decoderStartTokenId = cfg?.get("decoder_start_token_id")?.jsonPrimitive?.content?.toIntOrNull() ?: padTokenId

        val parsedPieces = parseModelProto(spmFile.readBytes())
        pieceToScore = HashMap(parsedPieces.size)
        var longest = 1
        for (p in parsedPieces) {
            if (p.type == 1 || p.type == 4 || p.type == 6) {
                pieceToScore[p.piece] = p.score
                if (p.piece.length > longest) longest = p.piece.length
            }
        }
        maxPieceLength = longest
        check(vocab.isNotEmpty() && pieceToScore.isNotEmpty()) {
            "OPUS-MT tokenizer files appear empty or corrupted (vocab=${vocab.size}, spm=${pieceToScore.size})"
        }
    }

    fun encode(text: String, maxTokens: Int = 510): IntArray {
        val normalized = normalize(text)
        if (normalized.isEmpty()) return intArrayOf(eosTokenId)

        val pieces = viterbiSegment(normalized)
        val limit = minOf(pieces.size, maxTokens - 1)
        val result = IntArray(limit + 1)
        for (i in 0 until limit) {
            result[i] = vocab[pieces[i]] ?: unkTokenId
        }
        result[limit] = eosTokenId
        return result
    }

    fun decode(tokenIds: IntArray): String {
        val sb = StringBuilder()
        for (id in tokenIds) {
            if (id == eosTokenId || id == padTokenId || id == decoderStartTokenId) continue
            val piece = if (id in idToPiece.indices) idToPiece[id] else null
            if (piece != null && piece != "<unk>" && piece != "<s>" && piece != "</s>" && piece != "<pad>") {
                sb.append(piece)
            }
        }
        return sb.toString()
            .replace(WHITESPACE_MARKER, ' ')
            .replace("\uFFFD", "")
            .trim()
    }

    private fun normalize(raw: String): String {
        var s = Normalizer.normalize(raw, Normalizer.Form.NFKC)
        if (removeExtraWhitespaces) {
            s = s.trim().replace(MULTI_SPACE_REGEX, " ")
        }
        if (s.isEmpty()) return ""
        val withPrefix = if (addDummyPrefix && !s.startsWith(" ")) " $s" else s
        return withPrefix.replace(' ', WHITESPACE_MARKER)
    }

    private fun viterbiSegment(text: String): List<String> {
        val n = text.length
        val bestScore = FloatArray(n + 1) { Float.NEGATIVE_INFINITY }
        val backPtr = IntArray(n + 1) { -1 }
        val chosenPiece = arrayOfNulls<String>(n + 1)
        bestScore[0] = 0f

        for (i in 0 until n) {
            if (bestScore[i] == Float.NEGATIVE_INFINITY) continue
            val maxEnd = minOf(n, i + maxPieceLength)
            var matchedAny = false
            for (end in (i + 1)..maxEnd) {
                val sub = text.substring(i, end)
                val score = pieceToScore[sub]
                if (score != null) {
                    matchedAny = true
                    val cand = bestScore[i] + score
                    if (cand > bestScore[end]) {
                        bestScore[end] = cand
                        backPtr[end] = i
                        chosenPiece[end] = sub
                    }
                }
            }
            val next = i + 1
            val unkCand = bestScore[i] + UNK_PENALTY
            if (!matchedAny || unkCand > bestScore[next]) {
                if (bestScore[next] == Float.NEGATIVE_INFINITY) {
                    bestScore[next] = unkCand
                    backPtr[next] = i
                    chosenPiece[next] = text.substring(i, next)
                }
            }
        }

        val out = ArrayList<String>()
        var idx = n
        while (idx > 0) {
            val prev = backPtr[idx]
            if (prev < 0) break
            out.add(chosenPiece[idx] ?: "<unk>")
            idx = prev
        }
        out.reverse()
        return mergeConsecutiveUnks(out)
    }

    private fun mergeConsecutiveUnks(pieces: List<String>): List<String> {
        if (pieces.isEmpty()) return pieces
        val result = ArrayList<String>(pieces.size)
        var lastWasUnk = false
        for (p in pieces) {
            val isUnk = !vocab.containsKey(p) && !pieceToScore.containsKey(p)
            if (isUnk) {
                if (!lastWasUnk) {
                    result.add("<unk>")
                    lastWasUnk = true
                }
            } else {
                result.add(p)
                lastWasUnk = false
            }
        }
        return result
    }

    private fun parseModelProto(bytes: ByteArray): List<PieceScore> {
        val pieces = ArrayList<PieceScore>(65000)
        var pos = 0
        while (pos < bytes.size) {
            val (tag, nextPos) = readVarint(bytes, pos)
            pos = nextPos
            val fieldNum = (tag ushr 3).toInt()
            val wireType = (tag and 0x7).toInt()
            when (wireType) {
                0 -> {
                    val (_, np) = readVarint(bytes, pos)
                    pos = np
                }
                1 -> pos += 8
                2 -> {
                    val (len, np) = readVarint(bytes, pos)
                    pos = np
                    val end = minOf(bytes.size, pos + len.toInt())
                    when (fieldNum) {
                        1 -> pieces.add(parseSentencePiece(bytes, pos, end))
                        3 -> parseNormalizerSpec(bytes, pos, end)
                    }
                    pos = end
                }
                5 -> pos += 4
                else -> break
            }
        }
        return pieces
    }

    private fun parseSentencePiece(bytes: ByteArray, start: Int, end: Int): PieceScore {
        var pos = start
        var piece = ""
        var score = 0f
        var type = 1
        while (pos < end) {
            val (tag, np) = readVarint(bytes, pos)
            pos = np
            val fieldNum = (tag ushr 3).toInt()
            val wireType = (tag and 0x7).toInt()
            when (wireType) {
                0 -> {
                    val (v, n2) = readVarint(bytes, pos)
                    pos = n2
                    if (fieldNum == 3) type = v.toInt()
                }
                2 -> {
                    val (len, n2) = readVarint(bytes, pos)
                    pos = n2
                    val strEnd = minOf(end, pos + len.toInt())
                    if (fieldNum == 1) {
                        piece = String(bytes, pos, strEnd - pos, Charsets.UTF_8)
                    }
                    pos = strEnd
                }
                5 -> {
                    if (pos + 4 <= end && fieldNum == 2) {
                        score = ByteBuffer.wrap(bytes, pos, 4).order(ByteOrder.LITTLE_ENDIAN).float
                    }
                    pos += 4
                }
                1 -> pos += 8
                else -> break
            }
        }
        return PieceScore(piece, score, type)
    }

    private fun parseNormalizerSpec(bytes: ByteArray, start: Int, end: Int) {
        var pos = start
        while (pos < end) {
            val (tag, np) = readVarint(bytes, pos)
            pos = np
            val fieldNum = (tag ushr 3).toInt()
            val wireType = (tag and 0x7).toInt()
            when (wireType) {
                0 -> {
                    val (v, n2) = readVarint(bytes, pos)
                    pos = n2
                    when (fieldNum) {
                        3 -> addDummyPrefix = (v != 0L)
                        4 -> removeExtraWhitespaces = (v != 0L)
                    }
                }
                2 -> {
                    val (len, n2) = readVarint(bytes, pos)
                    pos = n2 + len.toInt()
                }
                1 -> pos += 8
                5 -> pos += 4
                else -> break
            }
        }
    }

    private fun readVarint(bytes: ByteArray, start: Int): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        var pos = start
        while (pos < bytes.size) {
            val b = bytes[pos].toInt() and 0xFF
            pos++
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) break
            shift += 7
        }
        return result to pos
    }

    companion object {
        private const val WHITESPACE_MARKER = '\u2581'
        private const val UNK_PENALTY = -100f
        private val MULTI_SPACE_REGEX = Regex("\\s+")

        fun encodeFromPieceScores(
            text: String,
            scores: Map<String, Float>,
            vocab: Map<String, Int>,
            eosId: Int = 0,
            unkId: Int = 1
        ): IntArray {
            val norm = (" " + Normalizer.normalize(text, Normalizer.Form.NFKC).trim()
                .replace(MULTI_SPACE_REGEX, " ")).replace(' ', WHITESPACE_MARKER)
            val n = norm.length
            val maxLen = scores.keys.maxOfOrNull { it.length } ?: 1
            val best = FloatArray(n + 1) { Float.NEGATIVE_INFINITY }
            val back = IntArray(n + 1) { -1 }
            val chosen = arrayOfNulls<String>(n + 1)
            best[0] = 0f
            for (i in 0 until n) {
                if (best[i] == Float.NEGATIVE_INFINITY) continue
                for (end in (i + 1)..minOf(n, i + maxLen)) {
                    val sub = norm.substring(i, end)
                    val s = scores[sub] ?: continue
                    if (best[i] + s > best[end]) {
                        best[end] = best[i] + s
                        back[end] = i
                        chosen[end] = sub
                    }
                }
                if (best[i + 1] == Float.NEGATIVE_INFINITY) {
                    best[i + 1] = best[i] + UNK_PENALTY
                    back[i + 1] = i
                    chosen[i + 1] = norm.substring(i, i + 1)
                }
            }
            val pieces = ArrayList<String>()
            var idx = n
            while (idx > 0) {
                pieces.add(chosen[idx] ?: "<unk>")
                idx = back[idx]
            }
            pieces.reverse()
            return IntArray(pieces.size + 1) { i ->
                if (i == pieces.size) eosId else (vocab[pieces[i]] ?: unkId)
            }
        }
    }
}
