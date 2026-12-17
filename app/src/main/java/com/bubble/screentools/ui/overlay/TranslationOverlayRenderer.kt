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
import android.text.TextUtils
import android.util.AttributeSet
import android.view.View
import com.bubble.screentools.model.TextAlignMode
import com.bubble.screentools.model.TranslatedBlock
import com.bubble.screentools.model.TranslationOverlayStyle

/**
 * Seamless In-Place Adaptive Translation Renderer (Issue #7 & Issue #20).
 * - ADAPTIVE_COVER: Masks original text seamlessly using sampled local background color / gradient,
 *   renders WCAG-guarded adaptive text color, preserves estimated bold weight & alignment, and
 *   binary-searches optimal font size above a readable 10.5dp floor.
 * - Issue #20 Fallback: When text would shrink below the readable floor in tight UI controls,
 *   keeps the original box bounds intact with ellipsized preview + subtle expand cue so neighboring
 *   controls stay clear, and exposes hitTestBlock(x, y) for tap-to-expand.
 * - SEMI_TRANSPARENT_BOX: Classic high-contrast dark card fallback for users who prefer dark boxes.
 */
class TranslationOverlayRenderer @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    data class RenderedBlockHit(
        val rect: RectF,
        val block: TranslatedBlock,
        val isTruncated: Boolean
    )

    internal data class FitLayoutResult(
        val layout: StaticLayout,
        val isTruncated: Boolean
    )

    private var blocks: List<TranslatedBlock> = emptyList()
    private var showOriginal: Boolean = false
    private var overlayStyle: TranslationOverlayStyle = TranslationOverlayStyle.ADAPTIVE_COVER
    private val renderedHits = ArrayList<RenderedBlockHit>()

    private val density = resources.displayMetrics.density
    private val minReadableSizePx = 10.5f * density
    private val tapSlopPx = 6f * density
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

    private val expandCuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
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
        renderedHits.clear()
        invalidate()
    }

    fun clear() {
        blocks = emptyList()
        renderedHits.clear()
        invalidate()
    }

    fun hasRenderedBlocks(): Boolean = renderedHits.isNotEmpty()

    /**
     * Hit-tests a clean tap coordinate against currently rendered translation blocks.
     * Prefers truncated blocks when tight controls are adjacent.
     */
    fun hitTestBlock(x: Float, y: Float): RenderedBlockHit? {
        if (renderedHits.isEmpty()) return null
        var bestMatch: RenderedBlockHit? = null
        for (hit in renderedHits) {
            val expanded = RectF(
                hit.rect.left - tapSlopPx,
                hit.rect.top - tapSlopPx,
                hit.rect.right + tapSlopPx,
                hit.rect.bottom + tapSlopPx
            )
            if (expanded.contains(x, y)) {
                if (hit.isTruncated) return hit
                if (bestMatch == null) bestMatch = hit
            }
        }
        return bestMatch
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        renderedHits.clear()
        if (blocks.isEmpty()) return

        for (block in blocks) {
            val content = if (showOriginal) block.originalText else block.translatedText
            if (content.isBlank()) continue
            if (!showOriginal && com.bubble.screentools.translation.TranslationTextValidator.shouldSkipOverlayRender(
                    block.originalText,
                    block.translatedText
                )
            ) {
                continue
            }
            val box = RectF(block.boundingBox)
            if (box.width() < 14f || box.height() < 10f) continue

            val adaptive = block.adaptiveStyle
            val useSeamless = overlayStyle == TranslationOverlayStyle.ADAPTIVE_COVER && adaptive != null

            val hit = if (useSeamless && adaptive != null) {
                drawSeamlessInPlaceBlock(canvas, block, content, box, adaptive)
            } else {
                drawClassicBoxBlock(canvas, block, content, box)
            }
            renderedHits.add(hit)
        }
    }

    private fun drawSeamlessInPlaceBlock(
        canvas: Canvas,
        block: TranslatedBlock,
        content: String,
        box: RectF,
        adaptive: com.bubble.screentools.model.AdaptiveBlockStyle
    ): RenderedBlockHit {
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
        val fit = buildBinarySearchFitLayout(
            text = content,
            maxWidthPx = availableW,
            maxHeightPx = maxTargetH,
            alignment = alignment
        )
        val layout = fit.layout

        // Issue #20: Keep truncated tight UI blocks strictly inside maskRect so neighboring controls stay clear
        val drawRect = if (fit.isTruncated) {
            RectF(maskRect)
        } else {
            RectF(
                maskRect.left,
                maskRect.top,
                maxOf(maskRect.right, maskRect.left + layout.width + adaptivePadPx * 2f),
                maxOf(maskRect.bottom, maskRect.top + layout.height + adaptivePadPx * 2f)
            )
        }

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
        canvas.clipRect(drawRect)
        canvas.translate(drawRect.left + adaptivePadPx, drawRect.top + adaptivePadPx + extraV)
        layout.draw(canvas)
        canvas.restore()

        if (fit.isTruncated) {
            drawTruncatedExpandCue(canvas, drawRect, adaptive.textColor)
        }
        return RenderedBlockHit(drawRect, block, fit.isTruncated)
    }

    private fun drawClassicBoxBlock(
        canvas: Canvas,
        block: TranslatedBlock,
        content: String,
        box: RectF
    ): RenderedBlockHit {
        bgPaint.shader = null
        bgPaint.color = when (overlayStyle) {
            TranslationOverlayStyle.ADAPTIVE_COVER -> Color.argb(236, 32, 33, 36)
            TranslationOverlayStyle.SEMI_TRANSPARENT_BOX -> Color.argb(196, 18, 24, 38)
        }
        textPaint.color = Color.WHITE
        textPaint.typeface = Typeface.DEFAULT

        val availableW = (box.width() - classicPadPx * 2f).toInt().coerceAtLeast(24)
        val maxTargetH = (box.height() - classicPadPx * 2f).coerceAtLeast(14f)
        val fit = buildBinarySearchFitLayout(
            text = content,
            maxWidthPx = availableW,
            maxHeightPx = maxTargetH,
            alignment = Layout.Alignment.ALIGN_NORMAL
        )
        val layout = fit.layout

        val drawRect = if (fit.isTruncated) {
            RectF(box)
        } else {
            RectF(
                box.left,
                box.top,
                maxOf(box.right, box.left + layout.width + classicPadPx * 2f),
                maxOf(box.bottom, box.top + layout.height + classicPadPx * 2f)
            )
        }
        canvas.drawRoundRect(drawRect, classicBoxRadiusPx, classicBoxRadiusPx, bgPaint)
        canvas.drawRoundRect(drawRect, classicBoxRadiusPx, classicBoxRadiusPx, borderPaint)

        val extraV = ((drawRect.height() - classicPadPx * 2f) - layout.height).coerceAtLeast(0f) / 2f
        canvas.save()
        canvas.clipRect(drawRect)
        canvas.translate(drawRect.left + classicPadPx, drawRect.top + classicPadPx + extraV)
        layout.draw(canvas)
        canvas.restore()

        if (fit.isTruncated) {
            drawTruncatedExpandCue(canvas, drawRect, Color.WHITE)
        }
        return RenderedBlockHit(drawRect, block, fit.isTruncated)
    }

    private fun drawTruncatedExpandCue(canvas: Canvas, rect: RectF, tintColor: Int) {
        expandCuePaint.color = (tintColor and 0x00FFFFFF) or (0xB8 shl 24)
        val r = 2.2f * density
        val cx = rect.right - 4.5f * density
        val cy = rect.bottom - 4.5f * density
        canvas.drawCircle(cx, cy, r, expandCuePaint)
    }

    internal fun buildBinarySearchFitLayout(
        text: String,
        maxWidthPx: Int,
        maxHeightPx: Float,
        alignment: Layout.Alignment
    ): FitLayoutResult {
        val minSize = minReadableSizePx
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

        if (bestLayout != null) {
            return FitLayoutResult(bestLayout!!, isTruncated = false)
        }

        // Readable floor fallback: clamp lines and ellipsize so text remains legible and within bounds
        textPaint.textSize = minSize
        val fm = textPaint.fontMetrics
        val singleLineH = (fm.descent - fm.ascent).coerceAtLeast(minSize)
        val allowedLines = (maxHeightPx / singleLineH).toInt().coerceAtLeast(1)
        val clamped = StaticLayout.Builder
            .obtain(text, 0, text.length, textPaint, maxWidthPx)
            .setAlignment(alignment)
            .setIncludePad(false)
            .setMaxLines(allowedLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
        val truncated = isLayoutEllipsized(clamped, text.length)
        return FitLayoutResult(clamped, isTruncated = truncated)
    }

    private fun isLayoutEllipsized(layout: StaticLayout, originalLength: Int): Boolean {
        val lastLine = (layout.lineCount - 1).coerceAtLeast(0)
        return layout.getEllipsisCount(lastLine) > 0 || layout.getLineEnd(lastLine) < originalLength
    }
}
