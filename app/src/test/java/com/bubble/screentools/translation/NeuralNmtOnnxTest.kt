package com.bubble.screentools.translation

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.StringReader
import java.nio.FloatBuffer

class NeuralNmtOnnxTest {

    private fun buildSampleTokenizer(): UnigramTokenizer {
        val json = """
            {
              "version": "1.0",
              "added_tokens": [
                {"id": 0, "special": true, "content": "</s>"},
                {"id": 1, "special": true, "content": "<unk>"},
                {"id": 11, "special": true, "content": "<pad>"}
              ],
              "model": {
                "type": "Unigram",
                "vocab": [
                  ["</s>", 0.0],
                  ["<unk>", 0.0],
                  ["\u2581hello", -1.5],
                  ["\u2581world", -1.6],
                  ["\u2581he", -3.0],
                  ["llo", -3.0],
                  ["!", -2.0],
                  ["\u2581Halo", -1.4],
                  ["\u2581dunia", -1.5],
                  ["\u2581مرحبا", -1.2],
                  ["\u2581世界", -1.3],
                  ["<pad>", 0.0]
                ]
              }
            }
        """.trimIndent()
        return UnigramTokenizer.parseTokenizerJson(StringReader(json))
    }

    @Test
    fun `UnigramTokenizer parses HuggingFace tokenizer json and picks highest-scoring Viterbi segmentation`() {
        val tok = buildSampleTokenizer()
        assertEquals(0, tok.eosTokenId)
        assertEquals(1, tok.unkTokenId)
        assertEquals(11, tok.padTokenId)
        assertEquals(11, tok.decoderStartTokenId)

        // "hello world!" -> [▁hello(2), ▁world(3), !(6), </s>(0)] rather than splitting "he"+"llo" (-6.0 < -1.5)
        val ids = tok.encode("hello world!")
        assertArrayEquals(longArrayOf(2L, 3L, 6L, 0L), ids)

        // Decode Indonesian output pieces cleanly (stripping pad/start/eos and spacing punctuation)
        val decoded = tok.decode(listOf(11, 7, 8, 6, 0))
        assertEquals("Halo dunia!", decoded)
    }

    @Test
    fun `UnigramTokenizer handles Arabic CJK and unknown emojis without crashing`() {
        val tok = buildSampleTokenizer()
        val arIds = tok.encode("مرحبا")
        assertArrayEquals(longArrayOf(9L, 0L), arIds)

        val cjkIds = tok.encode("世界")
        assertArrayEquals(longArrayOf(10L, 0L), cjkIds)

        // Unknown emoji falls back cleanly to <unk> (1) + </s> (0)
        val unkIds = tok.encode("🚀")
        assertArrayEquals(longArrayOf(1L, 0L), unkIds)
    }

    @Test
    fun `NeuralNmtOnnxManager resolves direct pairs and 2-step English pivot routes`() {
        val installed = setOf("en-id", "ja-en", "ar-en")

        // Direct pair
        assertEquals(listOf("en-id"), NeuralNmtOnnxManager.resolveRoute("en", "id", installed))
        assertEquals(listOf("ja-en"), NeuralNmtOnnxManager.resolveRoute("ja", "en", installed))

        // Automatic 2-step offline pivot via English
        assertEquals(listOf("ja-en", "en-id"), NeuralNmtOnnxManager.resolveRoute("ja", "id", installed))
        assertEquals(listOf("ar-en", "en-id"), NeuralNmtOnnxManager.resolveRoute("ar", "id", installed))

        // Missing pack -> null (cleanly falls back to ML Kit)
        assertNull(NeuralNmtOnnxManager.resolveRoute("ko", "id", installed))
        assertNull(NeuralNmtOnnxManager.resolveRoute("id", "en", installed))
        assertNull(NeuralNmtOnnxManager.resolveRoute("en", "en", installed))
    }

    @Test
    fun `selectNextTokenGreedy masks pad token and prevents infinite repetition loops`() {
        // Vocab size 5, pad = 4
        val logits = FloatBuffer.wrap(floatArrayOf(0.1f, 0.2f, 5.0f, 3.5f, 99.0f))

        // Pad (4) has highest raw score (99.0) but must be masked -> picks token 2
        val picked = NeuralNmtOnnxManager.selectNextTokenGreedy(
            logitsBuffer = logits,
            offset = 0,
            vocabSize = 5,
            padTokenId = 4,
            generatedSoFar = listOf(4L)
        )
        assertEquals(2, picked)

        // If token 2 already repeated twice in a row, guard skips 2 and picks next best (3)
        val guarded = NeuralNmtOnnxManager.selectNextTokenGreedy(
            logitsBuffer = logits,
            offset = 0,
            vocabSize = 5,
            padTokenId = 4,
            generatedSoFar = listOf(4L, 2L, 2L)
        )
        assertEquals(3, guarded)
    }
}
