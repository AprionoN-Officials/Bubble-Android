package com.bubble.screentools.ocr

import android.graphics.RectF
import com.bubble.screentools.model.TextBlockResult
import kotlin.math.abs

/**
 * Pure-Kotlin sanitizer for full-screen & region text detection blocks.
 * Eliminates giant empty container bounding boxes (e.g. WebView/ScrollView contentDescription
 * nodes or malformed Tesseract/ML Kit mega-blocks) and out-of-bounds artifacts so
 * Select Text highlights only genuine readable text lines.
 */
object TextBlockSanitizer {

    fun sanitizeForSelectText(
        blocks: List<TextBlockResult>,
        viewWidth: Float,
        viewHeight: Float
    ): List<TextBlockResult> {
        if (blocks.isEmpty()) return emptyList()
        val safeW = viewWidth.coerceAtLeast(360f)
        val safeH = viewHeight.coerceAtLeast(640f)
        val screenArea = safeW * safeH

        val valid = mutableListOf<TextBlockResult>()
        val seenKeys = HashSet<String>()

        for (block in blocks) {
            val text = block.text.trim()
            if (text.isEmpty()) continue
            if (text.none { it.isLetterOrDigit() }) continue

            val box = block.boundingBox
            if (!box.left.isFinite() || !box.top.isFinite() || !box.right.isFinite() || !box.bottom.isFinite()) {
                continue
            }

            // Clamp to visible screen bounds
            val left = box.left.coerceIn(0f, safeW)
            val top = box.top.coerceIn(0f, safeH)
            val right = box.right.coerceIn(0f, safeW)
            val bottom = box.bottom.coerceIn(0f, safeH)
            val w = right - left
            val h = bottom - top
            if (w < 6f || h < 6f) continue

            val areaRatio = (w * h) / screenArea
            val lineCount = text.count { it == '\n' } + 1

            // Reject giant empty container boxes (Bug #6 root cause)
            if (areaRatio > 0.42f && text.length < 180) continue
            if (areaRatio > 0.65f) continue
            if (lineCount == 1 && h > safeH * 0.22f) continue
            if (block.fromAccessibility && w > safeW * 0.90f && h > safeH * 0.30f) continue

            // Deduplicate overlapping identical text entries
            val dedupKey = "${text.lowercase()}@${(left / 16f).toInt()},${(top / 16f).toInt()}"
            if (!seenKeys.add(dedupKey)) continue

            // Avoid duplicating a container block whose center & text match an existing smaller block
            val duplicateNear = valid.any { existing ->
                existing.text.equals(text, ignoreCase = true) &&
                    abs(existing.boundingBox.centerX() - (left + w / 2f)) < 24f &&
                    abs(existing.boundingBox.centerY() - (top + h / 2f)) < 24f
            }
            if (duplicateNear) continue

            valid.add(
                block.copy(
                    text = text,
                    boundingBox = RectF(left, top, right, bottom)
                )
            )
        }

        // Sort top-to-bottom, then left-to-right for natural Select All reading order
        return valid.sortedWith(
            compareBy<TextBlockResult>({ (it.boundingBox.top / 20f).toInt() }, { it.boundingBox.left })
        )
    }
}
