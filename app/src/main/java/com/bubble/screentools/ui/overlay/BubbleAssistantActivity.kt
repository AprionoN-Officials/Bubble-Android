package com.bubble.screentools.ui.overlay

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.RectF
import java.lang.ref.WeakReference
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.bubble.screentools.R
import com.bubble.screentools.capture.BitmapCropHelper
import com.bubble.screentools.capture.SessionSnapshotStore
import com.bubble.screentools.data.BubblePreferences
import com.bubble.screentools.lens.LensIntegrationManager
import com.bubble.screentools.lens.SearchEngineRegistry
import com.bubble.screentools.model.ActionMode
import com.bubble.screentools.model.ActionPanelButtonType
import com.bubble.screentools.model.BubbleOverlayState
import com.bubble.screentools.model.SelectionRegion
import com.bubble.screentools.model.SelectionShape
import com.bubble.screentools.model.TextBlockResult
import com.bubble.screentools.ocr.OCRManager
import com.bubble.screentools.qr.QrActionHelper
import com.bubble.screentools.qr.QrCodeScanner
import com.bubble.screentools.theme.ThemeManager
import com.bubble.screentools.translation.LanguageDetectionManager
import com.bubble.screentools.translation.ScriptLanguageResolver
import com.bubble.screentools.translation.SupportedLanguages
import com.bubble.screentools.translation.TranslationManager
import com.bubble.screentools.util.BubbleLogger
import com.bubble.screentools.util.PerformanceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ceil

/**
 * Fullscreen edge-to-edge session UI launched when Bubble is invoked as the
 * Default Digital Assistant (zero recording prompt, zero Accessibility required).
 * Integrates custom Selection appearance, custom Action Panel (with 2-button default),
 * Quality/Context Translation, Multi-Engine Search, Auto QR, Auto Link Detection, Live Text,
 * and Copy/Save/Share image actions.
 */
class BubbleAssistantActivity : AppCompatActivity() {

    private lateinit var preferences: BubblePreferences
    private lateinit var performanceManager: PerformanceManager
    private lateinit var lensManager: LensIntegrationManager
    private lateinit var searchRegistry: SearchEngineRegistry
    private lateinit var ocrManager: OCRManager

    private val qrScanner = QrCodeScanner()
    private val languageDetector = LanguageDetectionManager()
    private val translationManager: TranslationManager by lazy {
        TranslationManager(languageDetector, applicationContext)
    }

    private var frozenScreenshot: Bitmap? = null
    private var assistTextBlocks: List<TextBlockResult> = emptyList()

    private lateinit var ivFrozenScreen: ImageView
    private lateinit var selectionView: SelectionOverlayView
    private lateinit var translationRenderer: TranslationOverlayRenderer
    private lateinit var actionPanelView: ActionPanelView
    private lateinit var bottomActionRow: View
    private lateinit var btnToggleOriginal: Button
    private lateinit var btnCopyResultText: Button
    private lateinit var tvStatusHint: TextView
    private lateinit var topBarSpacer: View
    private lateinit var uploadConfirmCard: View
    private lateinit var tvUploadConfirmMsg: TextView
    private lateinit var btnCancelUpload: View
    private lateinit var btnProceedUpload: View
    private lateinit var modelDownloadConfirmCard: View
    private lateinit var tvModelDownloadConfirmMsg: TextView
    private lateinit var btnCancelModelDownload: View
    private lateinit var btnConfirmModelDownload: TextView
    private lateinit var languageBarHelper: OverlayLanguageBarHelper
    private lateinit var expandedCardHelper: ExpandedTranslationCardHelper

    private var activeMode: ActionMode = ActionMode.TRANSLATE
    private var currentState: BubbleOverlayState = BubbleOverlayState.Idle
    private var debounceJob: Job? = null
    private var activeTaskJob: Job? = null
    private var qrScanJob: Job? = null
    private var regionSmartScanJob: Job? = null
    private var fullScreenTextJob: Job? = null
    private var showOriginalText = false
    private var selectionGeneration = 0L
    private var userModifiedSelectionInSession = false
    private var pendingConfirmedSearchRegion: SelectionRegion? = null
    private var pendingModelDownloadLangs: Set<String> = emptySet()
    private var pendingModelDownloadRetry: (() -> Unit)? = null
    private var lastInsetLeft = 0
    private var lastInsetTop = 0
    private var lastInsetRight = 0
    private var lastInsetBottom = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        preferences = BubblePreferences(this)
        ThemeManager.applyToActivityBeforeContent(this, preferences)
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val payload = SessionSnapshotStore.consume()
        if (payload == null) {
            finishAndRemoveTask()
            return
        }

        activeInstance = WeakReference(this)
        frozenScreenshot = payload.screenshot
        assistTextBlocks = payload.assistTextBlocks

        performanceManager = PerformanceManager(preferences)
        lensManager = LensIntegrationManager(this)
        searchRegistry = SearchEngineRegistry(preferences)
        ocrManager = OCRManager(this, preferences)
        activeMode = preferences.lastActionMode

        setContentView(R.layout.overlay_bubble_container)

        val root = findViewById<OverlayRootFrameLayout>(R.id.overlayRoot)
        val topBar = findViewById<View>(R.id.topControlsBar)
        bottomActionRow = findViewById(R.id.bottomActionRow)
        ivFrozenScreen = findViewById(R.id.ivFrozenScreen)
        selectionView = findViewById(R.id.selectionOverlayView)
        translationRenderer = findViewById(R.id.translationOverlayRenderer)
        actionPanelView = findViewById(R.id.primaryActionButtonsRow)
        btnToggleOriginal = findViewById(R.id.btnToggleOriginal)
        btnCopyResultText = findViewById(R.id.btnCopyResultText)
        tvStatusHint = findViewById(R.id.tvStatusHint)
        topBarSpacer = findViewById(R.id.topBarSpacer)
        uploadConfirmCard = findViewById(R.id.uploadConfirmCard)
        tvUploadConfirmMsg = findViewById(R.id.tvUploadConfirmMsg)
        btnCancelUpload = findViewById(R.id.btnCancelUpload)
        btnProceedUpload = findViewById(R.id.btnProceedUpload)
        modelDownloadConfirmCard = findViewById(R.id.modelDownloadConfirmCard)
        tvModelDownloadConfirmMsg = findViewById(R.id.tvModelDownloadConfirmMsg)
        btnCancelModelDownload = findViewById(R.id.btnCancelModelDownload)
        btnConfirmModelDownload = findViewById(R.id.btnConfirmModelDownload)

        if (frozenScreenshot != null) {
            ivFrozenScreen.setImageBitmap(frozenScreenshot)
            ivFrozenScreen.visibility = View.VISIBLE
        }

        val panelConfig = preferences.actionPanelConfig
        val topBasePadding = topBar.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val sysBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            lastInsetLeft = sysBars.left
            lastInsetTop = sysBars.top
            lastInsetRight = sysBars.right
            lastInsetBottom = sysBars.bottom
            topBar.setPadding(
                topBar.paddingLeft,
                topBasePadding + sysBars.top,
                topBar.paddingRight,
                topBar.paddingBottom
            )
            ActionPanelView.applyContainerPosition(
                container = bottomActionRow,
                config = panelConfig,
                insetLeft = sysBars.left,
                insetTop = sysBars.top,
                insetRight = sysBars.right,
                insetBottom = sysBars.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(root)

        val handleBack: () -> Unit = {
            when {
                ::expandedCardHelper.isInitialized && expandedCardHelper.dismiss() -> Unit
                modelDownloadConfirmCard.visibility == View.VISIBLE -> {
                    clearModelDownloadPrompt()
                    updateStatusHint(null)
                }
                uploadConfirmCard.visibility == View.VISIBLE -> {
                    uploadConfirmCard.visibility = View.GONE
                    pendingConfirmedSearchRegion = null
                }
                languageBarHelper.closePicker() -> Unit
                languageBarHelper.exitTextSelectMode() -> Unit
                else -> finishCleanly()
            }
        }
        root.onBackPressedListener = handleBack
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = handleBack()
        })

        findViewById<View>(R.id.btnFullScreenSelect).setOnClickListener {
            expandSelectionToFullScreen()
        }

        findViewById<ImageButton>(R.id.btnCloseOverlay).setOnClickListener {
            finishCleanly()
        }

        btnCancelUpload.setOnClickListener {
            uploadConfirmCard.visibility = View.GONE
            pendingConfirmedSearchRegion = null
            updateStatusHint(null)
        }

        btnProceedUpload.setOnClickListener {
            uploadConfirmCard.visibility = View.GONE
            val region = pendingConfirmedSearchRegion ?: return@setOnClickListener
            pendingConfirmedSearchRegion = null
            dispatchVisualSearchNow(region)
        }

        btnCancelModelDownload.setOnClickListener {
            clearModelDownloadPrompt()
            updateStatusHint(null)
        }

        btnConfirmModelDownload.setOnClickListener {
            val langs = pendingModelDownloadLangs
            val retryAction = pendingModelDownloadRetry
            clearModelDownloadPrompt()
            if (langs.isEmpty()) return@setOnClickListener
            startConfirmedModelDownload(langs, retryAction)
        }

        languageBarHelper = OverlayLanguageBarHelper(
            context = this,
            rootView = root,
            preferences = preferences,
            onLanguagePairChanged = {
                clearModelDownloadPrompt()
                val region = selectionView.getCurrentRegion()
                if (activeMode == ActionMode.TRANSLATE && region.isValid()) {
                    executeTranslate(region)
                }
            },
            onSearchEngineChanged = {
                debounceJob?.cancel()
                uploadConfirmCard.visibility = View.GONE
                clearModelDownloadPrompt()
                pendingConfirmedSearchRegion = null
                val region = selectionView.getCurrentRegion()
                if (activeMode == ActionMode.VISUAL_SEARCH && region.isValid()) {
                    if (preferences.autoSearchAfterSelection) {
                        scheduleDebouncedAction(region)
                    } else {
                        val engineName = searchRegistry.getActiveVisualEngine().name
                        updateStatusHint(getString(R.string.overlay_engine_ready_hint_fmt, engineName))
                    }
                }
            },
            onTranslateSelectedBlocksRequested = { selectedBlocks ->
                translateExplicitBlocks(selectedBlocks)
            },
            onRequestRescanTextBlocks = {
                runAutoFullScreenTextScan(enterSelectWhenDone = true)
            },
            onEnterTextSelectRequested = {
                openScopedSelectText()
            },
            onTextSelectStatusHint = { hint ->
                updateStatusHint(hint)
            },
            onDismissOverlayRequested = { finishCleanly() },
            onSmartDetectionInteraction = {
                debounceJob?.cancel()
                uploadConfirmCard.visibility = View.GONE
                pendingConfirmedSearchRegion = null
                updateStatusHint(null)
            },
            onSmartDetectionFound = { count ->
                if (preferences.pauseAutoTranslateOnSmartDetect && activeMode == ActionMode.TRANSLATE && debounceJob?.isActive == true) {
                    debounceJob?.cancel()
                    updateStatusHint(getString(R.string.overlay_smart_detect_paused_translate_hint, count))
                }
            }
        )

        btnToggleOriginal.setOnClickListener {
            val resultState = currentState as? BubbleOverlayState.Result ?: return@setOnClickListener
            showOriginalText = !showOriginalText
            btnToggleOriginal.text = getString(
                if (showOriginalText) R.string.overlay_translated else R.string.overlay_original
            )
            translationRenderer.setTranslations(
                resultState.blocks,
                showOriginalText,
                preferences.translationOverlayStyle
            )
        }

        btnCopyResultText.setOnClickListener {
            val resultState = currentState as? BubbleOverlayState.Result ?: return@setOnClickListener
            val text = resultState.blocks.joinToString("\n") {
                if (showOriginalText) it.originalText else it.translatedText
            }
            if (text.isNotBlank()) {
                QrActionHelper.copyToClipboard(
                    this,
                    getString(
                        if (showOriginalText) R.string.overlay_label_original_text else R.string.overlay_label_translated_text
                    ),
                    text
                )
            }
        }

        applySelectionPreferences()
        setupActionPanel()

        expandedCardHelper = ExpandedTranslationCardHelper(this, root)
        selectionView.listener = object : SelectionOverlayView.SelectionListener {
            override fun onSelectionInteractionStarted() {
                selectionGeneration++
                expandedCardHelper.dismiss()
                debounceJob?.cancel()
                activeTaskJob?.cancel()
                fullScreenTextJob?.cancel()
                qrScanJob?.cancel()
                regionSmartScanJob?.cancel()
                translationRenderer.clear()
                btnToggleOriginal.visibility = View.GONE
                btnCopyResultText.visibility = View.GONE
                languageBarHelper.setTranslationResultVisible(false)
                languageBarHelper.hideQrCard()
                languageBarHelper.clearDetectedCards()
                uploadConfirmCard.visibility = View.GONE
                clearModelDownloadPrompt()
                updateStatusHint(null)
                languageBarHelper.setDraggingMode(true)
            }

            override fun onSelectionInteractionEnded() {
                languageBarHelper.setDraggingMode(false)
            }

            override fun onSelectionInsideTap(x: Float, y: Float): Boolean {
                val hit = translationRenderer.hitTestBlock(x, y) ?: return false
                expandedCardHelper.show(hit.block, hit.isTruncated)
                return true
            }

            override fun onSelectionChanged(region: SelectionRegion, wasMoveOnly: Boolean) {
                userModifiedSelectionInSession = true
                translationRenderer.clear()
                btnToggleOriginal.visibility = View.GONE
                btnCopyResultText.visibility = View.GONE
                languageBarHelper.setTranslationResultVisible(false)
                languageBarHelper.updateSelectionScopePreview(region.bounds)
                val isStandaloneSmart = (activeMode == ActionMode.SMART_DETECT)
                if (preferences.autoQrScanEnabled || isStandaloneSmart) {
                    runAutoQrScanForRegion(region)
                } else {
                    languageBarHelper.hideQrCard()
                }
                if (preferences.autoLinkDetectEnabled || preferences.hasAnyExtraSmartDetectorEnabled() || isStandaloneSmart) {
                    languageBarHelper.updateLinksForRegion(region.bounds)
                    runRegionSmartDetectionScan(region)
                } else {
                    languageBarHelper.clearDetectedCards()
                }
                val shouldAutoRun = when (activeMode) {
                    ActionMode.TRANSLATE -> preferences.autoTranslateSelection
                    ActionMode.VISUAL_SEARCH -> preferences.autoSearchAfterSelection && !wasMoveOnly
                    ActionMode.SMART_DETECT -> false
                }
                if (shouldAutoRun) {
                    scheduleDebouncedAction(region)
                }
            }

            override fun onSelectionCleared() {
                selectionGeneration++
                expandedCardHelper.dismiss()
                debounceJob?.cancel()
                activeTaskJob?.cancel()
                fullScreenTextJob?.cancel()
                qrScanJob?.cancel()
                regionSmartScanJob?.cancel()
                translationRenderer.clear()
                btnToggleOriginal.visibility = View.GONE
                btnCopyResultText.visibility = View.GONE
                languageBarHelper.setTranslationResultVisible(false)
                languageBarHelper.updateSelectionScopePreview(null)
                languageBarHelper.hideQrCard()
                languageBarHelper.clearDetectedCards()
                updateStatusHint(null)
            }
        }

        currentState = BubbleOverlayState.Selecting(activeMode)

        root.post {
            if (isFinishing) return@post
            if (preferences.translateEntireScreen && !userModifiedSelectionInSession) {
                selectionView.selectFullScreen(
                    insetLeft = lastInsetLeft,
                    insetTop = lastInsetTop,
                    insetRight = lastInsetRight,
                    insetBottom = lastInsetBottom
                )
            }
            val initialRegion = selectionView.getCurrentRegion()
            languageBarHelper.updateSelectionScopePreview(initialRegion.bounds)
            if (initialRegion.isValid() && preferences.autoQrScanEnabled && frozenScreenshot != null) {
                runAutoQrScanForRegion(initialRegion)
            }
            // Single fast ML Kit full-screen pass populates Select Text & initial Smart Detection without heating CPU
            runAutoFullScreenTextScan()
        }
    }

    private fun applySelectionPreferences() {
        val selConfig = preferences.selectionConfig
        val themeConfig = preferences.themeConfig
        val resolvedBorder = ThemeManager.resolveSelectionBorderColor(this, selConfig, themeConfig)
        val allowAnim = ThemeManager.areAnimationsAllowed(this, selConfig.animationEnabled)
        selectionView.applyConfig(selConfig, resolvedBorder, allowAnim)
        selectionView.hapticEnabled = preferences.hapticFeedbackEnabled
    }

    private fun setupActionPanel() {
        val accent = ThemeManager.resolveOverlayAccentColor(this, preferences)
        actionPanelView.render(preferences.actionPanelConfig, activeMode, accent)
        actionPanelView.onActionButtonClick = { actionType ->
            handlePanelAction(actionType)
        }
        languageBarHelper.setVisibleForMode(activeMode)
    }

    private fun handlePanelAction(actionType: ActionPanelButtonType) {
        val wasCountingDownBeforeTap = debounceJob?.isActive == true
        debounceJob?.cancel()
        uploadConfirmCard.visibility = View.GONE
        clearModelDownloadPrompt()
        val region = selectionView.getCurrentRegion()

        when (actionType) {
            ActionPanelButtonType.TRANSLATE -> {
                activeMode = ActionMode.TRANSLATE
                preferences.lastActionMode = activeMode
                actionPanelView.updateActiveMode(activeMode)
                languageBarHelper.setVisibleForMode(activeMode)
                if (region.isValid()) executeTranslate(region)
            }
            ActionPanelButtonType.SEARCH_IMAGE -> {
                val wasAlreadySearch = (activeMode == ActionMode.VISUAL_SEARCH)
                activeMode = ActionMode.VISUAL_SEARCH
                preferences.lastActionMode = activeMode
                actionPanelView.updateActiveMode(activeMode)
                languageBarHelper.setVisibleForMode(activeMode)
                translationRenderer.clear()
                btnToggleOriginal.visibility = View.GONE
                btnCopyResultText.visibility = View.GONE
                languageBarHelper.setTranslationResultVisible(false)
                if (region.isValid()) {
                    if (wasAlreadySearch && (wasCountingDownBeforeTap || performanceManager.getVisualSearchDebounceMs() <= 0L)) {
                        requestVisualSearch(region)
                    } else {
                        // Switching from Translate -> Search (or tapping Search fresh) ALWAYS respects user's configured delay!
                        scheduleDebouncedAction(region)
                    }
                }
            }
            ActionPanelButtonType.SMART_DETECT -> {
                activeMode = ActionMode.SMART_DETECT
                preferences.lastActionMode = activeMode
                actionPanelView.updateActiveMode(activeMode)
                languageBarHelper.setVisibleForMode(activeMode)
                translationRenderer.clear()
                btnToggleOriginal.visibility = View.GONE
                btnCopyResultText.visibility = View.GONE
                languageBarHelper.setTranslationResultVisible(false)
                if (region.isValid()) {
                    executeStandaloneSmartDetection(region)
                }
            }
            ActionPanelButtonType.FULL_SCREEN -> {
                expandSelectionToFullScreen()
            }
            ActionPanelButtonType.SELECT_TEXT -> {
                openScopedSelectText()
            }
            ActionPanelButtonType.COPY_IMAGE -> executeImageTool(region) { bmp ->
                val ok = OverlayExtraActionsHelper.copyImageToClipboard(this, bmp)
                Toast.makeText(
                    this,
                    getString(if (ok) R.string.panel_toast_image_copied else R.string.panel_toast_action_failed),
                    Toast.LENGTH_SHORT
                ).show()
            }
            ActionPanelButtonType.SAVE_IMAGE -> executeImageTool(region) { bmp ->
                val ok = OverlayExtraActionsHelper.saveImageToGallery(this, bmp)
                Toast.makeText(
                    this,
                    getString(if (ok) R.string.panel_toast_image_saved else R.string.panel_toast_action_failed),
                    Toast.LENGTH_SHORT
                ).show()
            }
            ActionPanelButtonType.SHARE_IMAGE -> executeImageTool(region) { bmp ->
                val ok = OverlayExtraActionsHelper.shareImage(this, bmp, getString(R.string.panel_action_share_image))
                if (ok) finishCleanly()
            }
        }
    }

    private fun executeImageTool(region: SelectionRegion, onBitmapReady: (Bitmap) -> Unit) {
        val snapshot = frozenScreenshot
        if (snapshot == null || snapshot.isRecycled) {
            updateStatusHint(getString(R.string.overlay_flag_secure_blocked))
            return
        }
        if (!region.isValid()) return
        activeTaskJob?.cancel()
        activeTaskJob = lifecycleScope.launch {
            val cropped = withContext(Dispatchers.Default) {
                BitmapCropHelper.cropAndMask(
                    source = snapshot,
                    region = region,
                    maxDimensionPx = 2400,
                    viewWidth = selectionView.width,
                    viewHeight = selectionView.height,
                    forOcr = false
                )
            }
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
        uploadConfirmCard.visibility = View.GONE
        pendingConfirmedSearchRegion = null
        translationRenderer.clear()
        btnToggleOriginal.visibility = View.GONE
        btnCopyResultText.visibility = View.GONE
        languageBarHelper.setTranslationResultVisible(false)
        selectionView.selectFullScreen(
            insetLeft = lastInsetLeft,
            insetTop = lastInsetTop,
            insetRight = lastInsetRight,
            insetBottom = lastInsetBottom
        )
        val fullRegion = selectionView.getCurrentRegion()
        languageBarHelper.updateSelectionScopePreview(fullRegion.bounds)
        if (fullRegion.isValid()) {
            if (preferences.autoQrScanEnabled) {
                runAutoQrScanForRegion(fullRegion)
            }
            if (preferences.autoLinkDetectEnabled || preferences.hasAnyExtraSmartDetectorEnabled()) {
                languageBarHelper.updateLinksForRegion(fullRegion.bounds)
                runRegionSmartDetectionScan(fullRegion, debounceMs = 80L)
            }
        }
        updateStatusHint(getString(R.string.overlay_fullscreen_ready_hint))
    }

    private fun openScopedSelectText() {
        if (languageBarHelper.isTextSelectMode) {
            languageBarHelper.exitTextSelectMode()
            return
        }
        debounceJob?.cancel()
        uploadConfirmCard.visibility = View.GONE
        translationRenderer.clear()
        btnToggleOriginal.visibility = View.GONE
        btnCopyResultText.visibility = View.GONE
        languageBarHelper.setTranslationResultVisible(false)
        val region = selectionView.getCurrentRegion()
        if (!region.isValid()) {
            languageBarHelper.enterTextSelectMode()
            return
        }

        activeTaskJob?.cancel()
        activeTaskJob = lifecycleScope.launch {
            updateStatusHint(getString(R.string.overlay_reading_text))
            val dm = resources.displayMetrics
            val vw = selectionView.width.takeIf { it > 0 } ?: dm.widthPixels
            val vh = selectionView.height.takeIf { it > 0 } ?: dm.heightPixels
            val marginPx = 4f * dm.density

            val snapshot = frozenScreenshot
            val croppedOcrBlocks = if (snapshot != null && !snapshot.isRecycled) {
                val cropped = withContext(Dispatchers.Default) {
                    BitmapCropHelper.cropAndMask(
                        source = snapshot,
                        region = region,
                        maxDimensionPx = performanceManager.getMaxOcrDimensionPx(),
                        viewWidth = vw,
                        viewHeight = vh,
                        forOcr = true,
                        qualityMode = preferences.translationQualityMode,
                        isMangaProfile = preferences.translationContextProfile == com.bubble.screentools.model.TranslationContextProfile.MANGA_GAME
                    )
                }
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
                        blocks = languageBarHelper.getFullScreenTextBlocks(),
                        regionBounds = region.bounds,
                        marginPx = marginPx
                    )
                    if (fromCached.isNotEmpty()) {
                        fromCached
                    } else {
                        val cleanAssist = com.bubble.screentools.ocr.TextBlockSanitizer.sanitizeForSelectText(
                            blocks = assistTextBlocks,
                            viewWidth = vw.toFloat(),
                            viewHeight = vh.toFloat()
                        )
                        com.bubble.screentools.ocr.TextBlockRegionFilter.filterBlocksInRegion(
                            blocks = cleanAssist,
                            regionBounds = region.bounds,
                            marginPx = marginPx
                        )
                    }
                }
            }

            if (isFinishing) return@launch
            updateStatusHint(null)
            languageBarHelper.enterTextSelectMode(scopedBlocks = scopedBlocks, scopeBounds = region.bounds)
        }
    }

    private fun runAutoFullScreenTextScan(enterSelectWhenDone: Boolean = false) {
        fullScreenTextJob?.cancel()
        fullScreenTextJob = lifecycleScope.launch {
            languageBarHelper.setScanningFullScreenText(true)
            val snapshot = frozenScreenshot
            val dm = resources.displayMetrics
            val vw = selectionView.width.takeIf { it > 0 } ?: dm.widthPixels
            val vh = selectionView.height.takeIf { it > 0 } ?: dm.heightPixels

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

            val cleanAssistBlocks = withContext(Dispatchers.Default) {
                com.bubble.screentools.ocr.TextBlockSanitizer.sanitizeForSelectText(
                    blocks = assistTextBlocks,
                    viewWidth = vw.toFloat(),
                    viewHeight = vh.toFloat()
                )
            }

            val finalBlocks = if (ocrBlocks.isNotEmpty()) ocrBlocks else cleanAssistBlocks
            if (!isFinishing) {
                languageBarHelper.setScanningFullScreenText(false)
                languageBarHelper.setDetectedFullScreenTextBlocks(finalBlocks)
                if (enterSelectWhenDone) {
                    if (finalBlocks.isNotEmpty()) {
                        openScopedSelectText()
                    } else {
                        Toast.makeText(
                            this@BubbleAssistantActivity,
                            getString(R.string.overlay_no_text_to_select),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            if (!isFinishing && assistTextBlocks.isNotEmpty() && (preferences.autoLinkDetectEnabled || preferences.hasAnyExtraSmartDetectorEnabled())) {
                languageBarHelper.mergeRegionScopedFallbackBlocks(assistTextBlocks)
            }
        }
    }

    /**
     * Runs a crisp high-resolution OCR pass STRICTLY inside the user's active selection box
     * so small monospace links, emails, units, and currencies are read reliably without EVER
     * detecting anything outside the selection frame.
     */
    private fun runRegionSmartDetectionScan(region: SelectionRegion, debounceMs: Long = 260L) {
        val snapshot = frozenScreenshot ?: return
        if (snapshot.isRecycled || !region.isValid()) return
        val myGen = selectionGeneration
        regionSmartScanJob?.cancel()
        regionSmartScanJob = lifecycleScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            if (isFinishing || snapshot.isRecycled || myGen != selectionGeneration) return@launch
            val cropped = withContext(Dispatchers.Default) {
                BitmapCropHelper.cropAndMask(
                    source = snapshot,
                    region = region,
                    maxDimensionPx = performanceManager.getMaxOcrDimensionPx(),
                    viewWidth = selectionView.width,
                    viewHeight = selectionView.height,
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
            if (isFinishing || myGen != selectionGeneration) return@launch
            val scopedBlocks = com.bubble.screentools.ocr.TextBlockRegionFilter.filterBlocksInRegion(
                blocks = regionBlocks,
                regionBounds = region.bounds,
                marginPx = 2f * resources.displayMetrics.density
            )
            languageBarHelper.updateDetectedFromRegionBlocks(scopedBlocks)
            if (scopedBlocks.isEmpty() && assistTextBlocks.isNotEmpty()) {
                languageBarHelper.mergeRegionScopedFallbackBlocks(assistTextBlocks)
            }
        }
    }

    private fun runAutoQrScanForRegion(region: SelectionRegion) {
        val snapshot = frozenScreenshot
        if (snapshot == null || snapshot.isRecycled || !region.isValid()) {
            languageBarHelper.hideQrCard()
            return
        }
        val myGen = selectionGeneration
        qrScanJob?.cancel()
        qrScanJob = lifecycleScope.launch {
            val cropped = withContext(Dispatchers.Default) {
                BitmapCropHelper.cropAndMask(
                    source = snapshot,
                    region = region,
                    maxDimensionPx = 1400,
                    viewWidth = selectionView.width,
                    viewHeight = selectionView.height,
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
            if (!isFinishing && myGen == selectionGeneration) {
                if (found.isNotEmpty()) {
                    languageBarHelper.showDetectedQrs(found) { frozenScreenshot }
                } else {
                    languageBarHelper.hideQrCard()
                }
            }
        }
    }

    private fun executeStandaloneSmartDetection(region: SelectionRegion) {
        val snapshot = frozenScreenshot
        if (snapshot == null || snapshot.isRecycled || !region.isValid()) {
            updateStatusHint(getString(R.string.overlay_smart_detect_none))
            return
        }
        val myGen = selectionGeneration
        activeTaskJob?.cancel()
        qrScanJob?.cancel()
        regionSmartScanJob?.cancel()
        activeTaskJob = lifecycleScope.launch {
            updateStatusHint(getString(R.string.overlay_smart_detect_scanning))
            val croppedQr = withContext(Dispatchers.Default) {
                BitmapCropHelper.cropAndMask(
                    source = snapshot,
                    region = region,
                    maxDimensionPx = 1400,
                    viewWidth = selectionView.width,
                    viewHeight = selectionView.height,
                    forOcr = false
                )
            }
            val foundQr = try {
                qrScanner.scanBitmap(
                    bitmap = croppedQr.bitmap,
                    offsetLeft = croppedQr.cropLeft,
                    offsetTop = croppedQr.cropTop,
                    scaleFactor = croppedQr.scaleX
                )
            } finally {
                if (!croppedQr.bitmap.isRecycled) croppedQr.bitmap.recycle()
            }
            if (!isFinishing) {
                if (foundQr.isNotEmpty()) {
                    languageBarHelper.showDetectedQrs(foundQr) { frozenScreenshot }
                } else {
                    languageBarHelper.hideQrCard()
                }
            }
            val croppedOcr = withContext(Dispatchers.Default) {
                BitmapCropHelper.cropAndMask(
                    source = snapshot,
                    region = region,
                    maxDimensionPx = performanceManager.getMaxOcrDimensionPx(),
                    viewWidth = selectionView.width,
                    viewHeight = selectionView.height,
                    forOcr = true,
                    qualityMode = preferences.translationQualityMode
                )
            }
            val regionBlocks = try {
                ocrManager.recognizeBitmap(
                    bitmap = croppedOcr.bitmap,
                    cropOffsetLeft = croppedOcr.cropLeft,
                    cropOffsetTop = croppedOcr.cropTop,
                    scaleFactor = croppedOcr.scaleX,
                    scaleX = croppedOcr.scaleX,
                    scaleY = croppedOcr.scaleY,
                    padPx = croppedOcr.padPx,
                    enableCjkFallback = false,
                    preferFastMlKit = true
                )
            } finally {
                if (!croppedOcr.bitmap.isRecycled) croppedOcr.bitmap.recycle()
            }
            if (isFinishing || myGen != selectionGeneration) return@launch
            val scopedBlocks = com.bubble.screentools.ocr.TextBlockRegionFilter.filterBlocksInRegion(
                blocks = regionBlocks,
                regionBounds = region.bounds,
                marginPx = 2f * resources.displayMetrics.density
            )
            languageBarHelper.updateDetectedFromRegionBlocks(scopedBlocks)
            if (scopedBlocks.isEmpty() && assistTextBlocks.isNotEmpty()) {
                languageBarHelper.mergeRegionScopedFallbackBlocks(assistTextBlocks)
            }
            updateStatusHint(null)
            if (!languageBarHelper.openSmartDetectionResultsForActiveMode()) {
                updateStatusHint(getString(R.string.overlay_smart_detect_none))
            }
        }
    }

    private fun scheduleDebouncedAction(region: SelectionRegion) {
        debounceJob?.cancel()
        debounceJob = lifecycleScope.launch {
            when (activeMode) {
                ActionMode.TRANSLATE -> {
                    delay(performanceManager.getTranslateDebounceMs())
                    if (preferences.pauseAutoTranslateOnSmartDetect &&
                        languageBarHelper.hasAnySmartDetectionForCurrentRegion()
                    ) {
                        updateStatusHint(getString(R.string.overlay_smart_detect_paused_translate_hint, 1))
                        return@launch
                    }
                    executeTranslate(region)
                }
                ActionMode.VISUAL_SEARCH -> {
                    val totalMs = performanceManager.getVisualSearchDebounceMs()
                    val engineName = searchRegistry.getActiveVisualEngine().name
                    if (totalMs <= 0L) {
                        requestVisualSearch(region)
                    } else {
                        var remainingMs = totalMs
                        while (remainingMs > 0L) {
                            val secLabel = ceil(remainingMs / 1000.0).toInt().coerceAtLeast(1)
                            updateStatusHint(getString(R.string.overlay_countdown_fmt, engineName, secLabel))
                            val stepMs = minOf(1000L, remainingMs)
                            delay(stepMs)
                            remainingMs -= stepMs
                        }
                        requestVisualSearch(region)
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
        modelDownloadConfirmCard.visibility = View.GONE
        pendingModelDownloadLangs = emptySet()
        pendingModelDownloadRetry = null
    }

    private fun showModelDownloadPrompt(langCodes: Set<String>, retryAction: () -> Unit) {
        pendingModelDownloadLangs = langCodes
        pendingModelDownloadRetry = retryAction
        val langNames = langCodes.joinToString(", ") { SupportedLanguages.displayNameFor(it) }
        val estMb = TranslationManager.estimateDownloadSizeMb(langCodes.size)
        tvModelDownloadConfirmMsg.text = getString(
            R.string.overlay_model_download_confirm_msg,
            langNames,
            estMb
        )
        btnConfirmModelDownload.text = getString(
            R.string.overlay_model_download_confirm_btn,
            estMb
        )
        uploadConfirmCard.visibility = View.GONE
        modelDownloadConfirmCard.visibility = View.VISIBLE
        updateStatusHint(null)
    }

    private fun startConfirmedModelDownload(langCodes: Set<String>, retryAction: (() -> Unit)?) {
        activeTaskJob?.cancel()
        activeTaskJob = lifecycleScope.launch {
            val ok = translationManager.downloadLanguageModels(langCodes) { code ->
                lifecycleScope.launch(Dispatchers.Main) {
                    if (!isFinishing) {
                        updateStatusHint(
                            getString(
                                R.string.overlay_downloading_model_single_fmt,
                                SupportedLanguages.displayNameFor(code)
                            )
                        )
                    }
                }
            }
            if (isFinishing) return@launch
            if (ok) {
                retryAction?.invoke()
            } else {
                val missingNames = langCodes.joinToString(", ") { SupportedLanguages.displayNameFor(it) }
                val msg = getString(R.string.overlay_model_missing_offline_fmt, missingNames)
                updateStatusHint(msg)
                Toast.makeText(this@BubbleAssistantActivity, msg, Toast.LENGTH_LONG).show()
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
        activeTaskJob?.cancel()
        activeTaskJob = lifecycleScope.launch {
            updateStatusHint(getString(R.string.overlay_translating_fmt, blocks.size))
            val activeByorProfile = preferences.getActiveByorProfile()
            val isNetworkOnline = com.bubble.screentools.util.NetworkStatusHelper.isNetworkConnected(this@BubbleAssistantActivity)
            val isByorMode = preferences.translationEngineMode == com.bubble.screentools.model.TranslationEngineMode.BYOR_ONLINE
            val byorKey = if (activeByorProfile != null) {
                com.bubble.screentools.translation.byor.ByorSecretStore(this@BubbleAssistantActivity).getApiKey(activeByorProfile.id).orEmpty()
            } else {
                ""
            }
            if (isByorMode && activeByorProfile != null && isNetworkOnline) {
                updateStatusHint(getString(R.string.overlay_byor_translating_fmt, activeByorProfile.name))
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
                    lifecycleScope.launch(Dispatchers.Main) {
                        if (!isFinishing) {
                            updateStatusHint(
                                getString(
                                    R.string.overlay_downloading_model_fmt,
                                    SupportedLanguages.shortLabelFor(src),
                                    SupportedLanguages.shortLabelFor(tgt)
                                )
                            )
                        }
                    }
                }
            )
            if (isFinishing) return@launch
            if (batchResult.confirmationRequiredLangs.isNotEmpty()) {
                showModelDownloadPrompt(batchResult.confirmationRequiredLangs) {
                    translateExplicitBlocks(blocks, bypassDownloadConfirmation = true)
                }
                return@launch
            }
            val dm = resources.displayMetrics
            val sampleW = selectionView.width.takeIf { it > 0 } ?: dm.widthPixels
            val sampleH = selectionView.height.takeIf { it > 0 } ?: dm.heightPixels
            val translated = withContext(Dispatchers.Default) {
                AdaptiveOverlayColorSampler.enrichWithAdaptiveStyles(batchResult.blocks, frozenScreenshot, sampleW, sampleH)
            }
            val targetNorm = preferences.targetLanguageCode.lowercase()
            languageBarHelper.lastDetectedSourceLang = translated
                .firstOrNull { !it.detectedLangCode.equals(targetNorm, ignoreCase = true) }
                ?.detectedLangCode
                ?: translated.firstOrNull()?.detectedLangCode
            showOriginalText = false
            currentState = BubbleOverlayState.Result(ActionMode.TRANSLATE, translated, showOriginal = false)
            translationRenderer.setTranslations(
                translated,
                showOriginalText = false,
                style = preferences.translationOverlayStyle
            )
            btnToggleOriginal.text = getString(R.string.overlay_original)
            btnToggleOriginal.visibility = View.VISIBLE
            btnCopyResultText.visibility = View.VISIBLE
            languageBarHelper.setTranslationResultVisible(true)
            if (batchResult.byorErrorMessage != null) {
                val msg = getString(R.string.overlay_byor_error_fmt, batchResult.byorErrorMessage)
                updateStatusHint(msg)
                Toast.makeText(this@BubbleAssistantActivity, msg, Toast.LENGTH_LONG).show()
            } else if (batchResult.byorFallbackUsed) {
                updateStatusHint(getString(R.string.overlay_byor_fallback_offline))
            } else if (batchResult.usedByorOnline && activeByorProfile != null) {
                updateStatusHint(getString(R.string.overlay_byor_active_badge_fmt, activeByorProfile.name))
            } else if (batchResult.missingModelLangs.isNotEmpty()) {
                val missingNames = batchResult.missingModelLangs.joinToString(", ") {
                    SupportedLanguages.displayNameFor(it)
                }
                val msg = getString(R.string.overlay_model_missing_offline_fmt, missingNames)
                updateStatusHint(msg)
                Toast.makeText(this@BubbleAssistantActivity, msg, Toast.LENGTH_LONG).show()
            } else {
                updateStatusHint(null)
            }
        }
    }

    private fun executeTranslate(
        region: SelectionRegion,
        bypassDownloadConfirmation: Boolean = false
    ) {
        clearModelDownloadPrompt()
        fullScreenTextJob?.cancel()
        regionSmartScanJob?.cancel()
        val myGen = selectionGeneration
        activeTaskJob?.cancel()
        activeTaskJob = lifecycleScope.launch {
            currentState = BubbleOverlayState.Scanning(ActionMode.TRANSLATE, region)
            updateStatusHint(getString(R.string.overlay_reading_text))

            val ocrStartMs = System.currentTimeMillis()
            val snapshot = frozenScreenshot
            val vw = selectionView.width
            val vh = selectionView.height

            val activeByorProfile = preferences.getActiveByorProfile()
            val isNetworkOnline = com.bubble.screentools.util.NetworkStatusHelper.isNetworkConnected(this@BubbleAssistantActivity)
            val wantMangaVision = preferences.mangaVisionContextEnabled &&
                preferences.translationContextProfile == com.bubble.screentools.model.TranslationContextProfile.MANGA_GAME &&
                activeByorProfile != null &&
                com.bubble.screentools.translation.byor.ByorTranslationClient.supportsVisionContext(activeByorProfile.preset) &&
                isNetworkOnline
            var panelVisionBase64: String? = null
            val useEntireScreen = com.bubble.screentools.ocr.TextBlockRegionFilter.shouldTranslateEntireScreen(
                prefTranslateEntireScreen = preferences.translateEntireScreen,
                userModifiedSelectionInSession = userModifiedSelectionInSession
            )
            val ocrBlocks = if (snapshot != null && !snapshot.isRecycled) {
                val effectiveRegion = if (useEntireScreen) {
                    val targetW = if (vw > 0) vw.toFloat() else snapshot.width.toFloat()
                    val targetH = if (vh > 0) vh.toFloat() else snapshot.height.toFloat()
                    SelectionRegion(
                        bounds = RectF(0f, 0f, targetW, targetH),
                        shape = SelectionShape.RECTANGLE
                    )
                } else {
                    region
                }
                val cropped = withContext(Dispatchers.Default) {
                    BitmapCropHelper.cropAndMask(
                        source = snapshot,
                        region = effectiveRegion,
                        maxDimensionPx = performanceManager.getMaxOcrDimensionPx(),
                        viewWidth = vw,
                        viewHeight = vh,
                        forOcr = true,
                        qualityMode = preferences.translationQualityMode,
                        isMangaProfile = preferences.translationContextProfile == com.bubble.screentools.model.TranslationContextProfile.MANGA_GAME
                    )
                }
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
                    marginPx = 2f * resources.displayMetrics.density
                )
            }
            if (isFinishing || myGen != selectionGeneration) return@launch
            val usedAssistFallback = scopedOcrBlocks.isEmpty()
            val blocks = if (scopedOcrBlocks.isNotEmpty()) {
                scopedOcrBlocks
            } else if (useEntireScreen) {
                assistTextBlocks
            } else {
                com.bubble.screentools.ocr.TextBlockRegionFilter.filterFallbackBlocksInRegion(
                    blocks = assistTextBlocks,
                    regionBounds = region.bounds,
                    marginPx = 4f * resources.displayMetrics.density
                )
            }
            BubbleLogger.logOcrMetrics(
                engine = preferences.ocrEngineMode.name,
                blockCount = blocks.size,
                durationMs = (System.currentTimeMillis() - ocrStartMs).coerceAtLeast(0L),
                usedAccessibilityFallback = usedAssistFallback
            )

            if (blocks.isEmpty()) {
                if (wantMangaVision && !panelVisionBase64.isNullOrBlank() && activeByorProfile != null) {
                    val byorKey = com.bubble.screentools.translation.byor.ByorSecretStore(this@BubbleAssistantActivity).getApiKey(activeByorProfile.id).orEmpty()
                    if (byorKey.isNotBlank()) {
                        updateStatusHint(getString(R.string.overlay_byor_vision_translating_fmt, activeByorProfile.name))
                        val srcForVision = if (preferences.autoDetectLanguage) "auto" else preferences.sourceLanguageCode
                        val visionRes = com.bubble.screentools.translation.byor.ByorTranslationClient.detectAndTranslateMangaWithVision(
                            profile = activeByorProfile,
                            apiKey = byorKey,
                            panelJpegBase64 = panelVisionBase64,
                            sourceLang = srcForVision,
                            targetLang = preferences.targetLanguageCode
                        )
                        if (isFinishing || myGen != selectionGeneration) return@launch
                        if (visionRes.success && visionRes.items.isNotEmpty()) {
                            val dm = resources.displayMetrics
                            val sampleW = selectionView.width.takeIf { it > 0 } ?: dm.widthPixels
                            val sampleH = selectionView.height.takeIf { it > 0 } ?: dm.heightPixels
                            val visionBounds = if (preferences.translateEntireScreen) {
                                RectF(0f, 0f, sampleW.toFloat(), sampleH.toFloat())
                            } else {
                                region.bounds
                            }
                            val rawTranslated = com.bubble.screentools.translation.byor.ByorTranslationClient.mapVisionBubblesToTranslatedBlocks(
                                items = visionRes.items,
                                regionBounds = visionBounds,
                                detectedLangCode = srcForVision
                            )
                            val translated = withContext(Dispatchers.Default) {
                                AdaptiveOverlayColorSampler.enrichWithAdaptiveStyles(rawTranslated, frozenScreenshot, sampleW, sampleH)
                            }
                            if (isFinishing || myGen != selectionGeneration) return@launch
                            if (translated.isNotEmpty()) {
                                languageBarHelper.lastDetectedSourceLang = srcForVision
                                showOriginalText = false
                                currentState = BubbleOverlayState.Result(ActionMode.TRANSLATE, translated, showOriginal = false)
                                translationRenderer.setTranslations(
                                    translated,
                                    showOriginalText = false,
                                    style = preferences.translationOverlayStyle
                                )
                                btnToggleOriginal.text = getString(R.string.overlay_original)
                                btnToggleOriginal.visibility = View.VISIBLE
                                btnCopyResultText.visibility = View.VISIBLE
                                languageBarHelper.setTranslationResultVisible(true)
                                updateStatusHint(getString(R.string.overlay_byor_active_badge_fmt, activeByorProfile.name))
                                return@launch
                            }
                        } else if (!visionRes.errorMessage.isNullOrBlank()) {
                            updateStatusHint(getString(R.string.overlay_byor_error_fmt, visionRes.errorMessage))
                            return@launch
                        }
                    }
                }
                updateStatusHint(getString(R.string.overlay_no_text_found))
                return@launch
            }

            currentState = BubbleOverlayState.Translating(region, blocks.size)
            updateStatusHint(getString(R.string.overlay_translating_fmt, blocks.size))
            val isByorMode = preferences.translationEngineMode == com.bubble.screentools.model.TranslationEngineMode.BYOR_ONLINE
            val byorKey = if (activeByorProfile != null) {
                com.bubble.screentools.translation.byor.ByorSecretStore(this@BubbleAssistantActivity).getApiKey(activeByorProfile.id).orEmpty()
            } else {
                ""
            }
            if (isByorMode && activeByorProfile != null && isNetworkOnline) {
                updateStatusHint(
                    getString(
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
                    lifecycleScope.launch(Dispatchers.Main) {
                        if (!isFinishing) {
                            updateStatusHint(
                                getString(
                                    R.string.overlay_downloading_model_fmt,
                                    SupportedLanguages.shortLabelFor(src),
                                    SupportedLanguages.shortLabelFor(tgt)
                                )
                            )
                        }
                    }
                }
            )
            if (isFinishing) return@launch
            if (batchResult.confirmationRequiredLangs.isNotEmpty()) {
                showModelDownloadPrompt(batchResult.confirmationRequiredLangs) {
                    translateExplicitBlocks(blocks, bypassDownloadConfirmation = true)
                }
                return@launch
            }
            val dm = resources.displayMetrics
            val sampleW = selectionView.width.takeIf { it > 0 } ?: dm.widthPixels
            val sampleH = selectionView.height.takeIf { it > 0 } ?: dm.heightPixels
            val translated = withContext(Dispatchers.Default) {
                AdaptiveOverlayColorSampler.enrichWithAdaptiveStyles(batchResult.blocks, frozenScreenshot, sampleW, sampleH)
            }

            val targetNorm = preferences.targetLanguageCode.lowercase()
            languageBarHelper.lastDetectedSourceLang = translated
                .firstOrNull { !it.detectedLangCode.equals(targetNorm, ignoreCase = true) }
                ?.detectedLangCode
                ?: translated.firstOrNull()?.detectedLangCode
            showOriginalText = false
            currentState = BubbleOverlayState.Result(ActionMode.TRANSLATE, translated, showOriginal = false)
            translationRenderer.setTranslations(
                translated,
                showOriginalText = false,
                style = preferences.translationOverlayStyle
            )
            btnToggleOriginal.text = getString(R.string.overlay_original)
            btnToggleOriginal.visibility = View.VISIBLE
            btnCopyResultText.visibility = View.VISIBLE
            languageBarHelper.setTranslationResultVisible(true)
            if (batchResult.byorErrorMessage != null) {
                val msg = getString(R.string.overlay_byor_error_fmt, batchResult.byorErrorMessage)
                updateStatusHint(msg)
                Toast.makeText(this@BubbleAssistantActivity, msg, Toast.LENGTH_LONG).show()
            } else if (batchResult.byorFallbackUsed) {
                updateStatusHint(getString(R.string.overlay_byor_fallback_offline))
            } else if (batchResult.usedByorOnline && activeByorProfile != null) {
                updateStatusHint(getString(R.string.overlay_byor_active_badge_fmt, activeByorProfile.name))
            } else if (batchResult.missingModelLangs.isNotEmpty()) {
                val missingNames = batchResult.missingModelLangs.joinToString(", ") {
                    SupportedLanguages.displayNameFor(it)
                }
                val msg = getString(R.string.overlay_model_missing_offline_fmt, missingNames)
                updateStatusHint(msg)
                Toast.makeText(this@BubbleAssistantActivity, msg, Toast.LENGTH_LONG).show()
            } else {
                updateStatusHint(null)
            }
        }
    }

    private fun requestVisualSearch(region: SelectionRegion) {
        if (preferences.confirmBeforeImageUpload) {
            pendingConfirmedSearchRegion = region
            val engineName = searchRegistry.getActiveVisualEngine().name
            tvUploadConfirmMsg.text = getString(R.string.search_confirm_upload_msg, engineName)
            uploadConfirmCard.visibility = View.VISIBLE
            return
        }
        dispatchVisualSearchNow(region)
    }

    private fun dispatchVisualSearchNow(region: SelectionRegion) {
        val snapshot = frozenScreenshot
        if (snapshot == null || snapshot.isRecycled) {
            updateStatusHint(getString(R.string.overlay_flag_secure_blocked))
            return
        }

        activeTaskJob?.cancel()
        activeTaskJob = lifecycleScope.launch {
            currentState = BubbleOverlayState.Searching(region)
            val engineItem = searchRegistry.getActiveVisualEngine()
            updateStatusHint(getString(R.string.overlay_preparing_search_fmt, engineItem.name))

            val cropped = withContext(Dispatchers.Default) {
                BitmapCropHelper.cropAndMask(
                    source = snapshot,
                    region = region,
                    maxDimensionPx = preferences.searchMaxResolutionPx,
                    viewWidth = selectionView.width,
                    viewHeight = selectionView.height,
                    forOcr = false
                )
            }
            val dispatch = try {
                lensManager.launchVisualSearch(cropped.bitmap, engineItem)
            } finally {
                if (!cropped.bitmap.isRecycled) {
                    cropped.bitmap.recycle()
                }
            }

            when (dispatch) {
                is LensIntegrationManager.VisualSearchDispatchResult.OpenedSharesheet -> {
                    Toast.makeText(this@BubbleAssistantActivity, dispatch.fallbackNotice, Toast.LENGTH_LONG).show()
                    finishCleanly()
                }
                is LensIntegrationManager.VisualSearchDispatchResult.Error -> {
                    updateStatusHint(dispatch.message)
                }
                else -> finishCleanly()
            }
        }
    }

    private fun updateStatusHint(text: String?) {
        if (text.isNullOrBlank()) {
            tvStatusHint.visibility = View.GONE
            topBarSpacer.visibility = View.VISIBLE
        } else {
            tvStatusHint.text = text
            tvStatusHint.visibility = View.VISIBLE
            topBarSpacer.visibility = View.GONE
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Always cancel any stale scan/countdown and load the fresh snapshot cleanly
        debounceJob?.cancel()
        activeTaskJob?.cancel()
        qrScanJob?.cancel()
        regionSmartScanJob?.cancel()
        fullScreenTextJob?.cancel()
        val payload = SessionSnapshotStore.consume()
        if (payload == null) {
            finishCleanly()
            return
        }
        ivFrozenScreen.setImageDrawable(null)
        frozenScreenshot?.let { if (!it.isRecycled) it.recycle() }
        frozenScreenshot = payload.screenshot
        assistTextBlocks = payload.assistTextBlocks
        if (frozenScreenshot != null) {
            ivFrozenScreen.setImageBitmap(frozenScreenshot)
            ivFrozenScreen.visibility = View.VISIBLE
        } else {
            ivFrozenScreen.visibility = View.GONE
        }
        selectionView.clearSelection()
        userModifiedSelectionInSession = false
        translationRenderer.clear()
        uploadConfirmCard.visibility = View.GONE
        pendingConfirmedSearchRegion = null
        clearModelDownloadPrompt()
        languageBarHelper.clearDetectedCards()
        btnToggleOriginal.visibility = View.GONE
        btnCopyResultText.visibility = View.GONE
        languageBarHelper.exitTextSelectMode()
        languageBarHelper.setTranslationResultVisible(false)
        languageBarHelper.hideQrCard()
        updateStatusHint(null)
        rootViewPostRescan()
    }

    private fun rootViewPostRescan() {
        findViewById<View>(R.id.overlayRoot)?.post {
            if (isFinishing) return@post
            if (preferences.translateEntireScreen && !userModifiedSelectionInSession) {
                selectionView.selectFullScreen(
                    insetLeft = lastInsetLeft,
                    insetTop = lastInsetTop,
                    insetRight = lastInsetRight,
                    insetBottom = lastInsetBottom
                )
            }
            val currentRegion = selectionView.getCurrentRegion()
            languageBarHelper.updateSelectionScopePreview(currentRegion.bounds)
            if (currentRegion.isValid() && preferences.autoQrScanEnabled && frozenScreenshot != null) {
                runAutoQrScanForRegion(currentRegion)
            }
            runAutoFullScreenTextScan()
        }
    }

    private fun finishCleanly() {
        debounceJob?.cancel()
        activeTaskJob?.cancel()
        qrScanJob?.cancel()
        regionSmartScanJob?.cancel()
        fullScreenTextJob?.cancel()
        SessionSnapshotStore.clear()
        if (activeInstance?.get() === this) {
            activeInstance = null
        }
        finishAndRemoveTask()
    }

    override fun onDestroy() {
        debounceJob?.cancel()
        activeTaskJob?.cancel()
        qrScanJob?.cancel()
        regionSmartScanJob?.cancel()
        fullScreenTextJob?.cancel()
        if (activeInstance?.get() === this) {
            activeInstance = null
        }
        ocrManager.release()
        qrScanner.release()
        translationManager.release()
        languageDetector.release()
        ivFrozenScreen.setImageDrawable(null)
        frozenScreenshot?.let { if (!it.isRecycled) it.recycle() }
        frozenScreenshot = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var activeInstance: WeakReference<BubbleAssistantActivity>? = null

        fun finishActiveSession() {
            val act = activeInstance?.get() ?: return
            activeInstance = null
            if (!act.isFinishing && !act.isDestroyed) {
                act.runOnUiThread {
                    runCatching { act.finishCleanly() }
                }
            }
        }
    }
}
