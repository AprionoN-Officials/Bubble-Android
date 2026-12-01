package com.bubble.screentools.ui.main

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.bubble.screentools.BuildConfig
import com.bubble.screentools.R
import com.bubble.screentools.data.BubblePreferences
import com.bubble.screentools.data.ChangelogBadgeManager
import com.bubble.screentools.donation.DonationReminderDialog
import com.bubble.screentools.donation.DonationReminderManager
import com.bubble.screentools.qr.QrActionHelper
import com.bubble.screentools.service.BubbleAccessibilityService
import com.bubble.screentools.service.MediaProjectionService
import com.bubble.screentools.theme.ThemeManager
import com.bubble.screentools.theme.ThemePaletteGenerator
import com.bubble.screentools.translation.LanguageDetectionManager
import com.bubble.screentools.translation.TranslationManager
import com.bubble.screentools.ui.main.tabs.AppearanceTabBuilder
import com.bubble.screentools.ui.main.tabs.DetectionTabBuilder
import com.bubble.screentools.ui.main.tabs.GeneralTabBuilder
import com.bubble.screentools.ui.main.tabs.MoreTabBuilder
import com.bubble.screentools.ui.main.tabs.PanelTabBuilder
import com.bubble.screentools.ui.main.tabs.SearchTabBuilder
import com.bubble.screentools.ui.main.tabs.SelectionTabBuilder
import com.bubble.screentools.ui.main.tabs.TranslationTabBuilder
import com.bubble.screentools.update.UpdateManager
import com.bubble.screentools.util.BubbleLogger
import com.bubble.screentools.util.CompatibilityHelper
import com.bubble.screentools.util.CurrencyRateManager
import com.bubble.screentools.util.LocaleHelper
import com.bubble.screentools.util.PerformanceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Mode A — Material 3 Expressive 7-Segment Personalization & Control Center.
 * Uses Top Scrollable Tabs (General, Translation, Search, Selection, Panel, Appearance, More)
 * with preserved per-tab scroll state, plain Material Surface background, Material You Dynamic Color,
 * real GitHub Auto-Update Checker, and voluntary 72h Donation Reminder gated strictly on personalization.
 */
class MainActivity : AppCompatActivity(), DonationReminderDialog.HostCallback {

    private lateinit var preferences: BubblePreferences
    private lateinit var changelogBadgeManager: ChangelogBadgeManager
    private lateinit var donationManager: DonationReminderManager
    private lateinit var updateManager: UpdateManager
    private lateinit var palette: ThemePaletteGenerator.BubblePalette

    private lateinit var mainContainer: View
    private lateinit var tvHeaderVersionBadge: TextView
    private lateinit var topNavigationTabs: TabLayout
    private lateinit var tabContentHost: FrameLayout

    private val tabScrollViews = arrayOfNulls<NestedScrollView>(TAB_COUNT)
    private val tabContainers = arrayOfNulls<LinearLayout>(TAB_COUNT)

    private var activeTabIndex: Int = TAB_GENERAL
    private var suppressTabSelectionCallback = false
    private var offlineModels: Set<String> = emptySet()
    private var updateUiState = MoreTabBuilder.UpdateUiState()
    private var pendingGatedAction: (() -> Unit)? = null
    private var tabBadgeDismissJob: Job? = null
    private var exportLogsErrorsOnly: Boolean = false
    private var isSyncingCurrencyRates: Boolean = false

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            MediaProjectionService.startWithGrant(this, result.resultCode, result.data!!)
        } else {
            Toast.makeText(this, getString(R.string.overlay_capture_denied), Toast.LENGTH_SHORT).show()
        }
        renderActiveAndGeneralTabs()
    }

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            writeBackupToUri(uri)
        }
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            readAndConfirmBackupFromUri(uri)
        }
    }

    private val exportLogsLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            writeDiagnosticLogsToUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        preferences = BubblePreferences(this)
        ThemeManager.applyToActivityBeforeContent(this, preferences)
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        CompatibilityHelper.applySystemBarAppearance(window, this)
        setContentView(R.layout.activity_main)

        // IMPORTANT: Evaluate upgrade/fresh-install BEFORE recording first usage timestamp!
        changelogBadgeManager = ChangelogBadgeManager.fromPreferences(preferences)
        val startupEval = changelogBadgeManager.evaluateOnAppStart(BuildConfig.VERSION_CODE)

        donationManager = DonationReminderManager.fromPreferences(preferences)
        donationManager.recordFirstUsageIfNeeded()
        updateManager = UpdateManager(this, preferences)
        updateManager.syncBackgroundSchedule()

        activeTabIndex = savedInstanceState?.getInt(STATE_ACTIVE_TAB, TAB_GENERAL) ?: TAB_GENERAL

        mainContainer = findViewById(R.id.mainContainer)
        tvHeaderVersionBadge = findViewById(R.id.tvHeaderVersionBadge)
        topNavigationTabs = findViewById(R.id.topNavigationTabs)
        tabContentHost = findViewById(R.id.tabContentHost)

        val baseLeft = mainContainer.paddingLeft
        val baseTop = mainContainer.paddingTop
        val baseRight = mainContainer.paddingRight
        val baseBottom = mainContainer.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(mainContainer) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(
                baseLeft + bars.left,
                baseTop + bars.top,
                baseRight + bars.right,
                baseBottom + bars.bottom
            )
            insets
        }

        applyThemeAndHeader()
        setupTopTabs()
        setupTabPages()
        selectTabInternal(activeTabIndex, animate = false)
        refreshOfflineModelsAsync()

        if (startupEval.shouldShowWhatsNewDialog && savedInstanceState == null) {
            val releases = startupEval.includedReleaseLabels
            mainContainer.post {
                if (!isFinishing && !isDestroyed) {
                    showWhatsNewDialog(includedReleaseLabels = releases)
                }
            }
        }

        // Optional silent launch check if enabled and interval has elapsed
        if (updateManager.shouldRunLaunchCheck()) {
            triggerUpdateCheck(manual = false)
        }

        // Optional silent daily offline currency rate cache refresh (NEVER runs in overlay!)
        if (preferences.autoCurrencyConvertEnabled &&
            CurrencyRateManager.shouldAutoRefresh(
                lastUpdatedAtMs = preferences.cachedCurrencyRatesUpdatedAtMs,
                autoSyncEnabled = preferences.autoCurrencyRateSyncEnabled
            )
        ) {
            refreshCurrencyRatesAsync(manual = false)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_ACTIVE_TAB, activeTabIndex)
    }

    override fun onResume() {
        super.onResume()
        refreshOfflineModelsAsync()
        renderTab(TAB_GENERAL)
        if (activeTabIndex != TAB_GENERAL) {
            renderTab(activeTabIndex)
        }
    }

    private fun baseTabTitle(index: Int): String = when (index) {
        TAB_GENERAL -> getString(R.string.tab_general)
        TAB_TRANSLATION -> getString(R.string.tab_translation)
        TAB_SEARCH -> getString(R.string.tab_search)
        TAB_DETECTION -> getString(R.string.tab_detection)
        TAB_SELECTION -> getString(R.string.tab_selection)
        TAB_PANEL -> getString(R.string.tab_panel)
        TAB_APPEARANCE -> getString(R.string.tab_appearance)
        else -> getString(R.string.tab_more)
    }

    private fun badgesForTab(index: Int): List<String> = when (index) {
        TAB_GENERAL -> ChangelogBadgeManager.TAB_GENERAL_BADGES
        TAB_TRANSLATION -> ChangelogBadgeManager.TAB_TRANSLATION_BADGES
        TAB_DETECTION -> ChangelogBadgeManager.TAB_DETECTION_BADGES
        TAB_PANEL -> ChangelogBadgeManager.TAB_PANEL_BADGES
        TAB_APPEARANCE -> ChangelogBadgeManager.TAB_APPEARANCE_BADGES
        TAB_MORE -> ChangelogBadgeManager.TAB_MORE_BADGES
        else -> emptyList()
    }

    private fun refreshTabTitles() {
        for (i in 0 until TAB_COUNT) {
            val tab = topNavigationTabs.getTabAt(i) ?: continue
            val hasBadge = changelogBadgeManager.hasAnyVisibleBadge(badgesForTab(i))
            val selected = (i == activeTabIndex)
            tab.customView = UiKit.createTabPillView(
                context = this,
                title = baseTabTitle(i),
                palette = palette,
                selected = selected,
                showNewPill = hasBadge
            )
        }
    }

    private fun scheduleTabBadgeAutoDismiss(tabIndex: Int) {
        tabBadgeDismissJob?.cancel()
        val badges = badgesForTab(tabIndex)
        if (badges.isEmpty() || !changelogBadgeManager.hasAnyVisibleBadge(badges)) return
        tabBadgeDismissJob = lifecycleScope.launch {
            delay(ChangelogBadgeManager.TAB_VIEW_AUTO_DISMISS_DELAY_MS)
            changelogBadgeManager.dismissBadges(badges)
            refreshTabTitles()
        }
    }

    private fun setupTopTabs() {
        topNavigationTabs.removeAllTabs()
        for (i in 0 until TAB_COUNT) {
            val tab = topNavigationTabs.newTab().setText(baseTabTitle(i))
            topNavigationTabs.addTab(tab)
        }
        refreshTabTitles()
        topNavigationTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                if (suppressTabSelectionCallback) return
                val targetIndex = tab.position
                val gateDest = tabIndexToGateDestination(targetIndex)
                if (gateDest.isPersonalizationEligible) {
                    when (donationManager.evaluateAccess(gateDest)) {
                        DonationReminderManager.AccessDecision.AllowImmediately -> {
                            selectTabInternal(targetIndex, animate = true)
                        }
                        is DonationReminderManager.AccessDecision.ShowReminder -> {
                            // Revert visual tab until user taps Continue (X/Back/Donate keeps current tab)
                            revertTabVisualTo(activeTabIndex)
                            pendingGatedAction = { selectTabInternal(targetIndex, animate = true) }
                            DonationReminderDialog.showIfNotAlreadyShowing(supportFragmentManager, gateDest)
                        }
                    }
                } else {
                    selectTabInternal(targetIndex, animate = true)
                }
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) {
                tabScrollViews[tab.position]?.smoothScrollTo(0, 0)
            }
        })
    }

    private fun setupTabPages() {
        tabContentHost.removeAllViews()
        for (i in 0 until TAB_COUNT) {
            val (scroll, content) = UiKit.createTabScrollPage(this)
            scroll.visibility = if (i == activeTabIndex) View.VISIBLE else View.GONE
            tabScrollViews[i] = scroll
            tabContainers[i] = content
            tabContentHost.addView(scroll)
        }
    }

    private fun applyThemeAndHeader() {
        palette = ThemeManager.resolvePalette(this, preferences.themeConfig)
        ThemeManager.applyPaletteToHierarchy(mainContainer, palette)

        // Update version badge strictly from BuildConfig (never hardcoded!)
        val variantDesc = ThemeManager.describeActiveVariant(this, preferences.themeConfig, BuildConfig.DEBUG)
        tvHeaderVersionBadge.text = "v${BuildConfig.VERSION_NAME} • $variantDesc"
        tvHeaderVersionBadge.setTextColor(palette.onPrimaryContainer)
        tvHeaderVersionBadge.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = UiKit.dp(this@MainActivity, 12f).toFloat()
            setColor(palette.primaryContainer)
        }
    }

    private fun revertTabVisualTo(index: Int) {
        suppressTabSelectionCallback = true
        try {
            topNavigationTabs.getTabAt(index)?.select()
        } finally {
            suppressTabSelectionCallback = false
        }
    }

    private fun selectTabInternal(index: Int, animate: Boolean) {
        val safeIndex = index.coerceIn(0, TAB_COUNT - 1)
        activeTabIndex = safeIndex
        revertTabVisualTo(safeIndex)

        val allowAnim = animate && ThemeManager.areAnimationsAllowed(this, preferences.animationsEnabled)
        for (i in 0 until TAB_COUNT) {
            val view = tabScrollViews[i] ?: continue
            if (i == safeIndex) {
                if (view.visibility != View.VISIBLE) {
                    view.visibility = View.VISIBLE
                    if (allowAnim) {
                        view.alpha = 0f
                        view.animate().alpha(1f).setDuration(130L).start()
                    } else {
                        view.alpha = 1f
                    }
                }
            } else {
                view.visibility = View.GONE
            }
        }
        renderTab(safeIndex)
        refreshTabTitles()
        scheduleTabBadgeAutoDismiss(safeIndex)
    }

    private fun navigateWithOptionalGate(tabIndex: Int) {
        val gateDest = tabIndexToGateDestination(tabIndex)
        if (gateDest.isPersonalizationEligible) {
            when (donationManager.evaluateAccess(gateDest)) {
                DonationReminderManager.AccessDecision.AllowImmediately -> selectTabInternal(tabIndex, animate = true)
                is DonationReminderManager.AccessDecision.ShowReminder -> {
                    pendingGatedAction = { selectTabInternal(tabIndex, animate = true) }
                    DonationReminderDialog.showIfNotAlreadyShowing(supportFragmentManager, gateDest)
                }
            }
        } else {
            selectTabInternal(tabIndex, animate = true)
        }
    }

    private fun runGatedPersonalizationAction(
        destination: DonationReminderManager.GateDestination,
        action: () -> Unit
    ) {
        when (donationManager.evaluateAccess(destination)) {
            DonationReminderManager.AccessDecision.AllowImmediately -> action()
            is DonationReminderManager.AccessDecision.ShowReminder -> {
                pendingGatedAction = action
                DonationReminderDialog.showIfNotAlreadyShowing(supportFragmentManager, destination)
            }
        }
    }

    override fun onDonationContinueAccepted(destinationKey: String) {
        val action = pendingGatedAction
        pendingGatedAction = null
        if (action != null) {
            action.invoke()
            return
        }
        // Fallback after Activity recreation: map destinationKey back to tab
        val dest = runCatching { DonationReminderManager.GateDestination.valueOf(destinationKey) }.getOrNull()
        when (dest) {
            DonationReminderManager.GateDestination.TRANSLATION_SETTINGS_MAIN -> selectTabInternal(TAB_TRANSLATION, animate = true)
            DonationReminderManager.GateDestination.SEARCH_SETTINGS_MAIN -> selectTabInternal(TAB_SEARCH, animate = true)
            DonationReminderManager.GateDestination.DETECTION_SETTINGS -> selectTabInternal(TAB_DETECTION, animate = true)
            DonationReminderManager.GateDestination.SELECTION_CUSTOMIZATION -> selectTabInternal(TAB_SELECTION, animate = true)
            DonationReminderManager.GateDestination.ACTION_PANEL_CUSTOMIZATION -> selectTabInternal(TAB_PANEL, animate = true)
            DonationReminderManager.GateDestination.APPEARANCE_THEME_CUSTOMIZATION -> selectTabInternal(TAB_APPEARANCE, animate = true)
            else -> Unit
        }
    }

    override fun onDonationCancelled(destinationKey: String) {
        pendingGatedAction = null
        revertTabVisualTo(activeTabIndex)
    }

    private fun renderActiveAndGeneralTabs() {
        renderTab(TAB_GENERAL)
        if (activeTabIndex != TAB_GENERAL) renderTab(activeTabIndex)
    }

    private fun renderAllPopulatedTabs() {
        applyThemeAndHeader()
        refreshTabTitles()
        for (i in 0 until TAB_COUNT) {
            if (i == activeTabIndex || (tabContainers[i]?.childCount ?: 0) > 0) {
                renderTab(i)
            }
        }
    }

    private fun renderTab(index: Int) {
        val container = tabContainers[index] ?: return
        when (index) {
            TAB_GENERAL -> GeneralTabBuilder.render(
                context = this,
                container = container,
                preferences = preferences,
                palette = palette,
                offlineModels = offlineModels,
                callbacks = object : GeneralTabBuilder.Callbacks {
                    override fun onTryBubbleNow() = handleTryBubbleNow()
                    override fun onOpenDefaultAssistant() = openDefaultAssistantSettings()
                    override fun onOpenAccessibility() = startActivity(CompatibilityHelper.createAccessibilitySettingsIntent())
                    override fun onOpenOverlayPermission() = startActivity(CompatibilityHelper.createOverlayPermissionIntent(this@MainActivity))
                    override fun onRequestLegacyCapture() {
                        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                        projectionLauncher.launch(mpm.createScreenCaptureIntent())
                    }
                    override fun onNavigateToTab(tabIndex: Int) = navigateWithOptionalGate(tabIndex)
                    override fun onAppLanguageChanged(langCode: String) {
                        if (langCode != preferences.appLanguageCode) {
                            preferences.appLanguageCode = langCode
                            LocaleHelper.applyAppLocale(langCode)
                        }
                    }
                    override fun onGeneralSettingsChanged() {
                        renderTab(TAB_GENERAL)
                    }
                }
            )

            TAB_TRANSLATION -> TranslationTabBuilder.render(
                context = this,
                container = container,
                preferences = preferences,
                palette = palette,
                offlineModels = offlineModels,
                badgeManager = changelogBadgeManager,
                callbacks = object : TranslationTabBuilder.Callbacks {
                    override fun onChanged() = renderTab(TAB_TRANSLATION)
                    override fun onOpenOfflineLanguageManager(initialTab: Int) {
                        startActivity(
                            Intent(this@MainActivity, LanguageManagerActivity::class.java)
                                .putExtra(LanguageManagerActivity.EXTRA_INITIAL_TAB, initialTab)
                        )
                    }
                    override fun onDeleteUnusedOfflineModels() = deleteUnusedOfflineModels()
                    override fun onDismissBadge(badgeKey: String) {
                        changelogBadgeManager.dismissBadge(badgeKey)
                        refreshTabTitles()
                    }
                }
            )

            TAB_SEARCH -> SearchTabBuilder.render(
                context = this,
                container = container,
                preferences = preferences,
                palette = palette,
                callbacks = object : SearchTabBuilder.Callbacks {
                    override fun onChanged() {
                        renderTab(TAB_SEARCH)
                        renderTab(TAB_GENERAL)
                    }
                    override fun onRequestCustomEngineGate(action: () -> Unit) {
                        runGatedPersonalizationAction(
                            DonationReminderManager.GateDestination.CUSTOM_SEARCH_ENGINE_EDITOR,
                            action
                        )
                    }
                }
            )

            TAB_DETECTION -> DetectionTabBuilder.render(
                context = this,
                container = container,
                preferences = preferences,
                palette = palette,
                badgeManager = changelogBadgeManager,
                isSyncingRates = isSyncingCurrencyRates,
                callbacks = object : DetectionTabBuilder.Callbacks {
                    override fun onChanged() = renderTab(TAB_DETECTION)
                    override fun onRefreshCurrencyRates() = refreshCurrencyRatesAsync(manual = true)
                    override fun onDismissBadge(badgeKey: String) {
                        changelogBadgeManager.dismissBadge(badgeKey)
                        refreshTabTitles()
                    }
                }
            )

            TAB_SELECTION -> SelectionTabBuilder.render(
                context = this,
                container = container,
                preferences = preferences,
                palette = palette,
                onFullRebindRequested = { renderTab(TAB_SELECTION) }
            )

            TAB_PANEL -> PanelTabBuilder.render(
                context = this,
                container = container,
                preferences = preferences,
                palette = palette,
                onFullRebindRequested = {
                    renderTab(TAB_PANEL)
                    renderTab(TAB_GENERAL)
                }
            )

            TAB_APPEARANCE -> AppearanceTabBuilder.render(
                context = this,
                container = container,
                preferences = preferences,
                palette = palette,
                callbacks = object : AppearanceTabBuilder.Callbacks {
                    override fun onThemeChanged(recreateRequired: Boolean) {
                        if (recreateRequired) {
                            recreate()
                        } else {
                            renderAllPopulatedTabs()
                        }
                    }
                }
            )

            TAB_MORE -> MoreTabBuilder.render(
                context = this,
                container = container,
                preferences = preferences,
                palette = palette,
                updateUiState = updateUiState,
                badgeManager = changelogBadgeManager,
                diagnosticLogCount = BubbleLogger.getEntryCount(),
                callbacks = object : MoreTabBuilder.Callbacks {
                    override fun onChanged() {
                        renderTab(TAB_MORE)
                        renderTab(TAB_GENERAL)
                    }
                    override fun onCheckForUpdatesNow() = triggerUpdateCheck(manual = true)
                    override fun onOpenUpdateRelease(update: UpdateManager.CheckResult.UpdateAvailable) {
                        val targetUrl = update.matchingApk?.downloadUrl
                            ?.takeIf { it.startsWith("https://") }
                            ?: update.release.htmlUrl.ifBlank { UpdateManager.RELEASES_WEB_URL }
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl))) }
                    }
                    override fun onOpenUrl(url: String) {
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    }
                    override fun onUpdateScheduleChanged() {
                        updateManager.syncBackgroundSchedule()
                    }
                    override fun onShowWhatsNew() = showWhatsNewDialog()
                    override fun onOpenExcludedApps() = showExcludedAppsDialog()
                    override fun onClearCache() {
                        PerformanceManager.clearVolatileCaches(this@MainActivity)
                        Toast.makeText(this@MainActivity, getString(R.string.toast_cache_cleared), Toast.LENGTH_SHORT).show()
                    }
                    override fun onExportSettingsBackup() {
                        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
                            .format(java.util.Date())
                        exportBackupLauncher.launch("bubble-settings-backup-$stamp.json")
                    }
                    override fun onImportSettingsBackup() {
                        importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                    }
                    override fun onOpenDiagnosticLogs() = showDiagnosticLogDialog()
                    override fun onExportDiagnosticLogs() = launchDiagnosticLogExport(errorsOnly = false)
                    override fun onDismissBadge(badgeKey: String) {
                        changelogBadgeManager.dismissBadge(badgeKey)
                        refreshTabTitles()
                    }
                }
            )
        }
    }

    private fun writeBackupToUri(uri: Uri) {
        val ok = runCatching {
            val json = com.bubble.screentools.data.SettingsBackupManager.exportToJson(
                preferences = preferences,
                appVersion = BuildConfig.VERSION_NAME
            )
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(json.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("Cannot open output stream")
            true
        }.getOrDefault(false)
        Toast.makeText(
            this,
            getString(if (ok) R.string.toast_backup_exported else R.string.toast_backup_export_failed),
            Toast.LENGTH_LONG
        ).show()
    }

    private fun launchDiagnosticLogExport(errorsOnly: Boolean) {
        exportLogsErrorsOnly = errorsOnly
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
            .format(java.util.Date())
        exportLogsLauncher.launch("bubble-diagnostic-$stamp.txt")
    }

    private fun writeDiagnosticLogsToUri(uri: Uri) {
        val ok = runCatching {
            val report = BubbleLogger.buildExportReport(errorsOnly = exportLogsErrorsOnly)
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(report.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("Cannot open output stream")
            true
        }.getOrDefault(false)
        Toast.makeText(
            this,
            getString(if (ok) R.string.toast_logs_exported else R.string.toast_logs_export_failed),
            Toast.LENGTH_LONG
        ).show()
    }

    private fun showWhatsNewDialog(includedReleaseLabels: List<String> = emptyList()) {
        val message = if ("v1.1" in includedReleaseLabels) {
            "${getString(R.string.whats_new_body)}\n\n${getString(R.string.whats_new_v11_highlights)}"
        } else {
            getString(R.string.whats_new_body)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.whats_new_title, BuildConfig.VERSION_NAME))
            .setMessage(message)
            .setPositiveButton(getString(R.string.btn_got_it), null)
            .show()
    }

    private fun showDiagnosticLogDialog() {
        val dp = { v: Float -> UiKit.dp(this, v) }
        var errorsOnly = false

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(16f)
            setPadding(pad, dp(10f), pad, dp(4f))
        }

        val logTextView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextColor(palette.onSurface)
            setTextIsSelectable(true)
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
        }

        fun refreshLogContent() {
            val lines = BubbleLogger.getDisplayLines(errorsOnly)
            logTextView.text = if (lines.isEmpty()) {
                getString(R.string.diagnostic_logs_empty)
            } else {
                lines.joinToString("\n")
            }
        }

        root.addView(
            UiKit.createChoiceChips(
                context = this,
                items = listOf(
                    false to getString(R.string.diagnostic_filter_all),
                    true to getString(R.string.diagnostic_filter_errors)
                ),
                selected = false,
                palette = palette
            ) { pickedErrorsOnly ->
                errorsOnly = pickedErrorsOnly
                refreshLogContent()
            }
        )

        val scroll = ScrollView(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12f).toFloat()
                setColor(palette.surfaceContainerHigh)
                setStroke(dp(1f), palette.outlineVariant)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(280f)
            ).apply {
                topMargin = dp(8f)
                bottomMargin = dp(8f)
            }
            addView(logTextView)
        }
        root.addView(scroll)

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        actionRow.addView(
            UiKit.createPillButton(this, getString(R.string.btn_copy_logs), UiKit.ButtonVariant.TONAL, palette) {
                val report = BubbleLogger.buildExportReport(errorsOnly)
                QrActionHelper.copyToClipboard(this, getString(R.string.label_diagnostic_logs), report)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4f) }
            }
        )
        actionRow.addView(
            UiKit.createPillButton(this, getString(R.string.btn_export_logs), UiKit.ButtonVariant.OUTLINED, palette) {
                launchDiagnosticLogExport(errorsOnly)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(4f)
                    marginEnd = dp(4f)
                }
            }
        )
        actionRow.addView(
            UiKit.createPillButton(this, getString(R.string.btn_clear_logs), UiKit.ButtonVariant.TEXT, palette) {
                BubbleLogger.clear()
                refreshLogContent()
                renderTab(TAB_MORE)
                Toast.makeText(this, getString(R.string.toast_logs_cleared), Toast.LENGTH_SHORT).show()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            }
        )
        root.addView(actionRow)

        refreshLogContent()

        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.dialog_diagnostic_logs_title))
            .setView(root)
            .setPositiveButton(getString(R.string.btn_close), null)
            .show()
    }

    private fun readAndConfirmBackupFromUri(uri: Uri) {
        val raw = runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                val bytes = input.readBytes()
                if (bytes.size > com.bubble.screentools.data.SettingsBackupManager.MAX_BACKUP_BYTES) {
                    return@runCatching null
                }
                bytes.toString(Charsets.UTF_8)
            }
        }.getOrNull()

        if (raw == null) {
            Toast.makeText(
                this,
                getString(R.string.toast_backup_invalid_fmt, "File unreadable or too large"),
                Toast.LENGTH_LONG
            ).show()
            return
        }

        when (val parsed = com.bubble.screentools.data.SettingsBackupManager.parseAndValidate(raw)) {
            is com.bubble.screentools.data.SettingsBackupManager.ParseResult.Invalid -> {
                Toast.makeText(
                    this,
                    getString(R.string.toast_backup_invalid_fmt, parsed.reason),
                    Toast.LENGTH_LONG
                ).show()
            }
            is com.bubble.screentools.data.SettingsBackupManager.ParseResult.Valid -> {
                val p = parsed.preview
                val dateStr = if (p.exportedAtMs > 0L) {
                    java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                        .format(java.util.Date(p.exportedAtMs))
                } else "—"
                val msg = getString(
                    R.string.dialog_restore_summary_fmt,
                    p.appVersion,
                    dateStr,
                    p.sectionCount,
                    p.excludedAppsCount,
                    p.themeMode.name
                )
                MaterialAlertDialogBuilder(this)
                    .setTitle(getString(R.string.dialog_restore_title))
                    .setMessage(msg)
                    .setPositiveButton(getString(R.string.btn_restore_now)) { _, _ ->
                        val summary = com.bubble.screentools.data.SettingsBackupManager.applyToPreferences(
                            parsed.snapshot,
                            preferences
                        )
                        updateManager.syncBackgroundSchedule()
                        Toast.makeText(this, getString(R.string.toast_backup_restored), Toast.LENGTH_LONG).show()
                        if (summary.languageChanged) {
                            LocaleHelper.applyAppLocale(preferences.appLanguageCode)
                        } else if (summary.themeChanged) {
                            recreate()
                        } else {
                            renderAllPopulatedTabs()
                        }
                    }
                    .setNegativeButton(getString(R.string.btn_cancel), null)
                    .show()
            }
        }
    }

    private fun handleTryBubbleNow() {
        val svc = BubbleAccessibilityService.instance
        if (svc != null) {
            moveTaskToBack(true)
            svc.triggerOverlayWithDelay(380L)
            return
        }
        if (CompatibilityHelper.isDefaultDigitalAssistant(this)) {
            Toast.makeText(this, getString(R.string.toast_assistant_ready_hint), Toast.LENGTH_LONG).show()
            moveTaskToBack(true)
            return
        }
        Toast.makeText(this, getString(R.string.toast_enable_a11y_or_assistant), Toast.LENGTH_LONG).show()
        startActivity(CompatibilityHelper.createAccessibilitySettingsIntent())
    }

    private fun openDefaultAssistantSettings() {
        runCatching {
            startActivity(CompatibilityHelper.createVoiceInputSettingsIntent())
        }.onFailure {
            Toast.makeText(this, getString(R.string.toast_open_assistant_manual), Toast.LENGTH_LONG).show()
        }
    }

    private fun refreshOfflineModelsAsync() {
        lifecycleScope.launch {
            val tm = TranslationManager(LanguageDetectionManager())
            val models = tm.getDownloadedModels()
            tm.release()
            if (models != offlineModels) {
                offlineModels = models
                renderTab(TAB_GENERAL)
                if (activeTabIndex == TAB_TRANSLATION) {
                    renderTab(TAB_TRANSLATION)
                }
            }
        }
    }

    private fun refreshCurrencyRatesAsync(manual: Boolean) {
        if (isSyncingCurrencyRates) return
        isSyncingCurrencyRates = true
        if (manual && activeTabIndex == TAB_DETECTION) renderTab(TAB_DETECTION)
        lifecycleScope.launch {
            val outcome = CurrencyRateManager.fetchLatestRates()
            isSyncingCurrencyRates = false
            when (outcome) {
                is CurrencyRateManager.SyncOutcome.Updated -> {
                    preferences.cachedCurrencyRatesJson = outcome.ratesJson
                    preferences.cachedCurrencyRatesDate = outcome.dateLabel
                    preferences.cachedCurrencyRatesUpdatedAtMs = System.currentTimeMillis()
                    if (manual) {
                        Toast.makeText(
                            this@MainActivity,
                            getString(R.string.toast_currency_rates_updated_fmt, outcome.currencyCount, outcome.dateLabel),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                is CurrencyRateManager.SyncOutcome.Failed -> {
                    if (manual) {
                        Toast.makeText(
                            this@MainActivity,
                            getString(R.string.toast_currency_rates_failed),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            if (activeTabIndex == TAB_DETECTION) renderTab(TAB_DETECTION)
        }
    }

    private fun deleteUnusedOfflineModels() {
        lifecycleScope.launch {
            val keep = buildSet {
                add(preferences.targetLanguageCode)
                if (!preferences.autoDetectLanguage) add(preferences.sourceLanguageCode)
                add(preferences.fallbackLanguageCode)
                addAll(preferences.preferredSourceLanguages)
            }
            val tm = TranslationManager(LanguageDetectionManager())
            val removed = tm.deleteUnusedModels(keep)
            offlineModels = tm.getDownloadedModels()
            tm.release()
            Toast.makeText(
                this@MainActivity,
                if (removed > 0) getString(R.string.toast_unused_models_deleted_fmt, removed)
                else getString(R.string.toast_no_unused_models),
                Toast.LENGTH_SHORT
            ).show()
            renderTab(TAB_TRANSLATION)
            renderTab(TAB_GENERAL)
        }
    }

    private fun triggerUpdateCheck(manual: Boolean) {
        updateUiState = updateUiState.copy(
            isChecking = true,
            statusMessage = if (manual) getString(R.string.update_status_checking) else updateUiState.statusMessage
        )
        if (activeTabIndex == TAB_MORE) renderTab(TAB_MORE)

        lifecycleScope.launch {
            val result = updateManager.checkForUpdates(manual = manual)
            updateUiState = when (result) {
                is UpdateManager.CheckResult.UpdateAvailable -> {
                    val date = result.release.publishedAt.take(10)
                    MoreTabBuilder.UpdateUiState(
                        isChecking = false,
                        statusMessage = getString(R.string.update_status_available_fmt, result.release.tagName, date),
                        availableUpdate = result
                    )
                }
                is UpdateManager.CheckResult.UpToDate -> MoreTabBuilder.UpdateUiState(
                    isChecking = false,
                    statusMessage = if (manual) getString(R.string.update_status_up_to_date, result.currentVersion) else null,
                    availableUpdate = null
                )
                is UpdateManager.CheckResult.RateLimited -> MoreTabBuilder.UpdateUiState(
                    isChecking = false,
                    statusMessage = if (manual) getString(R.string.update_status_rate_limited) else null
                )
                is UpdateManager.CheckResult.Skipped -> MoreTabBuilder.UpdateUiState(
                    isChecking = false,
                    statusMessage = if (manual) result.reason else null
                )
                is UpdateManager.CheckResult.Error -> MoreTabBuilder.UpdateUiState(
                    isChecking = false,
                    statusMessage = if (manual) result.message else null
                )
            }
            if (activeTabIndex == TAB_MORE) renderTab(TAB_MORE)
        }
    }

    private fun showExcludedAppsDialog() {
        changelogBadgeManager.dismissBadge(ChangelogBadgeManager.BADGE_SAFE_MODE_APP_PICKER)
        refreshTabTitles()
        ExcludedAppsPickerDialog.show(
            context = this,
            lifecycleScope = lifecycleScope,
            preferences = preferences,
            palette = palette,
            onChanged = {
                renderTab(TAB_MORE)
                renderTab(TAB_GENERAL)
            },
            onRequestManualAdd = { showAddExcludedPackageDialog() }
        )
    }

    private fun showAddExcludedPackageDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.hint_package_name)
            setPadding(48, 32, 48, 32)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.dialog_add_excluded_title))
            .setView(input)
            .setPositiveButton(getString(R.string.btn_add)) { _, _ ->
                val pkg = input.text.toString().trim()
                if (pkg.isNotEmpty()) {
                    preferences.addExcludedPackage(pkg)
                    Toast.makeText(this, getString(R.string.toast_pkg_added, pkg), Toast.LENGTH_SHORT).show()
                    renderActiveAndGeneralTabs()
                }
            }
            .setNegativeButton(getString(R.string.btn_cancel), null)
            .show()
    }

    private fun tabIndexToGateDestination(index: Int): DonationReminderManager.GateDestination = when (index) {
        TAB_TRANSLATION -> DonationReminderManager.GateDestination.TRANSLATION_SETTINGS_MAIN
        TAB_SEARCH -> DonationReminderManager.GateDestination.SEARCH_SETTINGS_MAIN
        TAB_DETECTION -> DonationReminderManager.GateDestination.DETECTION_SETTINGS
        TAB_SELECTION -> DonationReminderManager.GateDestination.SELECTION_CUSTOMIZATION
        TAB_PANEL -> DonationReminderManager.GateDestination.ACTION_PANEL_CUSTOMIZATION
        TAB_APPEARANCE -> DonationReminderManager.GateDestination.APPEARANCE_THEME_CUSTOMIZATION
        TAB_MORE -> DonationReminderManager.GateDestination.SAFE_MODE_AND_PRIVACY
        else -> DonationReminderManager.GateDestination.GENERAL_DASHBOARD
    }

    companion object {
        private const val TAB_GENERAL = 0
        private const val TAB_TRANSLATION = 1
        private const val TAB_SEARCH = 2
        private const val TAB_DETECTION = 3
        private const val TAB_SELECTION = 4
        private const val TAB_PANEL = 5
        private const val TAB_APPEARANCE = 6
        private const val TAB_MORE = 7
        private const val TAB_COUNT = 8
        private const val STATE_ACTIVE_TAB = "state_active_tab"
    }
}
