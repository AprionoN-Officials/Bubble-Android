package com.bubble.screentools.ui.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.bubble.screentools.model.TextBlockResult
import com.bubble.screentools.util.ScreenLinkDetector

/**
 * Interactive text & link highlight overlay (Live Text / Select & Copy without Google Lens).
 * Scopes highlights to the active selection region when provided, dims outside the scope,
 * and distinguishes URL/link blocks with cyan accent framing and an underline indicator.
 */
class SelectableTextOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    interface OnTextSelectionChangedListener {
        fun onTextSelectionChanged(selectedBlocks: List<TextBlockResult>, combinedText: String)
    }

    var listener: OnTextSelectionChangedListener? = null

    private var blocks: List<TextBlockResult> = emptyList()
    private var scopeBounds: RectF? = null
    private var linkBlockIndices: Set<Int> = emptySet()
    private val selectedIndices = LinkedHashSet<Int>()

    private val density = resources.displayMetrics.density
    private val cornerRadius = 6f * density
    private val touchExpand = 8f * density
    private val reusableBox = RectF()

    private val dimPaint = Paint().apply {
        color = Color.argb(95, 0, 0, 0)
        style = Paint.Style.FILL
    }

    private val outsideScopeDimPaint = Paint().apply {
        color = Color.argb(145, 0, 0, 0)
        style = Paint.Style.FILL
    }

    private val insideScopeDimPaint = Paint().apply {
        color = Color.argb(42, 0, 0, 0)
        style = Paint.Style.FILL
    }

    private val scopeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(175, 100, 181, 246)
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * density
        pathEffect = DashPathEffect(floatArrayOf(8f * density, 5f * density), 0f)
    }

    private val unselectedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(65, 255, 255, 255)
        style = Paint.Style.FILL
    }

    private val unselectedStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
    }

    private val unselectedLinkFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(72, 0, 188, 212)
        style = Paint.Style.FILL
    }

    private val unselectedLinkStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4DD0E1")
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
    }

    private val linkUnderlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#80DEEA")
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * density
    }

    private val selectedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 33, 150, 243)
        style = Paint.Style.FILL
    }

    private val selectedStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2196F3")
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
    }

    fun setDetectedBlocks(newBlocks: List<TextBlockResult>, scopeRect: RectF? = null) {
        blocks = newBlocks
        scopeBounds = scopeRect?.takeIf { !it.isEmpty }?.let { RectF(it) }
        linkBlockIndices = buildSet {
            newBlocks.forEachIndexed { idx, block ->
                if (ScreenLinkDetector.containsLink(block.text)) {
                    add(idx)
                }
            }
        }
        selectedIndices.clear()
        invalidate()
        notifySelectionChanged()
    }

    fun selectAll() {
        selectedIndices.clear()
        for (i in blocks.indices) {
            selectedIndices.add(i)
        }
        invalidate()
        notifySelectionChanged()
    }

    fun isAllSelected(): Boolean = blocks.isNotEmpty() && selectedIndices.size == blocks.size

    fun clearSelection() {
        selectedIndices.clear()
        invalidate()
        notifySelectionChanged()
    }

    fun getSelectedBlocks(): List<TextBlockResult> {
        return selectedIndices.mapNotNull { blocks.getOrNull(it) }
    }

    fun getCombinedSelectedText(): String {
        return getSelectedBlocks().joinToString("\n") { it.text }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val scope = scopeBounds
        if (scope != null && !scope.isEmpty) {
            // Dim outside the active selection scope so the user clearly sees the scoped area
            val left = scope.left.coerceIn(0f, w)
            val top = scope.top.coerceIn(0f, h)
            val right = scope.right.coerceIn(left, w)
            val bottom = scope.bottom.coerceIn(top, h)
            if (top > 0f) canvas.drawRect(0f, 0f, w, top, outsideScopeDimPaint)
            if (bottom < h) canvas.drawRect(0f, bottom, w, h, outsideScopeDimPaint)
            if (left > 0f) canvas.drawRect(0f, top, left, bottom, outsideScopeDimPaint)
            if (right < w) canvas.drawRect(right, top, w, bottom, outsideScopeDimPaint)
            canvas.drawRect(left, top, right, bottom, insideScopeDimPaint)
            canvas.drawRoundRect(scope, 10f * density, 10f * density, scopeBorderPaint)
        } else {
            canvas.drawRect(0f, 0f, w, h, dimPaint)
        }

        for (i in blocks.indices) {
            reusableBox.set(blocks[i].boundingBox)
            reusableBox.inset(-3f * density, -2f * density)
            val isSelected = selectedIndices.contains(i)
            val isLink = linkBlockIndices.contains(i)

            val fill = when {
                isSelected -> selectedFillPaint
                isLink -> unselectedLinkFillPaint
                else -> unselectedFillPaint
            }
            val stroke = when {
                isSelected -> selectedStrokePaint
                isLink -> unselectedLinkStrokePaint
                else -> unselectedStrokePaint
            }
            canvas.drawRoundRect(reusableBox, cornerRadius, cornerRadius, fill)
            canvas.drawRoundRect(reusableBox, cornerRadius, cornerRadius, stroke)

            if (isLink) {
                val underlineY = reusableBox.bottom - 1.5f * density
                canvas.drawLine(
                    reusableBox.left + 4f * density,
                    underlineY,
                    reusableBox.right - 4f * density,
                    underlineY,
                    linkUnderlinePaint
                )
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val x = event.x
            val y = event.y
            var hitIndex = -1
            for (i in blocks.indices) {
                reusableBox.set(blocks[i].boundingBox)
                reusableBox.inset(-touchExpand, -touchExpand)
                if (reusableBox.contains(x, y)) {
                    hitIndex = i
                    break
                }
            }
            if (hitIndex >= 0) {
                if (selectedIndices.contains(hitIndex)) {
                    selectedIndices.remove(hitIndex)
                } else {
                    selectedIndices.add(hitIndex)
                }
                performClick()
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                invalidate()
                notifySelectionChanged()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun notifySelectionChanged() {
        val selected = getSelectedBlocks()
        listener?.onTextSelectionChanged(selected, selected.joinToString("\n") { it.text })
    }
}
