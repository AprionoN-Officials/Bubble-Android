package com.bubble.screentools

import com.bubble.screentools.ocr.PaddleOcrPostProcessor
import com.bubble.screentools.ui.overlay.AdaptiveOverlayColorSampler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for Phase 4 flagship features:
 * - Issue #7: Adaptive In-Place Overlay Color Sampler & WCAG 2.1 contrast guard
 * - Issue #9: PaddleOCR ONNX pure-Kotlin DBNet box extraction & CTC greedy decoding
 */
class AdaptiveOverlayAndPaddleOcrTest {

    @Test
    fun wcagContrastGuardAlwaysEnsuresMinimumReadability() {
        val whiteBg = 0xFFFFFFFF.toInt()
        val darkBg = 0xFF121212.toInt()
        val midBlueBg = 0xFF1E3A8A.toInt()

        // Low-contrast pale gray text on white must be corrected to >= 4.5:1
        val fixedOnWhite = AdaptiveOverlayColorSampler.ensureWcagContrast(0xFFCCCCCC.toInt(), whiteBg)
        assertTrue(
            "Text on white background must satisfy WCAG >= 4.5:1",
            AdaptiveOverlayColorSampler.contrastRatio(fixedOnWhite, whiteBg) >= 4.5
        )

        // Low-contrast dark gray text on near-black must be corrected to >= 4.5:1
        val fixedOnDark = AdaptiveOverlayColorSampler.ensureWcagContrast(0xFF222222.toInt(), darkBg)
        assertTrue(
            "Text on dark background must satisfy WCAG >= 4.5:1",
            AdaptiveOverlayColorSampler.contrastRatio(fixedOnDark, darkBg) >= 4.5
        )

        // Already high-contrast crimson text on white should be preserved directly
        val crimson = 0xFFB91C1C.toInt()
        assertEquals(crimson, AdaptiveOverlayColorSampler.ensureWcagContrast(crimson, whiteBg))

        // Null candidate falls back cleanly to legible light text on navy background
        val fixedOnBlue = AdaptiveOverlayColorSampler.ensureWcagContrast(null, midBlueBg)
        assertTrue(AdaptiveOverlayColorSampler.contrastRatio(fixedOnBlue, midBlueBg) >= 4.5)
    }

    @Test
    fun medianRgbIgnoresOutlierIconPixels() {
        val white = 0xFFFFFFFF.toInt()
        val redOutlier = 0xFFFF0000.toInt()
        val sample = listOf(white, white, white, white, redOutlier)
        assertEquals(white, AdaptiveOverlayColorSampler.medianRgb(sample))
        assertTrue(AdaptiveOverlayColorSampler.estimateIsBold(0.40f, 36f))
        assertFalse(AdaptiveOverlayColorSampler.estimateIsBold(0.15f, 24f))
    }

    @Test
    fun dbNetPostProcessorExtractsTextRegionAndExpandsViaUnclip() {
        val mapW = 64
        val mapH = 64
        val prob = FloatArray(mapW * mapH) { 0.02f }
        // Draw a synthetic high-probability text line strip at x=10..50, y=24..34
        for (y in 24..34) {
            for (x in 10..50) {
                prob[y * mapW + x] = 0.88f
            }
        }

        val boxes = PaddleOcrPostProcessor.extractBoxesFromProbMap(
            probMap = prob,
            mapWidth = mapW,
            mapHeight = mapH,
            srcWidth = 640,
            srcHeight = 640
        )
        assertEquals("Should detect exactly 1 clean text box", 1, boxes.size)
        val b = boxes.first()
        assertTrue("Unclip should expand box slightly left of 100px", b.left < 100f)
        assertTrue("Unclip should expand box slightly right of 500px", b.right > 500f)
        assertTrue("Mean box score should reflect high probability", b.score > 0.8f)
    }

    @Test
    fun ctcDecoderCollapsesRepeatsDropsBlanksAndResolvesSpaces() {
        val dict = listOf("H", "e", "l", "o")
        // Vocab size = 6: [0=blank, 1='H', 2='e', 3='l', 4='o', 5=' ']
        fun step(idx: Int, prob: Float = 0.95f): FloatArray = FloatArray(6) { if (it == idx) prob else 0.01f }

        val logits = arrayOf(
            step(1), step(1), // H (collapsed)
            step(2),          // e
            step(3), step(0), step(3), // l, blank, l -> "ll"
            step(4),          // o
            step(5),          // space
            step(1), step(2)  // He
        )
        val decoded = PaddleOcrPostProcessor.decodeCtc(logits, dict)
        assertEquals("Hello He", decoded.text)
        assertTrue(decoded.confidence > 0.9f)
        assertEquals(640, PaddleOcrPostProcessor.roundUpToMultipleOf32(620))
    }
}
