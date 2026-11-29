package com.bubble.screentools.ui.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import com.bubble.screentools.model.TextAlignMode
import com.bubble.screentools.model.TranslatedBlock
import com.bubble.screentools.model.TranslationOverlayStyle

/**
 * Seamless In-Place Adaptive Translation Renderer (Issue #7).
 * - ADAPTIVE_COVER: Masks original text seamlessly using sampled local background color / gradient,
 *   renders WCAG-guarded adaptive text color, preserves estimated bold weight & alignment, and
 *   binary-searches optimal font size so translated text fits naturally in place.
 * - SEMI_TRANSPARENT_BOX: Classic high-contrast dark card fallback for users who prefer dark boxes.
 */
class TranslationOverlayRenderer @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var blocks: List<TranslatedBlock> = emptyList()
    private var showOriginal: Boolean = false
    private var overlayStyle: TranslationOverlayStyle = TranslationOverlayStyle.ADAPTIVE_COVER

    private val density = resources.displayMetrics.density
    private val classicBoxRadiusPx = 6f * density
    private val adaptiveBoxRadiusPx = 4f * density
    private val classicPadPx = 4f * density
    private val adaptivePadPx = 2.5f * density
    private val seamlessBleedPx = 2.5f * density

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(236, 32, 33, 36)
    }

    private val softFeatherPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * density
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = Color.argb(95, 66, 165, 245)
    }

    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13f * density
    }

    fun setTranslations(
        translatedBlocks: List<TranslatedBlock>,
        showOriginalText: Boolean,
        style: TranslationOverlayStyle
    ) {
        blocks = translatedBlocks
        showOriginal = showOriginalText
        overlayStyle = style
        invalidate()
    }

    fun clear() {
        blocks = emptyList()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (blocks.isEmpty()) return

        for (block in blocks) {
            val content = if (showOriginal) block.originalText else block.translatedText
            if (content.isBlank()) continue
            val box = RectF(block.boundingBox)
            if (box.width() < 14f || box.height() < 10f) continue

            val adaptive = block.adaptiveStyle
            val useSeamless = overlayStyle == TranslationOverlayStyle.ADAPTIVE_COVER && adaptive != null

            if (useSeamless && adaptive != null) {
                drawSeamlessInPlaceBlock(canvas, content, box, adaptive)
            } else {
                drawClassicBoxBlock(canvas, content, box)
            }
        }
    }

    private fun drawSeamlessInPlaceBlock(
        canvas: Canvas,
        content: String,
        box: RectF,
        adaptive: com.bubble.screentools.model.AdaptiveBlockStyle
    ) {
        textPaint.color = adaptive.textColor
        textPaint.typeface = if (adaptive.isBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT

        val maskRect = RectF(
            (box.left - seamlessBleedPx).coerceAtLeast(0f),
            (box.top - seamlessBleedPx).coerceAtLeast(0f),
            (box.right + seamlessBleedPx).coerceAtMost(width.toFloat().coerceAtLeast(box.right)),
            (box.bottom + seamlessBleedPx).coerceAtMost(height.toFloat().coerceAtLeast(box.bottom))
        )

        val availableW = (maskRect.width() - adaptivePadPx * 2f).toInt().coerceAtLeast(24)
        val maxTargetH = (maskRect.height() - adaptivePadPx * 2f).coerceAtLeast(14f)
        val alignment = when (adaptive.alignment) {
            TextAlignMode.CENTER -> Layout.Alignment.ALIGN_CENTER
            TextAlignMode.END -> Layout.Alignment.ALIGN_OPPOSITE
            TextAlignMode.START -> Layout.Alignment.ALIGN_NORMAL
        }
        val layout = buildBinarySearchFitLayout(
            text = content,
            maxWidthPx = availableW,
            maxHeightPx = maxTargetH,
            alignment = alignment
        )

        // Expand slightly downward only if translated text still exceeds box at minimum readable size
        val drawRect = RectF(
            maskRect.left,
            maskRect.top,
            maxOf(maskRect.right, maskRect.left + layout.width + adaptivePadPx * 2f),
            maxOf(maskRect.bottom, maskRect.top + layout.height + adaptivePadPx * 2f)
        )

        if (adaptive.isGradient) {
            bgPaint.shader = LinearGradient(
                drawRect.left, drawRect.top,
                drawRect.left, drawRect.bottom,
                adaptive.bgColor, adaptive.bgColorEnd,
                Shader.TileMode.CLAMP
            )
        } else {
            bgPaint.shader = null
            bgPaint.color = adaptive.bgColor
        }
        canvas.drawRoundRect(drawRect, adaptiveBoxRadiusPx, adaptiveBoxRadiusPx, bgPaint)
        bgPaint.shader = null

        // Subtle semi-transparent edge feather to blend smoothly into surrounding screen pixels
        softFeatherPaint.color = (adaptive.bgColor and 0x00FFFFFF) or (0x88 shl 24)
        canvas.drawRoundRect(drawRect, adaptiveBoxRadiusPx, adaptiveBoxRadiusPx, softFeatherPaint)

        // Vertically center the translated text inside the original masked bounding box
        val extraV = ((drawRect.height() - adaptivePadPx * 2f) - layout.height).coerceAtLeast(0f) / 2f
        canvas.save()
        canvas.translate(drawRect.left + adaptivePadPx, drawRect.top + adaptivePadPx + extraV)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun drawClassicBoxBlock(
        canvas: Canvas,
        content: String,
        box: RectF
    ) {
        bgPaint.shader = null
        bgPaint.color = when (overlayStyle) {
            TranslationOverlayStyle.ADAPTIVE_COVER -> Color.argb(236, 32, 33, 36)
            TranslationOverlayStyle.SEMI_TRANSPARENT_BOX -> Color.argb(196, 18, 24, 38)
        }
        textPaint.color = Color.WHITE
        textPaint.typeface = Typeface.DEFAULT

        val availableW = (box.width() - classicPadPx * 2f).toInt().coerceAtLeast(24)
        val layout = buildBinarySearchFitLayout(
            text = content,
            maxWidthPx = availableW,
            maxHeightPx = (box.height() - classicPadPx * 2f).coerceAtLeast(14f),
            alignment = Layout.Alignment.ALIGN_NORMAL
        )

        val drawRect = RectF(
            box.left,
            box.top,
            maxOf(box.right, box.left + layout.width + classicPadPx * 2f),
            maxOf(box.bottom, box.top + layout.height + classicPadPx * 2f)
        )
        canvas.drawRoundRect(drawRect, classicBoxRadiusPx, classicBoxRadiusPx, bgPaint)
        canvas.drawRoundRect(drawRect, classicBoxRadiusPx, classicBoxRadiusPx, borderPaint)

        canvas.save()
        canvas.translate(drawRect.left + classicPadPx, drawRect.top + classicPadPx)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun buildBinarySearchFitLayout(
        text: String,
        maxWidthPx: Int,
        maxHeightPx: Float,
        alignment: Layout.Alignment
    ): StaticLayout {
        val minSize = 8.5f * density
        val maxSize = (maxHeightPx * 0.85f).coerceIn(minSize, 26f * density)

        var lo = minSize
        var hi = maxSize
        var bestLayout: StaticLayout? = null

        repeat(8) {
            val mid = (lo + hi) * 0.5f
            textPaint.textSize = mid
            val candidate = StaticLayout.Builder
                .obtain(text, 0, text.length, textPaint, maxWidthPx)
                .setAlignment(alignment)
                .setIncludePad(false)
                .build()
            if (candidate.height <= maxHeightPx + 1f) {
                bestLayout = candidate
                lo = mid
            } else {
                hi = mid
            }
        }

        if (bestLayout != null) return bestLayout!!
        textPaint.textSize = minSize
        return StaticLayout.Builder
            .obtain(text, 0, text.length, textPaint, maxWidthPx)
            .setAlignment(alignment)
            .setIncludePad(false)
            .build()
    }
}
