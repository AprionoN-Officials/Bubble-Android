package com.bubble.screentools.translation

import com.bubble.screentools.model.TranslationContextProfile
import com.bubble.screentools.model.TranslationQualityMode
import com.bubble.screentools.translation.TranslationContextProcessor.SpatialTextBlock
import org.junit.Assert.assertEquals
import org.junit.Test

class TranslationContextProcessorTest {

    @Test
    fun process_mangaSideBySideCenterAlignedBubblesMergeIntoCompleteSentences() {
        // Simulate 2 side-by-side speech bubbles, each split into 3 center-aligned OCR lines
        val blocks = listOf(
            // Left bubble (centerX = 100)
            SpatialTextBlock("YES,", left = 80f, top = 40f, right = 120f, bottom = 60f),
            SpatialTextBlock("MY WAIST", left = 60f, top = 66f, right = 140f, bottom = 86f),
            SpatialTextBlock("HURTS!", left = 72f, top = 92f, right = 128f, bottom = 112f),
            // Right bubble (centerX = 400)
            SpatialTextBlock("OH,", left = 385f, top = 42f, right = 415f, bottom = 62f),
            SpatialTextBlock("IT REALLY", left = 360f, top = 68f, right = 440f, bottom = 88f),
            SpatialTextBlock("IS CUTE!", left = 365f, top = 94f, right = 435f, bottom = 114f)
        )

        val merged = TranslationContextProcessor.processBlocks(
            blocks = blocks,
            qualityMode = TranslationQualityMode.ACCURATE,
            contextProfile = TranslationContextProfile.MANGA_GAME
        )

        assertEquals(2, merged.size)
        assertEquals("YES, MY WAIST HURTS!", merged[0].text)
        assertEquals(40f, merged[0].top, 0.1f)
        assertEquals(112f, merged[0].bottom, 0.1f)
        assertEquals("OH, IT REALLY IS CUTE!", merged[1].text)
        assertEquals(42f, merged[1].top, 0.1f)
        assertEquals(114f, merged[1].bottom, 0.1f)
    }
}
