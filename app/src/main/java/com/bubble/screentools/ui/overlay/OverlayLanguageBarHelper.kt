package com.bubble.screentools.ui.overlay

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.bubble.screentools.R
import com.bubble.screentools.data.BubblePreferences
import com.bubble.screentools.model.ActionMode
import com.bubble.screentools.model.TextBlockResult
import com.bubble.screentools.qr.DetectedQrResult
import com.bubble.screentools.qr.QrActionHelper
import com.bubble.screentools.qr.QrCodeParser
import com.bubble.screentools.theme.ThemeManager
import com.bubble.screentools.translation.SupportedLanguages
import com.bubble.screentools.util.CurrencyRateManager
import com.bubble.screentools.util.ScreenLinkDetector
import com.bubble.screentools.util.SmartContentDetector

/**
 * Bilingual (EN/ID) shared controller for Language Bar, Visual Search Engine Pill,
 * Auto QR Card + Payment Open-With Picker, Auto Link Detection Card (non-blocking, yields to QR),
 * and Full-Screen Live Text & Smart Link Select mode.
 */
class OverlayLanguageBarHelper(
    private val context: Context,
    rootView: View,
    private val preferences: BubblePreferences,
    private val onLanguagePairChanged: () -> Unit,
    private val onSearchEngineChanged: () -> Unit = {},
    private val onTranslateSelectedBlocksRequested: (List<TextBlockResult>) -> Unit = {},
    private val onRequestRescanTextBlocks: (() -> Unit)? = null,
    private val onEnterTextSelectRequested: (() -> Unit)? = null,
    private val onTextSelectStatusHint: ((String?) -> Unit)? = null,
    private val onDismissOverlayRequested: () -> Unit = {},
    private val onSmartDetectionInteraction: () -> Unit = {},
    private val onSmartDetectionFound: (Int) -> Unit = {}
) {
    private val topControlsBar: View = rootView.findViewById(R.id.topControlsBar)
    private val bottomActionRow: View = rootView.findViewById(R.id.bottomActionRow)
    private val bottomControlsPanel: View = rootView.findViewById(R.id.bottomControlsPanel)
    private val btnToggleBottomControls: Button = rootView.findViewById(R.id.btnToggleBottomControls)
    private val baseMenuLabel: String = btnToggleBottomControls.text?.toString()?.trim()?.ifBlank { "Menu" } ?: "Menu"

    private val selectionOverlayView: View = rootView.findViewById(R.id.selectionOverlayView)
    private val selectableTextOverlayView: SelectableTextOverlayView =
        rootView.findViewById(R.id.selectableTextOverlayView)
    private val btnFullScreenSelect: View = rootView.findViewById(R.id.btnFullScreenSelect)
    private val btnSelectTextMode: Button = rootView.findViewById(R.id.btnSelectTextMode)
    private val primaryActionButtonsRow: View = rootView.findViewById(R.id.primaryActionButtonsRow)

    private val selectedTextCard: View = rootView.findViewById(R.id.selectedTextCard)
    private val tvSelectedTextHeader: TextView = rootView.findViewById(R.id.tvSelectedTextHeader)
    private val tvSelectedTextPreview: TextView = rootView.findViewById(R.id.tvSelectedTextPreview)
    private val btnSelectAllText: View = rootView.findViewById(R.id.btnSelectAllText)
    private val btnTextCopy: TextView = rootView.findViewById(R.id.btnTextCopy)
    private val btnTextTranslate: TextView = rootView.findViewById(R.id.btnTextTranslate)
    private val btnTextWebSearch: TextView = rootView.findViewById(R.id.btnTextWebSearch)

    private val languageBarContainer: View = rootView.findViewById(R.id.languageBarContainer)
    private val btnSourceLang: TextView = rootView.findViewById(R.id.btnSourceLang)
    private val btnSwapLang: View = rootView.findViewById(R.id.btnSwapLang)
    private val btnTargetLang: TextView = rootView.findViewById(R.id.btnTargetLang)

    private val searchEngineBarContainer: View = rootView.findViewById(R.id.searchEngineBarContainer)
    private val tvActiveSearchEngine: TextView = rootView.findViewById(R.id.tvActiveSearchEngine)

    private val qrResultCard: View = rootView.findViewById(R.id.qrResultCard)
    private val tvQrBadge: TextView = rootView.findViewById(R.id.tvQrBadge)
    private val tvQrTitle: TextView = rootView.findViewById(R.id.tvQrTitle)
    private val tvQrSubtitle: TextView = rootView.findViewById(R.id.tvQrSubtitle)
    private val btnQrViewAll: TextView = rootView.findViewById(R.id.btnQrViewAll)
    private val btnQrPrimary: TextView = rootView.findViewById(R.id.btnQrPrimaryAction)
    private val btnQrSecondary: TextView = rootView.findViewById(R.id.btnQrSecondaryAction)
    private val btnDismissQr: View = rootView.findViewById(R.id.btnDismissQr)

    private val linkResultCard: View = rootView.findViewById(R.id.linkResultCard)
    private val tvLinkTitle: TextView = rootView.findViewById(R.id.tvLinkTitle)
    private val tvLinkSubtitle: TextView = rootView.findViewById(R.id.tvLinkSubtitle)
    private val btnLinkViewAll: TextView = rootView.findViewById(R.id.btnLinkViewAll)
    private val btnLinkPrimary: TextView = rootView.findViewById(R.id.btnLinkPrimaryAction)
    private val btnLinkSecondary: TextView = rootView.findViewById(R.id.btnLinkSecondaryAction)
    private val btnDismissLink: View = rootView.findViewById(R.id.btnDismissLink)

    private val smartContentCard: View = rootView.findViewById(R.id.smartContentCard)
    private val tvSmartBadge: TextView = rootView.findViewById(R.id.tvSmartBadge)
    private val tvSmartTitle: TextView = rootView.findViewById(R.id.tvSmartTitle)
    private val tvSmartSubtitle: TextView = rootView.findViewById(R.id.tvSmartSubtitle)
    private val btnSmartViewAll: TextView = rootView.findViewById(R.id.btnSmartViewAll)
    private val btnSmartPrimary: TextView = rootView.findViewById(R.id.btnSmartPrimaryAction)
    private val btnSmartSecondary: TextView = rootView.findViewById(R.id.btnSmartSecondaryAction)
    private val btnDismissSmart: View = rootView.findViewById(R.id.btnDismissSmart)

    private val pickerOverlay: View = rootView.findViewById(R.id.languagePickerOverlay)
    private val pickerTitle: TextView = rootView.findViewById(R.id.tvLanguagePickerTitle)
    private val btnPickerCloseIcon: View = rootView.findViewById(R.id.btnPickerCloseIcon)
    private val pickerFilterScroll: View = rootView.findViewById(R.id.pickerFilterScroll)
    private val pickerFilterRow: LinearLayout = rootView.findViewById(R.id.pickerFilterRow)
    private val pickerList: LinearLayout = rootView.findViewById(R.id.languagePickerList)
    private val pickerFooterRow: View = rootView.findViewById(R.id.pickerFooterRow)
    private val btnPickerCopyAll: TextView = rootView.findViewById(R.id.btnPickerCopyAll)
    private val btnPickerDone: TextView = rootView.findViewById(R.id.btnPickerDone)

    // Session-cached offline rate table (avoids repeated JSON parsing on every selection drag)
    private val sessionRateTable: CurrencyRateManager.RateTable = CurrencyRateManager.resolveRateTable(
        cachedJson = preferences.cachedCurrencyRatesJson,
        cachedDate = preferences.cachedCurrencyRatesDate
    )

    var lastDetectedSourceLang: String? = null
    private var activeQr: DetectedQrResult? = null
    private var detectedQrs: List<DetectedQrResult> = emptyList()
    private var snapshotProvider: (() -> Bitmap?)? = null
    private var detectedLinks: List<ScreenLinkDetector.DetectedLink> = emptyList()
    private var detectedSmartItems: List<SmartContentDetector.SmartItem> = emptyList()
    // Single unified dismiss flag per selection: closing X on ANY detection card hides the popup cleanly
    // so a second card NEVER pops up right behind it!
    private var userDismissedSmartPopup: Boolean = false
    private var regionPrefersSmartCard: Boolean = false
    private var selectedLinks: List<ScreenLinkDetector.DetectedLink> = emptyList()
    private var fullScreenTextBlocks: List<TextBlockResult> = emptyList()
    private var activeSelectTextBlocks: List<TextBlockResult> = emptyList()
    private var currentSelectionScopeBounds: RectF? = null
    private var hasHighResRegionDetectionForCurrentScope: Boolean = false
    private var currentMode: ActionMode = preferences.lastActionMode
    private var hasTranslationResult: Boolean = false
    private var userManuallyExpandedControls: Boolean = false
    private var actionButtonsAutoHidden: Boolean = preferences.hideActionButtonsDuringSelection
    private var actionButtonsCountdownRemainingSec: Int = 0
    private var isScanningFullScreenText: Boolean = false
    private val uiHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val reappearActionButtonsRunnable = object : Runnable {
        override fun run() {
            if (isTextSelectMode || hasTranslationResult || !actionButtonsAutoHidden) {
                actionButtonsCountdownRemainingSec = 0
                return
            }
            if (actionButtonsCountdownRemainingSec > 1) {
                actionButtonsCountdownRemainingSec--
                applyControlsVisibility()
                uiHandler.postDelayed(this, 1000L)
            } else {
                actionButtonsCountdownRemainingSec = 0
                actionButtonsAutoHidden = false
                applyControlsVisibility()
            }
        }
    }

    var isTextSelectMode: Boolean = false
        private set

    init {
        refreshLabels()
        tvSelectedTextPreview.movementMethod = LinkMovementMethod.getInstance()

        btnToggleBottomControls.setOnClickListener {
            uiHandler.removeCallbacks(reappearActionButtonsRunnable)
            actionButtonsCountdownRemainingSec = 0
            if (actionButtonsAutoHidden && !hasTranslationResult) {
                actionButtonsAutoHidden = false
                userManuallyExpandedControls = true
            } else {
                userManuallyExpandedControls = !userManuallyExpandedControls
            }
            applyControlsVisibility()
        }

        if (preferences.hideActionButtonsDuringSelection) {
            scheduleActionButtonsReappear()
        }

        btnSelectTextMode.setOnClickListener {
            if (isTextSelectMode) {
                exitTextSelectMode()
            } else {
                val customEnter = onEnterTextSelectRequested
                if (customEnter != null) {
                    customEnter.invoke()
                } else {
                    enterTextSelectMode()
                }
            }
        }

        selectableTextOverlayView.listener = object : SelectableTextOverlayView.OnTextSelectionChangedListener {
            override fun onTextSelectionChanged(selectedBlocks: List<TextBlockResult>, combinedText: String) {
                selectedLinks = ScreenLinkDetector.extractLinks(combinedText)
                if (selectedBlocks.isEmpty()) {
                    // Auto-hide the selected text card & bottom container when nothing is selected
                    // so it NEVER covers selectable text underneath!
                    selectedTextCard.visibility = View.GONE
                    if (isTextSelectMode) {
                        bottomActionRow.visibility = View.GONE
                        onTextSelectStatusHint?.invoke(
                            context.getString(
                                R.string.overlay_tap_text_header_fmt,
                                activeSelectTextBlocks.size
                            )
                        )
                    }
                    tvSelectedTextHeader.text = context.getString(
                        R.string.overlay_tap_text_header_fmt,
                        activeSelectTextBlocks.size
                    )
                    tvSelectedTextPreview.text = context.getString(R.string.overlay_tap_text_hint)
                    btnTextCopy.text = context.getString(R.string.overlay_copy)
                    btnTextWebSearch.text = context.getString(R.string.overlay_web_search)
                } else {
                    if (isTextSelectMode) {
                        bottomActionRow.visibility = View.VISIBLE
                        selectedTextCard.visibility = View.VISIBLE
                        onTextSelectStatusHint?.invoke(null)
                    }
                    if (selectedLinks.isNotEmpty()) {
                        tvSelectedTextHeader.text = context.getString(
                            R.string.overlay_selected_links_fmt,
                            selectedBlocks.size,
                            selectedLinks.size
                        )
                        val allOccurrences = ScreenLinkDetector.extractAllLinkOccurrences(combinedText)
                        tvSelectedTextPreview.text = buildClickableLinkPreview(combinedText, allOccurrences)
                        btnTextCopy.text = if (ScreenLinkDetector.isPrimarilyLink(combinedText)) {
                            context.getString(R.string.overlay_copy_link)
                        } else {
                            context.getString(R.string.overlay_copy)
                        }
                        btnTextWebSearch.text = context.getString(R.string.overlay_open_link)
                    } else {
                        tvSelectedTextHeader.text = context.getString(
                            R.string.overlay_selected_blocks_fmt,
                            selectedBlocks.size
                        )
                        tvSelectedTextPreview.text = combinedText
                        btnTextCopy.text = context.getString(R.string.overlay_copy)
                        btnTextWebSearch.text = context.getString(R.string.overlay_web_search)
                    }
                }
            }
        }

        btnSelectAllText.setOnClickListener {
            if (selectableTextOverlayView.isAllSelected()) {
                selectableTextOverlayView.clearSelection()
            } else {
                selectableTextOverlayView.selectAll()
            }
        }

        btnTextCopy.setOnClickListener {
            val text = selectableTextOverlayView.getCombinedSelectedText()
            if (text.isBlank()) {
                Toast.makeText(context, context.getString(R.string.overlay_select_text_first), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (selectedLinks.isNotEmpty() && ScreenLinkDetector.isPrimarilyLink(text)) {
                val linksPayload = selectedLinks.joinToString("\n") { it.normalizedUrl }
                QrActionHelper.copyToClipboard(context, context.getString(R.string.overlay_label_link), linksPayload)
            } else {
                QrActionHelper.copyToClipboard(context, context.getString(R.string.overlay_label_screen_text), text)
            }
        }

        btnTextTranslate.setOnClickListener {
            val selected = selectableTextOverlayView.getSelectedBlocks().ifEmpty { activeSelectTextBlocks }
            if (selected.isEmpty()) {
                Toast.makeText(context, context.getString(R.string.overlay_select_text_first), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            exitTextSelectMode()
            onTranslateSelectedBlocksRequested(selected)
        }

        btnTextWebSearch.setOnClickListener {
            val text = selectableTextOverlayView.getCombinedSelectedText()
            if (text.isBlank()) {
                Toast.makeText(context, context.getString(R.string.overlay_select_text_first), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            // When links are detected in the selection, this button acts as "Open Link" instead of Web Search
            if (selectedLinks.isNotEmpty()) {
                handleOpenDetectedLinks(selectedLinks)
                return@setOnClickListener
            }
            val registry = com.bubble.screentools.lens.SearchEngineRegistry(preferences)
            val activeTextEngine = registry.getActiveTextEngine()
            val url = com.bubble.screentools.lens.SearchEngineRegistry.buildTextSearchUrl(activeTextEngine, text)
                ?: "https://www.google.com/search?q=${Uri.encode(text)}"
            val (opened, _) = com.bubble.screentools.lens.BrowserIntegrationHelper.openUrl(context, url, preferences)
            if (!opened) {
                val searchIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val chooser = Intent.createChooser(searchIntent, context.getString(R.string.overlay_pick_app_open_title))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(chooser) }
            }
            onDismissOverlayRequested()
        }

        btnSourceLang.setOnClickListener {
            openLanguagePicker(pickingSource = true)
        }

        btnTargetLang.setOnClickListener {
            openLanguagePicker(pickingSource = false)
        }

        btnSwapLang.setOnClickListener {
            val effectiveSource = if (preferences.autoDetectLanguage) {
                SupportedLanguages.AUTO_CODE
            } else {
                preferences.sourceLanguageCode
            }
            val (newSource, newTarget) = SupportedLanguages.swap(
                currentSourceCode = effectiveSource,
                currentTargetCode = preferences.targetLanguageCode,
                lastDetectedSourceCode = lastDetectedSourceLang
            )
            preferences.sourceLanguageCode = newSource
            preferences.targetLanguageCode = newTarget
            preferences.autoDetectLanguage = (newSource == SupportedLanguages.AUTO_CODE)
            refreshLabels()
            onLanguagePairChanged()
        }

        searchEngineBarContainer.setOnClickListener {
            openSearchEnginePicker()
        }

        btnDismissQr.setOnClickListener {
            onSmartDetectionInteraction()
            userDismissedSmartPopup = true
            updateFloatingCardsVisibility()
        }

        btnQrViewAll.setOnClickListener {
            onSmartDetectionInteraction()
            openUnifiedDetectedItemsPicker(initialFilter = "all")
        }

        tvQrSubtitle.setOnClickListener {
            onSmartDetectionInteraction()
            if (totalDistinctDetectedCount() > 1) {
                openUnifiedDetectedItemsPicker(initialFilter = "all")
            }
        }

        btnQrPrimary.setOnClickListener {
            onSmartDetectionInteraction()
            val detected = activeQr ?: return@setOnClickListener
            val parsed = detected.parsed
            if (parsed is QrCodeParser.ParsedQr.Payment && !parsed.isDirectUri) {
                openPaymentAppPicker(detected)
            } else {
                val shouldDismiss = QrActionHelper.executePrimaryAction(
                    context = context,
                    detected = detected,
                    sourceSnapshot = snapshotProvider?.invoke()
                )
                if (shouldDismiss) {
                    onDismissOverlayRequested()
                }
            }
        }

        btnQrSecondary.setOnClickListener {
            onSmartDetectionInteraction()
            val detected = activeQr ?: return@setOnClickListener
            val shouldDismiss = QrActionHelper.executeSecondaryAction(
                context = context,
                detected = detected,
                sourceSnapshot = snapshotProvider?.invoke()
            )
            if (shouldDismiss) {
                onDismissOverlayRequested()
            }
        }

        btnDismissLink.setOnClickListener {
            onSmartDetectionInteraction()
            userDismissedSmartPopup = true
            updateFloatingCardsVisibility()
        }

        tvLinkSubtitle.setOnClickListener {
            onSmartDetectionInteraction()
            if (totalDistinctDetectedCount() > 1) {
                openUnifiedDetectedItemsPicker(initialFilter = "all")
            }
        }

        btnLinkViewAll.setOnClickListener {
            onSmartDetectionInteraction()
            openUnifiedDetectedItemsPicker(initialFilter = "all")
        }

        btnLinkPrimary.setOnClickListener {
            onSmartDetectionInteraction()
            val visibleLinks = dedupedDetectedLinks()
            if (visibleLinks.isNotEmpty()) {
                handleOpenDetectedLinks(visibleLinks)
            }
        }

        btnLinkSecondary.setOnClickListener {
            onSmartDetectionInteraction()
            val primary = dedupedDetectedLinks().firstOrNull() ?: return@setOnClickListener
            QrActionHelper.copyToClipboard(
                context,
                context.getString(R.string.overlay_label_link),
                primary.normalizedUrl
            )
        }

        btnDismissSmart.setOnClickListener {
            onSmartDetectionInteraction()
            userDismissedSmartPopup = true
            regionPrefersSmartCard = false
            updateFloatingCardsVisibility()
        }

        tvSmartSubtitle.setOnClickListener {
            onSmartDetectionInteraction()
            if (totalDistinctDetectedCount() > 1) {
                openUnifiedDetectedItemsPicker(initialFilter = "all")
            }
        }

        btnSmartViewAll.setOnClickListener {
            onSmartDetectionInteraction()
            openUnifiedDetectedItemsPicker(initialFilter = "all")
        }

        btnSmartPrimary.setOnClickListener {
            onSmartDetectionInteraction()
            val item = detectedSmartItems.firstOrNull() ?: return@setOnClickListener
            executeSmartPrimaryAction(item)
        }

        btnSmartSecondary.setOnClickListener {
            onSmartDetectionInteraction()
            val item = detectedSmartItems.firstOrNull() ?: return@setOnClickListener
            executeSmartSecondaryAction(item)
        }

        btnPickerCloseIcon.setOnClickListener { closePicker() }
        btnPickerDone.setOnClickListener { closePicker() }

        pickerOverlay.setOnClickListener {
            closePicker()
        }
    }

    fun getFullScreenTextBlocks(): List<TextBlockResult> = fullScreenTextBlocks

    fun updateSelectionScopePreview(regionBounds: RectF?) {
        val nextScope = regionBounds?.takeIf { !it.isEmpty }?.let { RectF(it) }
        if (currentSelectionScopeBounds != nextScope) {
            hasHighResRegionDetectionForCurrentScope = false
            userDismissedSmartPopup = false
        }
        currentSelectionScopeBounds = nextScope
        if (!isTextSelectMode) {
            refreshSelectTextButtonLabel()
        }
    }

    private fun refreshSelectTextButtonLabel() {
        btnSelectTextMode.visibility = View.VISIBLE
        if (isTextSelectMode) {
            btnSelectTextMode.text = context.getString(R.string.overlay_done)
            return
        }
        val scope = currentSelectionScopeBounds
        val scopedCount = if (scope != null && !scope.isEmpty && fullScreenTextBlocks.isNotEmpty()) {
            val marginPx = 4f * context.resources.displayMetrics.density
            com.bubble.screentools.ocr.TextBlockRegionFilter.filterBlocksInRegion(
                fullScreenTextBlocks,
                scope,
                marginPx
            ).size
        } else {
            fullScreenTextBlocks.size
        }
        btnSelectTextMode.text = when {
            isScanningFullScreenText && fullScreenTextBlocks.isEmpty() ->
                context.getString(R.string.overlay_select_text_scanning)
            scopedCount > 0 ->
                context.getString(R.string.overlay_select_text_count, scopedCount)
            else ->
                context.getString(R.string.overlay_select_text)
        }
    }

    fun setScanningFullScreenText(scanning: Boolean) {
        isScanningFullScreenText = scanning
        refreshSelectTextButtonLabel()
    }

    private fun buildSessionSmartConfig(): SmartContentDetector.DetectionConfig {
        return SmartContentDetector.DetectionConfig(
            detectEmails = preferences.autoEmailDetectEnabled,
            detectPhones = preferences.autoPhoneDetectEnabled,
            detectUnits = preferences.autoUnitConvertEnabled,
            detectCurrencies = preferences.autoCurrencyConvertEnabled,
            targetCurrencyCode = preferences.targetCurrencyCode,
            rateTable = sessionRateTable
        )
    }

    private fun qrNormalizedUrls(): Set<String> {
        if (detectedQrs.isEmpty()) return emptySet()
        val set = HashSet<String>(detectedQrs.size * 2)
        for (qr in detectedQrs) {
            set.add(normalizeComparableUrl(qr.rawValue))
            when (val p = qr.parsed) {
                is QrCodeParser.ParsedQr.Url -> set.add(normalizeComparableUrl(p.url))
                else -> Unit
            }
        }
        return set
    }

    /**
     * Filters out OCR-detected links whose URL already matches — or is a line-wrapped truncated
     * prefix of — a detected QR code or another longer detected link, so a QR code + its wrapped
     * printed URL caption are NEVER counted or displayed twice.
     */
    private fun dedupedDetectedLinks(source: List<ScreenLinkDetector.DetectedLink> = detectedLinks): List<ScreenLinkDetector.DetectedLink> {
        if (source.isEmpty()) return emptyList()
        val uniqueLinks = deduplicateLinksList(source)
        val qrUrls = qrNormalizedUrls()
        if (qrUrls.isEmpty()) return uniqueLinks
        return uniqueLinks.filterNot { link ->
            val normFull = normalizeComparableUrl(link.normalizedUrl)
            val normDisp = normalizeComparableUrl(link.displayUrl)
            qrUrls.any { qrNorm ->
                isDuplicateOrTruncatedUrl(normFull, qrNorm) ||
                    isDuplicateOrTruncatedUrl(normDisp, qrNorm)
            }
        }
    }

    private fun dedupedDetectedSmartItems(): List<SmartContentDetector.SmartItem> {
        if (detectedSmartItems.isEmpty()) return emptyList()
        if (detectedQrs.isEmpty()) return detectedSmartItems
        val qrEmails = HashSet<String>()
        val qrPhoneDigits = HashSet<String>()
        for (qr in detectedQrs) {
            when (val p = qr.parsed) {
                is QrCodeParser.ParsedQr.Email -> qrEmails.add(p.address.trim().lowercase())
                is QrCodeParser.ParsedQr.Contact -> {
                    p.email?.trim()?.lowercase()?.takeIf { it.isNotBlank() }?.let { qrEmails.add(it) }
                    p.phone?.filter { it.isDigit() }?.takeIf { it.length >= 6 }?.let { qrPhoneDigits.add(it) }
                }
                else -> {
                    val raw = qr.rawValue.trim()
                    if (raw.startsWith("mailto:", true)) {
                        qrEmails.add(raw.removePrefix("mailto:").substringBefore('?').trim().lowercase())
                    } else if (raw.startsWith("tel:", true)) {
                        raw.filter { it.isDigit() }.takeIf { it.length >= 6 }?.let { qrPhoneDigits.add(it) }
                    }
                }
            }
        }
        if (qrEmails.isEmpty() && qrPhoneDigits.isEmpty()) return detectedSmartItems
        return detectedSmartItems.filterNot { item ->
            when (item) {
                is SmartContentDetector.SmartItem.Email -> item.address.trim().lowercase() in qrEmails
                is SmartContentDetector.SmartItem.Phone -> item.dialNumber.filter { it.isDigit() } in qrPhoneDigits
                else -> false
            }
        }
    }

    private fun totalDetectedItemsCount(): Int {
        val linkCount = if (preferences.autoLinkDetectEnabled || currentMode == ActionMode.SMART_DETECT) {
            dedupedDetectedLinks().size
        } else 0
        val smartCount = if (preferences.hasAnyExtraSmartDetectorEnabled() || currentMode == ActionMode.SMART_DETECT) {
            dedupedDetectedSmartItems().size
        } else 0
        return linkCount + smartCount
    }

    private fun totalDistinctDetectedCount(): Int = detectedQrs.size + totalDetectedItemsCount()

    fun hasAnySmartDetectionForCurrentRegion(): Boolean {
        return totalDistinctDetectedCount() > 0
    }

    fun openSmartDetectionResultsForActiveMode(): Boolean {
        val total = totalDistinctDetectedCount()
        if (total <= 0) return false
        onSmartDetectionInteraction()
        userDismissedSmartPopup = false
        if (total == 1) {
            // Single item detected (e.g. 1 QR or 1 link) -> show ONLY the clean single floating card, NEVER a second overlapping modal!
            closePicker()
            updateFloatingCardsVisibility()
            return true
        }
        openUnifiedDetectedItemsPicker(initialFilter = "all")
        return true
    }

    private fun notifySmartDetectionIfAny() {
        val count = totalDistinctDetectedCount()
        if (count > 0) {
            onSmartDetectionFound(count)
        }
    }

    private fun refreshViewAllPills() {
        val total = totalDistinctDetectedCount()
        if (total > 1) {
            val label = context.getString(R.string.overlay_view_all_pill_fmt, total)
            btnQrViewAll.text = label
            btnQrViewAll.visibility = View.VISIBLE
            btnLinkViewAll.text = label
            btnLinkViewAll.visibility = View.VISIBLE
            btnSmartViewAll.text = label
            btnSmartViewAll.visibility = View.VISIBLE
        } else {
            btnQrViewAll.visibility = View.GONE
            btnLinkViewAll.visibility = View.GONE
            btnSmartViewAll.visibility = View.GONE
        }
        refreshQrCardSubtitle()
    }

    private fun refreshQrCardSubtitle() {
        val qr = activeQr ?: return
        val extraCount = (totalDistinctDetectedCount() - 1).coerceAtLeast(0)
        val base = qr.parsed.subtitle
        tvQrSubtitle.text = if (extraCount > 0) {
            "$base • " + context.getString(R.string.smart_more_items_fmt, extraCount)
        } else {
            base
        }
    }

    fun clearDetectedCards() {
        detectedLinks = emptyList()
        detectedSmartItems = emptyList()
        userDismissedSmartPopup = false
        regionPrefersSmartCard = false
        hasHighResRegionDetectionForCurrentScope = false
        refreshViewAllPills()
        updateFloatingCardsVisibility()
    }

    /**
     * Stores full-screen text blocks ONLY for Select Text count previews & instant drag feedback.
     * STRICTLY NEVER detects links or smart items outside [currentSelectionScopeBounds]!
     */
    fun setDetectedFullScreenTextBlocks(blocks: List<TextBlockResult>) {
        fullScreenTextBlocks = blocks
        refreshSelectTextButtonLabel()
        val scope = currentSelectionScopeBounds
        if (blocks.isNotEmpty() && scope != null && !scope.isEmpty && !hasHighResRegionDetectionForCurrentScope) {
            updateLinksForRegion(scope)
        }
    }

    /**
     * Strictly checks ONLY text blocks inside [regionBounds] (via [TextBlockRegionFilter]) for
     * links and smart items (email, phone, unit/temperature, offline currency).
     * Never leaks content from outside the selection frame.
     */
    fun updateLinksForRegion(regionBounds: RectF) {
        if (regionBounds.isEmpty) {
            clearDetectedCards()
            return
        }
        if (fullScreenTextBlocks.isEmpty()) return
        val marginPx = 4f * context.resources.displayMetrics.density
        val scopedBlocks = com.bubble.screentools.ocr.TextBlockRegionFilter.filterBlocksInRegion(
            blocks = fullScreenTextBlocks,
            regionBounds = regionBounds,
            marginPx = marginPx
        )
        applyDetectedFromScopedBlocks(scopedBlocks, markHighRes = false)
    }

    /**
     * Feeds crisp high-resolution OCR blocks cropped strictly from the active selection region
     * directly into Link & Smart Content detection (fixes missed small URLs/emails while
     * guaranteeing zero leakage outside the selection box).
     */
    fun updateDetectedFromRegionBlocks(regionBlocks: List<TextBlockResult>) {
        applyDetectedFromScopedBlocks(regionBlocks, markHighRes = true)
    }

    private fun applyDetectedFromScopedBlocks(
        scopedBlocks: List<TextBlockResult>,
        markHighRes: Boolean
    ) {
        if (markHighRes) {
            hasHighResRegionDetectionForCurrentScope = true
        }
        val forceAllForStandalone = (currentMode == ActionMode.SMART_DETECT)
        val regionLinks = if ((preferences.autoLinkDetectEnabled || forceAllForStandalone) && scopedBlocks.isNotEmpty()) {
            ScreenLinkDetector.extractLinksFromBlocks(scopedBlocks)
        } else {
            emptyList()
        }
        val regionSmart = if ((preferences.hasAnyExtraSmartDetectorEnabled() || forceAllForStandalone) && scopedBlocks.isNotEmpty()) {
            val cfg = if (forceAllForStandalone) {
                SmartContentDetector.DetectionConfig(
                    detectEmails = true,
                    detectPhones = true,
                    detectUnits = true,
                    detectCurrencies = true,
                    targetCurrencyCode = preferences.targetCurrencyCode,
                    rateTable = sessionRateTable
                )
            } else {
                buildSessionSmartConfig()
            }
            SmartContentDetector.extractFromBlocks(
                blocks = scopedBlocks,
                config = cfg
            )
        } else {
            emptyList()
        }

        when {
            regionLinks.isNotEmpty() -> {
                regionPrefersSmartCard = false
                detectedSmartItems = regionSmart
                val visibleSmart = dedupedDetectedSmartItems()
                if (visibleSmart.isNotEmpty()) {
                    bindPrimarySmartItem(visibleSmart.first(), extraCount = visibleSmart.size - 1)
                }
                showDetectedLinks(regionLinks, resetDismiss = false)
            }
            regionSmart.isNotEmpty() -> {
                regionPrefersSmartCard = true
                detectedLinks = emptyList()
                showDetectedSmartItems(regionSmart, resetDismiss = false)
            }
            else -> {
                // Moved selection over an empty area -> clear stale cards from prior selection
                detectedLinks = emptyList()
                detectedSmartItems = emptyList()
                regionPrefersSmartCard = false
                refreshViewAllPills()
                updateFloatingCardsVisibility()
            }
        }
        refreshViewAllPills()
    }

    /**
     * Merges Accessibility / AssistStructure blocks STRICTLY INSIDE [currentSelectionScopeBounds]
     * to boost Link & Email detection without ever leaking anything outside the selection box.
     */
    fun mergeRegionScopedFallbackBlocks(fallbackBlocks: List<TextBlockResult>) {
        val scope = currentSelectionScopeBounds ?: return
        if (scope.isEmpty || fallbackBlocks.isEmpty()) return
        val marginPx = 4f * context.resources.displayMetrics.density
        val strictlyInside = com.bubble.screentools.ocr.TextBlockRegionFilter.filterFallbackBlocksInRegion(
            blocks = fallbackBlocks,
            regionBounds = scope,
            marginPx = marginPx
        )
        if (strictlyInside.isEmpty()) return

        if (preferences.autoLinkDetectEnabled) {
            val extraLinks = ScreenLinkDetector.extractLinksFromBlocks(strictlyInside)
            if (extraLinks.isNotEmpty()) {
                mergeExtraDetectedLinks(extraLinks)
            }
        }
        if (preferences.hasAnyExtraSmartDetectorEnabled() || currentMode == ActionMode.SMART_DETECT) {
            val extraSmart = SmartContentDetector.extractFromBlocks(
                blocks = strictlyInside,
                config = buildSessionSmartConfig()
            )
            if (extraSmart.isNotEmpty()) {
                val seen = HashSet<String>(detectedSmartItems.size + extraSmart.size)
                val merged = ArrayList<SmartContentDetector.SmartItem>(detectedSmartItems.size + extraSmart.size)
                for (item in detectedSmartItems) {
                    if (seen.add(item.dedupeKey)) merged.add(item)
                }
                for (item in extraSmart) {
                    if (seen.add(item.dedupeKey)) merged.add(item)
                }
                if (merged.size > detectedSmartItems.size) {
                    merged.sortBy { it.priorityRank }
                    showDetectedSmartItems(merged, resetDismiss = false)
                }
            }
        }
        refreshViewAllPills()
    }

    fun showDetectedSmartItems(items: List<SmartContentDetector.SmartItem>, resetDismiss: Boolean = false) {
        if ((!preferences.hasAnyExtraSmartDetectorEnabled() && currentMode != ActionMode.SMART_DETECT) || items.isEmpty()) return
        detectedSmartItems = items
        if (resetDismiss) {
            userDismissedSmartPopup = false
        }
        val visibleSmart = dedupedDetectedSmartItems()
        if (visibleSmart.isNotEmpty()) {
            bindPrimarySmartItem(visibleSmart.first(), extraCount = visibleSmart.size - 1)
        }
        refreshViewAllPills()
        updateFloatingCardsVisibility()
        notifySmartDetectionIfAny()
    }

    private fun bindPrimarySmartItem(item: SmartContentDetector.SmartItem, extraCount: Int) {
        val moreSuffix = if (extraCount > 0) {
            " • " + context.getString(R.string.smart_more_items_fmt, extraCount)
        } else {
            ""
        }
        when (item) {
            is SmartContentDetector.SmartItem.Email -> {
                tvSmartBadge.text = context.getString(R.string.smart_badge_email)
                tvSmartTitle.text = item.address
                tvSmartSubtitle.text = context.getString(R.string.smart_subtitle_email) + moreSuffix
                btnSmartPrimary.text = context.getString(R.string.smart_action_send_email)
                btnSmartSecondary.text = context.getString(R.string.overlay_copy)
            }
            is SmartContentDetector.SmartItem.Phone -> {
                tvSmartBadge.text = context.getString(R.string.smart_badge_phone)
                tvSmartTitle.text = item.displayNumber
                tvSmartSubtitle.text = context.getString(R.string.smart_subtitle_phone) + moreSuffix
                btnSmartPrimary.text = context.getString(R.string.smart_action_call)
                btnSmartSecondary.text = context.getString(R.string.overlay_copy)
            }
            is SmartContentDetector.SmartItem.UnitConversion -> {
                tvSmartBadge.text = when (item.category) {
                    SmartContentDetector.UnitCategory.TEMPERATURE -> context.getString(R.string.smart_badge_temperature)
                    else -> context.getString(R.string.smart_badge_unit)
                }
                tvSmartTitle.text = "${item.originalDisplay} = ${item.convertedDisplay}"
                tvSmartSubtitle.text = context.getString(R.string.smart_subtitle_unit_offline) + moreSuffix
                btnSmartPrimary.text = context.getString(R.string.smart_action_copy_result)
                btnSmartSecondary.text = context.getString(R.string.smart_action_copy_full)
            }
            is SmartContentDetector.SmartItem.CurrencyConversion -> {
                val res = item.result
                tvSmartBadge.text = context.getString(R.string.smart_badge_currency)
                tvSmartTitle.text = "${res.formattedSource} ≈ ${res.formattedTarget}"
                val isEstimated = CurrencyRateManager.isRateStaleOrEstimated(res.rateDateLabel, res.isBundledBaseline)
                val rateNote = context.getString(
                    if (isEstimated) R.string.smart_subtitle_currency_estimated_fmt
                    else R.string.smart_subtitle_currency_date_fmt,
                    res.rateDateLabel
                )
                tvSmartSubtitle.text = rateNote + moreSuffix
                btnSmartPrimary.text = context.getString(R.string.smart_action_copy_result)
                btnSmartSecondary.text = context.getString(R.string.smart_action_copy_full)
            }
        }
    }

    private fun executeSmartPrimaryAction(item: SmartContentDetector.SmartItem) {
        when (item) {
            is SmartContentDetector.SmartItem.Email -> {
                if (SmartContentDetector.openEmailComposer(context, item.address)) {
                    onDismissOverlayRequested()
                }
            }
            is SmartContentDetector.SmartItem.Phone -> {
                if (SmartContentDetector.openDialer(context, item.dialNumber)) {
                    onDismissOverlayRequested()
                }
            }
            is SmartContentDetector.SmartItem.UnitConversion -> {
                QrActionHelper.copyToClipboard(context, tvSmartBadge.text.toString(), item.copyValue)
            }
            is SmartContentDetector.SmartItem.CurrencyConversion -> {
                QrActionHelper.copyToClipboard(context, tvSmartBadge.text.toString(), item.result.formattedTarget)
            }
        }
    }

    private fun executeSmartSecondaryAction(item: SmartContentDetector.SmartItem) {
        when (item) {
            is SmartContentDetector.SmartItem.Email -> {
                QrActionHelper.copyToClipboard(context, context.getString(R.string.smart_badge_email), item.address)
            }
            is SmartContentDetector.SmartItem.Phone -> {
                QrActionHelper.copyToClipboard(context, context.getString(R.string.smart_badge_phone), item.dialNumber)
            }
            is SmartContentDetector.SmartItem.UnitConversion -> {
                QrActionHelper.copyToClipboard(
                    context,
                    tvSmartBadge.text.toString(),
                    "${item.originalDisplay} = ${item.convertedDisplay}"
                )
            }
            is SmartContentDetector.SmartItem.CurrencyConversion -> {
                val r = item.result
                QrActionHelper.copyToClipboard(
                    context,
                    context.getString(R.string.smart_badge_currency),
                    "${r.formattedSource} ≈ ${r.formattedTarget}"
                )
            }
        }
    }

    private data class UnifiedDetectedRow(
        val categoryKey: String,
        val badgeText: String,
        val badgeColor: Int,
        val title: String,
        val subtitle: String,
        val copyPayload: String,
        val onPrimaryAction: () -> Unit
    )

    private fun openUnifiedDetectedItemsPicker(initialFilter: String = "all") {
        onSmartDetectionInteraction()
        val accent = ThemeManager.resolveOverlayAccentColor(context, preferences)
        val density = context.resources.displayMetrics.density
        val dp = { v: Float -> (v * density).toInt() }

        val rows = ArrayList<UnifiedDetectedRow>()
        for (qrSnapshot in detectedQrs) {
            val parsed = qrSnapshot.parsed
            rows.add(
                UnifiedDetectedRow(
                    categoryKey = "qr",
                    badgeText = parsed.badgeLabel,
                    badgeColor = Color.parseColor("#64B5F6"),
                    title = parsed.title,
                    subtitle = parsed.subtitle,
                    copyPayload = qrSnapshot.rawValue,
                    onPrimaryAction = {
                        closePicker()
                        if (parsed is QrCodeParser.ParsedQr.Payment && !parsed.isDirectUri) {
                            openPaymentAppPicker(qrSnapshot)
                        } else {
                            val shouldDismiss = QrActionHelper.executePrimaryAction(
                                context = context,
                                detected = qrSnapshot,
                                sourceSnapshot = snapshotProvider?.invoke()
                            )
                            if (shouldDismiss) onDismissOverlayRequested()
                        }
                    }
                )
            )
        }
        if (preferences.autoLinkDetectEnabled || currentMode == ActionMode.SMART_DETECT) {
            for (link in dedupedDetectedLinks()) {
                rows.add(
                    UnifiedDetectedRow(
                        categoryKey = "link",
                        badgeText = context.getString(R.string.overlay_link_badge),
                        badgeColor = Color.parseColor("#4DD0E1"),
                        title = link.host,
                        subtitle = link.displayUrl,
                        copyPayload = link.normalizedUrl,
                        onPrimaryAction = {
                            closePicker()
                            if (ScreenLinkDetector.openLink(context, link.normalizedUrl)) {
                                onDismissOverlayRequested()
                            }
                        }
                    )
                )
            }
        }
        if (preferences.hasAnyExtraSmartDetectorEnabled() || currentMode == ActionMode.SMART_DETECT) {
            for (item in dedupedDetectedSmartItems()) {
                when (item) {
                    is SmartContentDetector.SmartItem.Email -> rows.add(
                        UnifiedDetectedRow(
                            categoryKey = "email",
                            badgeText = context.getString(R.string.smart_badge_email),
                            badgeColor = Color.parseColor("#FFD54F"),
                            title = item.address,
                            subtitle = context.getString(R.string.smart_subtitle_email),
                            copyPayload = item.address,
                            onPrimaryAction = {
                                closePicker()
                                executeSmartPrimaryAction(item)
                            }
                        )
                    )
                    is SmartContentDetector.SmartItem.Phone -> rows.add(
                        UnifiedDetectedRow(
                            categoryKey = "phone",
                            badgeText = context.getString(R.string.smart_badge_phone),
                            badgeColor = Color.parseColor("#81C784"),
                            title = item.displayNumber,
                            subtitle = context.getString(R.string.smart_subtitle_phone),
                            copyPayload = item.dialNumber,
                            onPrimaryAction = {
                                closePicker()
                                executeSmartPrimaryAction(item)
                            }
                        )
                    )
                    is SmartContentDetector.SmartItem.UnitConversion -> rows.add(
                        UnifiedDetectedRow(
                            categoryKey = "unit",
                            badgeText = if (item.category == SmartContentDetector.UnitCategory.TEMPERATURE) {
                                context.getString(R.string.smart_badge_temperature)
                            } else {
                                context.getString(R.string.smart_badge_unit)
                            },
                            badgeColor = Color.parseColor("#FF8A80"),
                            title = "${item.originalDisplay} = ${item.convertedDisplay}",
                            subtitle = context.getString(R.string.smart_subtitle_unit_offline),
                            copyPayload = item.copyValue,
                            onPrimaryAction = {
                                closePicker()
                                executeSmartPrimaryAction(item)
                            }
                        )
                    )
                    is SmartContentDetector.SmartItem.CurrencyConversion -> {
                        val r = item.result
                        val isEst = CurrencyRateManager.isRateStaleOrEstimated(r.rateDateLabel, r.isBundledBaseline)
                        rows.add(
                            UnifiedDetectedRow(
                                categoryKey = "currency",
                                badgeText = context.getString(R.string.smart_badge_currency),
                                badgeColor = Color.parseColor("#A5D6A7"),
                                title = "${r.formattedSource} ≈ ${r.formattedTarget}",
                                subtitle = context.getString(
                                    if (isEst) R.string.smart_subtitle_currency_estimated_fmt
                                    else R.string.smart_subtitle_currency_date_fmt,
                                    r.rateDateLabel
                                ),
                                copyPayload = r.formattedTarget,
                                onPrimaryAction = {
                                    closePicker()
                                    executeSmartPrimaryAction(item)
                                }
                            )
                        )
                    }
                }
            }
        }
        if (rows.isEmpty()) return

        pickerTitle.text = context.getString(R.string.overlay_all_detected_title_fmt, rows.size)
        var currentFilter = initialFilter

        val distinctCategories = rows.map { it.categoryKey }.distinct()

        fun categoryChipLabel(key: String, count: Int): String = when (key) {
            "all" -> "${context.getString(R.string.diagnostic_filter_all)} ($count)"
            "qr" -> "QR ($count)"
            "link" -> "${context.getString(R.string.overlay_filter_links)} ($count)"
            "email" -> "${context.getString(R.string.overlay_filter_email)} ($count)"
            "phone" -> "${context.getString(R.string.overlay_filter_phone)} ($count)"
            "unit" -> "${context.getString(R.string.overlay_filter_units)} ($count)"
            "currency" -> "${context.getString(R.string.overlay_filter_currency)} ($count)"
            else -> "$key ($count)"
        }

        fun renderFilteredRows() {
            // Render category chips if > 1 category
            if (distinctCategories.size > 1) {
                pickerFilterScroll.visibility = View.VISIBLE
                pickerFilterRow.removeAllViews()
                val filterKeys = listOf("all") + distinctCategories
                for (key in filterKeys) {
                    val count = if (key == "all") rows.size else rows.count { it.categoryKey == key }
                    val selected = (key == currentFilter)
                    pickerFilterRow.addView(TextView(context).apply {
                        text = categoryChipLabel(key, count)
                        textSize = 11.5f
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(Color.WHITE)
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(14f).toFloat()
                            setColor(if (selected) accent else Color.parseColor("#24FFFFFF"))
                        }
                        setPadding(dp(11f), dp(6f), dp(11f), dp(6f))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = dp(6f) }
                        setOnClickListener {
                            currentFilter = key
                            renderFilteredRows()
                        }
                    })
                }
            } else {
                pickerFilterScroll.visibility = View.GONE
            }

            pickerList.removeAllViews()
            val visibleRows = if (currentFilter == "all") rows else rows.filter { it.categoryKey == currentFilter }
            for ((idx, item) in visibleRows.withIndex()) {
                if (idx > 0) {
                    pickerList.addView(View(context).apply {
                        setBackgroundColor(Color.parseColor("#22FFFFFF"))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(1f).coerceAtLeast(1)
                        )
                    })
                }
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(6f), dp(10f), dp(4f), dp(10f))
                }
                val infoCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    isClickable = true
                    isFocusable = true
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8f)
                    }
                    setOnClickListener { item.onPrimaryAction() }
                }
                infoCol.addView(TextView(context).apply {
                    text = item.badgeText
                    textSize = 10.5f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(item.badgeColor)
                })
                infoCol.addView(TextView(context).apply {
                    text = item.title
                    textSize = 14f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    maxLines = 2
                })
                infoCol.addView(TextView(context).apply {
                    text = item.subtitle
                    textSize = 12f
                    setTextColor(Color.parseColor("#B8FFFFFF"))
                    maxLines = 2
                })
                row.addView(infoCol)

                row.addView(TextView(context).apply {
                    text = context.getString(R.string.overlay_copy)
                    textSize = 11.5f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(14f).toFloat()
                        setColor(Color.parseColor("#26FFFFFF"))
                        setStroke(dp(1f), Color.parseColor("#38FFFFFF"))
                    }
                    setPadding(dp(12f), dp(7f), dp(12f), dp(7f))
                    setOnClickListener {
                        QrActionHelper.copyToClipboard(context, item.badgeText, item.copyPayload)
                    }
                })
                pickerList.addView(row)
            }

            pickerFooterRow.visibility = View.VISIBLE
            btnPickerCopyAll.setOnClickListener {
                val combined = visibleRows.joinToString("\n") { it.copyPayload }
                QrActionHelper.copyToClipboard(context, pickerTitle.text.toString(), combined)
            }
        }

        renderFilteredRows()
        pickerOverlay.visibility = View.VISIBLE
        // Immediately hide single floating cards so they NEVER overlap behind the All-Items modal!
        updateFloatingCardsVisibility()
    }

    fun showDetectedLinks(links: List<ScreenLinkDetector.DetectedLink>, resetDismiss: Boolean = false) {
        if ((!preferences.autoLinkDetectEnabled && currentMode != ActionMode.SMART_DETECT) || links.isEmpty()) return
        detectedLinks = deduplicateLinksList(links)
        if (resetDismiss) {
            userDismissedSmartPopup = false
        }
        val visibleLinks = dedupedDetectedLinks()
        if (visibleLinks.isNotEmpty()) {
            val first = visibleLinks.first()
            tvLinkTitle.text = context.getString(R.string.overlay_link_found_title)
            tvLinkSubtitle.text = if (visibleLinks.size == 1) {
                first.displayUrl
            } else {
                context.getString(R.string.overlay_link_more_fmt, first.displayUrl, visibleLinks.size - 1)
            }
        }
        refreshViewAllPills()
        updateFloatingCardsVisibility()
        notifySmartDetectionIfAny()
    }

    /**
     * Merges extra links (e.g. from AssistStructure / Accessibility tree on social apps like Facebook)
     * into the non-blocking link card without duplicating already-detected OCR links or wrapped URL prefixes.
     */
    fun mergeExtraDetectedLinks(extraLinks: List<ScreenLinkDetector.DetectedLink>) {
        if ((!preferences.autoLinkDetectEnabled && currentMode != ActionMode.SMART_DETECT) || extraLinks.isEmpty()) return
        val beforeCount = dedupedDetectedLinks().size
        val merged = deduplicateLinksList(detectedLinks + extraLinks)
        val afterVisible = dedupedDetectedLinks(merged)
        if (merged != detectedLinks || afterVisible.size != beforeCount) {
            showDetectedLinks(merged, resetDismiss = false)
        }
    }

    /**
     * Hides overlay top & bottom controls completely while the user is actively dragging
     * or resizing the selection box so no button ever blocks touch or vision!
     */
    fun setDraggingMode(isDragging: Boolean) {
        if (isTextSelectMode) return
        if (isDragging) {
            uiHandler.removeCallbacks(reappearActionButtonsRunnable)
            if (preferences.hideActionButtonsDuringSelection) {
                actionButtonsAutoHidden = true
                userManuallyExpandedControls = false
            }
            closePicker()
            topControlsBar.visibility = View.GONE
            bottomActionRow.visibility = View.GONE
        } else {
            topControlsBar.visibility = View.VISIBLE
            bottomActionRow.visibility = View.VISIBLE
            if (preferences.hideActionButtonsDuringSelection) {
                actionButtonsAutoHidden = true
                scheduleActionButtonsReappear()
            }
            applyControlsVisibility()
        }
    }

    private fun scheduleActionButtonsReappear() {
        uiHandler.removeCallbacks(reappearActionButtonsRunnable)
        val delaySec = preferences.actionButtonsReappearDelaySec
        if (delaySec > 0) {
            actionButtonsCountdownRemainingSec = delaySec
            uiHandler.postDelayed(reappearActionButtonsRunnable, 1000L)
        } else {
            actionButtonsCountdownRemainingSec = 0
        }
    }

    /**
     * Automatically collapses the bottom Translate/Scan panel (and floating cards) when translation
     * results are displayed so bottom text is completely unobstructed.
     */
    fun setTranslationResultVisible(visible: Boolean) {
        hasTranslationResult = visible
        if (visible) {
            userManuallyExpandedControls = false
        }
        applyControlsVisibility()
    }

    private fun updateFloatingCardsVisibility() {
        if (isTextSelectMode || hasTranslationResult || pickerOverlay.visibility == View.VISIBLE || userDismissedSmartPopup) {
            qrResultCard.visibility = View.GONE
            linkResultCard.visibility = View.GONE
            smartContentCard.visibility = View.GONE
            return
        }
        val showQr = activeQr != null
        val uniqueLinks = dedupedDetectedLinks()
        val uniqueSmart = dedupedDetectedSmartItems()
        val canShowLink = uniqueLinks.isNotEmpty() && (preferences.autoLinkDetectEnabled || currentMode == ActionMode.SMART_DETECT)
        val canShowSmart = uniqueSmart.isNotEmpty() && (preferences.hasAnyExtraSmartDetectorEnabled() || currentMode == ActionMode.SMART_DETECT)
        when {
            showQr -> {
                qrResultCard.visibility = View.VISIBLE
                linkResultCard.visibility = View.GONE
                smartContentCard.visibility = View.GONE
            }
            canShowSmart && regionPrefersSmartCard -> {
                qrResultCard.visibility = View.GONE
                linkResultCard.visibility = View.GONE
                smartContentCard.visibility = View.VISIBLE
            }
            canShowLink -> {
                qrResultCard.visibility = View.GONE
                linkResultCard.visibility = View.VISIBLE
                smartContentCard.visibility = View.GONE
            }
            canShowSmart -> {
                qrResultCard.visibility = View.GONE
                linkResultCard.visibility = View.GONE
                smartContentCard.visibility = View.VISIBLE
            }
            else -> {
                qrResultCard.visibility = View.GONE
                linkResultCard.visibility = View.GONE
                smartContentCard.visibility = View.GONE
            }
        }
    }

    private fun applyControlsVisibility() {
        if (isTextSelectMode) {
            val hasSelected = selectableTextOverlayView.getSelectedBlocks().isNotEmpty()
            bottomControlsPanel.visibility = View.GONE
            btnToggleBottomControls.visibility = View.GONE
            selectedTextCard.visibility = if (hasSelected) View.VISIBLE else View.GONE
            bottomActionRow.visibility = if (hasSelected) View.VISIBLE else View.GONE
            updateFloatingCardsVisibility()
            return
        }

        val hideActionRow = actionButtonsAutoHidden && !userManuallyExpandedControls
        val showBottomPanel = (!hasTranslationResult && !hideActionRow) || userManuallyExpandedControls
        bottomControlsPanel.visibility = if (showBottomPanel) View.VISIBLE else View.GONE
        languageBarContainer.visibility =
            if (currentMode == ActionMode.TRANSLATE) View.VISIBLE else View.GONE
        val showEnginePill = currentMode == ActionMode.VISUAL_SEARCH &&
            preferences.actionPanelConfig.showSearchEngineSelector
        searchEngineBarContainer.visibility = if (showEnginePill) View.VISIBLE else View.GONE
        primaryActionButtonsRow.visibility = View.VISIBLE

        if (hasTranslationResult || hideActionRow) {
            btnToggleBottomControls.visibility = View.VISIBLE
            btnToggleBottomControls.text = when {
                hideActionRow && actionButtonsCountdownRemainingSec > 0 ->
                    "$baseMenuLabel · ${actionButtonsCountdownRemainingSec}s"
                hideActionRow -> "$baseMenuLabel ▸"
                else -> baseMenuLabel
            }
            btnToggleBottomControls.setBackgroundResource(
                if (userManuallyExpandedControls && !hideActionRow) R.drawable.bg_action_button_active
                else R.drawable.bg_action_button_inactive
            )
        } else {
            btnToggleBottomControls.visibility = View.GONE
            btnToggleBottomControls.text = baseMenuLabel
        }
        updateFloatingCardsVisibility()
    }

    fun enterTextSelectMode(
        scopedBlocks: List<TextBlockResult>? = null,
        scopeBounds: RectF? = null
    ) {
        val blocksToUse = scopedBlocks ?: fullScreenTextBlocks
        if (blocksToUse.isEmpty()) {
            if (scopedBlocks == null) {
                val rescan = onRequestRescanTextBlocks
                if (rescan != null) {
                    btnSelectTextMode.text = context.getString(R.string.overlay_select_text_scanning)
                    rescan.invoke()
                    return
                }
            }
            Toast.makeText(
                context,
                context.getString(
                    if (scopeBounds != null && !scopeBounds.isEmpty) {
                        R.string.overlay_no_text_in_selection
                    } else {
                        R.string.overlay_no_text_to_select
                    }
                ),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        activeSelectTextBlocks = blocksToUse
        isTextSelectMode = true
        closePicker()
        topControlsBar.visibility = View.VISIBLE
        // Keep bottom card & container hidden until at least 1 text block is actually tapped!
        bottomActionRow.visibility = View.GONE
        selectedTextCard.visibility = View.GONE
        selectionOverlayView.visibility = View.INVISIBLE
        btnFullScreenSelect.visibility = View.GONE
        selectableTextOverlayView.visibility = View.VISIBLE
        selectableTextOverlayView.setDetectedBlocks(blocksToUse, scopeBounds)
        applyControlsVisibility()
        btnSelectTextMode.text = context.getString(R.string.overlay_done)
        btnSelectTextMode.setBackgroundResource(R.drawable.bg_action_button_active)
    }

    fun exitTextSelectMode(): Boolean {
        if (!isTextSelectMode) return false
        isTextSelectMode = false
        selectedLinks = emptyList()
        activeSelectTextBlocks = emptyList()
        onTextSelectStatusHint?.invoke(null)
        selectableTextOverlayView.clearSelection()
        selectableTextOverlayView.visibility = View.GONE
        selectionOverlayView.visibility = View.VISIBLE
        btnFullScreenSelect.visibility = View.VISIBLE
        selectedTextCard.visibility = View.GONE
        bottomActionRow.visibility = View.VISIBLE
        applyControlsVisibility()
        refreshSelectTextButtonLabel()
        btnSelectTextMode.setBackgroundResource(R.drawable.bg_action_button_inactive)
        return true
    }

    fun setVisibleForMode(mode: ActionMode) {
        currentMode = mode
        applyControlsVisibility()
        closePicker()
    }

    fun refreshLabels() {
        val effectiveSource = if (preferences.autoDetectLanguage) {
            SupportedLanguages.AUTO_CODE
        } else {
            preferences.sourceLanguageCode
        }
        btnSourceLang.text = SupportedLanguages.shortLabelFor(effectiveSource)
        btnTargetLang.text = SupportedLanguages.shortLabelFor(preferences.targetLanguageCode)
        val activeVisual = com.bubble.screentools.lens.SearchEngineRegistry(preferences).getActiveVisualEngine()
        tvActiveSearchEngine.text = context.getString(
            R.string.overlay_engine_pill_fmt,
            activeVisual.name
        )
    }

    fun showDetectedQr(detected: DetectedQrResult, getSnapshot: () -> Bitmap?) {
        showDetectedQrs(listOf(detected), getSnapshot)
    }

    fun showDetectedQrs(detectedList: List<DetectedQrResult>, getSnapshot: () -> Bitmap?) {
        val unique = deduplicateQrResults(detectedList)
        val primary = unique.firstOrNull()
        if (primary == null) {
            hideQrCard()
            return
        }
        detectedQrs = unique
        activeQr = primary
        snapshotProvider = getSnapshot
        val parsed = primary.parsed
        val labels = QrActionHelper.getActionLabels(parsed)

        tvQrBadge.text = parsed.badgeLabel
        tvQrTitle.text = parsed.title
        btnQrPrimary.text = labels.primaryLabel
        btnQrSecondary.text = labels.secondaryLabel
        refreshViewAllPills()
        updateFloatingCardsVisibility()
        notifySmartDetectionIfAny()
    }

    fun hideQrCard() {
        detectedQrs = emptyList()
        activeQr = null
        snapshotProvider = null
        refreshViewAllPills()
        updateFloatingCardsVisibility()
    }

    fun closePicker(): Boolean {
        if (pickerOverlay.visibility != View.VISIBLE) return false
        pickerOverlay.visibility = View.GONE
        updateFloatingCardsVisibility()
        return true
    }

    private fun buildClickableLinkPreview(
        fullText: String,
        links: List<ScreenLinkDetector.DetectedLink>
    ): CharSequence {
        val spannable = SpannableString(fullText)
        for (link in links) {
            val start = link.startIndex.coerceIn(0, fullText.length)
            val end = link.endIndex.coerceIn(start, fullText.length)
            if (end <= start) continue
            val span = object : ClickableSpan() {
                override fun onClick(widget: View) {
                    if (ScreenLinkDetector.openLink(context, link.normalizedUrl)) {
                        onDismissOverlayRequested()
                    }
                }

                override fun updateDrawState(ds: TextPaint) {
                    ds.color = Color.parseColor("#4DD0E1")
                    ds.isUnderlineText = true
                }
            }
            spannable.setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return spannable
    }

    private fun handleOpenDetectedLinks(links: List<ScreenLinkDetector.DetectedLink>) {
        if (links.size == 1) {
            if (ScreenLinkDetector.openLink(context, links.first().normalizedUrl)) {
                onDismissOverlayRequested()
            }
        } else if (links.size > 1) {
            openLinkPicker(links)
        }
    }

    private fun openLinkPicker(links: List<ScreenLinkDetector.DetectedLink>) {
        // Use the unified Material 3 Expressive picker (includes per-row Copy, dividers & Copy All)
        if (links === detectedLinks || links.isEmpty()) {
            openUnifiedDetectedItemsPicker(initialFilter = "link")
            return
        }
        pickerFilterScroll.visibility = View.GONE
        pickerFooterRow.visibility = View.VISIBLE
        pickerTitle.text = context.getString(R.string.overlay_pick_link_title)
        pickerList.removeAllViews()
        val density = context.resources.displayMetrics.density
        val dp = { v: Float -> (v * density).toInt() }

        for ((idx, link) in links.withIndex()) {
            if (idx > 0) {
                pickerList.addView(View(context).apply {
                    setBackgroundColor(Color.parseColor("#22FFFFFF"))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(1f).coerceAtLeast(1)
                    )
                })
            }
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6f), dp(10f), dp(4f), dp(10f))
            }
            val infoCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8f)
                }
                setOnClickListener {
                    closePicker()
                    if (ScreenLinkDetector.openLink(context, link.normalizedUrl)) {
                        onDismissOverlayRequested()
                    }
                }
            }
            infoCol.addView(TextView(context).apply {
                text = link.host
                textSize = 14f
                setTextColor(Color.parseColor("#4DD0E1"))
                setTypeface(typeface, Typeface.BOLD)
            })
            infoCol.addView(TextView(context).apply {
                text = link.displayUrl
                textSize = 12f
                maxLines = 2
                setTextColor(Color.WHITE)
            })
            row.addView(infoCol)
            row.addView(TextView(context).apply {
                text = context.getString(R.string.overlay_copy)
                textSize = 11.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(14f).toFloat()
                    setColor(Color.parseColor("#26FFFFFF"))
                    setStroke(dp(1f), Color.parseColor("#38FFFFFF"))
                }
                setPadding(dp(12f), dp(7f), dp(12f), dp(7f))
                setOnClickListener {
                    QrActionHelper.copyToClipboard(context, context.getString(R.string.overlay_label_link), link.normalizedUrl)
                }
            })
            pickerList.addView(row)
        }
        btnPickerCopyAll.setOnClickListener {
            val combined = links.joinToString("\n") { it.normalizedUrl }
            QrActionHelper.copyToClipboard(context, context.getString(R.string.overlay_label_link), combined)
        }
        pickerOverlay.visibility = View.VISIBLE
    }

    private fun openPaymentAppPicker(detected: DetectedQrResult) {
        pickerFilterScroll.visibility = View.GONE
        pickerFooterRow.visibility = View.GONE
        val installedApps = QrActionHelper.getInstalledPaymentApps(context)
        if (installedApps.isEmpty()) {
            if (QrActionHelper.openQrWithAndroidOpenWith(context, detected, snapshotProvider?.invoke())) {
                onDismissOverlayRequested()
            }
            return
        }

        pickerTitle.text = context.getString(R.string.overlay_pick_app_open_title)
        pickerList.removeAllViews()
        val density = context.resources.displayMetrics.density
        val padH = (10 * density).toInt()
        val padV = (10 * density).toInt()
        val iconSize = (32 * density).toInt()

        for (app in installedApps) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(padH, padV, padH, padV)
                setOnClickListener {
                    closePicker()
                    val launched = QrActionHelper.openQrisInSpecificApp(
                        context = context,
                        app = app,
                        detected = detected,
                        sourceSnapshot = snapshotProvider?.invoke()
                    )
                    if (launched) {
                        onDismissOverlayRequested()
                    }
                }
            }
            if (app.icon != null) {
                row.addView(ImageView(context).apply {
                    setImageDrawable(app.icon)
                    layoutParams = LinearLayout.LayoutParams(iconSize, iconSize).apply {
                        marginEnd = (12 * density).toInt()
                    }
                })
            }
            row.addView(TextView(context).apply {
                text = app.appName
                textSize = 14.5f
                setTextColor(Color.WHITE)
                setTypeface(typeface, Typeface.BOLD)
            })
            pickerList.addView(row)
        }

        val otherRow = TextView(context).apply {
            text = context.getString(R.string.overlay_other_android_apps)
            textSize = 13.5f
            setTextColor(Color.parseColor("#64B5F6"))
            setTypeface(typeface, Typeface.BOLD)
            setPadding(padH, (14 * density).toInt(), padH, padV)
            setOnClickListener {
                closePicker()
                if (QrActionHelper.openQrWithAndroidOpenWith(context, detected, snapshotProvider?.invoke())) {
                    onDismissOverlayRequested()
                }
            }
        }
        pickerList.addView(otherRow)

        pickerOverlay.visibility = View.VISIBLE
    }

    private fun openLanguagePicker(pickingSource: Boolean) {
        pickerFilterScroll.visibility = View.GONE
        pickerFooterRow.visibility = View.GONE
        pickerTitle.text = if (pickingSource) {
            context.getString(R.string.dialog_pick_source_lang)
        } else {
            context.getString(R.string.dialog_pick_target_lang)
        }

        val options = if (pickingSource) {
            SupportedLanguages.SOURCE_LANGUAGES
        } else {
            SupportedLanguages.TARGET_LANGUAGES
        }
        val selectedCode = if (pickingSource) {
            if (preferences.autoDetectLanguage) SupportedLanguages.AUTO_CODE else preferences.sourceLanguageCode
        } else {
            preferences.targetLanguageCode
        }

        pickerList.removeAllViews()
        val density = context.resources.displayMetrics.density
        val padH = (12 * density).toInt()
        val padV = (11 * density).toInt()

        for (option in options) {
            val isSelected = option.code.equals(selectedCode, ignoreCase = true)
            val row = TextView(context).apply {
                text = if (isSelected) "✓  ${option.displayName}" else option.displayName
                textSize = 14f
                setTextColor(if (isSelected) Color.parseColor("#64B5F6") else Color.WHITE)
                setTypeface(typeface, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
                setPadding(padH, padV, padH, padV)
                setOnClickListener {
                    if (pickingSource) {
                        preferences.sourceLanguageCode = option.code
                        preferences.autoDetectLanguage = (option.code == SupportedLanguages.AUTO_CODE)
                    } else {
                        preferences.targetLanguageCode = option.code
                    }
                    refreshLabels()
                    closePicker()
                    onLanguagePairChanged()
                }
            }
            pickerList.addView(row)
        }

        pickerOverlay.visibility = View.VISIBLE
    }

    private fun openSearchEnginePicker() {
        pickerFilterScroll.visibility = View.GONE
        pickerFooterRow.visibility = View.GONE
        pickerTitle.text = context.getString(R.string.overlay_pick_engine_title)
        pickerList.removeAllViews()
        val density = context.resources.displayMetrics.density
        val padH = (12 * density).toInt()
        val padV = (12 * density).toInt()

        val registry = com.bubble.screentools.lens.SearchEngineRegistry(preferences)
        val engines = registry.getVisualEngines(enabledOnly = true)
        val active = registry.getActiveVisualEngine()

        for (engine in engines) {
            val isSelected = (engine.id == active.id)
            val row = TextView(context).apply {
                text = if (isSelected) "✓  ${engine.name}" else engine.name
                textSize = 14f
                setTextColor(if (isSelected) Color.parseColor("#64B5F6") else Color.WHITE)
                setTypeface(typeface, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
                setPadding(padH, padV, padH, padV)
                setOnClickListener {
                    preferences.lastUsedVisualEngineId = engine.id
                    if (!preferences.rememberLastSearchEngine) {
                        preferences.defaultVisualEngineId = engine.id
                    }
                    refreshLabels()
                    closePicker()
                    onSearchEngineChanged()
                }
            }
            pickerList.addView(row)
        }
        pickerOverlay.visibility = View.VISIBLE
        updateFloatingCardsVisibility()
    }

    companion object {
        fun normalizeComparableUrl(raw: String): String {
            return raw.trim()
                .lowercase()
                .removePrefix("https://")
                .removePrefix("http://")
                .removePrefix("www.")
                .trimEnd('/')
        }

        /**
         * Returns true when two normalized URLs are identical OR share the same host and one is
         * a line-wrapped truncated prefix of the other (e.g. `github.com/user/bubbl` vs
         * `github.com/user/bubble-android`).
         */
        fun isDuplicateOrTruncatedUrl(normA: String, normB: String): Boolean {
            if (normA.isBlank() || normB.isBlank()) return false
            if (normA == normB) return true
            val hostA = normA.substringBefore('/')
            val hostB = normB.substringBefore('/')
            if (hostA.isBlank() || hostA != hostB) return false
            val shorter = if (normA.length <= normB.length) normA else normB
            val longer = if (normA.length <= normB.length) normB else normA
            // Must include at least host + "/" + some path characters before treating as wrapped truncation
            val hasPath = shorter.length > hostA.length + 1
            return hasPath && longer.startsWith(shorter)
        }

        /**
         * Deduplicates a list of detected links, collapsing line-wrapped truncated fragments
         * into the longest complete URL on the same host.
         */
        fun deduplicateLinksList(links: List<ScreenLinkDetector.DetectedLink>): List<ScreenLinkDetector.DetectedLink> {
            if (links.size <= 1) return links
            // Sort longest first so complete URLs win over wrapped line-1 fragments
            val sortedByLength = links.sortedByDescending { normalizeComparableUrl(it.normalizedUrl).length }
            val kept = ArrayList<ScreenLinkDetector.DetectedLink>(links.size)
            val keptNorms = ArrayList<String>(links.size)
            for (link in sortedByLength) {
                val norm = normalizeComparableUrl(link.normalizedUrl)
                if (keptNorms.none { existing -> isDuplicateOrTruncatedUrl(norm, existing) }) {
                    kept.add(link)
                    keptNorms.add(norm)
                }
            }
            return kept
        }

        fun deduplicateQrResults(items: List<DetectedQrResult>): List<DetectedQrResult> {
            if (items.size <= 1) return items
            val seen = HashSet<String>(items.size)
            val out = ArrayList<DetectedQrResult>(items.size)
            for (item in items) {
                val key = normalizeComparableUrl(item.rawValue)
                if (seen.add(key)) {
                    out.add(item)
                }
            }
            return out
        }
    }
}
