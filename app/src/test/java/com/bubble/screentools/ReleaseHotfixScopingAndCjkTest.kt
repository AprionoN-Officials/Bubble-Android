package com.bubble.screentools

import android.graphics.RectF
import com.bubble.screentools.model.TextBlockResult
import com.bubble.screentools.ocr.OCRManager
import com.bubble.screentools.ocr.TextBlockRegionFilter
import com.bubble.screentools.util.ScreenLinkDetector
import com.bubble.screentools.util.SmartContentDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Release v1.2.0-RC2 regression tests covering:
 * 1. ML Kit multi-script CJK dispatch order, cascade heuristics, and candidate selection.
 * 2. Strict region fallback guard rejecting giant full-screen WebView/Accessibility containers.
 * 3. OCR whitespace repair for Email addresses and URLs.
 */
class ReleaseHotfixScopingAndCjkTest {

    private fun block(text: String) = TextBlockResult(
        text = text,
        boundingBox = RectF(),
        fromAccessibility = false
    )

    @Test
    fun mlKitScriptOrder_explicitJapanesePrioritizesJapaneseFirst() {
        val order = OCRManager.buildMlKitScriptOrder(
            autoDetect = false,
            sourceLangPref = "ja",
            preferredSources = listOf("en", "ko")
        )
        assertEquals(listOf("ja", "latin", "ko", "zh"), order)
    }

    @Test
    fun mlKitScriptOrder_explicitChineseNormalizesLocaleTag() {
        val order = OCRManager.buildMlKitScriptOrder(
            autoDetect = false,
            sourceLangPref = "zh-CN",
            preferredSources = listOf("ja")
        )
        assertEquals(listOf("zh", "latin", "ja", "ko"), order)
    }

    @Test
    fun mlKitScriptOrder_autoDetectRespectsPreferredCjkOrder() {
        val order = OCRManager.buildMlKitScriptOrder(
            autoDetect = true,
            sourceLangPref = "auto",
            preferredSources = listOf("en", "ko", "zh")
        )
        assertEquals(listOf("latin", "ko", "zh", "ja"), order)
    }

    @Test
    fun shouldCascadeToCjk_triggersOnEmptyNoiseOrSmallHeaderAndSkipsLongLatin() {
        assertTrue(OCRManager.shouldCascadeToCjk(emptyList()))
        assertTrue(OCRManager.shouldCascadeToCjk(listOf(block("| - . ="))))
        // Small English badge on top of a Japanese card ("Japanese" + Japanese body below)
        assertTrue(OCRManager.shouldCascadeToCjk(listOf(block("Japanese"))))
        // Normal multi-line English paragraph should skip CJK cascade
        assertFalse(
            OCRManager.shouldCascadeToCjk(
                listOf(
                    block("Bubble translates text on screen completely offline"),
                    block("with zero background tracking and fast local models."),
                    block("Supports fifty nine languages via ML Kit and NMT.")
                )
            )
        )
    }

    @Test
    fun selectBestMlKitCandidate_picksJapaneseKoreanChineseAndLatinAccurately() {
        // 1. Japanese with Kana + English header beats Latin-only header
        val jaWinner = OCRManager.selectBestMlKitCandidate(
            latinBlocks = listOf(block("Japanese")),
            cjkCandidates = mapOf(
                "ja" to listOf(block("Japanese"), block("こんにちは、世界！テストです。")),
                "ko" to listOf(block("Japanese")),
                "zh" to listOf(block("Japanese"))
            )
        )
        assertTrue(jaWinner.any { it.text.contains("こんにちは") })

        // 2. Korean Hangul wins immediately over empty Japanese
        val koWinner = OCRManager.selectBestMlKitCandidate(
            latinBlocks = emptyList(),
            cjkCandidates = mapOf(
                "ja" to emptyList(),
                "ko" to listOf(block("안녕하세요, 반갑습니다")),
                "zh" to emptyList()
            )
        )
        assertEquals("안녕하세요, 반갑습니다", koWinner.first().text)

        // 3. Simplified Chinese with higher Han count beats partial Kanji read
        val zhWinner = OCRManager.selectBestMlKitCandidate(
            latinBlocks = emptyList(),
            cjkCandidates = mapOf(
                "ja" to listOf(block("你好世界")),
                "ko" to emptyList(),
                "zh" to listOf(block("你好，这是一个屏幕翻译测试"))
            )
        )
        assertEquals("你好，这是一个屏幕翻译测试", zhWinner.first().text)

        // 4. Pure English preserves crisp Latin result
        val enWinner = OCRManager.selectBestMlKitCandidate(
            latinBlocks = listOf(block("Open settings")),
            cjkCandidates = mapOf(
                "ja" to listOf(block("Open settings")),
                "ko" to emptyList(),
                "zh" to emptyList()
            )
        )
        assertEquals("Open settings", enWinner.first().text)
    }

    @Test
    fun strictFallbackFilter_rejectsGiantWebViewContainerAndOutsideBoxes() {
        // User selected a small box in the middle of a 1080x2400 screen
        val rL = 100f
        val rT = 600f
        val rR = 600f
        val rB = 800f

        // Giant full-screen Chrome/WebView node that intersects selection MUST BE REJECTED!
        assertFalse(
            TextBlockRegionFilter.isFallbackBoxStrictlyWithinRegion(
                boxLeft = 0f, boxTop = 100f, boxRight = 1080f, boxBottom = 2200f,
                regionLeft = rL, regionTop = rT, regionRight = rR, regionBottom = rB,
                marginPx = 8f
            )
        )

        // Block outside selection MUST BE REJECTED!
        assertFalse(
            TextBlockRegionFilter.isFallbackBoxStrictlyWithinRegion(
                boxLeft = 100f, boxTop = 1200f, boxRight = 500f, boxBottom = 1260f,
                regionLeft = rL, regionTop = rT, regionRight = rR, regionBottom = rB,
                marginPx = 8f
            )
        )

        // Legitimate text line strictly inside selection MUST BE ACCEPTED!
        assertTrue(
            TextBlockRegionFilter.isFallbackBoxStrictlyWithinRegion(
                boxLeft = 120f, boxTop = 640f, boxRight = 540f, boxBottom = 700f,
                regionLeft = rL, regionTop = rT, regionRight = rR, regionBottom = rB,
                marginPx = 8f
            )
        )
    }

    @Test
    fun ocrSpacingRepair_detectsEmailsAndLinksWithOcrGlitches() {
        val emails = SmartContentDetector.extractEmails(
            "Contact: support @bubble.app or hello@ mail .example.org now"
        )
        assertEquals(2, emails.size)
        assertEquals("support@bubble.app", emails[0].address)
        assertEquals("hello@mail.example.org", emails[1].address)

        val links = ScreenLinkDetector.extractLinks(
            "Visit https://github. com/AprionoN-Officials/Bubble-Android and www. example. org/docs"
        )
        assertEquals(2, links.size)
        assertEquals("https://github.com/AprionoN-Officials/Bubble-Android", links[0].normalizedUrl)
        assertEquals("https://www.example.org/docs", links[1].normalizedUrl)
    }
}
