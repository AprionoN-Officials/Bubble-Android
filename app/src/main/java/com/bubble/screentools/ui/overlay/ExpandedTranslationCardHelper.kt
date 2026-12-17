package com.bubble.screentools.ui.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.bubble.screentools.R
import com.bubble.screentools.model.TranslatedBlock
import com.bubble.screentools.qr.QrActionHelper

/**
 * Shared floating card for Issue #20 (Tap-to-Expand truncated/tight translation blocks).
 * Attaches cleanly to OverlayRootFrameLayout in both BubbleOverlayController and BubbleAssistantActivity.
 */
class ExpandedTranslationCardHelper(
    private val context: Context,
    private val rootContainer: FrameLayout
) {
    private val density = context.resources.displayMetrics.density
    private var cardContainer: LinearLayout? = null
    private var tvHeader: TextView? = null
    private var tvTranslated: TextView? = null
    private var tvOriginal: TextView? = null
    private var btnCopyTranslated: TextView? = null
    private var btnCopyOriginal: TextView? = null
    private var currentBlock: TranslatedBlock? = null

    fun isVisible(): Boolean = cardContainer?.visibility == View.VISIBLE

    fun dismiss(): Boolean {
        val card = cardContainer ?: return false
        if (card.visibility != View.VISIBLE) return false
        card.visibility = View.GONE
        currentBlock = null
        return true
    }

    fun show(block: TranslatedBlock, isTruncated: Boolean) {
        ensureCardCreated()
        currentBlock = block
        tvHeader?.text = if (isTruncated) {
            context.getString(R.string.overlay_expanded_translation_truncated_title)
        } else {
            context.getString(R.string.overlay_expanded_translation_title)
        }
        tvTranslated?.text = block.translatedText
        tvOriginal?.text = block.originalText
        cardContainer?.visibility = View.VISIBLE
        cardContainer?.bringToFront()
    }

    private fun ensureCardCreated() {
        if (cardContainer != null) return

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            elevation = dp(12f).toFloat()
            isClickable = true
            isFocusable = true
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            background = GradientDrawable().apply {
                setColor(Color.argb(246, 22, 27, 38))
                cornerRadius = dp(18f).toFloat()
                setStroke(dp(1f), Color.argb(90, 100, 181, 246))
            }
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleView = TextView(context).apply {
            setTextColor(Color.parseColor("#90CAF9"))
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeBtn = TextView(context).apply {
            text = "✕"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 15f
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(dp(10f), dp(4f), dp(6f), dp(4f))
            setOnClickListener { dismiss() }
        }
        headerRow.addView(titleView)
        headerRow.addView(closeBtn)
        card.addView(headerRow)

        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8f)
            }
        }
        val contentCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val translatedView = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 15.5f
            setLineSpacing(dp(2f).toFloat(), 1.15f)
            setTextIsSelectable(true)
        }
        val originalLabel = TextView(context).apply {
            text = context.getString(R.string.overlay_original)
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 11.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(0, dp(10f), 0, dp(2f))
        }
        val originalView = TextView(context).apply {
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 13f
            setLineSpacing(dp(1f).toFloat(), 1.12f)
            setTextIsSelectable(true)
        }

        contentCol.addView(translatedView)
        contentCol.addView(originalLabel)
        contentCol.addView(originalView)
        scroll.addView(contentCol)
        card.addView(scroll)

        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(12f)
            }
        }

        val copyOrigBtn = makeActionChip(
            label = context.getString(R.string.overlay_copy_original),
            bgColor = Color.parseColor("#263248"),
            textColor = Color.parseColor("#E2E8F0")
        ) {
            val text = currentBlock?.originalText.orEmpty()
            if (text.isNotBlank()) {
                QrActionHelper.copyToClipboard(
                    context,
                    context.getString(R.string.overlay_label_original_text),
                    text
                )
            }
        }
        val copyTransBtn = makeActionChip(
            label = context.getString(R.string.overlay_copy_translation),
            bgColor = Color.parseColor("#1976D2"),
            textColor = Color.WHITE
        ) {
            val text = currentBlock?.translatedText.orEmpty()
            if (text.isNotBlank()) {
                QrActionHelper.copyToClipboard(
                    context,
                    context.getString(R.string.overlay_label_translated_text),
                    text
                )
            }
        }.apply {
            (layoutParams as? LinearLayout.LayoutParams)?.marginStart = dp(8f)
        }

        actionRow.addView(copyOrigBtn)
        actionRow.addView(copyTransBtn)
        card.addView(actionRow)

        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply {
            marginStart = dp(16f)
            marginEnd = dp(16f)
            bottomMargin = dp(112f)
        }

        rootContainer.addView(card, lp)
        cardContainer = card
        tvHeader = titleView
        tvTranslated = translatedView
        tvOriginal = originalView
        btnCopyTranslated = copyTransBtn
        btnCopyOriginal = copyOrigBtn
    }

    private fun makeActionChip(
        label: String,
        bgColor: Int,
        textColor: Int,
        onClick: () -> Unit
    ): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(textColor)
            textSize = 12.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = dp(10f).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { onClick() }
        }
    }

    private fun dp(v: Float): Int = (v * density).toInt()
}
