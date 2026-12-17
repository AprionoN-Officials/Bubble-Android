package com.bubble.screentools.translation

import com.bubble.screentools.model.OcrEngineMode

/**
 * Pure-Kotlin Smart Translation Bridge resolver (Layer 1).
 *
 * Bridges any OCR engine output (ML Kit, Tesseract 5, PaddleOCR ONNX) to the translator with:
 * 1. Deterministic Unicode Script-First detection (Arabic, Kana, Hangul, Hanzi, Thai, Cyrillic, etc.)
 * 2. Active OCR pack language hint (PaddleOCR pack / Tesseract `.traineddata` code)
 * 3. Short-text target-collision guard (prevents ML Kit Language-ID from skipping 1-2 word English UI text)
 */
object ScriptLanguageResolver {

    const val TARGET_MATCH_MIN_CONFIDENCE = 0.78f
    const val TARGET_MATCH_MIN_WORDS = 3
    const val FOREIGN_MATCH_MIN_CONFIDENCE = 0.55f
    const val UNEXPECTED_FOREIGN_MIN_CONFIDENCE = 0.85f
    const val UNEXPECTED_FOREIGN_MIN_WORDS = 3
    const val UNEXPECTED_FOREIGN_LONG_WORD_MIN_CONFIDENCE = 0.94f
    const val UNEXPECTED_FOREIGN_LONG_WORD_MIN_CHARS = 12
    const val ROMANIZED_NON_LATIN_MIN_CONFIDENCE = 0.94f
    const val ROMANIZED_NON_LATIN_MIN_WORDS = 4

    private val NON_LATIN_SCRIPT_LANGS = setOf(
        "ja", "ko", "zh", "ar", "fa", "ur", "ru", "uk", "th", "hi", "he", "el", "bn", "ta"
    )

    /**
     * Deterministically identifies non-Latin scripts from Unicode character ranges before calling
     * probabilistic ML Kit Language-ID. Returns `null` when the text is predominantly Latin or ambiguous.
     */
    fun detectByUnicodeScript(
        text: String,
        preferredSources: List<String> = emptyList()
    ): String? {
        if (text.isBlank()) return null

        var kanaCount = 0
        var hangulCount = 0
        var hanziCount = 0
        var arabicCount = 0
        var thaiCount = 0
        var cyrillicCount = 0
        var devanagariCount = 0
        var hebrewCount = 0
        var greekCount = 0
        var bengaliCount = 0
        var tamilCount = 0
        var latinCount = 0

        for (ch in text) {
            val code = ch.code
            when {
                code in 0x3040..0x30FF || code in 0x31F0..0x31FF -> kanaCount++
                code in 0xAC00..0xD7AF || code in 0x1100..0x11FF || code in 0x3130..0x318F -> hangulCount++
                code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF -> hanziCount++
                code in 0x0600..0x06FF || code in 0x0750..0x077F || code in 0x08A0..0x08FF ||
                    code in 0xFB50..0xFDFF || code in 0xFE70..0xFEFF -> arabicCount++
                code in 0x0E00..0x0E7F -> thaiCount++
                code in 0x0400..0x04FF || code in 0x0500..0x052F -> cyrillicCount++
                code in 0x0900..0x097F -> devanagariCount++
                code in 0x0590..0x05FF -> hebrewCount++
                code in 0x0370..0x03FF -> greekCount++
                code in 0x0980..0x09FF -> bengaliCount++
                code in 0x0B80..0x0BFF -> tamilCount++
                ch in 'A'..'Z' || ch in 'a'..'z' || code in 0x00C0..0x024F -> latinCount++
            }
        }

        val normalizedPreferred = preferredSources.map { it.trim().lowercase() }

        // Hiragana/Katakana is uniquely Japanese even when mixed with Kanji or English headers/UI labels
        if (kanaCount > 0 && ((kanaCount + hanziCount) * 2 >= latinCount || (kanaCount >= 2 && (kanaCount + hanziCount) * 4 >= latinCount))) {
            return "ja"
        }

        // Hangul is uniquely Korean even when mixed with English UI labels
        if (hangulCount > 0 && hangulCount >= hanziCount && (hangulCount * 2 >= latinCount || (hangulCount >= 2 && hangulCount * 4 >= latinCount))) {
            return "ko"
        }

        val scriptCounts = listOf(
            "ar_script" to arabicCount,
            "th" to thaiCount,
            "cyrillic_script" to cyrillicCount,
            "hi" to devanagariCount,
            "he" to hebrewCount,
            "el" to greekCount,
            "bn" to bengaliCount,
            "ta" to tamilCount,
            "hanzi_script" to hanziCount
        )
        val (topScript, topCount) = scriptCounts.maxByOrNull { it.second } ?: return null
        if (topCount <= 0 || (topCount * 2 < latinCount && !(topCount >= 3 && topCount * 3 >= latinCount))) {
            return null
        }

        return when (topScript) {
            "ar_script" -> normalizedPreferred.firstOrNull { it in setOf("ar", "fa", "ur") } ?: "ar"
            "cyrillic_script" -> normalizedPreferred.firstOrNull { it in setOf("ru", "uk") } ?: "ru"
            "hanzi_script" -> normalizedPreferred.firstOrNull { it in setOf("zh", "ja") } ?: "zh"
            else -> topScript
        }
    }

    /**
     * Converts the active OCR engine pack (PaddleOCR or Tesseract 5) into an ISO-639-1 language hint
     * when that pack targets a specific language. Returns `null` for multi-language/generic Latin packs.
     */
    fun mapOcrPackToLangHint(
        ocrMode: OcrEngineMode,
        activePaddlePack: String,
        activeTesseractLang: String
    ): String? = when (ocrMode) {
        OcrEngineMode.ML_KIT -> null
        OcrEngineMode.PADDLE_ONNX -> when (activePaddlePack.trim().lowercase()) {
            "en" -> "en"
            "ar" -> "ar"
            "ko" -> "ko"
            "ch" -> "zh"
            else -> null // "latin", "custom", etc. can read many Latin languages
        }
        OcrEngineMode.TESSERACT -> {
            val primary = activeTesseractLang.trim().lowercase().substringBefore("+").trim()
            TESSERACT_TO_ISO_MAP[primary]
        }
    }

    /**
     * Pure deterministic source language resolution combining:
     * 1. Manual locked source preference
     * 2. Unicode Script-First detection
     * 3. ML Kit Language-ID + confidence + short-text target-collision guard
     * 4. Active OCR pack hint -> Preferred sources -> Fallback source
     */
    fun resolveSourceLanguagePure(
        text: String,
        sourceLangPref: String,
        targetLangPref: String,
        autoDetect: Boolean,
        mlKitCode: String?,
        mlKitConfidence: Float,
        ocrLangHint: String?,
        preferredSources: List<String>,
        fallbackSourceLang: String,
        isSupportedCode: (String) -> Boolean = { it.isNotBlank() && it != "und" && it != "auto" }
    ): String {
        val target = targetLangPref.trim().lowercase()
        val srcPref = sourceLangPref.trim().lowercase()
        val hint = ocrLangHint?.trim()?.lowercase()?.takeIf { it.isNotBlank() && isSupportedCode(it) }

        // 1. Respect explicit user-locked source language
        if (!autoDetect && srcPref.isNotBlank() && srcPref != "auto" && isSupportedCode(srcPref)) {
            return srcPref
        }

        // 2. Deterministic Unicode Script-First detection
        val scriptDetected = detectByUnicodeScript(text, preferredSources)
        if (scriptDetected != null && isSupportedCode(scriptDetected)) {
            return scriptDetected
        }

        // 3. ML Kit Language-ID with confidence & short-text target-collision guard
        val detected = mlKitCode
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotBlank() && it != "und" && isSupportedCode(it) }

        val wordCount = countAlphabeticWords(text)
        val trimmedLen = text.trim().length
        val normalizedPreferredSet = preferredSources
            .map { it.trim().lowercase() }
            .filter { isSupportedCode(it) }
            .toSet()
        val normalizedFallback = fallbackSourceLang.trim().lowercase().takeIf { isSupportedCode(it) }

        if (detected != null) {
            if (detected != target) {
                val isExpectedSource = (detected == hint) ||
                    (detected in normalizedPreferredSet) ||
                    (detected == normalizedFallback) ||
                    (detected == "en")

                if (detected in NON_LATIN_SCRIPT_LANGS) {
                    // Step 2 (detectByUnicodeScript) already verified there is NO dominant non-Latin script here.
                    // Guard against ML Kit hallucinating ja/zh/ko/ar/ru on short Latin UI words (e.g. "Menu", "Kawai").
                    if (mlKitConfidence >= ROMANIZED_NON_LATIN_MIN_CONFIDENCE && wordCount >= ROMANIZED_NON_LATIN_MIN_WORDS) {
                        return detected
                    }
                } else if (isExpectedSource) {
                    if (mlKitConfidence >= FOREIGN_MATCH_MIN_CONFIDENCE) {
                        if (hint != null && hint != target && hint != detected && wordCount <= 1 && mlKitConfidence < 0.70f) {
                            return hint
                        }
                        return detected
                    }
                } else {
                    // Unexpected Latin language (e.g. eo, ro, sw, cy, ca, af) not in user's preferred/fallback list:
                    // require high confidence AND enough context so short UI labels never hallucinate random languages.
                    val strongMultiWord = mlKitConfidence >= UNEXPECTED_FOREIGN_MIN_CONFIDENCE &&
                        wordCount >= UNEXPECTED_FOREIGN_MIN_WORDS
                    val strongLongToken = mlKitConfidence >= UNEXPECTED_FOREIGN_LONG_WORD_MIN_CONFIDENCE &&
                        trimmedLen >= UNEXPECTED_FOREIGN_LONG_WORD_MIN_CHARS
                    if (strongMultiWord || strongLongToken) {
                        return detected
                    }
                }
            } else {
                // Only treat text as "already in target language" when ML Kit is genuinely confident
                // on multi-word prose; short UI words like "Settings", "Play", "HP" frequently
                // misclassify as the target Latin language (e.g. Indonesian/Malay) and get skipped.
                if (mlKitConfidence >= TARGET_MATCH_MIN_CONFIDENCE && wordCount >= TARGET_MATCH_MIN_WORDS) {
                    return detected
                }
            }
        }

        // 4. Smart disambiguation fallback chain (OCR pack hint -> Preferred sources -> Fallback -> EN)
        if (hint != null && hint != target) {
            return hint
        }

        val preferredCandidate = preferredSources
            .map { it.trim().lowercase() }
            .firstOrNull { isSupportedCode(it) && it != target }
        if (preferredCandidate != null) {
            return preferredCandidate
        }

        val fallback = fallbackSourceLang.trim().lowercase()
        if (isSupportedCode(fallback) && fallback != target) {
            return fallback
        }

        if (target != "en" && isSupportedCode("en")) {
            return "en"
        }

        return detected ?: fallback.ifBlank { "en" }
    }

    fun countAlphabeticWords(text: String): Int {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return 0
        return trimmed.split(Regex("\\s+")).count { token ->
            token.any { it.isLetter() }
        }
    }

    private val TESSERACT_TO_ISO_MAP = mapOf(
        "eng" to "en",
        "ind" to "id",
        "jpn" to "ja",
        "jpn_vert" to "ja",
        "kor" to "ko",
        "chi_sim" to "zh",
        "chi_tra" to "zh",
        "ara" to "ar",
        "tha" to "th",
        "vie" to "vi",
        "rus" to "ru",
        "fra" to "fr",
        "deu" to "de",
        "spa" to "es",
        "por" to "pt",
        "ita" to "it",
        "nld" to "nl",
        "tur" to "tr",
        "hin" to "hi",
        "ben" to "bn",
        "urd" to "ur",
        "fas" to "fa",
        "pol" to "pl",
        "ukr" to "uk",
        "swe" to "sv",
        "ell" to "el",
        "ces" to "cs",
        "ron" to "ro",
        "hun" to "hu",
        "tam" to "ta",
        "heb" to "he",
        "msa" to "ms",
        "tgl" to "tl"
    )
}
