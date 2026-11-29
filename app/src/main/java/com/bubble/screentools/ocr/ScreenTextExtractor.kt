package com.bubble.screentools.ocr

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.graphics.RectF
import android.view.accessibility.AccessibilityNodeInfo
import com.bubble.screentools.model.SelectionRegion
import com.bubble.screentools.model.TextBlockResult

/**
 * Hybrid Screen Text Extractor:
 * Primary Engine -> AccessibilityNodeInfo tree via getRootInActiveWindow().
 * Skips password/sensitive nodes strictly.
 */
class ScreenTextExtractor {

    fun extractFromAccessibilityTree(
        service: AccessibilityService?,
        region: SelectionRegion,
        entireScreen: Boolean
    ): List<TextBlockResult> {
        val root = runCatching { service?.rootInActiveWindow }.getOrNull() ?: return emptyList()
        val results = mutableListOf<TextBlockResult>()
        val seenTexts = HashSet<String>()

        try {
            traverseNode(root, region, entireScreen, results, seenTexts)
        } finally {
            @Suppress("DEPRECATION")
            runCatching { root.recycle() }
        }
        return results
    }

    private fun traverseNode(
        node: AccessibilityNodeInfo,
        region: SelectionRegion,
        entireScreen: Boolean,
        out: MutableList<TextBlockResult>,
        seen: MutableSet<String>
    ) {
        // Privacy safeguard: never read password fields
        if (node.isPassword) return

        if (node.isVisibleToUser) {
            val hasDirectText = !node.text.isNullOrBlank()
            // Never extract contentDescription from container views (e.g. WebView/ScrollView) -> prevents giant empty boxes
            val rawText = when {
                hasDirectText -> node.text?.toString()?.trim()
                node.childCount == 0 -> node.contentDescription?.toString()?.trim()
                else -> null
            }
            if (!rawText.isNullOrEmpty() && rawText.length <= 600) {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                val rectF = RectF(bounds)
                val withinScope = entireScreen || TextBlockRegionFilter.isFallbackBoxStrictlyWithinRegion(
                    boxLeft = rectF.left,
                    boxTop = rectF.top,
                    boxRight = rectF.right,
                    boxBottom = rectF.bottom,
                    regionLeft = region.bounds.left,
                    regionTop = region.bounds.top,
                    regionRight = region.bounds.right,
                    regionBottom = region.bounds.bottom,
                    marginPx = 8f
                )
                val key = "$rawText@${bounds.left},${bounds.top}"
                if (withinScope && bounds.width() > 6 && bounds.height() > 6 && seen.add(key)) {
                    out.add(
                        TextBlockResult(
                            text = rawText,
                            boundingBox = rectF,
                            fromAccessibility = true
                        )
                    )
                }
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try {
                traverseNode(child, region, entireScreen, out, seen)
            } finally {
                @Suppress("DEPRECATION")
                runCatching { child.recycle() }
            }
        }
    }
}
