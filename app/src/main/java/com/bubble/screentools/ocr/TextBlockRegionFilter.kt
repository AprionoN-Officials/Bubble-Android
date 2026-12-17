package com.bubble.screentools.ocr

import android.graphics.RectF
import com.bubble.screentools.model.TextBlockResult
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin region filter that scopes Select Text blocks strictly to the user's
 * active selection frame instead of the entire screen.
 */
object TextBlockRegionFilter {

    const val MIN_OVERLAP_RATIO = 0.55f
    const val FALLBACK_MIN_OVERLAP_RATIO = 0.70f
    const val MAX_FALLBACK_AREA_RATIO = 1.8f
    const val MAX_FALLBACK_AXIS_RATIO = 1.5f

    /**
     * Pure scope resolver: respects the user's "Translate entire screen" preference ONLY while
     * they haven't drawn, resized, or dragged a custom selection box in the current session.
     * Drawing or adjusting a custom selection box always scopes translation strictly to that box.
     */
    fun shouldTranslateEntireScreen(
        prefTranslateEntireScreen: Boolean,
        userModifiedSelectionInSession: Boolean
    ): Boolean = prefTranslateEntireScreen && !userModifiedSelectionInSession

    /**
     * Pure geometric check (JVM unit-testable without Android framework).
     * Returns true if the block's center lies within the expanded selection region, OR
     * at least [minOverlapRatio] (default 50%) of the block's area overlaps the region.
     */
    fun isBoxWithinRegion(
        boxLeft: Float,
        boxTop: Float,
        boxRight: Float,
        boxBottom: Float,
        regionLeft: Float,
        regionTop: Float,
        regionRight: Float,
        regionBottom: Float,
        marginPx: Float = 0f,
        minOverlapRatio: Float = MIN_OVERLAP_RATIO
    ): Boolean {
        val bw = boxRight - boxLeft
        val bh = boxBottom - boxTop
        if (bw <= 0f || bh <= 0f) return false

        val expLeft = regionLeft - marginPx
        val expTop = regionTop - marginPx
        val expRight = regionRight + marginPx
        val expBottom = regionBottom + marginPx
        if (expRight <= expLeft || expBottom <= expTop) return false

        val centerX = (boxLeft + boxRight) * 0.5f
        val centerY = (boxTop + boxBottom) * 0.5f
        if (centerX in expLeft..expRight && centerY in expTop..expBottom) {
            return true
        }

        val overlapW = min(boxRight, expRight) - max(boxLeft, expLeft)
        val overlapH = min(boxBottom, expBottom) - max(boxTop, expTop)
        if (overlapW <= 0f || overlapH <= 0f) return false

        val overlapArea = overlapW * overlapH
        val boxArea = bw * bh
        return (overlapArea / boxArea) >= minOverlapRatio
    }

    /**
     * Strict geometric guard for Accessibility / AssistStructure fallback blocks.
     * Prevents oversized container / WebView nodes that merely intersect the selection frame
     * from leaking full-screen text into a region-scoped translation or detection pass.
     */
    fun isFallbackBoxStrictlyWithinRegion(
        boxLeft: Float,
        boxTop: Float,
        boxRight: Float,
        boxBottom: Float,
        regionLeft: Float,
        regionTop: Float,
        regionRight: Float,
        regionBottom: Float,
        marginPx: Float = 0f
    ): Boolean {
        val bw = boxRight - boxLeft
        val bh = boxBottom - boxTop
        val rw = regionRight - regionLeft
        val rh = regionBottom - regionTop
        if (bw <= 0f || bh <= 0f || rw <= 0f || rh <= 0f) return false

        val boxArea = bw * bh
        val regionArea = rw * rh
        if (boxArea > regionArea * MAX_FALLBACK_AREA_RATIO) return false
        if (bw > rw * MAX_FALLBACK_AXIS_RATIO && bh > rh * 1.15f) return false
        if (bh > rh * MAX_FALLBACK_AXIS_RATIO && bw > rw * 1.15f) return false

        return isBoxWithinRegion(
            boxLeft = boxLeft,
            boxTop = boxTop,
            boxRight = boxRight,
            boxBottom = boxBottom,
            regionLeft = regionLeft,
            regionTop = regionTop,
            regionRight = regionRight,
            regionBottom = regionBottom,
            marginPx = marginPx,
            minOverlapRatio = FALLBACK_MIN_OVERLAP_RATIO
        )
    }

    fun filterBlocksInRegion(
        blocks: List<TextBlockResult>,
        regionBounds: RectF,
        marginPx: Float = 0f
    ): List<TextBlockResult> {
        if (blocks.isEmpty() || regionBounds.isEmpty) return emptyList()
        return blocks.filter { block ->
            val b = block.boundingBox
            isBoxWithinRegion(
                boxLeft = b.left,
                boxTop = b.top,
                boxRight = b.right,
                boxBottom = b.bottom,
                regionLeft = regionBounds.left,
                regionTop = regionBounds.top,
                regionRight = regionBounds.right,
                regionBottom = regionBounds.bottom,
                marginPx = marginPx
            )
        }
    }

    fun filterFallbackBlocksInRegion(
        blocks: List<TextBlockResult>,
        regionBounds: RectF,
        marginPx: Float = 0f
    ): List<TextBlockResult> {
        if (blocks.isEmpty() || regionBounds.isEmpty) return emptyList()
        return blocks.filter { block ->
            val b = block.boundingBox
            isFallbackBoxStrictlyWithinRegion(
                boxLeft = b.left,
                boxTop = b.top,
                boxRight = b.right,
                boxBottom = b.bottom,
                regionLeft = regionBounds.left,
                regionTop = regionBounds.top,
                regionRight = regionBounds.right,
                regionBottom = regionBounds.bottom,
                marginPx = marginPx
            )
        }
    }
}
