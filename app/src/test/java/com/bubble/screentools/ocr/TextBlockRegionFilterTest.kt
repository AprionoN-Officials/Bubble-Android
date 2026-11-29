package com.bubble.screentools.ocr

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextBlockRegionFilterTest {

    @Test
    fun `includes blocks fully inside selection region`() {
        assertTrue(
            TextBlockRegionFilter.isBoxWithinRegion(
                boxLeft = 120f, boxTop = 220f, boxRight = 320f, boxBottom = 260f,
                regionLeft = 100f, regionTop = 200f, regionRight = 500f, regionBottom = 400f
            )
        )
    }

    @Test
    fun `excludes blocks outside selection region even when barely grazing edge`() {
        // Completely outside
        assertFalse(
            TextBlockRegionFilter.isBoxWithinRegion(
                boxLeft = 520f, boxTop = 220f, boxRight = 720f, boxBottom = 260f,
                regionLeft = 100f, regionTop = 200f, regionRight = 500f, regionBottom = 400f
            )
        )
        // Barely overlaps right edge by 10% (center is outside, overlap < 50%)
        assertFalse(
            TextBlockRegionFilter.isBoxWithinRegion(
                boxLeft = 490f, boxTop = 220f, boxRight = 590f, boxBottom = 260f,
                regionLeft = 100f, regionTop = 200f, regionRight = 500f, regionBottom = 400f
            )
        )
    }

    @Test
    fun `includes block whose center or majority area is inside selection`() {
        // 70% inside the selection region
        assertTrue(
            TextBlockRegionFilter.isBoxWithinRegion(
                boxLeft = 430f, boxTop = 220f, boxRight = 530f, boxBottom = 260f,
                regionLeft = 100f, regionTop = 200f, regionRight = 500f, regionBottom = 400f
            )
        )
    }

    @Test
    fun `rejects degenerate empty boxes or regions`() {
        assertFalse(
            TextBlockRegionFilter.isBoxWithinRegion(
                boxLeft = 100f, boxTop = 100f, boxRight = 100f, boxBottom = 120f,
                regionLeft = 0f, regionTop = 0f, regionRight = 500f, regionBottom = 500f
            )
        )
        assertFalse(
            TextBlockRegionFilter.isBoxWithinRegion(
                boxLeft = 100f, boxTop = 100f, boxRight = 200f, boxBottom = 120f,
                regionLeft = 100f, regionTop = 100f, regionRight = 100f, regionBottom = 100f
            )
        )
    }
}
