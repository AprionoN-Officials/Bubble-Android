package com.bubble.screentools.translation

import com.bubble.screentools.model.OcrEngineMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmartTranslationBridgeTest {

    @Test
    fun `detectByUnicodeScript deterministically identifies non-Latin scripts`() {
        assertEquals("ar", ScriptLanguageResolver.detectByUnicodeScript("مرحبا بالعالم"))
        assertEquals("ja", ScriptLanguageResolver.detectByUnicodeScript("攻撃力が25%上昇します"))
        assertEquals("ko", ScriptLanguageResolver.detectByUnicodeScript("설정을 열어주세요"))
        assertEquals("zh", ScriptLanguageResolver.detectByUnicodeScript("设置语言选项"))
        assertEquals("th", ScriptLanguageResolver.detectByUnicodeScript("ตั้งค่าภาษา"))
        assertEquals("ru", ScriptLanguageResolver.detectByUnicodeScript("Настройки языка"))
        assertEquals("hi", ScriptLanguageResolver.detectByUnicodeScript("भाषा सेटिंग्स"))
        assertNull(ScriptLanguageResolver.detectByUnicodeScript("Settings and Play"))
    }

    @Test
    fun `detectByUnicodeScript respects preferredSources for shared scripts`() {
        assertEquals("ja", ScriptLanguageResolver.detectByUnicodeScript("設定言語", listOf("ja", "en")))
        assertEquals("zh", ScriptLanguageResolver.detectByUnicodeScript("設定言語", listOf("zh", "en")))
        assertEquals("fa", ScriptLanguageResolver.detectByUnicodeScript("سلام دنیا", listOf("fa", "en")))
        assertEquals("uk", ScriptLanguageResolver.detectByUnicodeScript("Привіт світ", listOf("uk", "en")))
    }

    @Test
    fun `mapOcrPackToLangHint maps PaddleOCR and Tesseract packs accurately`() {
        assertNull(ScriptLanguageResolver.mapOcrPackToLangHint(OcrEngineMode.ML_KIT, "en", "eng"))
        assertEquals("en", ScriptLanguageResolver.mapOcrPackToLangHint(OcrEngineMode.PADDLE_ONNX, "en", ""))
        assertEquals("ar", ScriptLanguageResolver.mapOcrPackToLangHint(OcrEngineMode.PADDLE_ONNX, "ar", ""))
        assertEquals("ko", ScriptLanguageResolver.mapOcrPackToLangHint(OcrEngineMode.PADDLE_ONNX, "ko", ""))
        assertEquals("zh", ScriptLanguageResolver.mapOcrPackToLangHint(OcrEngineMode.PADDLE_ONNX, "ch", ""))
        assertNull(ScriptLanguageResolver.mapOcrPackToLangHint(OcrEngineMode.PADDLE_ONNX, "latin", ""))

        assertEquals("ja", ScriptLanguageResolver.mapOcrPackToLangHint(OcrEngineMode.TESSERACT, "", "jpn"))
        assertEquals("en", ScriptLanguageResolver.mapOcrPackToLangHint(OcrEngineMode.TESSERACT, "", "eng+ind"))
        assertEquals("ar", ScriptLanguageResolver.mapOcrPackToLangHint(OcrEngineMode.TESSERACT, "", "ara"))
    }

    @Test
    fun `short English UI words do not get silently skipped when ML Kit guesses target language`() {
        // Common bug: user sets AUTO -> ID, OCR reads "Settings" or "Play", ML Kit guesses "id" with low/medium confidence
        val resolvedSettings = ScriptLanguageResolver.resolveSourceLanguagePure(
            text = "Settings",
            sourceLangPref = "auto",
            targetLangPref = "id",
            autoDetect = true,
            mlKitCode = "id",
            mlKitConfidence = 0.62f,
            ocrLangHint = null,
            preferredSources = listOf("en", "ja"),
            fallbackSourceLang = "en"
        )
        assertEquals("en", resolvedSettings)

        // Even with high confidence on a single word, wordCount < 3 prevents false target collision
        val resolvedPlay = ScriptLanguageResolver.resolveSourceLanguagePure(
            text = "Play",
            sourceLangPref = "auto",
            targetLangPref = "id",
            autoDetect = true,
            mlKitCode = "id",
            mlKitConfidence = 0.85f,
            ocrLangHint = "en",
            preferredSources = listOf("en"),
            fallbackSourceLang = "en"
        )
        assertEquals("en", resolvedPlay)
    }

    @Test
    fun `genuine confident target sentence still skips redundant translation`() {
        val resolved = ScriptLanguageResolver.resolveSourceLanguagePure(
            text = "Selamat datang di aplikasi terjemahan layar",
            sourceLangPref = "auto",
            targetLangPref = "id",
            autoDetect = true,
            mlKitCode = "id",
            mlKitConfidence = 0.96f,
            ocrLangHint = null,
            preferredSources = listOf("en"),
            fallbackSourceLang = "en"
        )
        assertEquals("id", resolved)
    }

    @Test
    fun `ocrLangHint disambiguates undetermined or low-confidence PaddleOCR results`() {
        val resolved = ScriptLanguageResolver.resolveSourceLanguagePure(
            text = "Crit +25%",
            sourceLangPref = "auto",
            targetLangPref = "id",
            autoDetect = true,
            mlKitCode = "und",
            mlKitConfidence = 0f,
            ocrLangHint = "en",
            preferredSources = listOf("ja", "ko"),
            fallbackSourceLang = "fr"
        )
        assertEquals("en", resolved)
    }

    @Test
    fun `manual source lock always overrides auto-detect and script heuristics`() {
        val resolved = ScriptLanguageResolver.resolveSourceLanguagePure(
            text = "Hello World",
            sourceLangPref = "ja",
            targetLangPref = "id",
            autoDetect = false,
            mlKitCode = "en",
            mlKitConfidence = 0.99f,
            ocrLangHint = "en",
            preferredSources = listOf("en"),
            fallbackSourceLang = "en"
        )
        assertEquals("ja", resolved)
    }
}
