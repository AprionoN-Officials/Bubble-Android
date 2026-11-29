package com.bubble.screentools.translation

import java.io.File
import java.io.Reader
import kotlin.math.min

/**
 * Pure-Kotlin SentencePiece Unigram (Viterbi) Tokenizer compatible with HuggingFace
 * MarianMT / Opus-MT `tokenizer.json` files (`Xenova/opus-mt-*`).
 *
 * Zero native C++ SentencePiece dependency; 100% JVM unit-testable.
 */
class UnigramTokenizer(
    private val idToPiece: Array<String>,
    private val scores: FloatArray,
    private val pieceToId: HashMap<String, Int>,
    val eosTokenId: Int,
    val unkTokenId: Int,
    val padTokenId: Int,
    val decoderStartTokenId: Int
) {

    val vocabSize: Int get() = idToPiece.size

    private val maxPieceLen: Int = run {
        var maxLen = 1
        for (piece in idToPiece) {
            if (piece.length > maxLen && piece != "</s>" && piece != "<unk>" && piece != "<pad>") {
                maxLen = piece.length
            }
        }
        maxLen.coerceAtMost(48)
    }

    private val unkPenalty: Float = run {
        var minScore = -10f
        for (s in scores) {
            if (s.isFinite() && s < minScore) minScore = s
        }
        minScore - 10f
    }

    /**
     * Encodes input text into token IDs using `WhitespaceSplit` + `Metaspace(▁)` + Viterbi Unigram DP,
     * followed by trailing `eosTokenId` (`</s>`).
     */
    fun encode(text: String, maxTokens: Int = DEFAULT_MAX_INPUT_TOKENS): LongArray {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return longArrayOf(eosTokenId.toLong())

        val out = ArrayList<Long>(trimmed.length / 2 + 4)
        val words = trimmed.split(WHITESPACE_REGEX)
        for (word in words) {
            if (word.isEmpty()) continue
            val pieceInput = "$METASPACE$word"
            encodeWordViterbi(pieceInput, out)
            if (out.size >= maxTokens - 1) break
        }

        if (out.size >= maxTokens) {
            val truncated = LongArray(maxTokens)
            for (i in 0 until maxTokens - 1) {
                truncated[i] = out[i]
            }
            truncated[maxTokens - 1] = eosTokenId.toLong()
            return truncated
        }

        out.add(eosTokenId.toLong())
        val arr = LongArray(out.size)
        for (i in out.indices) arr[i] = out[i]
        return arr
    }

    private fun encodeWordViterbi(word: String, out: MutableList<Long>) {
        val n = word.length
        if (n == 0) return

        val bestScore = FloatArray(n + 1) { Float.NEGATIVE_INFINITY }
        val prevPos = IntArray(n + 1) { -1 }
        val chosenId = IntArray(n + 1) { unkTokenId }
        bestScore[0] = 0f

        for (i in 0 until n) {
            val base = bestScore[i]
            if (base == Float.NEGATIVE_INFINITY) continue

            val limit = min(n, i + maxPieceLen)
            for (end in (i + 1)..limit) {
                val sub = word.substring(i, end)
                val id = pieceToId[sub]
                if (id != null && id != eosTokenId && id != padTokenId && id != unkTokenId) {
                    val cand = base + scores[id]
                    if (cand > bestScore[end]) {
                        bestScore[end] = cand
                        prevPos[end] = i
                        chosenId[end] = id
                    }
                }
            }

            // Always allow single code-point <unk> transition so DP never dead-ends on rare symbols/emojis
            val charStep = if (Character.isHighSurrogate(word[i]) && i + 1 < n) 2 else 1
            val nextIdx = i + charStep
            val unkCand = base + unkPenalty
            if (unkCand > bestScore[nextIdx]) {
                bestScore[nextIdx] = unkCand
                prevPos[nextIdx] = i
                chosenId[nextIdx] = unkTokenId
            }
        }

        val reversed = ArrayList<Int>(n)
        var pos = n
        while (pos > 0) {
            val p = prevPos[pos]
            if (p < 0) break
            reversed.add(chosenId[pos])
            pos = p
        }

        var lastWasUnk = false
        for (idx in reversed.size - 1 downTo 0) {
            val tokenId = reversed[idx]
            if (tokenId == unkTokenId) {
                if (!lastWasUnk) {
                    out.add(tokenId.toLong())
                    lastWasUnk = true
                }
            } else {
                out.add(tokenId.toLong())
                lastWasUnk = false
            }
        }
    }

    /**
     * Decodes generated token IDs back into readable text, stripping special tokens
     * and restoring Metaspace (`▁`) to spaces.
     */
    fun decode(tokenIds: List<Int>): String {
        if (tokenIds.isEmpty()) return ""
        val sb = StringBuilder(tokenIds.size * 4)
        for (id in tokenIds) {
            if (id == eosTokenId || id == padTokenId || id == decoderStartTokenId) continue
            if (id == unkTokenId) continue
            if (id in idToPiece.indices) {
                val piece = idToPiece[id]
                if (piece != "</s>" && piece != "<pad>" && piece != "<unk>") {
                    sb.append(piece)
                }
            }
        }
        return cleanDecodedText(sb.toString())
    }

    companion object {
        const val METASPACE = '\u2581'
        const val DEFAULT_MAX_INPUT_TOKENS = 256
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val SPACE_BEFORE_PUNCT = Regex(" +([.,!?;:])")
        private val MULTI_SPACE = Regex(" {2,}")

        fun cleanDecodedText(rawPieces: String): String {
            return rawPieces
                .replace(METASPACE, ' ')
                .replace(SPACE_BEFORE_PUNCT, "$1")
                .replace(MULTI_SPACE, " ")
                .trim()
        }

        /**
         * Fast streaming loader for HuggingFace `tokenizer.json` + optional `config.json`.
         * Avoids loading huge DOM JSON objects so 65k-token vocab loads cleanly on mobile RAM.
         */
        fun loadFromFiles(tokenizerFile: File, configFile: File? = null): UnigramTokenizer {
            val configText = configFile?.takeIf { it.exists() }?.readText(Charsets.UTF_8)
            val cfgStartId = configText?.let { extractIntField(it, "decoder_start_token_id") }
            val cfgEosId = configText?.let { extractIntField(it, "eos_token_id") }
            val cfgPadId = configText?.let { extractIntField(it, "pad_token_id") }

            return tokenizerFile.bufferedReader(Charsets.UTF_8).use { reader ->
                parseTokenizerJson(
                    reader = reader,
                    overrideStartId = cfgStartId,
                    overrideEosId = cfgEosId,
                    overridePadId = cfgPadId
                )
            }
        }

        fun parseTokenizerJson(
            reader: Reader,
            overrideStartId: Int? = null,
            overrideEosId: Int? = null,
            overridePadId: Int? = null
        ): UnigramTokenizer {
            val parser = StreamingJsonScanner(reader)
            val pieces = ArrayList<String>(60000)
            val scoreList = ArrayList<Float>(60000)
            var eosId = overrideEosId ?: 0
            var unkId = 1
            var padId = overridePadId ?: -1

            parser.expect('{')
            while (!parser.peekIs('}')) {
                val key = parser.readString()
                parser.expect(':')
                when (key) {
                    "added_tokens" -> {
                        parser.expect('[')
                        while (!parser.peekIs(']')) {
                            parser.expect('{')
                            var tokId = -1
                            var tokContent = ""
                            while (!parser.peekIs('}')) {
                                val ak = parser.readString()
                                parser.expect(':')
                                when (ak) {
                                    "id" -> tokId = parser.readNumber().toInt()
                                    "content" -> tokContent = parser.readString()
                                    else -> parser.skipValue()
                                }
                                parser.consumeOptional(',')
                            }
                            parser.expect('}')
                            if (tokId >= 0) {
                                when (tokContent) {
                                    "</s>" -> if (overrideEosId == null) eosId = tokId
                                    "<unk>" -> unkId = tokId
                                    "<pad>" -> if (overridePadId == null) padId = tokId
                                }
                            }
                            parser.consumeOptional(',')
                        }
                        parser.expect(']')
                    }
                    "model" -> {
                        parser.expect('{')
                        while (!parser.peekIs('}')) {
                            val mk = parser.readString()
                            parser.expect(':')
                            if (mk == "vocab") {
                                parser.expect('[')
                                while (!parser.peekIs(']')) {
                                    parser.expect('[')
                                    val piece = parser.readString()
                                    parser.expect(',')
                                    val score = parser.readNumber().toFloat()
                                    parser.expect(']')
                                    pieces.add(piece)
                                    scoreList.add(score)
                                    parser.consumeOptional(',')
                                }
                                parser.expect(']')
                            } else {
                                parser.skipValue()
                            }
                            parser.consumeOptional(',')
                        }
                        parser.expect('}')
                    }
                    else -> parser.skipValue()
                }
                parser.consumeOptional(',')
            }
            parser.expect('}')

            if (padId < 0) {
                padId = (pieces.size - 1).coerceAtLeast(0)
            }
            val startId = overrideStartId ?: padId

            val idToPiece = pieces.toTypedArray()
            val scores = FloatArray(scoreList.size) { scoreList[it] }
            val pieceToId = HashMap<String, Int>((pieces.size * 1.35f).toInt().coerceAtLeast(16))
            for (i in idToPiece.indices) {
                val p = idToPiece[i]
                if (!pieceToId.containsKey(p)) {
                    pieceToId[p] = i
                }
            }

            return UnigramTokenizer(
                idToPiece = idToPiece,
                scores = scores,
                pieceToId = pieceToId,
                eosTokenId = eosId,
                unkTokenId = unkId,
                padTokenId = padId,
                decoderStartTokenId = startId
            )
        }

        private fun extractIntField(json: String, fieldName: String): Int? {
            val regex = Regex("\"$fieldName\"\\s*:\\s*(-?\\d+)")
            return regex.find(json)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }
    }

    /**
     * Minimal zero-dependency streaming JSON scanner optimized for large HuggingFace `tokenizer.json`.
     */
    private class StreamingJsonScanner(private val reader: Reader) {
        private val buf = CharArray(16384)
        private var pos = 0
        private var len = 0

        private fun fill(): Boolean {
            len = reader.read(buf)
            pos = 0
            return len > 0
        }

        private fun nextChar(): Int {
            if (pos >= len && !fill()) return -1
            return buf[pos++].code
        }

        private fun peekChar(): Int {
            if (pos >= len && !fill()) return -1
            return buf[pos].code
        }

        private fun skipWs() {
            while (true) {
                val c = peekChar()
                if (c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code) {
                    pos++
                } else {
                    break
                }
            }
        }

        fun peekIs(ch: Char): Boolean {
            skipWs()
            return peekChar() == ch.code
        }

        fun expect(ch: Char) {
            skipWs()
            val c = nextChar()
            if (c != ch.code) {
                throw IllegalArgumentException("Expected '$ch' in tokenizer.json, got '${if (c < 0) "EOF" else c.toChar()}'")
            }
        }

        fun consumeOptional(ch: Char) {
            skipWs()
            if (peekChar() == ch.code) pos++
        }

        fun readString(): String {
            expect('"')
            val sb = StringBuilder(24)
            while (true) {
                val c = nextChar()
                if (c < 0) throw IllegalArgumentException("Unterminated string in tokenizer.json")
                if (c == '"'.code) return sb.toString()
                if (c == '\\'.code) {
                    when (val esc = nextChar()) {
                        '"'.code -> sb.append('"')
                        '\\'.code -> sb.append('\\')
                        '/'.code -> sb.append('/')
                        'b'.code -> sb.append('\b')
                        'f'.code -> sb.append('\u000C')
                        'n'.code -> sb.append('\n')
                        'r'.code -> sb.append('\r')
                        't'.code -> sb.append('\t')
                        'u'.code -> {
                            var codePoint = 0
                            repeat(4) {
                                val h = nextChar()
                                val digit = Character.digit(h.toChar(), 16)
                                codePoint = (codePoint shl 4) or (if (digit >= 0) digit else 0)
                            }
                            sb.append(codePoint.toChar())
                        }
                        else -> sb.append(esc.toChar())
                    }
                } else {
                    sb.append(c.toChar())
                }
            }
        }

        fun readNumber(): Double {
            skipWs()
            val sb = StringBuilder(16)
            while (true) {
                val c = peekChar()
                if (c in '0'.code..'9'.code || c == '-'.code || c == '+'.code || c == '.'.code || c == 'e'.code || c == 'E'.code) {
                    sb.append(nextChar().toChar())
                } else {
                    break
                }
            }
            return sb.toString().toDoubleOrNull() ?: 0.0
        }

        fun skipValue() {
            skipWs()
            when (peekChar()) {
                '{'.code -> {
                    expect('{')
                    while (!peekIs('}')) {
                        readString()
                        expect(':')
                        skipValue()
                        consumeOptional(',')
                    }
                    expect('}')
                }
                '['.code -> {
                    expect('[')
                    while (!peekIs(']')) {
                        skipValue()
                        consumeOptional(',')
                    }
                    expect(']')
                }
                '"'.code -> readString()
                't'.code -> repeat(4) { nextChar() }
                'f'.code -> repeat(5) { nextChar() }
                'n'.code -> repeat(4) { nextChar() }
                else -> readNumber()
            }
        }
    }
}
