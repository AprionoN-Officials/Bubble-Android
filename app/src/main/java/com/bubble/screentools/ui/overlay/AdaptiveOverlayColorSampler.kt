package com.bubble.screentools.ui.overlay

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.os.Build
import com.bubble.screentools.model.AdaptiveBlockStyle
import com.bubble.screentools.model.TextAlignMode
import com.bubble.screentools.model.TranslatedBlock
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pixel-accurate Adaptive In-Place Overlay Sampler (Issue #7).
 * - Samples an outer border ring around each translated bounding box from the in-memory screenshot
 *   to compute a robust median background color (and smooth gradient when top/bottom tones differ).
 * - Samples contrasting interior glyph pixels to preserve original text color polarity and estimate
 *   bold weight from ink density.
 * - Enforces WCAG 2.1 contrast ratio (>= 4.5:1) so translated text is always effortlessly readable.
 */
object AdaptiveOverlayColorSampler {

    const val MIN_WCAG_CONTRAST = 4.5
    private const val FALLBACK_DARK_TEXT = 0xFF111318.toInt()
    private const val FALLBACK_LIGHT_TEXT = 0xFFF8FAFC.toInt()

    fun enrichWithAdaptiveStyles(
        blocks: List<TranslatedBlock>,
        snapshot: Bitmap?,
        viewWidth: Int,
        viewHeight: Int
    ): List<TranslatedBlock> {
        if (blocks.isEmpty() || snapshot == null || snapshot.isRecycled) return blocks
        val readable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && snapshot.config == Bitmap.Config.HARDWARE) {
            runCatching { snapshot.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return blocks
        } else {
            snapshot
        }
        try {
            val scaleX = if (viewWidth > 0) readable.width.toFloat() / viewWidth.toFloat() else 1f
            val scaleY = if (viewHeight > 0) readable.height.toFloat() / viewHeight.toFloat() else 1f
            return blocks.map { block ->
                val style = sampleBlockStyle(readable, block.boundingBox, scaleX, scaleY)
                block.copy(adaptiveStyle = style)
            }
        } finally {
            if (readable !== snapshot && !readable.isRecycled) {
                readable.recycle()
            }
        }
    }

    private fun sampleBlockStyle(
        bitmap: Bitmap,
        viewBox: RectF,
        scaleX: Float,
        scaleY: Float
    ): AdaptiveBlockStyle {
        val bw = bitmap.width
        val bh = bitmap.height
        val left = (viewBox.left * scaleX).roundToInt().coerceIn(0, bw - 1)
        val top = (viewBox.top * scaleY).roundToInt().coerceIn(0, bh - 1)
        val right = (viewBox.right * scaleX).roundToInt().coerceIn(left + 1, bw)
        val bottom = (viewBox.bottom * scaleY).roundToInt().coerceIn(top + 1, bh)

        val ringOffset = max(2, min(6, ((bottom - top) * 0.14f).roundToInt()))
        val topColors = ArrayList<Int>(24)
        val bottomColors = ArrayList<Int>(24)
        val sideColors = ArrayList<Int>(24)

        val stepX = max(1, (right - left) / 14)
        val yTop = (top - ringOffset).coerceIn(0, bh - 1)
        val yBot = (bottom + ringOffset).coerceIn(0, bh - 1)
        var x = left
        while (x < right) {
            topColors.add(bitmap.getPixel(x, yTop))
            bottomColors.add(bitmap.getPixel(x, yBot))
            x += stepX
        }

        val stepY = max(1, (bottom - top) / 8)
        val xLeft = (left - ringOffset).coerceIn(0, bw - 1)
        val xRight = (right + ringOffset).coerceIn(0, bw - 1)
        var y = top
        while (y < bottom) {
            sideColors.add(bitmap.getPixel(xLeft, y))
            sideColors.add(bitmap.getPixel(xRight, y))
            y += stepY
        }

        val allRing = ArrayList<Int>(topColors.size + bottomColors.size + sideColors.size).apply {
            addAll(topColors)
            addAll(bottomColors)
            addAll(sideColors)
        }

        val bgMedian = medianRgb(allRing)
        val bgTop = if (topColors.isNotEmpty()) medianRgb(topColors) else bgMedian
        val bgBottom = if (bottomColors.isNotEmpty()) medianRgb(bottomColors) else bgMedian
        val topBotDiff = colorDistance(bgTop, bgBottom)
        val isGradient = topBotDiff in 16f..95f
        val effectiveBgStart = if (isGradient) bgTop else bgMedian
        val effectiveBgEnd = if (isGradient) bgBottom else bgMedian

        // Sample interior pixels to estimate glyph color & ink density (for Bold estimation)
        val fgCandidates = ArrayList<Int>(64)
        var totalInterior = 0
        var inkPixels = 0
        val inStepX = max(1, (right - left) / 18)
        val inStepY = max(1, (bottom - top) / 10)
        var iy = top + 1
        while (iy < bottom - 1) {
            var ix = left + 1
            while (ix < right - 1) {
                val px = bitmap.getPixel(ix, iy)
                totalInterior++
                if (colorDistance(px, bgMedian) >= 44f) {
                    inkPixels++
                    fgCandidates.add(px)
                }
                ix += inStepX
            }
            iy += inStepY
        }

        val sampledFg = if (fgCandidates.size >= 4) medianRgb(fgCandidates) else null
        val safeFg = ensureWcagContrast(sampledFg, bgMedian, MIN_WCAG_CONTRAST)
        val inkDensity = if (totalInterior > 0) inkPixels.toFloat() / totalInterior.toFloat() else 0f
        val isBold = estimateIsBold(inkDensity, (bottom - top).toFloat())

        // Simple alignment heuristic: narrow centered banners/headings near horizontal screen center
        val boxCenterRatio = viewBox.centerX() / max(1f, (bw / max(0.01f, scaleX)))
        val boxWidthRatio = viewBox.width() / max(1f, (bw / max(0.01f, scaleX)))
        val alignment = if (abs(boxCenterRatio - 0.5f) < 0.06f && boxWidthRatio < 0.65f) {
            TextAlignMode.CENTER
        } else {
            TextAlignMode.START
        }

        return AdaptiveBlockStyle(
            bgColor = effectiveBgStart,
            bgColorEnd = effectiveBgEnd,
            isGradient = isGradient,
            textColor = safeFg,
            isBold = isBold,
            alignment = alignment
        )
    }

    // --- Pure-Kotlin color & WCAG 2.1 math (100% JVM unit-testable) ---

    fun medianRgb(colors: List<Int>): Int {
        if (colors.isEmpty()) return 0xFF202124.toInt()
        val rs = IntArray(colors.size) { (colors[it] shr 16) and 0xFF }.apply { sort() }
        val gs = IntArray(colors.size) { (colors[it] shr 8) and 0xFF }.apply { sort() }
        val bs = IntArray(colors.size) { colors[it] and 0xFF }.apply { sort() }
        val mid = colors.size / 2
        return (0xFF shl 24) or (rs[mid] shl 16) or (gs[mid] shl 8) or bs[mid]
    }

    fun colorDistance(c1: Int, c2: Int): Float {
        val dr = ((c1 shr 16) and 0xFF) - ((c2 shr 16) and 0xFF)
        val dg = ((c1 shr 8) and 0xFF) - ((c2 shr 8) and 0xFF)
        val db = (c1 and 0xFF) - (c2 and 0xFF)
        return sqrt((dr * dr + dg * dg + db * db).toFloat())
    }

    fun relativeLuminance(argb: Int): Double {
        fun channel(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        val r = channel((argb shr 16) and 0xFF)
        val g = channel((argb shr 8) and 0xFF)
        val b = channel(argb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    fun contrastRatio(fgArgb: Int, bgArgb: Int): Double {
        val l1 = relativeLuminance(fgArgb)
        val l2 = relativeLuminance(bgArgb)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    fun ensureWcagContrast(
        candidateFg: Int?,
        bgArgb: Int,
        minRatio: Double = MIN_WCAG_CONTRAST
    ): Int {
        if (candidateFg != null) {
            val opaqueFg = candidateFg or 0xFF000000.toInt()
            if (contrastRatio(opaqueFg, bgArgb) >= minRatio) {
                return opaqueFg
            }
            // Try gently pushing candidate toward high-contrast dark or light while retaining hue
            val bgLum = relativeLuminance(bgArgb)
            val targetPole = if (bgLum > 0.36) FALLBACK_DARK_TEXT else FALLBACK_LIGHT_TEXT
            for (step in 1..5) {
                val blended = blendRgb(opaqueFg, targetPole, step * 0.18f)
                if (contrastRatio(blended, bgArgb) >= minRatio) {
                    return blended
                }
            }
        }
        val darkRatio = contrastRatio(FALLBACK_DARK_TEXT, bgArgb)
        val lightRatio = contrastRatio(FALLBACK_LIGHT_TEXT, bgArgb)
        return if (darkRatio >= lightRatio) FALLBACK_DARK_TEXT else FALLBACK_LIGHT_TEXT
    }

    fun blendRgb(c1: Int, c2: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val r = (((c1 shr 16) and 0xFF) * (1f - t) + ((c2 shr 16) and 0xFF) * t).roundToInt()
        val g = (((c1 shr 8) and 0xFF) * (1f - t) + ((c2 shr 8) and 0xFF) * t).roundToInt()
        val b = ((c1 and 0xFF) * (1f - t) + (c2 and 0xFF) * t).roundToInt()
        return (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
    }

    fun estimateIsBold(inkDensity: Float, boxHeightPx: Float): Boolean {
        return inkDensity >= 0.34f || (inkDensity >= 0.27f && boxHeightPx >= 48f)
    }
}
