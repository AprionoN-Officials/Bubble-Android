package com.bubble.screentools.ui.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.bubble.screentools.R
import com.bubble.screentools.capture.BitmapCropHelper
import com.bubble.screentools.capture.CroppedBitmapResult
import com.bubble.screentools.capture.MediaProjectionConsentActivity
import com.bubble.screentools.capture.ScreenCaptureManager
import com.bubble.screentools.data.BubblePreferences
import com.bubble.screentools.lens.LensIntegrationManager
import com.bubble.screentools.lens.SearchEngineRegistry
import com.bubble.screentools.lens.TemporaryImageProvider
import com.bubble.screentools.model.ActionMode
import com.bubble.screentools.model.ActionPanelButtonType
import com.bubble.screentools.model.BubbleOverlayState
import com.bubble.screentools.model.SelectionRegion
import com.bubble.screentools.model.SelectionShape
import com.bubble.screentools.model.TextBlockResult
import com.bubble.screentools.ocr.OCRManager
import com.bubble.screentools.ocr.ScreenTextExtractor
import com.bubble.screentools.qr.QrActionHelper
import com.bubble.screentools.qr.QrCodeScanner
import com.bubble.screentools.security.SafeModeManager
import com.bubble.screentools.service.MediaProjectionService
import com.bubble.screentools.theme.ThemeManager
import com.bubble.screentools.translation.LanguageDetectionManager
import com.bubble.screentools.translation.ScriptLanguageResolver
import com.bubble.screentools.translation.SupportedLanguages
import com.bubble.screentools.translation.TranslationManager
import com.bubble.screentools.util.BubbleLogger
import com.bubble.screentools.util.CompatibilityHelper
import com.bubble.screentools.util.LocaleHelper
import com.bubble.screentools.util.PerformanceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ceil

/**
 * Orchestrates Mode B (Accessibility / WindowManager Overlay) lifecycle with:
 * - Safe Mode protection before showing and throughout live sessions
 * - Custom Selection appearance, custom Action Panel (classic 2-button default),
 *   and 6 working overlay actions (Translate, Search, Select Text, Copy/Save/Share Image)
 * - Quality/Context translation pipeline, Auto QR & Auto Link Detection, & SearchEngineRegistry integration
 */
class BubbleOverlayController(
    private val context: Context,
    private val preferences: BubblePreferences,
    private val safeModeManager: SafeModeManager,
    private val screenCaptureManager: ScreenCaptureManager
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val textExtractor = ScreenTextExtractor()
    private val ocrManager = OCRManager(context, preferences)
    private val qrScanner = QrCodeScanner()
    private val languageDetector = LanguageDetectionManager()
    private val translationManager = TranslationManager(languageDetector, context)
    private val lensManager = LensIntegrationManager(context)
    private val searchRegistry = SearchEngineRegistry(preferences)
    private val performanceManager = PerformanceManager(preferences)

    private var rootView: OverlayRootFrameLayout? = null
    private var selectionView: SelectionOverlayView? = null
    private var translationRenderer: TranslationOverlayRenderer? = null
    private var actionPanelView: ActionPanelView? = null
    private var bottomActionRow: View? = null
    private var btnToggleOriginal: Button? = null
    private var btnCopyResultText: Button? = null
    private var tvStatusHint: TextView? = null
    private var topBarSpacer: View? = null
    private var uploadConfirmCard: View? = null
    private var tvUploadConfirmMsg: TextView? = null
    private var modelDownloadConfirmCard: View? = null
    private var tvModelDownloadConfirmMsg: TextView? = null
    private var btnConfirmModelDownload: TextView? = null
    private var languageBarHelper: OverlayLanguageBarHelper? = null
    private var expandedCardHelper: ExpandedTranslationCardHelper? = null

    private var sessionSnapshot: Bitmap? = null
    private var activeServiceRef: AccessibilityService? = null

    private var activeMode: ActionMode = preferences.lastActionMode
    private var currentState: BubbleOverlayState = BubbleOverlayState.Idle
    private var debounceJob: Job? = null
    private var activeTaskJob: Job? = null
    private var qrScanJob: Job? = null
    private var regionSmartScanJob: Job? = null
    private var fullScreenTextJob: Job? = null
    private var cachedA11yBlocks: List<TextBlockResult> = emptyList()
    private var pendingRegionAfterConsent: SelectionRegion? = null
    private var pendingConfirmedSearchRegion: SelectionRegion? = null
    private var pendingModelDownloadLangs: Set<String> = emptySet()
    private var pendingModelDownloadRetry: (() -> Unit)? = null
    private var showOriginalText = false
    private var selectionGeneration = 0L
    private var userModifiedSelectionInSession = false
    private var lastInsetLeft = 0
    private var lastInsetTop = 0
    private var lastInsetRight = 0
    private var lastInsetBottom = 0

    val isShowing: Boolean
        get() = rootView != null

    fun show(
        service: AccessibilityService?,
        initialPackage: String?,
        initialSnapshot: Bitmap? = null
    ) {
        safeModeManager.updateForegroundPackage(initialPackage)
        val decision = safeModeManager.evaluateActiveApp(initialPackage)
        if (decision is SafeModeManager.SafeModeDecision.Blocked) {
            initialSnapshot?.let { if (!it.isRecycled) it.recycle() }
            haltAllAndDismiss("Safe Mode: ${decision.reason}")
            return
        }

        if (isShowing) {
            // Never keep a stale previous session alive when Bubble is re-invoked!
            dismiss()
        }

        val isFromAccessibilityService = context is AccessibilityService
        if (!isFromAccessibilityService && !CompatibilityHelper.isOverlayPermissionGranted(context)) {
            initialSnapshot?.let { if (!it.isRecycled) it.recycle() }
            Toast.makeText(
                context,
                locCtx().getString(R.string.overlay_permission_required_toast),
                Toast.LENGTH_LONG
            ).show()
            return
        }

        activeServiceRef = service
        userModifiedSelectionInSession = false
        replaceSessionSnapshot(initialSnapshot)

        val localizedContext = LocaleHelper.wrapContext(context, preferences.appLanguageCode)
        val themedBase = ContextThemeWrapper(localizedContext, R.style.Theme_Bubble)
        val themedContext = ThemeManager.wrapOverlayContext(themedBase, preferences)
        val view = LayoutInflater.from(themedContext)
            .inflate(R.layout.overlay_bubble_container, null) as OverlayRootFrameLayout
        rootView = view

        val topBar = view.findViewById<View>(R.id.topControlsBar)
        val bottomBar = view.findViewById<View>(R.id.bottomActionRow)
        bottomActionRow = bottomBar
        selectionView = view.findViewById(R.id.selectionOverlayView)
        translationRenderer = view.findViewById(R.id.translationOverlayRenderer)
        actionPanelView = view.findViewById(R.id.primaryActionButtonsRow)
        btnToggleOriginal = view.findViewById(R.id.btnToggleOriginal)
        btnCopyResultText = view.findViewById(R.id.btnCopyResultText)
        tvStatusHint = view.findViewById(R.id.tvStatusHint)
        topBarSpacer = view.findViewById(R.id.topBarSpacer)
        uploadConfirmCard = view.findViewById(R.id.uploadConfirmCard)
        tvUploadConfirmMsg = view.findViewById(R.id.tvUploadConfirmMsg)
        modelDownloadConfirmCard = view.findViewById(R.id.modelDownloadConfirmCard)
        tvModelDownloadConfirmMsg = view.findViewById(R.id.tvModelDownloadConfirmMsg)
        btnConfirmModelDownload = view.findViewById(R.id.btnConfirmModelDownload)

        val panelConfig = preferences.actionPanelConfig
        val topBasePadding = topBar.paddingTop
        val fallbackTopInset = getStatusBarHeightFallback()
        val fallbackBottomInset = getNavigationBarHeightFallback()
        lastInsetLeft = 0
        lastInsetTop = fallbackTopInset
        lastInsetRight = 0
        lastInsetBottom = fallbackBottomInset
        topBar.setPadding(
            topBar.paddingLeft,
            topBasePadding + fallbackTopInset,
            topBar.paddingRight,
            topBar.paddingBottom
        )
        ActionPanelView.applyContainerPosition(
            container = bottomBar,
            config = panelConfig,
            insetLeft = 0,
            insetTop = fallbackTopInset,
            insetRight = 0,
            insetBottom = fallbackBottomInset
        )
        ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
            val sysBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            lastInsetLeft = maxOf(sysBars.left, 0)
            lastInsetTop = maxOf(sysBars.top, 0)
            lastInsetRight = maxOf(sysBars.right, 0)
            lastInsetBottom = maxOf(sysBars.bottom, 0)
            topBar.setPadding(
                topBar.paddingLeft,
                topBasePadding + lastInsetTop,
                topBar.paddingRight,
                topBar.paddingBottom
            )
            ActionPanelView.applyContainerPosition(
                container = bottomBar,
                config = panelConfig,
                insetLeft = lastInsetLeft,
                insetTop = lastInsetTop,
                insetRight = lastInsetRight,
                insetBottom = lastInsetBottom
            )
            insets
        }

        view.onBackPressedListener = {
            when {
                expandedCardHelper?.dismiss() == true -> Unit
                modelDownloadConfirmCard?.visibility == View.VISIBLE -> {
                    clearModelDownloadPrompt()
                    updateStatusHint(null)
                }
                uploadConfirmCard?.visibility == View.VISIBLE -> {
                    uploadConfirmCard?.visibility = View.GONE
                    pendingConfirmedSearchRegion = null
                }
                languageBarHelper?.closePicker() == true -> Unit
                languageBarHelper?.exitTextSelectMode() == true -> Unit
                else -> dismiss()
            }
        }

        view.findViewById<View>(R.id.btnFullScreenSelect).setOnClickListener {
            expandSelectionToFullScreen()
        }

        view.findViewById<ImageButton>(R.id.btnCloseOverlay).setOnClickListener {
            dismiss()
        }

        view.findViewById<View>(R.id.btnCancelUpload).setOnClickListener {
            uploadConfirmCard?.visibility = View.GONE
            pendingConfirmedSearchRegion = null
            updateStatusHint(null)
        }

        view.findViewById<View>(R.id.btnProceedUpload).setOnClickListener {
            uploadConfirmCard?.visibility = View.GONE
            val region = pendingConfirmedSearchRegion ?: return@setOnClickListener
            pendingConfirmedSearchRegion = null
            dispatchVisualSearchNow(service, region)
        }

        view.findViewById<View>(R.id.btnCancelModelDownload).setOnClickListener {
            clearModelDownloadPrompt()
            updateStatusHint(null)
        }

        btnConfirmModelDownload?.setOnClickListener {
            val langs = pendingModelDownloadLangs
            val retryAction = pendingModelDownloadRetry
            clearModelDownloadPrompt()
            if (langs.isEmpty()) return@setOnClickListener
            startConfirmedModelDownload(langs, retryAction)
        }

        languageBarHelper = OverlayLanguageBarHelper(
            context = themedContext,
            rootView = view,
            preferences = preferences,
            onLanguagePairChanged = {
                clearModelDownloadPrompt()
                val region = selectionView?.getCurrentRegion()
                if (activeMode == ActionMode.TRANSLATE && region != null && region.isValid()) {
                    executeTranslate(service, region)
                }
            },
            onSearchEngineChanged = {
                debounceJob?.cancel()
                uploadConfirmCard?.visibility = View.GONE
                clearModelDownloadPrompt()
                pendingConfirmedSearchRegion = null
                val region = selectionView?.getCurrentRegion()
                if (activeMode == ActionMode.VISUAL_SEARCH && region != null && region.isValid()) {
                    if (preferences.autoSearchAfterSelection) {
                        scheduleDebouncedAction(service, region)
                    } else {
                        val engineName = searchRegistry.getActiveVisualEngine().name
                        updateStatusHint(locCtx().getString(R.string.overlay_engine_ready_hint_fmt, engineName))
                    }
                }
            },
            onTranslateSelectedBlocksRequested = { selectedBlocks ->
                translateExplicitBlocks(selectedBlocks)
            },
            onRequestRescanTextBlocks = {
                runAutoFullScreenTextScan(service, enterSelectWhenDone = true)
            },
            onEnterTextSelectRequested = {
                openScopedSelectText(service)
            },
            onTextSelectStatusHint = { hint ->
                updateStatusHint(hint)
            },
            onDismissOverlayRequested = { dismiss() },
            onSmartDetectionInteraction = {
                // Point 2: immediately cancel auto-search / auto-translate countdown when user opens All(N) or interacts with Smart Detection!
                debounceJob?.cancel()
                uploadConfirmCard?.visibility = View.GONE
                pendingConfirmedSearchRegion = null
                updateStatusHint(null)
            },
            onSmartDetectionFound = { count ->
                // Point 1: optionally pause automatic translation when Smart Detection detects items in selection
                if (preferences.pauseAutoTranslateOnSmartDetect && activeMode == ActionMode.TRANSLATE && debounceJob?.isActive == true) {
                    debounceJob?.cancel()
                    updateStatusHint(locCtx().getString(R.string.overlay_smart_detect_paused_translate_hint, count))
                }
            }
        )

        btnToggleOriginal?.setOnClickListener {
            val resultState = currentState as? BubbleOverlayState.Result ?: return@setOnClickListener
            showOriginalText = !showOriginalText
            btnToggleOriginal?.text = localizedContext.getString(
                if (showOriginalText) R.string.overlay_translated else R.string.overlay_original
            )
            translationRenderer?.setTranslations(
                resultState.blocks,
                showOriginalText,
                preferences.translationOverlayStyle
            )
        }

        btnCopyResultText?.setOnClickListener {
            val resultState = currentState as? BubbleOverlayState.Result ?: return@setOnClickListener
            val text = resultState.blocks.joinToString("\n") {
                if (showOriginalText) it.originalText else it.translatedText
            }
            if (text.isNotBlank()) {
                QrActionHelper.copyToClipboard(
                    localizedContext,
                    localizedContext.getString(
                        if (showOriginalText) R.string.overlay_label_original_text else R.string.overlay_label_translated_text
                    ),
                    text
                )
            }
        }

        applyOverlayPreferences(themedContext)
        activeMode = preferences.lastActionMode
        val accent = ThemeManager.resolveOverlayAccentColor(themedContext, preferences)
        actionPanelView?.render(panelConfig, activeMode, accent)
        actionPanelView?.onActionButtonClick = { actionType ->
            handlePanelAction(service, actionType)
        }
        languageBarHelper?.setVisibleForMode(activeMode)

        expandedCardHelper = ExpandedTranslationCardHelper(localizedContext, view)
        selectionView?.listener = object : SelectionOverlayView.SelectionListener {
            override fun onSelectionInteractionStarted() {
                selectionGeneration++
                expandedCardHelper?.dismiss()
                debounceJob?.cancel()
                activeTaskJob?.cancel()
                fullScreenTextJob?.cancel()
                qrScanJob?.cancel()
                regionSmartScanJob?.cancel()
                translationRenderer?.clear()
                btnToggleOriginal?.visibility = View.GONE
                btnCopyResultText?.visibility = View.GONE
                languageBarHelper?.setTranslationResultVisible(false)
                languageBarHelper?.hideQrCard()
                languageBarHelper?.clearDetectedCards()
                uploadConfirmCard?.visibility = View.GONE
                clearModelDownloadPrompt()
                updateStatusHint(null)
                languageBarHelper?.setDraggingMode(true)
            }

            override fun onSelectionInteractionEnded() {
                languageBarHelper?.setDraggingMode(false)
            }

            override fun onSelectionInsideTap(x: Float, y: Float): Boolean {
                val hit = translationRenderer?.hitTestBlock(x, y) ?: return false
                expandedCardHelper?.show(hit.block, hit.isTruncated)
                return true
            }

            override fun onSelectionChanged(region: SelectionRegion, wasMoveOnly: Boolean) {
                userModifiedSelectionInSession = true
                translationRenderer?.clear()
                btnToggleOriginal?.visibility = View.GONE
                btnCopyResultText?.visibility = View.GONE
                languageBarHelper?.setTranslationResultVisible(false)
                languageBarHelper?.updateSelectionScopePreview(region.bounds)
                val isStandaloneSmart = (activeMode == ActionMode.SMART_DETECT)
                if (preferences.autoQrScanEnabled || isStandaloneSmart) {
                    runAutoQrScanForRegion(region)
                } else {
                    languageBarHelper?.hideQrCard()
                }
                if (preferences.autoLinkDetectEnabled || preferences.hasAnyExtraSmartDetectorEnabled() || isStandaloneSmart) {
                    languageBarHelper?.updateLinksForRegion(region.bounds)
                    runRegionSmartDetectionScan(region)
                } else {
                    languageBarHelper?.clearDetectedCards()
                }
                val shouldAutoRun = when (activeMode) {
                    ActionMode.TRANSLATE -> preferences.autoTranslateSelection
                    ActionMode.VISUAL_SEARCH -> preferences.autoSearchAfterSelection && !wasMoveOnly
                    ActionMode.SMART_DETECT -> false
                }
                if (shouldAutoRun) {
                    scheduleDebouncedAction(service, region)
                }
            }

            override fun onSelectionCleared() {
                selectionGeneration++
                expandedCardHelper?.dismiss()
                debounceJob?.cancel()
                activeTaskJob?.cancel()
                fullScreenTextJob?.cancel()
                qrScanJob?.cancel()
                regionSmartScanJob?.cancel()
                translationRenderer?.clear()
                btnToggleOriginal?.visibility = View.GONE
                btnCopyResultText?.visibility = View.GONE
                languageBarHelper?.setTranslationResultVisible(false)
                languageBarHelper?.updateSelectionScopePreview(null)
                languageBarHelper?.hideQrCard()
                languageBarHelper?.clearDetectedCards()
                updateStatusHint(null)
            }
        }

        val layoutType = CompatibilityHelper.getOverlayWindowType(
            fromAccessibilityService = isFromAccessibilityService
        )
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val allowAnim = ThemeManager.areAnimationsAllowed(context, preferences.animationsEnabled)
        if (allowAnim) {
            view.alpha = 0f
            windowManager.addView(view, params)
            view.requestFocus()
            ViewCompat.requestApplyInsets(view)
            view.animate().alpha(1f).setDuration(140L).start()
        } else {
            windowManager.addView(view, params)
            view.requestFocus()
            ViewCompat.requestApplyInsets(view)
        }
        currentState = BubbleOverlayState.Selecting(activeMode)

        view.post {
            if (!isShowing) return@post
            if (preferences.translateEntireScreen && !userModifiedSelectionInSession) {
                selectionView?.selectFullScreen(
                    insetLeft = lastInsetLeft,
                    insetTop = lastInsetTop,
                    insetRight = lastInsetRight,
                    insetBottom = lastInsetBottom
                )
            }
            val initialRegion = selectionView?.getCurrentRegion()
            languageBarHelper?.updateSelectionScopePreview(initialRegion?.bounds)
            if (initialRegion != null && initialRegion.isValid() && preferences.autoQrScanEnabled && sessionSnapshot != null) {
                runAutoQrScanForRegion(initialRegion)
            }
            // Single lightweight ML Kit full-screen pass populates both Select Text and initial Smart Detection
            runAutoFullScreenTextScan(service)
        }
    }

    private fun handlePanelAction(service: AccessibilityService?, actionType: ActionPanelButtonType) {
        val wasCountingDownBeforeTap = debounceJob?.isActive == true
        debounceJob?.cancel()
        uploadConfirmCard?.visibility = View.GONE
        clearModelDownloadPrompt()
        val region = selectionView?.getCurrentRegion() ?: return
        val lCtx = locCtx()

        when (actionType) {
            ActionPanelButtonType.TRANSLATE -> {
                activeMode = ActionMode.TRANSLATE
                preferences.lastActionMode = activeMode
                actionPanelView?.updateActiveMode(activeMode)
                languageBarHelper?.setVisibleForMode(activeMode)
                if (region.isValid()) executeTranslate(service, region)
            }
            ActionPanelButtonType.SEARCH_IMAGE -> {
                val wasAlreadySearch = (activeMode == ActionMode.VISUAL_SEARCH)
                activeMode = ActionMode.VISUAL_SEARCH
                preferences.lastActionMode = activeMode
                actionPanelView?.updateActiveMode(activeMode)
                languageBarHelper?.setVisibleForMode(activeMode)
                translationRenderer?.clear()
                btnToggleOriginal?.visibility = View.GONE
                btnCopyResultText?.visibility = View.GONE
                languageBarHelper?.setTranslationResultVisible(false)
                if (region.isValid()) {
                    if (wasAlreadySearch && (wasCountingDownBeforeTap || performanceManager.getVisualSearchDebounceMs() <= 0L)) {
                        requestVisualSearch(service, region)
                    } else {
                        // Switching from Translate -> Search (or tapping Search fresh) ALWAYS respects user's configured delay!
                        scheduleDebouncedAction(service, region)
                    }
                }
            }
            ActionPanelButtonType.SMART_DETECT -> {
                activeMode = ActionMode.SMART_DETECT
                preferences.lastActionMode = activeMode
                actionPanelView?.updateActiveMode(activeMode)
                languageBarHelper?.setVisibleForMode(activeMode)
                translationRenderer?.clear()
                btnToggleOriginal?.visibility = View.GONE
                btnCopyResultText?.visibility = View.GONE
                languageBarHelper?.setTranslationResultVisible(false)
                if (region.isValid()) {
                    executeStandaloneSmartDetection(service, region)
                }
            }
            ActionPanelButtonType.FULL_SCREEN -> {
                expandSelectionToFullScreen()
            }
            ActionPanelButtonType.SELECT_TEXT -> {
                openScopedSelectText(service)
            }
            ActionPanelButtonType.COPY_IMAGE -> executeImageTool(service, region) { bmp ->
                val ok = OverlayExtraActionsHelper.copyImageToClipboard(context, bmp)
                Toast.makeText(
                    context,
                    lCtx.getString(if (ok) R.string.panel_toast_image_copied else R.string.panel_toast_action_failed),
                    Toast.LENGTH_SHORT
                ).show()
            }
            ActionPanelButtonType.SAVE_IMAGE -> executeImageTool(service, region) { bmp ->
                val ok = OverlayExtraActionsHelper.saveImageToGallery(context, bmp)
                Toast.makeText(
                    context,
                    lCtx.getString(if (ok) R.string.panel_toast_image_saved else R.string.panel_toast_action_failed),
                    Toast.LENGTH_SHORT
                ).show()
            }
            ActionPanelButtonType.SHARE_IMAGE -> executeImageTool(service, region) { bmp ->
                val ok = OverlayExtraActionsHelper.shareImage(context, bmp, lCtx.getString(R.string.panel_action_share_image))
                if (ok) dismiss()
            }
        }
    }

    private fun executeImageTool(
        service: AccessibilityService?,
        region: SelectionRegion,
        onBitmapReady: (Bitmap) -> Unit
    ) {
        if (!region.isValid()) return
        activeTaskJob?.cancel()
        activeTaskJob = scope.launch {
            val cropped = obtainCroppedBitmap(service, region, entireScreen = false, forOcr = false) ?: return@launch
            try {
                onBitmapReady(cropped.bitmap)
            } finally {
                if (!cropped.bitmap.isRecycled) cropped.bitmap.recycle()
            }
        }
    }

    private fun expandSelectionToFullScreen() {
        userModifiedSelectionInSession = false
        debounceJob?.cancel()
        uploadConfirmCard?.visibility = View.GONE
        pendingConfirmedSearchRegion = null
        translationRenderer?.clear()
        btnToggleOriginal?.visibility = View.GONE
        btnCopyResultText?.visibility = View.GONE
        languageBarHelper?.setTranslationResultVisible(false)
        selectionView?.selectFullScreen(
            insetLeft = lastInsetLeft,
            insetTop = lastInsetTop,
            insetRight = lastInsetRight,
            insetBottom = lastInsetBottom
        )
        val fullRegion = selectionView?.getCurrentRegion()
        languageBarHelper?.updateSelectionScopePreview(fullRegion?.bounds)
        if (fullRegion != null && fullRegion.isValid()) {
            if (preferences.autoQrScanEnabled) {
                runAutoQrScanForRegion(fullRegion)
            }
            if (preferences.autoLinkDetectEnabled || preferences.hasAnyExtraSmartDetectorEnabled()) {
                languageBarHelper?.updateLinksForRegion(fullRegion.bounds)
                runRegionSmartDetectionScan(fullRegion, debounceMs = 80L)
            }
        }
        updateStatusHint(locCtx().getString(R.string.overlay_fullscreen_ready_hint))
    }

    private fun openScopedSelectText(service: AccessibilityService?) {
        val helper = languageBarHelper ?: return
        if (helper.isTextSelectMode) {
            helper.exitTextSelectMode()
            return
        }
        debounceJob?.cancel()
        uploadConfirmCard?.visibility = View.GONE
        translationRenderer?.clear()
        btnToggleOriginal?.visibility = View.GONE
        btnCopyResultText?.visibility = View.GONE
        helper.setTranslationResultVisible(false)
        val region = selectionView?.getCurrentRegion()
        if (region == null || !region.isValid()) {
            helper.enterTextSelectMode()
            return
        }

        activeTaskJob?.cancel()
        activeTaskJob = scope.launch {
            updateStatusHint(locCtx().getString(R.string.overlay_reading_text))
            val dm = context.resources.displayMetrics
            val vw = (selectionView?.width ?: 0).takeIf { it > 0 } ?: dm.widthPixels
            val vh = (selectionView?.height ?: 0).takeIf { it > 0 } ?: dm.heightPixels
            val marginPx = 4f * dm.density

            val cropped = obtainCroppedBitmap(
                service = service,
                region = region,
                entireScreen = false,
                forOcr = true
            )
            val croppedOcrBlocks = if (cropped != null) {
                try {
                    ocrManager.recognizeBitmap(
                        bitmap = cropped.bitmap,
                        cropOffsetLeft = cropped.cropLeft,
                        cropOffsetTop = cropped.cropTop,
                        scaleFactor = cropped.scaleX,
                        scaleX = cropped.scaleX,
                        scaleY = cropped.scaleY,
                        padPx = cropped.padPx
                    )
                } finally {
                    if (!cropped.bitmap.isRecycled) cropped.bitmap.recycle()
                }
            } else {
                emptyList()
            }

            val scopedBlocks = withContext(Dispatchers.Default) {
                val fromCropped = com.bubble.screentools.ocr.TextBlockRegionFilter.filterBlocksInRegion(
                    blocks = com.bubble.screentools.ocr.TextBlockSanitizer.sanitizeForSelectText(
                        blocks = croppedOcrBlocks,
                        viewWidth = vw.toFloat(),
                        viewHeight = vh.toFloat()
                    ),
                    regionBounds = region.bounds,
                    marginPx = marginPx
                )
                if (fromCropped.isNotEmpty()) {
                    fromCropped
                } else {
                    val fromCached = com.bubble.screentools.ocr.TextBlockRegionFilter.filterBlocksInRegion(
                        blocks = helper.getFullScreenTextBlocks(),
                        regionBounds = region.bounds,
                        marginPx = marginPx
                    )
                    if (fromCached.isNotEmpty() || service == null) {
                        fromCached
                    } else {
                        val a11y = com.bubble.screentools.ocr.TextBlockSanitizer.sanitizeForSelectText(
                            blocks = textExtractor.extractFromAccessibilityTree(
                                service = service,
                                region = region,
                                entireScreen = false
                            ),
                            viewWidth = vw.toFloat(),
                            viewHeight = vh.toFloat()
                        )
                        com.bubble.screentools.ocr.TextBlockRegionFilter.filterBlocksInRegion(
                            blocks = a11y,
                            regionBounds = region.bounds,
                            marginPx = marginPx
                        )
                    }
                }
            }

            if (!isShowing) return@launch
            updateStatusHint(null)
            helper.enterTextSelectMode(scopedBlocks = scopedBlocks, scopeBounds = region.bounds)
        }
    }

    private fun runAutoFullScreenTextScan(
        service: AccessibilityService?,
        enterSelectWhenDone: Boolean = false
    ) {
        fullScreenTextJob?.cancel()
        fullScreenTextJob = scope.launch {
            languageBarHelper?.setScanningFullScreenText(true)
            var snapshot = sessionSnapshot
            val dm = context.resources.displayMetrics
            val vw = (selectionView?.width ?: 0).takeIf { it > 0 } ?: dm.widthPixels
            val vh = (selectionView?.height ?: 0).takeIf { it > 0 } ?: dm.heightPixels

            // On Android 11+ Accessibility mode, if Select Text was tapped while snapshot is null, capture on demand
            if ((snapshot == null || snapshot.isRecycled) && enterSelectWhenDone &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && service != null
            ) {
                rootView?.visibility = View.INVISIBLE
                delay(50L)
                val cap = screenCaptureManager.captureFullScreenViaAccessibility(service)
                rootView?.visibility = View.VISIBLE
                if (cap is ScreenCaptureManager.FullScreenCaptureResult.Success) {
                    replaceSessionSnapshot(cap.bitmap)
                    snapshot = cap.bitmap
                }
            }

            val ocrBlocks = if (snapshot != null && !snapshot.isRecycled) {
                ocrManager.recognizeFullScreen(
                    source = snapshot,
                    viewWidth = vw,
                    viewHeight = vh,
                    maxDimensionPx = performanceManager.getMaxOcrDimensionPx()
                )
            } else {
                emptyList()
            }

            val a11yBlocks = if (service != null && (ocrBlocks.isEmpty() || preferences.autoLinkDetectEnabled || preferences.hasAnyExtraSmartDetectorEnabled())) {
                withContext(Dispatchers.Default) {
                    val fullRect = RectF(0f, 0f, vw.toFloat(), vh.toFloat())
                    com.bubble.screentools.ocr.TextBlockSanitizer.sanitizeForSelectText(
                        blocks = textExtractor.extractFromAccessibilityTree(
                            service = service,
                            region = SelectionRegion(fullRect, SelectionShape.RECTANGLE),
                            entireScreen = true
                        ),
                        viewWidth = vw.toFloat(),
                        viewHeight = vh.toFloat()
                    )
                }
            } else {
                emptyList()
            }
            cachedA11yBlocks = a11yBlocks

            val finalBlocks = if (ocrBlocks.isNotEmpty()) ocrBlocks else a11yBlocks
            if (isShowing) {
                languageBarHelper?.setScanningFullScreenText(false)
                languageBarHelper?.setDetectedFullScreenTextBlocks(finalBlocks)
                if (enterSelectWhenDone) {
                    if (finalBlocks.isNotEmpty()) {
                        openScopedSelectText(service)
                    } else {
                        Toast.makeText(
                            context,
                            locCtx().getString(R.string.overlay_no_text_to_select),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            if (isShowing && a11yBlocks.isNotEmpty() && (preferences.autoLinkDetectEnabled || preferences.hasAnyExtraSmartDetectorEnabled())) {
                languageBarHelper?.mergeRegionScopedFallbackBlocks(a11yBlocks)
            }
        }
    }

    /**
     * Runs a crisp high-resolution OCR pass STRICTLY inside the user's active selection box
     * so small monospace links, emails, units, and currencies are read reliably without EVER
     * detecting anything outside the selection frame.
     */
    private fun runRegionSmartDetectionScan(region: SelectionRegion, debounceMs: Long = 260L) {
        val snapshot = sessionSnapshot ?: return
        if (snapshot.isRecycled || !region.isValid()) return
        val myGen = selectionGeneration
        regionSmartScanJob?.cancel()
        regionSmartScanJob = scope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            if (!isShowing || snapshot.isRecycled || myGen != selectionGeneration) return@launch
            val vw = selectionView?.width ?: 0
            val vh = selectionView?.height ?: 0
            val cropped = withContext(Dispatchers.Default) {
                BitmapCropHelper.cropAndMask(
                    source = snapshot,
                    region = region,
                    maxDimensionPx = performanceManager.getMaxOcrDimensionPx(),
                    viewWidth = vw,
                    viewHeight = vh,
                    forOcr = true,
                    qualityMode = preferences.translationQualityMode
                )
            }
            val regionBlocks = try {
                ocrManager.recognizeBitmap(
                    bitmap = cropped.bitmap,
                    cropOffsetLeft = cropped.cropLeft,
                    cropOffsetTop = cropped.cropTop,
                    scaleFactor = cropped.scaleX,
                    scaleX = cropped.scaleX,
                    scaleY = cropped.scaleY,
                    padPx = cropped.padPx,
                    enableCjkFallback = false,
                    preferFastMlKit = true
                )
            } finally {
                if (!cropped.bitmap.isRecycled) cropped.bitmap.recycle()
            }
            if (!isShowing || myGen != selectionGeneration) return@launch
            val scopedBlocks = com.bubble.screentools.ocr.TextBlockRegionFilter.filterBlocksInRegion(
                blocks = regionBlocks,
                regionBounds = region.bounds,
                marginPx = 2f * context.resources.displayMetrics.density
            )
            languageBarHelper?.updateDetectedFromRegionBlocks(scopedBlocks)
            if (scopedBlocks.isEmpty() && cachedA11yBlocks.isNotEmpty()) {
                languageBarHelper?.mergeRegionScopedFallbackBlocks(cachedA11yBlocks)
            }
        }
    }

    private fun runAutoQrScanForRegion(region: SelectionRegion) {
        val snapshot = sessionSnapshot
        if (snapshot == null || snapshot.isRecycled || !region.isValid()) {
            languageBarHelper?.hideQrCard()
            return
        }
        val myGen = selectionGeneration
        qrScanJob?.cancel()
        qrScanJob = scope.launch {
            val vw = selectionView?.width ?: 0
            val vh = selectionView?.height ?: 0
            val cropped = withContext(Dispatchers.Default) {
                BitmapCropHelper.cropAndMask(
                    source = snapshot,
                    region = region,
                    maxDimensionPx = 1400,
                    viewWidth = vw,
                    viewHeight = vh,
                    forOcr = false
                )
            }
            val found = try {
                qrScanner.scanBitmap(
                    bitmap = cropped.bitmap,
                    offsetLeft = cropped.cropLeft,
                    offsetTop = cropped.cropTop,
                    scaleFactor = cropped.scaleX
                )
            } finally {
                if (!cropped.bitmap.isRecycled) cropped.bitmap.recycle()
            }
            if (isShowing && myGen == selectionGeneration) {
                if (found.isNotEmpty()) {
                    languageBarHelper?.showDetectedQrs(found) { sessionSnapshot }
                } else {
                    languageBarHelper?.hideQrCard()
                }
            }
        }
    }

    private fun applyOverlayPreferences(themedContext: Context) {
        val selConfig = preferences.selectionConfig
        val themeConfig = preferences.themeConfig
        val resolvedBorder = ThemeManager.resolveSelectionBorderColor(themedContext, selConfig, themeConfig)
        val allowAnim = ThemeManager.areAnimationsAllowed(context, selConfig.animationEnabled)
        selectionView?.applyConfig(selConfig, resolvedBorder, allowAnim)
        selectionView?.hapticEnabled = preferences.hapticFeedbackEnabled
    }

    private fun locCtx(): Context = LocaleHelper.wrapContext(context, preferences.appLanguageCode)

    private fun executeStandaloneSmartDetection(service: AccessibilityService?, region: SelectionRegion) {
        activeTaskJob?.cancel()
        qrScanJob?.cancel()
        regionSmartScanJob?.cancel()
        activeTaskJob = scope.launch {
            updateStatusHint(locCtx().getString(R.string.overlay_smart_detect_scanning))
            val croppedForQr = obtainCroppedBitmap(service, region, entireScreen = false, forOcr = false)
            if (croppedForQr != null) {
                val foundQr = try {
                    qrScanner.scanBitmap(
                        bitmap = croppedForQr.bitmap,
                        offsetLeft = croppedForQr.cropLeft,
                        offsetTop = croppedForQr.cropTop,
                        scaleFactor = croppedForQr.scaleX
                    )
                } finally {
                    if (!croppedForQr.bitmap.isRecycled) croppedForQr.bitmap.recycle()
                }
                if (isShowing) {
                    if (foundQr.isNotEmpty()) {
                        languageBarHelper?.showDetectedQrs(foundQr) { sessionSnapshot }
                    } else {
                        languageBarHelper?.hideQrCard()
                    }
                }
            }
            val croppedForOcr = obtainCroppedBitmap(service, region, entireScreen = false, forOcr = true)
            if (croppedForOcr != null) {
                val regionBlocks = try {
                    ocrManager.recognizeBitmap(
                        bitmap = croppedForOcr.bitmap,
                        cropOffsetLeft = croppedForOcr.cropLeft,
                        cropOffsetTop = croppedForOcr.cropTop,
                        scaleFactor = croppedForOcr.scaleX,
                        scaleX = croppedForOcr.scaleX,
                        scaleY = croppedForOcr.scaleY,
                        padPx = croppedForOcr.padPx,
                        enableCjkFallback = false,
                        preferFastMlKit = true
                    )
                } finally {
                    if (!croppedForOcr.bitmap.isRecycled) croppedForOcr.bitmap.recycle()
                }
                if (isShowing) {
                    languageBarHelper?.updateDetectedFromRegionBlocks(regionBlocks)
                    if (cachedA11yBlocks.isNotEmpty()) {
                        languageBarHelper?.mergeRegionScopedFallbackBlocks(cachedA11yBlocks)
                    }
                }
            }
            if (!isShowing) return@launch
            updateStatusHint(null)
            val opened = languageBarHelper?.openSmartDetectionResultsForActiveMode() == true
            if (!opened) {
                updateStatusHint(locCtx().getString(R.string.overlay_smart_detect_none))
            }
        }
    }

    private fun scheduleDebouncedAction(service: AccessibilityService?, region: SelectionRegion) {
        debounceJob?.cancel()
        debounceJob = scope.launch {
            when (activeMode) {
                ActionMode.TRANSLATE -> {
                    delay(performanceManager.getTranslateDebounceMs())
                    if (preferences.pauseAutoTranslateOnSmartDetect &&
                        languageBarHelper?.hasAnySmartDetectionForCurrentRegion() == true
                    ) {
                        updateStatusHint(locCtx().getString(R.string.overlay_smart_detect_paused_translate_hint, 1))
                        return@launch
                    }
                    executeTranslate(service, region)
                }
                ActionMode.VISUAL_SEARCH -> {
                    val totalMs = performanceManager.getVisualSearchDebounceMs()
                    val engineName = searchRegistry.getActiveVisualEngine().name
                    if (totalMs <= 0L) {
                        requestVisualSearch(service, region)
                    } else {
                        var remainingMs = totalMs
                        while (remainingMs > 0L) {
                            val secLabel = ceil(remainingMs / 1000.0).toInt().coerceAtLeast(1)
                            updateStatusHint(locCtx().getString(R.string.overlay_countdown_fmt, engineName, secLabel))
                            val stepMs = minOf(1000L, remainingMs)
                            delay(stepMs)
                            remainingMs -= stepMs
                        }
                        requestVisualSearch(service, region)
                    }
                }
                ActionMode.SMART_DETECT -> Unit
            }
        }
    }

    private fun activeOcrLanguageHint(): String? = ScriptLanguageResolver.mapOcrPackToLangHint(
        ocrMode = preferences.ocrEngineMode,
        activePaddlePack = preferences.activePaddlePack,
        activeTesseractLang = preferences.activeTesseractLang
    )

    private fun clearModelDownloadPrompt() {
        modelDownloadConfirmCard?.visibility = View.GONE
        pendingModelDownloadLangs = emptySet()
        pendingModelDownloadRetry = null
    }

    private fun showModelDownloadPrompt(langCodes: Set<String>, retryAction: () -> Unit) {
        pendingModelDownloadLangs = langCodes
        pendingModelDownloadRetry = retryAction
        val langNames = langCodes.joinToString(", ") { SupportedLanguages.displayNameFor(it) }
        val estMb = TranslationManager.estimateDownloadSizeMb(langCodes.size)
        tvModelDownloadConfirmMsg?.text = locCtx().getString(
            R.string.overlay_model_download_confirm_msg,
            langNames,
            estMb
        )
        btnConfirmModelDownload?.text = locCtx().getString(
            R.string.overlay_model_download_confirm_btn,
            estMb
        )
        uploadConfirmCard?.visibility = View.GONE
        modelDownloadConfirmCard?.visibility = View.VISIBLE
        updateStatusHint(null)
    }

    private fun startConfirmedModelDownload(langCodes: Set<String>, retryAction: (() -> Unit)?) {
        activeTaskJob?.cancel()
        activeTaskJob = scope.launch {
            val ok = translationManager.downloadLanguageModels(langCodes) { code ->
                scope.launch(Dispatchers.Main) {
                    if (isShowing) {
                        updateStatusHint(
                            locCtx().getString(
                                R.string.overlay_downloading_model_single_fmt,
                                SupportedLanguages.displayNameFor(code)
                            )
                        )
                    }
                }
            }
            if (!isShowing) return@launch
            if (ok) {
                retryAction?.invoke()
            } else {
                val missingNames = langCodes.joinToString(", ") { SupportedLanguages.displayNameFor(it) }
                val msg = locCtx().getString(R.string.overlay_model_missing_offline_fmt, missingNames)
                updateStatusHint(msg)
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun translateExplicitBlocks(
        blocks: List<TextBlockResult>,
        bypassDownloadConfirmation: Boolean = false
    ) {
        if (blocks.isEmpty()) return
        clearModelDownloadPrompt()
        fullScreenTextJob?.cancel()
        regionSmartScanJob?.cancel()
        val myGen = selectionGeneration
        activeTaskJob?.cancel()
        activeTaskJob = scope.launch {
            updateStatusHint(locCtx().getString(R.string.overlay_translating_fmt, blocks.size))
            val activeByorProfile = preferences.getActiveByorProfile()
            val isNetworkOnline = com.bubble.screentools.util.NetworkStatusHelper.isNetworkConnected(context)
            val isByorMode = preferences.translationEngineMode == com.bubble.screentools.model.TranslationEngineMode.BYOR_ONLINE
            val byorKey = if (activeByorProfile != null) {
                com.bubble.screentools.translation.byor.ByorSecretStore(context).getApiKey(activeByorProfile.id).orEmpty()
            } else {
                ""
            }
            if (isByorMode && activeByorProfile != null && isNetworkOnline) {
                updateStatusHint(locCtx().getString(R.string.overlay_byor_translating_fmt, activeByorProfile.name))
            }
            val batchResult = translationManager.translateBlocksDetailed(
                blocks = blocks,
                sourceLangPref = preferences.sourceLanguageCode,
                targetLangPref = preferences.targetLanguageCode,
                autoDetect = preferences.autoDetectLanguage,
                useCache = preferences.translationCacheEnabled,
                qualityMode = preferences.translationQualityMode,
                contextProfile = preferences.translationContextProfile,
                preferredSources = preferences.preferredSourceLanguages,
                fallbackSourceLang = preferences.fallbackLanguageCode,
                ocrLangHint = activeOcrLanguageHint(),
                translationEngineMode = preferences.translationEngineMode,
                allowAutoModelDownload = bypassDownloadConfirmation || !preferences.confirmBeforeModelDownload,
                byorProfile = activeByorProfile,
                byorApiKey = byorKey,
                byorFallbackToOffline = preferences.byorFallbackToOffline,
                isNetworkConnected = isNetworkOnline,
                onDownloadingModel = { src, tgt ->
                    scope.launch(Dispatchers.Main) {
                        if (isShowing) {
                            updateStatusHint(
                                locCtx().getString(
                                    R.string.overlay_downloading_model_fmt,
                                    SupportedLanguages.shortLabelFor(src),
                                    SupportedLanguages.shortLabelFor(tgt)
                                )
                            )
                        }
                    }
                }
            )
            if (!isShowing || myGen != selectionGeneration) return@launch
            if (batchResult.confirmationRequiredLangs.isNotEmpty()) {
                showModelDownloadPrompt(batchResult.confirmationRequiredLangs) {
                    translateExplicitBlocks(blocks, bypassDownloadConfirmation = true)
                }
                return@launch
            }
            val dm = context.resources.displayMetrics
            val vw = (selectionView?.width ?: 0).takeIf { it > 0 } ?: dm.widthPixels
            val vh = (selectionView?.height ?: 0).takeIf { it > 0 } ?: dm.heightPixels
            val translated = withContext(Dispatchers.Default) {
                AdaptiveOverlayColorSampler.enrichWithAdaptiveStyles(batchResult.blocks, sessionSnapshot, vw, vh)
            }
            if (!isShowing || myGen != selectionGeneration) return@launch
            val targetNorm = preferences.targetLanguageCode.lowercase()
            languageBarHelper?.lastDetectedSourceLang = translated
                .firstOrNull { !it.detectedLangCode.equals(targetNorm, ignoreCase = true) }
                ?.detectedLangCode
                ?: translated.firstOrNull()?.detectedLangCode
            showOriginalText = false
            currentState = BubbleOverlayState.Result(ActionMode.TRANSLATE, translated, showOriginal = false)
            translationRenderer?.setTranslations(
                translated,
                showOriginalText = false,
                style = preferences.translationOverlayStyle
            )
            btnToggleOriginal?.text = locCtx().getString(R.string.overlay_original)
            btnToggleOriginal?.visibility = View.VISIBLE
            btnCopyResultText?.visibility = View.VISIBLE
            languageBarHelper?.setTranslationResultVisible(true)
            if (batchResult.byorErrorMessage != null) {
                val msg = locCtx().getString(R.string.overlay_byor_error_fmt, batchResult.byorErrorMessage)
                updateStatusHint(msg)
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            } else if (batchResult.byorFallbackUsed) {
                updateStatusHint(locCtx().getString(R.string.overlay_byor_fallback_offline))
            } else if (batchResult.usedByorOnline && activeByorProfile != null) {
                updateStatusHint(locCtx().getString(R.string.overlay_byor_active_badge_fmt, activeByorProfile.name))
            } else if (batchResult.missingModelLangs.isNotEmpty()) {
                val missingNames = batchResult.missingModelLangs.joinToString(", ") {
                    SupportedLanguages.displayNameFor(it)
                }
                val msg = locCtx().getString(R.string.overlay_model_missing_offline_fmt, missingNames)
                updateStatusHint(msg)
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            } else {
                updateStatusHint(null)
            }
        }
    }

    private fun executeTranslate(
        service: AccessibilityService?,
        region: SelectionRegion,
        bypassDownloadConfirmation: Boolean = false
    ) {
        val decision = safeModeManager.evaluateActiveApp()
        if (decision is SafeModeManager.SafeModeDecision.Blocked) {
            haltAllAndDismiss(decision.reason)
            return
        }

        clearModelDownloadPrompt()
        fullScreenTextJob?.cancel()
        regionSmartScanJob?.cancel()
        val myGen = selectionGeneration
        activeTaskJob?.cancel()
        activeTaskJob = scope.launch {
            currentState = BubbleOverlayState.Scanning(ActionMode.TRANSLATE, region)
            updateStatusHint(locCtx().getString(R.string.overlay_reading_text))

            val useEntireScreen = com.bubble.screentools.ocr.TextBlockRegionFilter.shouldTranslateEntireScreen(
                prefTranslateEntireScreen = preferences.translateEntireScreen,
                userModifiedSelectionInSession = userModifiedSelectionInSession
            )
            val ocrStartMs = System.currentTimeMillis()
            val cropped = obtainCroppedBitmap(
                service = service,
                region = region,
                entireScreen = useEntireScreen,
                forOcr = true
            )
            val activeByorProfile = preferences.getActiveByorProfile()
            val isNetworkOnline = com.bubble.screentools.util.NetworkStatusHelper.isNetworkConnected(context)
            val wantMangaVision = preferences.mangaVisionContextEnabled &&
                preferences.translationContextProfile == com.bubble.screentools.model.TranslationContextProfile.MANGA_GAME &&
                activeByorProfile != null &&
                com.bubble.screentools.translation.byor.ByorTranslationClient.supportsVisionContext(activeByorProfile.preset) &&
                isNetworkOnline
            var panelVisionBase64: String? = null
            val ocrBlocks = if (cropped != null) {
                try {
                    if (wantMangaVision) {
                        panelVisionBase64 = withContext(Dispatchers.Default) {
                            com.bubble.screentools.translation.byor.ByorTranslationClient.encodePanelBitmapToBase64Jpeg(cropped.bitmap)
                        }
                    }
                    ocrManager.recognizeBitmap(
                        bitmap = cropped.bitmap,
                        cropOffsetLeft = cropped.cropLeft,
                        cropOffsetTop = cropped.cropTop,
                        scaleFactor = cropped.scaleX,
                        scaleX = cropped.scaleX,
                        scaleY = cropped.scaleY,
                        padPx = cropped.padPx
                    )
                } finally {
                    if (!cropped.bitmap.isRecycled) {
                        cropped.bitmap.recycle()
                    }
                }
            } else {
                emptyList()
            }

            val scopedOcrBlocks = if (useEntireScreen) {
                ocrBlocks
            } else {
                com.bubble.screentools.ocr.TextBlockRegionFilter.filterBlocksInRegion(
                    blocks = ocrBlocks,
                    regionBounds = region.bounds,
                    marginPx = 2f * context.resources.displayMetrics.density
                )
            }
            if (!isShowing || myGen != selectionGeneration) return@launch
            val usedA11yFallback = scopedOcrBlocks.isEmpty()
            val blocks = if (scopedOcrBlocks.isNotEmpty()) {
                scopedOcrBlocks
            } else {
                withContext(Dispatchers.Default) {
                    textExtractor.extractFromAccessibilityTree(
                        service = service,
                        region = region,
                        entireScreen = useEntireScreen
                    )
                }
            }
            BubbleLogger.logOcrMetrics(
                engine = preferences.ocrEngineMode.name,
                blockCount = blocks.size,
                durationMs = (System.currentTimeMillis() - ocrStartMs).coerceAtLeast(0L),
                usedAccessibilityFallback = usedA11yFallback
            )

            if (blocks.isEmpty()) {
                if (wantMangaVision && !panelVisionBase64.isNullOrBlank() && activeByorProfile != null) {
                    val byorKey = com.bubble.screentools.translation.byor.ByorSecretStore(context).getApiKey(activeByorProfile.id).orEmpty()
                    if (byorKey.isNotBlank()) {
                        updateStatusHint(locCtx().getString(R.string.overlay_byor_vision_translating_fmt, activeByorProfile.name))
                        val srcForVision = if (preferences.autoDetectLanguage) "auto" else preferences.sourceLanguageCode
                        val visionRes = com.bubble.screentools.translation.byor.ByorTranslationClient.detectAndTranslateMangaWithVision(
                            profile = activeByorProfile,
                            apiKey = byorKey,
                            panelJpegBase64 = panelVisionBase64,
                            sourceLang = srcForVision,
                            targetLang = preferences.targetLanguageCode
                        )
                        if (!isShowing || myGen != selectionGeneration) return@launch
                        if (visionRes.success && visionRes.items.isNotEmpty()) {
                            val dm = context.resources.displayMetrics
                            val vw = (selectionView?.width ?: 0).takeIf { it > 0 } ?: dm.widthPixels
                            val vh = (selectionView?.height ?: 0).takeIf { it > 0 } ?: dm.heightPixels
                            val visionBounds = if (preferences.translateEntireScreen) {
                                RectF(0f, 0f, vw.toFloat(), vh.toFloat())
                            } else {
                                region.bounds
                            }
                            val rawTranslated = com.bubble.screentools.translation.byor.ByorTranslationClient.mapVisionBubblesToTranslatedBlocks(
                                items = visionRes.items,
                                regionBounds = visionBounds,
                                detectedLangCode = srcForVision
                            )
                            val translated = withContext(Dispatchers.Default) {
                                AdaptiveOverlayColorSampler.enrichWithAdaptiveStyles(rawTranslated, sessionSnapshot, vw, vh)
                            }
                            if (!isShowing || myGen != selectionGeneration) return@launch
                            if (translated.isNotEmpty()) {
                                languageBarHelper?.lastDetectedSourceLang = srcForVision
                                showOriginalText = false
                                currentState = BubbleOverlayState.Result(ActionMode.TRANSLATE, translated, showOriginal = false)
                                translationRenderer?.setTranslations(
                                    translated,
                                    showOriginalText = false,
                                    style = preferences.translationOverlayStyle
                                )
                                btnToggleOriginal?.text = locCtx().getString(R.string.overlay_original)
                                btnToggleOriginal?.visibility = View.VISIBLE
                                btnCopyResultText?.visibility = View.VISIBLE
                                languageBarHelper?.setTranslationResultVisible(true)
                                updateStatusHint(locCtx().getString(R.string.overlay_byor_active_badge_fmt, activeByorProfile.name))
                                return@launch
                            }
                        } else if (!visionRes.errorMessage.isNullOrBlank()) {
                            val msg = locCtx().getString(R.string.overlay_byor_error_fmt, visionRes.errorMessage)
                            updateStatusHint(msg)
                            return@launch
                        }
                    }
                }
                updateStatusHint(locCtx().getString(R.string.overlay_no_text_found))
                return@launch
            }

            currentState = BubbleOverlayState.Translating(region, blocks.size)
            updateStatusHint(locCtx().getString(R.string.overlay_translating_fmt, blocks.size))

            val isByorMode = preferences.translationEngineMode == com.bubble.screentools.model.TranslationEngineMode.BYOR_ONLINE
            val byorKey = if (activeByorProfile != null) {
                com.bubble.screentools.translation.byor.ByorSecretStore(context).getApiKey(activeByorProfile.id).orEmpty()
            } else {
                ""
            }
            if (isByorMode && activeByorProfile != null && isNetworkOnline) {
                updateStatusHint(
                    locCtx().getString(
                        if (panelVisionBase64 != null) R.string.overlay_byor_vision_translating_fmt else R.string.overlay_byor_translating_fmt,
                        activeByorProfile.name
                    )
                )
            }

            val batchResult = translationManager.translateBlocksDetailed(
                blocks = blocks,
                sourceLangPref = preferences.sourceLanguageCode,
                targetLangPref = preferences.targetLanguageCode,
                autoDetect = preferences.autoDetectLanguage,
                useCache = preferences.translationCacheEnabled,
                qualityMode = preferences.translationQualityMode,
                contextProfile = preferences.translationContextProfile,
                preferredSources = preferences.preferredSourceLanguages,
                fallbackSourceLang = preferences.fallbackLanguageCode,
                ocrLangHint = if (ocrBlocks.isNotEmpty()) activeOcrLanguageHint() else null,
                translationEngineMode = preferences.translationEngineMode,
                allowAutoModelDownload = bypassDownloadConfirmation || !preferences.confirmBeforeModelDownload,
                byorProfile = activeByorProfile,
                byorApiKey = byorKey,
                byorFallbackToOffline = preferences.byorFallbackToOffline,
                isNetworkConnected = isNetworkOnline,
                visionPanelJpegBase64 = panelVisionBase64,
                onDownloadingModel = { src, tgt ->
                    scope.launch(Dispatchers.Main) {
                        if (isShowing) {
                            updateStatusHint(
                                locCtx().getString(
                                    R.string.overlay_downloading_model_fmt,
                                    SupportedLanguages.shortLabelFor(src),
                                    SupportedLanguages.shortLabelFor(tgt)
                                )
                            )
                        }
                    }
                }
            )
            if (!isShowing || myGen != selectionGeneration) return@launch
            if (batchResult.confirmationRequiredLangs.isNotEmpty()) {
                showModelDownloadPrompt(batchResult.confirmationRequiredLangs) {
                    translateExplicitBlocks(blocks, bypassDownloadConfirmation = true)
                }
                return@launch
            }
            val dm = context.resources.displayMetrics
            val vw = (selectionView?.width ?: 0).takeIf { it > 0 } ?: dm.widthPixels
            val vh = (selectionView?.height ?: 0).takeIf { it > 0 } ?: dm.heightPixels
            val translated = withContext(Dispatchers.Default) {
                AdaptiveOverlayColorSampler.enrichWithAdaptiveStyles(batchResult.blocks, sessionSnapshot, vw, vh)
            }
            if (!isShowing || myGen != selectionGeneration) return@launch

            val targetNorm = preferences.targetLanguageCode.lowercase()
            languageBarHelper?.lastDetectedSourceLang = translated
                .firstOrNull { !it.detectedLangCode.equals(targetNorm, ignoreCase = true) }
                ?.detectedLangCode
                ?: translated.firstOrNull()?.detectedLangCode
            showOriginalText = false
            currentState = BubbleOverlayState.Result(ActionMode.TRANSLATE, translated, showOriginal = false)
            translationRenderer?.setTranslations(
                translated,
                showOriginalText = false,
                style = preferences.translationOverlayStyle
            )
            btnToggleOriginal?.text = locCtx().getString(R.string.overlay_original)
            btnToggleOriginal?.visibility = View.VISIBLE
            btnCopyResultText?.visibility = View.VISIBLE
            languageBarHelper?.setTranslationResultVisible(true)
            if (batchResult.byorErrorMessage != null) {
                val msg = locCtx().getString(R.string.overlay_byor_error_fmt, batchResult.byorErrorMessage)
                updateStatusHint(msg)
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            } else if (batchResult.byorFallbackUsed) {
                updateStatusHint(locCtx().getString(R.string.overlay_byor_fallback_offline))
            } else if (batchResult.usedByorOnline && activeByorProfile != null) {
                updateStatusHint(locCtx().getString(R.string.overlay_byor_active_badge_fmt, activeByorProfile.name))
            } else if (batchResult.missingModelLangs.isNotEmpty()) {
                val missingNames = batchResult.missingModelLangs.joinToString(", ") {
                    SupportedLanguages.displayNameFor(it)
                }
                val msg = locCtx().getString(R.string.overlay_model_missing_offline_fmt, missingNames)
                updateStatusHint(msg)
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            } else {
                updateStatusHint(null)
            }
        }
    }

    private fun requestVisualSearch(service: AccessibilityService?, region: SelectionRegion) {
        if (preferences.confirmBeforeImageUpload) {
            pendingConfirmedSearchRegion = region
            val engineName = searchRegistry.getActiveVisualEngine().name
            tvUploadConfirmMsg?.text = locCtx().getString(R.string.search_confirm_upload_msg, engineName)
            uploadConfirmCard?.visibility = View.VISIBLE
            return
        }
        dispatchVisualSearchNow(service, region)
    }

    private fun dispatchVisualSearchNow(service: AccessibilityService?, region: SelectionRegion) {
        val decision = safeModeManager.evaluateActiveApp()
        if (decision is SafeModeManager.SafeModeDecision.Blocked) {
            haltAllAndDismiss(decision.reason)
            return
        }

        activeTaskJob?.cancel()
        activeTaskJob = scope.launch {
            currentState = BubbleOverlayState.Searching(region)
            val engineItem = searchRegistry.getActiveVisualEngine()
            updateStatusHint(locCtx().getString(R.string.overlay_preparing_search_fmt, engineItem.name))

            val cropped = obtainCroppedBitmap(
                service = service,
                region = region,
                entireScreen = false,
                forOcr = false,
                maxDimOverride = preferences.searchMaxResolutionPx
            ) ?: return@launch

            val dispatch = try {
                lensManager.launchVisualSearch(cropped.bitmap, engineItem)
            } finally {
                if (!cropped.bitmap.isRecycled) {
                    cropped.bitmap.recycle()
                }
            }

            when (dispatch) {
                is LensIntegrationManager.VisualSearchDispatchResult.OpenedSharesheet -> {
                    Toast.makeText(context, dispatch.fallbackNotice, Toast.LENGTH_LONG).show()
                    dismiss()
                }
                is LensIntegrationManager.VisualSearchDispatchResult.Error -> {
                    updateStatusHint(dispatch.message)
                }
                else -> dismiss()
            }
        }
    }

    private suspend fun obtainCroppedBitmap(
        service: AccessibilityService?,
        region: SelectionRegion,
        entireScreen: Boolean,
        forOcr: Boolean,
        maxDimOverride: Int? = null
    ): CroppedBitmapResult? {
        val maxDim = maxDimOverride ?: performanceManager.getMaxOcrDimensionPx()
        val vw = selectionView?.width ?: 0
        val vh = selectionView?.height ?: 0
        val qualityMode = preferences.translationQualityMode

        val existing = sessionSnapshot
        if (existing != null && !existing.isRecycled) {
            val effectiveRegion = if (entireScreen) {
                val targetW = if (vw > 0) vw.toFloat() else existing.width.toFloat()
                val targetH = if (vh > 0) vh.toFloat() else existing.height.toFloat()
                SelectionRegion(
                    bounds = RectF(0f, 0f, targetW, targetH),
                    shape = SelectionShape.RECTANGLE
                )
            } else {
                region
            }
            return withContext(Dispatchers.Default) {
                BitmapCropHelper.cropAndMask(
                    source = existing,
                    region = effectiveRegion,
                    maxDimensionPx = maxDim,
                    viewWidth = vw,
                    viewHeight = vh,
                    forOcr = forOcr,
                    qualityMode = qualityMode,
                    isMangaProfile = preferences.translationContextProfile == com.bubble.screentools.model.TranslationContextProfile.MANGA_GAME
                )
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && service != null) {
            rootView?.visibility = View.INVISIBLE
            delay(50L)
            var result = screenCaptureManager.captureFullScreenViaAccessibility(service)
            if (result is ScreenCaptureManager.FullScreenCaptureResult.RateLimited) {
                // Retry once after Android's short screenshot cooldown so sessionSnapshot is populated for Adaptive Cover
                delay(450L)
                result = screenCaptureManager.captureFullScreenViaAccessibility(service)
            }
            rootView?.visibility = View.VISIBLE

            return when (result) {
                is ScreenCaptureManager.FullScreenCaptureResult.Success -> {
                    replaceSessionSnapshot(result.bitmap)
                    val effectiveRegion = if (entireScreen) {
                        val targetW = if (vw > 0) vw.toFloat() else result.bitmap.width.toFloat()
                        val targetH = if (vh > 0) vh.toFloat() else result.bitmap.height.toFloat()
                        SelectionRegion(
                            bounds = RectF(0f, 0f, targetW, targetH),
                            shape = SelectionShape.RECTANGLE
                        )
                    } else {
                        region
                    }
                    withContext(Dispatchers.Default) {
                        BitmapCropHelper.cropAndMask(
                            source = result.bitmap,
                            region = effectiveRegion,
                            maxDimensionPx = maxDim,
                            viewWidth = vw,
                            viewHeight = vh,
                            forOcr = forOcr,
                            qualityMode = qualityMode,
                            isMangaProfile = preferences.translationContextProfile == com.bubble.screentools.model.TranslationContextProfile.MANGA_GAME
                        )
                    }
                }
                ScreenCaptureManager.FullScreenCaptureResult.ProtectedContent -> {
                    haltAllAndDismiss(locCtx().getString(R.string.overlay_flag_secure_blocked))
                    null
                }
                ScreenCaptureManager.FullScreenCaptureResult.RateLimited -> {
                    updateStatusHint(locCtx().getString(R.string.overlay_wait_rate_limit))
                    null
                }
                is ScreenCaptureManager.FullScreenCaptureResult.Failed -> {
                    updateStatusHint(result.message)
                    null
                }
            }
        }

        if (!screenCaptureManager.hasActiveGrant) {
            pendingRegionAfterConsent = region
            updateStatusHint(locCtx().getString(R.string.overlay_requesting_capture))
            rootView?.visibility = View.GONE
            MediaProjectionConsentActivity.launch(context)
            return null
        }

        val dm = context.resources.displayMetrics
        val effectiveRegionForProjection = if (entireScreen) {
            val targetW = (if (vw > 0) vw else dm.widthPixels).toFloat()
            val targetH = (if (vh > 0) vh else dm.heightPixels).toFloat()
            SelectionRegion(
                bounds = RectF(0f, 0f, targetW, targetH),
                shape = SelectionShape.RECTANGLE
            )
        } else {
            region
        }
        rootView?.visibility = View.INVISIBLE
        delay(50L)
        val captureResult = screenCaptureManager.captureCroppedRegion(
            region = effectiveRegionForProjection,
            maxDimensionPx = maxDim,
            viewWidth = vw,
            viewHeight = vh,
            forOcr = forOcr,
            qualityMode = qualityMode,
            isMangaProfile = preferences.translationContextProfile == com.bubble.screentools.model.TranslationContextProfile.MANGA_GAME
        )
        rootView?.visibility = View.VISIBLE

        return when (captureResult) {
            is ScreenCaptureManager.CaptureResult.Success -> {
                captureResult.fullSnapshot?.let { replaceSessionSnapshot(it) }
                captureResult.cropped
            }
            ScreenCaptureManager.CaptureResult.ProtectedContent -> {
                haltAllAndDismiss(locCtx().getString(R.string.overlay_flag_secure_blocked))
                null
            }
            ScreenCaptureManager.CaptureResult.PermissionRequired -> {
                pendingRegionAfterConsent = region
                rootView?.visibility = View.GONE
                MediaProjectionConsentActivity.launch(context)
                null
            }
            is ScreenCaptureManager.CaptureResult.Failed -> {
                updateStatusHint(captureResult.message)
                null
            }
            ScreenCaptureManager.CaptureResult.Busy -> null
        }
    }

    fun resumePendingAfterCaptureGrant(service: AccessibilityService?) {
        rootView?.visibility = View.VISIBLE
        rootView?.requestFocus()
        val region = pendingRegionAfterConsent ?: return
        pendingRegionAfterConsent = null
        when (activeMode) {
            ActionMode.TRANSLATE -> executeTranslate(service, region)
            ActionMode.VISUAL_SEARCH -> requestVisualSearch(service, region)
            ActionMode.SMART_DETECT -> executeStandaloneSmartDetection(service, region)
        }
    }

    fun onCaptureDenied() {
        rootView?.visibility = View.VISIBLE
        rootView?.requestFocus()
        pendingRegionAfterConsent = null
        updateStatusHint(locCtx().getString(R.string.overlay_capture_denied))
    }

    fun haltAllAndDismiss(notice: String? = null) {
        debounceJob?.cancel()
        activeTaskJob?.cancel()
        qrScanJob?.cancel()
        regionSmartScanJob?.cancel()
        fullScreenTextJob?.cancel()
        cachedA11yBlocks = emptyList()
        pendingRegionAfterConsent = null
        pendingConfirmedSearchRegion = null
        clearModelDownloadPrompt()
        replaceSessionSnapshot(null)
        screenCaptureManager.releaseSession()
        MediaProjectionService.stop(context)
        if (preferences.autoCleanupTempImages) {
            TemporaryImageProvider.cleanupCache(context, forceDeleteAll = true)
        }
        dismiss()
        if (!notice.isNullOrBlank()) {
            Toast.makeText(context, notice, Toast.LENGTH_LONG).show()
        }
    }

    fun dismiss() {
        debounceJob?.cancel()
        activeTaskJob?.cancel()
        qrScanJob?.cancel()
        regionSmartScanJob?.cancel()
        fullScreenTextJob?.cancel()
        cachedA11yBlocks = emptyList()
        replaceSessionSnapshot(null)
        ocrManager.release()
        qrScanner.release()
        translationManager.release()
        languageDetector.release()
        if (preferences.restrictCaptureToActiveOverlay) {
            screenCaptureManager.releaseSession()
            MediaProjectionService.stop(context)
        }
        val view = rootView
        rootView = null
        selectionView = null
        translationRenderer = null
        actionPanelView = null
        bottomActionRow = null
        btnToggleOriginal = null
        btnCopyResultText = null
        tvStatusHint = null
        topBarSpacer = null
        uploadConfirmCard = null
        tvUploadConfirmMsg = null
        modelDownloadConfirmCard = null
        tvModelDownloadConfirmMsg = null
        btnConfirmModelDownload = null
        pendingModelDownloadLangs = emptySet()
        pendingModelDownloadRetry = null
        languageBarHelper = null
        activeServiceRef = null
        currentState = BubbleOverlayState.Idle
        if (view != null) {
            runCatching { windowManager.removeViewImmediate(view) }
        }
    }

    private fun replaceSessionSnapshot(newBitmap: Bitmap?) {
        val old = sessionSnapshot
        if (old != null && old !== newBitmap && !old.isRecycled) {
            old.recycle()
        }
        sessionSnapshot = newBitmap
    }

    private fun updateStatusHint(text: String?) {
        if (text.isNullOrBlank()) {
            tvStatusHint?.visibility = View.GONE
            topBarSpacer?.visibility = View.VISIBLE
        } else {
            tvStatusHint?.text = text
            tvStatusHint?.visibility = View.VISIBLE
            topBarSpacer?.visibility = View.GONE
        }
    }

    private fun getStatusBarHeightFallback(): Int {
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else 0
    }

    private fun getNavigationBarHeightFallback(): Int {
        val id = context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else 0
    }
}
