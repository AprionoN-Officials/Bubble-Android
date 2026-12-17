package com.bubble.screentools.translation

/**
 * Pre-translation & post-translation validator (Tahap A: Token Savings & Translation Precision).
 * - Filters out non-translatable UI noise (clocks, percentages, URLs, emails, handles, serial codes, 1-char artifacts)
 *   before sending to offline or BYOR API engines.
 * - Sanitizes LLM output (strips chatter prefixes, rejects runaway hallucinations) and identifies
 *   unchanged brand/proper-noun outputs so the renderer leaves original screen text crisp.
 */
object TranslationTextValidator {

    private val URL_REGEX = Regex("""^(https?://|www\.)\S+$""", RegexOption.IGNORE_CASE)
    private val EMAIL_REGEX = Regex("""^[\w.+-]+@[\w-]+\.[\w.-]+$""")
    private val HANDLE_OR_TAG_REGEX = Regex("""^[@#][\w.\-]+$""")
    private val VERSION_OR_CODE_REGEX = Regex("""^(v?\d+(\.\d+){1,3}([a-z0-9\-]*)?|[A-Z0-9]{2,}[-_][A-Z0-9\-_]{2,})$""", RegexOption.IGNORE_CASE)
    private val METRIC_OR_CURRENCY_REGEX = Regex(
        """^([+\-~$€£¥₩₹]|Rp\.?\s*|USD\s*|IDR\s*)?\d[\d.,:/\-]*\s*(%|K|M|B|G|GB|MB|KB|ms|fps|Hz|GHz|px|dp|sp|km|m|cm|mm|kg|g|ml|L|AM|PM|WIB|WITA|WIT|4G|5G|LTE|VoLTE)?$""",
        RegexOption.IGNORE_CASE
    )
    private val NETWORK_BADGE_REGEX = Regex("""^(2G|3G|4G|4G\+|5G|LTE|VoLTE|HD|Wi-?Fi|NFC|GPS|AM|PM)$""", RegexOption.IGNORE_CASE)
    private val LLM_PREFIX_REGEX = Regex(
        """^(here\s+is\s+(the\s+)?translation\s*:?\s*|translation\s*:\s*|translated\s+text\s*:\s*|terjemahan\s*:\s*)""",
        RegexOption.IGNORE_CASE
    )
    private val LLM_REFUSAL_REGEX = Regex(
        """^(i\s+(am\s+sorry|cannot|can't|couldn't)\b|sorry,?\s+i\s+(cannot|can't)\b|maaf,?\s+saya\s+tidak\s+dapat\b)""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Returns false for non-translatable UI tokens (numbers, clocks, URLs, emails, @handles,
     * serial/version codes, network badges, or single-letter Latin OCR artifacts).
     */
    fun isTranslatable(raw: String): Boolean {
        val text = raw.trim()
        if (text.isEmpty()) return false
        if (!text.any { it.isLetter() }) return false

        // Single Latin letter is almost always an icon artifact (X, O, l, i, v); keep single CJK/Hangul/Arabic chars
        if (text.length == 1 && text[0].code < 0x0250) return false

        if (URL_REGEX.matches(text)) return false
        if (EMAIL_REGEX.matches(text)) return false
        if (HANDLE_OR_TAG_REGEX.matches(text)) return false
        if (NETWORK_BADGE_REGEX.matches(text)) return false
        if (METRIC_OR_CURRENCY_REGEX.matches(text)) return false
        if (VERSION_OR_CODE_REGEX.matches(text)) return false

        // Reject strings that are mostly symbols/digits with only 1 stray Latin letter
        val letters = text.count { it.isLetter() }
        val hasNonLatin = text.any { it.code >= 0x0250 }
        if (!hasNonLatin && letters <= 1) return false

        return true
    }

    /**
     * Cleans common LLM wrapper prefixes/quotes and rejects obvious hallucinations or refusals.
     * Returns null when the output should be rejected (caller falls back to original text).
     */
    fun sanitizeOutput(original: String, rawTranslated: String): String? {
        val orig = original.trim()
        var out = rawTranslated.trim()
        if (out.isEmpty()) return null

        out = LLM_PREFIX_REGEX.replace(out, "").trim()
        // Strip accidental outer double-quotes only when original wasn't quoted
        if (out.length >= 2 && out.startsWith("\"") && out.endsWith("\"") && !orig.startsWith("\"")) {
            out = out.substring(1, out.length - 1).trim()
        }
        if (out.isEmpty()) return null
        if (LLM_REFUSAL_REGEX.containsMatchIn(out)) return null

        // Guard against runaway LLM explanations on very short UI tokens (e.g. "OK" -> 120 chars)
        if (orig.length <= 4 && out.length > 64) return null
        if (orig.length in 5..20 && out.length > orig.length * 6 && out.length > 90) return null

        return out
    }

    /**
     * Returns true when translated output is identical to the original (ignoring case/whitespace),
     * meaning we should leave the crisp native screen text visible instead of painting over it.
     */
    fun shouldSkipOverlayRender(original: String, translated: String): Boolean {
        val a = original.trim().replace(Regex("\\s+"), " ")
        val b = translated.trim().replace(Regex("\\s+"), " ")
        if (a.isEmpty() || b.isEmpty()) return true
        return a.equals(b, ignoreCase = true)
    }
}
