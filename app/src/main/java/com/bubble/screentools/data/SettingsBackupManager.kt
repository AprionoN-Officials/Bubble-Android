package com.bubble.screentools.data

import com.bubble.screentools.lens.BrowserIntegrationHelper
import com.bubble.screentools.model.ActionMode
import com.bubble.screentools.model.ActionPanelButtonSize
import com.bubble.screentools.model.ActionPanelButtonType
import com.bubble.screentools.model.ActionPanelConfig
import com.bubble.screentools.model.ActionPanelLayoutMode
import com.bubble.screentools.model.ActionPanelPosition
import com.bubble.screentools.model.SearchImageFormat
import com.bubble.screentools.model.SearchImageQuality
import com.bubble.screentools.model.SelectionBorderStyle
import com.bubble.screentools.model.SelectionColorMode
import com.bubble.screentools.model.SelectionConfig
import com.bubble.screentools.model.SelectionShape
import com.bubble.screentools.model.ThemeConfig
import com.bubble.screentools.model.ThemeMode
import com.bubble.screentools.model.ThemePreset
import com.bubble.screentools.model.TranslationContextProfile
import com.bubble.screentools.model.TranslationOverlayStyle
import com.bubble.screentools.model.TranslationQualityMode
import com.bubble.screentools.model.UpdateCheckInterval
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local Settings Backup & Restore Manager (Issue #6).
 * - Uses versioned, human-readable JSON (`schemaVersion = 1`) via Android SAF (no cloud, no storage permission).
 * - Never exports sensitive screen captures, temporary images, or binary offline model files.
 * - Strictly validates JSON schema, enum names, value ranges, and package filters before restoring.
 */
object SettingsBackupManager {

    const val CURRENT_SCHEMA_VERSION = 1
    const val APP_SIGNATURE = "Bubble-Android"
    const val MAX_BACKUP_BYTES = 2 * 1024 * 1024 // 2 MB safety ceiling

    data class BackupSnapshot(
        val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
        val appVersion: String = "",
        val exportedAtMs: Long = System.currentTimeMillis(),
        // General
        val appLanguageCode: String = "system",
        val lastActionMode: ActionMode = ActionMode.TRANSLATE,
        val autoQrScanEnabled: Boolean = true,
        val autoLinkDetectEnabled: Boolean = true,
        val autoEmailDetectEnabled: Boolean = true,
        val autoPhoneDetectEnabled: Boolean = true,
        val autoUnitConvertEnabled: Boolean = true,
        val autoCurrencyConvertEnabled: Boolean = true,
        val targetCurrencyCode: String = "IDR",
        val autoCurrencyRateSyncEnabled: Boolean = true,
        // Translation
        val sourceLanguageCode: String = "auto",
        val targetLanguageCode: String = "id",
        val autoDetectLanguage: Boolean = true,
        val autoTranslateSelection: Boolean = true,
        val translateEntireScreen: Boolean = false,
        val translationOverlayStyle: TranslationOverlayStyle = TranslationOverlayStyle.ADAPTIVE_COVER,
        val translationQualityMode: TranslationQualityMode = TranslationQualityMode.NATURAL,
        val translationContextProfile: TranslationContextProfile = TranslationContextProfile.NATURAL,
        val preferredSourceLanguages: List<String> = listOf("en", "ja", "ko", "zh"),
        val fallbackLanguageCode: String = "en",
        val useTesseractOcr: Boolean = false,
        val activeTesseractLang: String = "",
        val ocrEngineMode: com.bubble.screentools.model.OcrEngineMode = com.bubble.screentools.model.OcrEngineMode.ML_KIT,
        val activePaddlePack: String = com.bubble.screentools.ocr.PaddleOnnxOcrManager.DEFAULT_PACK_ID,
        val translationEngineMode: com.bubble.screentools.model.TranslationEngineMode = com.bubble.screentools.model.TranslationEngineMode.ML_KIT,
        val confirmBeforeModelDownload: Boolean = true,
        // Search
        val defaultVisualEngineId: String = "visual_google_lens",
        val defaultTextEngineId: String = "text_google",
        val lastUsedVisualEngineId: String = "visual_google_lens",
        val rememberLastSearchEngine: Boolean = true,
        val searchEnginesJson: String? = null,
        val searchImageQuality: SearchImageQuality = SearchImageQuality.BALANCED,
        val searchImageFormat: SearchImageFormat = SearchImageFormat.AUTO,
        val searchMaxResolutionPx: Int = SearchImageQuality.BALANCED.maxDimensionPx,
        val searchCompressionQuality: Int = SearchImageQuality.BALANCED.jpegQuality,
        val confirmBeforeImageUpload: Boolean = false,
        val preferredSearchBrowser: String = BrowserIntegrationHelper.MODE_AUTO_PRIVACY,
        val autoSearchAfterSelection: Boolean = true,
        val visualSearchDelayMs: Long = BubblePreferences.DEFAULT_VISUAL_SEARCH_DELAY_MS,
        val webAdBlockerEnabled: Boolean = true,
        // Selection, Action Panel & Theme
        val selectionConfig: SelectionConfig = SelectionConfig(),
        val actionPanelConfig: ActionPanelConfig = ActionPanelConfig(),
        val themeConfig: ThemeConfig = ThemeConfig(),
        // Privacy & Updates
        val safeModeEnabled: Boolean = true,
        val excludedPackages: Set<String> = BubblePreferences.DEFAULT_EXCLUDED_PACKAGES,
        val autoUpdateCheckEnabled: Boolean = true,
        val checkUpdateOnLaunch: Boolean = true,
        val updateCheckInterval: UpdateCheckInterval = UpdateCheckInterval.HOURS_24,
        val updateWifiOnly: Boolean = false,
        val includePrereleaseUpdates: Boolean = false,
        // Support reminder timestamps (restored across reinstalls without device IDs)
        val donationFirstUseTimestampMs: Long = 0L,
        val donationLastAcceptedTimestampMs: Long = 0L
    )

    data class BackupPreview(
        val schemaVersion: Int,
        val appVersion: String,
        val exportedAtMs: Long,
        val sectionCount: Int,
        val excludedAppsCount: Int,
        val hasCustomEngines: Boolean,
        val appLanguageCode: String,
        val themeMode: ThemeMode
    )

    data class RestoreSummary(
        val languageChanged: Boolean,
        val themeChanged: Boolean
    )

    sealed class ParseResult {
        data class Valid(val snapshot: BackupSnapshot, val preview: BackupPreview) : ParseResult()
        data class Invalid(val reason: String) : ParseResult()
    }

    fun captureFromPreferences(
        preferences: BubblePreferences,
        appVersion: String
    ): BackupSnapshot {
        return BackupSnapshot(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            appVersion = appVersion,
            exportedAtMs = System.currentTimeMillis(),
            appLanguageCode = preferences.appLanguageCode,
            lastActionMode = preferences.lastActionMode,
            autoQrScanEnabled = preferences.autoQrScanEnabled,
            autoLinkDetectEnabled = preferences.autoLinkDetectEnabled,
            autoEmailDetectEnabled = preferences.autoEmailDetectEnabled,
            autoPhoneDetectEnabled = preferences.autoPhoneDetectEnabled,
            autoUnitConvertEnabled = preferences.autoUnitConvertEnabled,
            autoCurrencyConvertEnabled = preferences.autoCurrencyConvertEnabled,
            targetCurrencyCode = preferences.targetCurrencyCode,
            autoCurrencyRateSyncEnabled = preferences.autoCurrencyRateSyncEnabled,
            sourceLanguageCode = preferences.sourceLanguageCode,
            targetLanguageCode = preferences.targetLanguageCode,
            autoDetectLanguage = preferences.autoDetectLanguage,
            autoTranslateSelection = preferences.autoTranslateSelection,
            translateEntireScreen = preferences.translateEntireScreen,
            translationOverlayStyle = preferences.translationOverlayStyle,
            translationQualityMode = preferences.translationQualityMode,
            translationContextProfile = preferences.translationContextProfile,
            preferredSourceLanguages = preferences.preferredSourceLanguages,
            fallbackLanguageCode = preferences.fallbackLanguageCode,
            useTesseractOcr = preferences.useTesseractOcr,
            activeTesseractLang = preferences.activeTesseractLang,
            ocrEngineMode = preferences.ocrEngineMode,
            activePaddlePack = preferences.activePaddlePack,
            translationEngineMode = preferences.translationEngineMode,
            confirmBeforeModelDownload = preferences.confirmBeforeModelDownload,
            defaultVisualEngineId = preferences.defaultVisualEngineId,
            defaultTextEngineId = preferences.defaultTextEngineId,
            lastUsedVisualEngineId = preferences.lastUsedVisualEngineId,
            rememberLastSearchEngine = preferences.rememberLastSearchEngine,
            searchEnginesJson = preferences.searchEnginesJson,
            searchImageQuality = preferences.searchImageQuality,
            searchImageFormat = preferences.searchImageFormat,
            searchMaxResolutionPx = preferences.searchMaxResolutionPx,
            searchCompressionQuality = preferences.searchCompressionQuality,
            confirmBeforeImageUpload = preferences.confirmBeforeImageUpload,
            preferredSearchBrowser = preferences.preferredSearchBrowser,
            autoSearchAfterSelection = preferences.autoSearchAfterSelection,
            visualSearchDelayMs = preferences.visualSearchDelayMs,
            webAdBlockerEnabled = preferences.webAdBlockerEnabled,
            selectionConfig = preferences.selectionConfig,
            actionPanelConfig = preferences.actionPanelConfig,
            themeConfig = preferences.themeConfig,
            safeModeEnabled = preferences.safeModeEnabled,
            excludedPackages = preferences.excludedPackages,
            autoUpdateCheckEnabled = preferences.autoUpdateCheckEnabled,
            checkUpdateOnLaunch = preferences.checkUpdateOnLaunch,
            updateCheckInterval = preferences.updateCheckInterval,
            updateWifiOnly = preferences.updateWifiOnly,
            includePrereleaseUpdates = preferences.includePrereleaseUpdates,
            donationFirstUseTimestampMs = preferences.donationFirstUseTimestampMs,
            donationLastAcceptedTimestampMs = preferences.donationLastAcceptedTimestampMs
        )
    }

    fun exportToJson(preferences: BubblePreferences, appVersion: String): String {
        return serialize(captureFromPreferences(preferences, appVersion))
    }

    fun serialize(s: BackupSnapshot): String {
        val root = JSONObject().apply {
            put("app", APP_SIGNATURE)
            put("schemaVersion", s.schemaVersion)
            put("appVersion", s.appVersion)
            put("exportedAtMs", s.exportedAtMs)

            put("general", JSONObject().apply {
                put("appLanguageCode", s.appLanguageCode)
                put("lastActionMode", s.lastActionMode.name)
                put("autoQrScanEnabled", s.autoQrScanEnabled)
                put("autoLinkDetectEnabled", s.autoLinkDetectEnabled)
                put("autoEmailDetectEnabled", s.autoEmailDetectEnabled)
                put("autoPhoneDetectEnabled", s.autoPhoneDetectEnabled)
                put("autoUnitConvertEnabled", s.autoUnitConvertEnabled)
                put("autoCurrencyConvertEnabled", s.autoCurrencyConvertEnabled)
                put("targetCurrencyCode", s.targetCurrencyCode)
                put("autoCurrencyRateSyncEnabled", s.autoCurrencyRateSyncEnabled)
            })

            put("translation", JSONObject().apply {
                put("sourceLanguageCode", s.sourceLanguageCode)
                put("targetLanguageCode", s.targetLanguageCode)
                put("autoDetectLanguage", s.autoDetectLanguage)
                put("autoTranslateSelection", s.autoTranslateSelection)
                put("translateEntireScreen", s.translateEntireScreen)
                put("translationOverlayStyle", s.translationOverlayStyle.name)
                put("translationQualityMode", s.translationQualityMode.name)
                put("translationContextProfile", s.translationContextProfile.name)
                put("preferredSourceLanguages", JSONArray(s.preferredSourceLanguages))
                put("fallbackLanguageCode", s.fallbackLanguageCode)
                put("useTesseractOcr", s.useTesseractOcr)
                put("activeTesseractLang", s.activeTesseractLang)
                put("ocrEngineMode", s.ocrEngineMode.name)
                put("activePaddlePack", s.activePaddlePack)
                put("translationEngineMode", s.translationEngineMode.name)
                put("confirmBeforeModelDownload", s.confirmBeforeModelDownload)
            })

            put("search", JSONObject().apply {
                put("defaultVisualEngineId", s.defaultVisualEngineId)
                put("defaultTextEngineId", s.defaultTextEngineId)
                put("lastUsedVisualEngineId", s.lastUsedVisualEngineId)
                put("rememberLastSearchEngine", s.rememberLastSearchEngine)
                if (!s.searchEnginesJson.isNullOrBlank()) {
                    put("searchEnginesJson", s.searchEnginesJson)
                }
                put("searchImageQuality", s.searchImageQuality.name)
                put("searchImageFormat", s.searchImageFormat.name)
                put("searchMaxResolutionPx", s.searchMaxResolutionPx)
                put("searchCompressionQuality", s.searchCompressionQuality)
                put("confirmBeforeImageUpload", s.confirmBeforeImageUpload)
                put("preferredSearchBrowser", s.preferredSearchBrowser)
                put("autoSearchAfterSelection", s.autoSearchAfterSelection)
                put("visualSearchDelayMs", s.visualSearchDelayMs)
                put("webAdBlockerEnabled", s.webAdBlockerEnabled)
            })

            val sel = s.selectionConfig
            put("selection", JSONObject().apply {
                put("shape", sel.shape.name)
                put("colorMode", sel.colorMode.name)
                put("borderColor", sel.borderColor)
                put("borderThicknessDp", sel.borderThicknessDp.toDouble())
                put("cornerRadiusDp", sel.cornerRadiusDp.toDouble())
                put("curvatureLevel", sel.curvatureLevel.toDouble())
                put("fillOpacity", sel.fillOpacity.toDouble())
                put("outerDimOpacity", sel.outerDimOpacity.toDouble())
                put("borderStyle", sel.borderStyle.name)
                put("showResizeHandles", sel.showResizeHandles)
                put("handleSizeDp", sel.handleSizeDp.toDouble())
                put("handleColor", sel.handleColor)
                put("handleUseAccentStroke", sel.handleUseAccentStroke)
                put("smoothFreeformPath", sel.smoothFreeformPath)
                put("edgeSmoothing", sel.edgeSmoothing)
                put("animationEnabled", sel.animationEnabled)
                put("minSelectionSizeDp", sel.minSelectionSizeDp.toDouble())
            })

            val panel = s.actionPanelConfig.sanitized()
            put("actionPanel", JSONObject().apply {
                put("enabledButtons", JSONArray(panel.enabledButtons.map { it.id }))
                put("layoutMode", panel.layoutMode.name)
                put("showLabels", panel.showLabels)
                put("position", panel.position.name)
                put("customPosX", panel.customPosX.toDouble())
                put("customPosY", panel.customPosY.toDouble())
                put("buttonSize", panel.buttonSize.name)
                put("buttonSpacingDp", panel.buttonSpacingDp.toDouble())
                put("buttonPaddingHorizontalDp", panel.buttonPaddingHorizontalDp.toDouble())
                put("buttonCornerRadiusDp", panel.buttonCornerRadiusDp.toDouble())
                put("panelWidthPercent", panel.panelWidthPercent)
                put("overallScale", panel.overallScale.toDouble())
                put("panelOpacity", panel.panelOpacity.toDouble())
                put("horizontalMarginDp", panel.horizontalMarginDp.toDouble())
                put("verticalMarginDp", panel.verticalMarginDp.toDouble())
                put("showSearchEngineSelector", panel.showSearchEngineSelector)
            })

            val theme = s.themeConfig
            put("appearance", JSONObject().apply {
                put("themeMode", theme.themeMode.name)
                put("useDynamicColor", theme.useDynamicColor)
                put("preset", theme.preset.name)
                put("customSeedColor", theme.customSeedColor)
                put("applyToMainUi", theme.applyToMainUi)
                put("applyToOverlay", theme.applyToOverlay)
                put("applyToSelection", theme.applyToSelection)
            })

            put("privacyAndUpdates", JSONObject().apply {
                put("safeModeEnabled", s.safeModeEnabled)
                put("excludedPackages", JSONArray(s.excludedPackages.sorted()))
                put("autoUpdateCheckEnabled", s.autoUpdateCheckEnabled)
                put("checkUpdateOnLaunch", s.checkUpdateOnLaunch)
                put("updateCheckInterval", s.updateCheckInterval.name)
                put("updateWifiOnly", s.updateWifiOnly)
                put("includePrereleaseUpdates", s.includePrereleaseUpdates)
                put("donationFirstUseTimestampMs", s.donationFirstUseTimestampMs)
                put("donationLastAcceptedTimestampMs", s.donationLastAcceptedTimestampMs)
            })
        }
        return root.toString(2)
    }

    fun parseAndValidate(rawJson: String): ParseResult {
        if (rawJson.isBlank()) return ParseResult.Invalid("Backup file is empty.")
        if (rawJson.length > MAX_BACKUP_BYTES) return ParseResult.Invalid("Backup file exceeds 2 MB safety limit.")

        val root = runCatching { JSONObject(rawJson) }.getOrElse {
            return ParseResult.Invalid("Invalid JSON format: ${it.message}")
        }

        val app = root.optString("app", "")
        if (app != APP_SIGNATURE) {
            return ParseResult.Invalid("Unrecognized backup file (expected $APP_SIGNATURE).")
        }

        val schemaVersion = root.optInt("schemaVersion", -1)
        if (schemaVersion !in 1..CURRENT_SCHEMA_VERSION) {
            return ParseResult.Invalid("Unsupported backup schema version: $schemaVersion.")
        }

        val defaults = BackupSnapshot()
        val gen = root.optJSONObject("general")
        val tr = root.optJSONObject("translation")
        val sr = root.optJSONObject("search")
        val selObj = root.optJSONObject("selection")
        val panObj = root.optJSONObject("actionPanel")
        val appObj = root.optJSONObject("appearance")
        val privObj = root.optJSONObject("privacyAndUpdates")

        val sectionCount = listOf(gen, tr, sr, selObj, panObj, appObj, privObj).count { it != null }
        if (sectionCount == 0) {
            return ParseResult.Invalid("Backup contains no configuration sections.")
        }

        val parsedEnginesJson = sr?.optString("searchEnginesJson", "")?.takeIf { raw ->
            raw.isNotBlank() && runCatching { JSONArray(raw); true }.getOrDefault(false)
        }

        val prefSources = tr?.optJSONArray("preferredSourceLanguages")?.let { arr ->
            (0 until arr.length())
                .mapNotNull { arr.optString(it, "").trim().lowercase().takeIf { c -> c.isNotEmpty() && c != "auto" } }
                .distinct()
                .takeIf { it.isNotEmpty() }
        } ?: defaults.preferredSourceLanguages

        val parsedExcluded = privObj?.optJSONArray("excludedPackages")?.let { arr ->
            (0 until arr.length())
                .mapNotNull { arr.optString(it, "").trim().takeIf { p -> p.contains(".") && p.length <= 160 } }
                .toSet()
        } ?: defaults.excludedPackages

        val selDef = SelectionConfig()
        val parsedSelection = if (selObj != null) {
            SelectionConfig(
                shape = parseEnum(selObj.optString("shape"), selDef.shape),
                colorMode = parseEnum(selObj.optString("colorMode"), selDef.colorMode),
                borderColor = selObj.optInt("borderColor", selDef.borderColor),
                borderThicknessDp = selObj.optDouble("borderThicknessDp", selDef.borderThicknessDp.toDouble()).toFloat().coerceIn(1.5f, 8.0f),
                cornerRadiusDp = selObj.optDouble("cornerRadiusDp", selDef.cornerRadiusDp.toDouble()).toFloat().coerceIn(0f, 36f),
                curvatureLevel = selObj.optDouble("curvatureLevel", selDef.curvatureLevel.toDouble()).toFloat().coerceIn(0f, 1f),
                fillOpacity = selObj.optDouble("fillOpacity", selDef.fillOpacity.toDouble()).toFloat().coerceIn(0f, 0.45f),
                outerDimOpacity = selObj.optDouble("outerDimOpacity", selDef.outerDimOpacity.toDouble()).toFloat().coerceIn(0.10f, 0.75f),
                borderStyle = parseEnum(selObj.optString("borderStyle"), selDef.borderStyle),
                showResizeHandles = selObj.optBoolean("showResizeHandles", selDef.showResizeHandles),
                handleSizeDp = selObj.optDouble("handleSizeDp", selDef.handleSizeDp.toDouble()).toFloat().coerceIn(4f, 13f),
                handleColor = selObj.optInt("handleColor", selDef.handleColor),
                handleUseAccentStroke = selObj.optBoolean("handleUseAccentStroke", selDef.handleUseAccentStroke),
                smoothFreeformPath = selObj.optBoolean("smoothFreeformPath", selDef.smoothFreeformPath),
                edgeSmoothing = selObj.optBoolean("edgeSmoothing", selDef.edgeSmoothing),
                animationEnabled = selObj.optBoolean("animationEnabled", selDef.animationEnabled),
                minSelectionSizeDp = selObj.optDouble("minSelectionSizeDp", selDef.minSelectionSizeDp.toDouble()).toFloat().coerceIn(24f, 96f)
            )
        } else selDef

        val panDef = ActionPanelConfig()
        val parsedPanel = if (panObj != null) {
            val btns = panObj.optJSONArray("enabledButtons")?.let { arr ->
                (0 until arr.length())
                    .mapNotNull { ActionPanelButtonType.fromId(arr.optString(it, "").trim()) }
                    .distinct()
                    .takeIf { it.isNotEmpty() }
            } ?: panDef.enabledButtons
            ActionPanelConfig(
                enabledButtons = btns,
                layoutMode = parseEnum(panObj.optString("layoutMode"), panDef.layoutMode),
                showLabels = panObj.optBoolean("showLabels", panDef.showLabels),
                position = parseEnum(panObj.optString("position"), panDef.position),
                customPosX = panObj.optDouble("customPosX", panDef.customPosX.toDouble()).toFloat().coerceIn(0f, 1f),
                customPosY = panObj.optDouble("customPosY", panDef.customPosY.toDouble()).toFloat().coerceIn(0f, 1f),
                buttonSize = parseEnum(panObj.optString("buttonSize"), panDef.buttonSize),
                buttonSpacingDp = panObj.optDouble("buttonSpacingDp", panDef.buttonSpacingDp.toDouble()).toFloat().coerceIn(2f, 24f),
                buttonPaddingHorizontalDp = panObj.optDouble("buttonPaddingHorizontalDp", panDef.buttonPaddingHorizontalDp.toDouble()).toFloat().coerceIn(6f, 28f),
                buttonCornerRadiusDp = panObj.optDouble("buttonCornerRadiusDp", panDef.buttonCornerRadiusDp.toDouble()).toFloat().coerceIn(4f, 36f),
                panelWidthPercent = panObj.optInt("panelWidthPercent", panDef.panelWidthPercent).coerceIn(50, 100),
                overallScale = panObj.optDouble("overallScale", panDef.overallScale.toDouble()).toFloat().coerceIn(0.75f, 1.35f),
                panelOpacity = panObj.optDouble("panelOpacity", panDef.panelOpacity.toDouble()).toFloat().coerceIn(0.4f, 1.0f),
                horizontalMarginDp = panObj.optDouble("horizontalMarginDp", panDef.horizontalMarginDp.toDouble()).toFloat().coerceIn(0f, 48f),
                verticalMarginDp = panObj.optDouble("verticalMarginDp", panDef.verticalMarginDp.toDouble()).toFloat().coerceIn(0f, 96f),
                showSearchEngineSelector = panObj.optBoolean("showSearchEngineSelector", panDef.showSearchEngineSelector)
            ).sanitized()
        } else panDef

        val thDef = ThemeConfig()
        val parsedTheme = if (appObj != null) {
            ThemeConfig(
                themeMode = parseEnum(appObj.optString("themeMode"), thDef.themeMode),
                useDynamicColor = appObj.optBoolean("useDynamicColor", thDef.useDynamicColor),
                preset = parseEnum(appObj.optString("preset"), thDef.preset),
                customSeedColor = appObj.optInt("customSeedColor", thDef.customSeedColor),
                applyToMainUi = appObj.optBoolean("applyToMainUi", thDef.applyToMainUi),
                applyToOverlay = appObj.optBoolean("applyToOverlay", thDef.applyToOverlay),
                applyToSelection = appObj.optBoolean("applyToSelection", thDef.applyToSelection)
            )
        } else thDef

        val snapshot = BackupSnapshot(
            schemaVersion = schemaVersion,
            appVersion = root.optString("appVersion", "unknown"),
            exportedAtMs = root.optLong("exportedAtMs", 0L),
            appLanguageCode = gen?.optString("appLanguageCode", defaults.appLanguageCode)?.ifBlank { "system" } ?: defaults.appLanguageCode,
            lastActionMode = parseEnum(gen?.optString("lastActionMode"), defaults.lastActionMode),
            autoQrScanEnabled = gen?.optBoolean("autoQrScanEnabled", defaults.autoQrScanEnabled) ?: defaults.autoQrScanEnabled,
            autoLinkDetectEnabled = gen?.optBoolean("autoLinkDetectEnabled", defaults.autoLinkDetectEnabled) ?: defaults.autoLinkDetectEnabled,
            autoEmailDetectEnabled = gen?.optBoolean("autoEmailDetectEnabled", defaults.autoEmailDetectEnabled) ?: defaults.autoEmailDetectEnabled,
            autoPhoneDetectEnabled = gen?.optBoolean("autoPhoneDetectEnabled", defaults.autoPhoneDetectEnabled) ?: defaults.autoPhoneDetectEnabled,
            autoUnitConvertEnabled = gen?.optBoolean("autoUnitConvertEnabled", defaults.autoUnitConvertEnabled) ?: defaults.autoUnitConvertEnabled,
            autoCurrencyConvertEnabled = gen?.optBoolean("autoCurrencyConvertEnabled", defaults.autoCurrencyConvertEnabled) ?: defaults.autoCurrencyConvertEnabled,
            targetCurrencyCode = gen?.optString("targetCurrencyCode", defaults.targetCurrencyCode)
                ?.trim()?.uppercase()?.takeIf { it.length == 3 && it.all { ch -> ch in 'A'..'Z' } }
                ?: defaults.targetCurrencyCode,
            autoCurrencyRateSyncEnabled = gen?.optBoolean("autoCurrencyRateSyncEnabled", defaults.autoCurrencyRateSyncEnabled) ?: defaults.autoCurrencyRateSyncEnabled,
            sourceLanguageCode = tr?.optString("sourceLanguageCode", defaults.sourceLanguageCode)?.ifBlank { "auto" } ?: defaults.sourceLanguageCode,
            targetLanguageCode = tr?.optString("targetLanguageCode", defaults.targetLanguageCode)?.ifBlank { "id" } ?: defaults.targetLanguageCode,
            autoDetectLanguage = tr?.optBoolean("autoDetectLanguage", defaults.autoDetectLanguage) ?: defaults.autoDetectLanguage,
            autoTranslateSelection = tr?.optBoolean("autoTranslateSelection", defaults.autoTranslateSelection) ?: defaults.autoTranslateSelection,
            translateEntireScreen = tr?.optBoolean("translateEntireScreen", defaults.translateEntireScreen) ?: defaults.translateEntireScreen,
            translationOverlayStyle = parseEnum(tr?.optString("translationOverlayStyle"), defaults.translationOverlayStyle),
            translationQualityMode = parseEnum(tr?.optString("translationQualityMode"), defaults.translationQualityMode),
            translationContextProfile = parseEnum(tr?.optString("translationContextProfile"), defaults.translationContextProfile),
            preferredSourceLanguages = prefSources,
            fallbackLanguageCode = tr?.optString("fallbackLanguageCode", defaults.fallbackLanguageCode)?.ifBlank { "en" } ?: defaults.fallbackLanguageCode,
            useTesseractOcr = tr?.optBoolean("useTesseractOcr", defaults.useTesseractOcr) ?: defaults.useTesseractOcr,
            activeTesseractLang = tr?.optString("activeTesseractLang", defaults.activeTesseractLang) ?: defaults.activeTesseractLang,
            ocrEngineMode = parseEnum(tr?.optString("ocrEngineMode"), if (tr?.optBoolean("useTesseractOcr", false) == true) com.bubble.screentools.model.OcrEngineMode.TESSERACT else defaults.ocrEngineMode),
            activePaddlePack = tr?.optString("activePaddlePack", defaults.activePaddlePack)?.ifBlank { defaults.activePaddlePack } ?: defaults.activePaddlePack,
            translationEngineMode = parseEnum(tr?.optString("translationEngineMode"), defaults.translationEngineMode),
            confirmBeforeModelDownload = tr?.optBoolean("confirmBeforeModelDownload", defaults.confirmBeforeModelDownload) ?: defaults.confirmBeforeModelDownload,
            defaultVisualEngineId = sr?.optString("defaultVisualEngineId", defaults.defaultVisualEngineId)?.ifBlank { defaults.defaultVisualEngineId } ?: defaults.defaultVisualEngineId,
            defaultTextEngineId = sr?.optString("defaultTextEngineId", defaults.defaultTextEngineId)?.ifBlank { defaults.defaultTextEngineId } ?: defaults.defaultTextEngineId,
            lastUsedVisualEngineId = sr?.optString("lastUsedVisualEngineId", defaults.lastUsedVisualEngineId)?.ifBlank { defaults.lastUsedVisualEngineId } ?: defaults.lastUsedVisualEngineId,
            rememberLastSearchEngine = sr?.optBoolean("rememberLastSearchEngine", defaults.rememberLastSearchEngine) ?: defaults.rememberLastSearchEngine,
            searchEnginesJson = parsedEnginesJson,
            searchImageQuality = parseEnum(sr?.optString("searchImageQuality"), defaults.searchImageQuality),
            searchImageFormat = parseEnum(sr?.optString("searchImageFormat"), defaults.searchImageFormat),
            searchMaxResolutionPx = (sr?.optInt("searchMaxResolutionPx", defaults.searchMaxResolutionPx) ?: defaults.searchMaxResolutionPx).coerceIn(480, 3000),
            searchCompressionQuality = (sr?.optInt("searchCompressionQuality", defaults.searchCompressionQuality) ?: defaults.searchCompressionQuality).coerceIn(50, 100),
            confirmBeforeImageUpload = sr?.optBoolean("confirmBeforeImageUpload", defaults.confirmBeforeImageUpload) ?: defaults.confirmBeforeImageUpload,
            preferredSearchBrowser = sr?.optString("preferredSearchBrowser", defaults.preferredSearchBrowser)?.ifBlank { BrowserIntegrationHelper.MODE_AUTO_PRIVACY } ?: defaults.preferredSearchBrowser,
            autoSearchAfterSelection = sr?.optBoolean("autoSearchAfterSelection", defaults.autoSearchAfterSelection) ?: defaults.autoSearchAfterSelection,
            visualSearchDelayMs = (sr?.optLong("visualSearchDelayMs", defaults.visualSearchDelayMs) ?: defaults.visualSearchDelayMs).coerceIn(0L, BubblePreferences.MAX_VISUAL_SEARCH_DELAY_MS),
            webAdBlockerEnabled = sr?.optBoolean("webAdBlockerEnabled", defaults.webAdBlockerEnabled) ?: defaults.webAdBlockerEnabled,
            selectionConfig = parsedSelection,
            actionPanelConfig = parsedPanel,
            themeConfig = parsedTheme,
            safeModeEnabled = privObj?.optBoolean("safeModeEnabled", defaults.safeModeEnabled) ?: defaults.safeModeEnabled,
            excludedPackages = parsedExcluded,
            autoUpdateCheckEnabled = privObj?.optBoolean("autoUpdateCheckEnabled", defaults.autoUpdateCheckEnabled) ?: defaults.autoUpdateCheckEnabled,
            checkUpdateOnLaunch = privObj?.optBoolean("checkUpdateOnLaunch", defaults.checkUpdateOnLaunch) ?: defaults.checkUpdateOnLaunch,
            updateCheckInterval = parseEnum(privObj?.optString("updateCheckInterval"), defaults.updateCheckInterval),
            updateWifiOnly = privObj?.optBoolean("updateWifiOnly", defaults.updateWifiOnly) ?: defaults.updateWifiOnly,
            includePrereleaseUpdates = privObj?.optBoolean("includePrereleaseUpdates", defaults.includePrereleaseUpdates) ?: defaults.includePrereleaseUpdates,
            donationFirstUseTimestampMs = (privObj?.optLong("donationFirstUseTimestampMs", 0L) ?: 0L).coerceAtLeast(0L),
            donationLastAcceptedTimestampMs = (privObj?.optLong("donationLastAcceptedTimestampMs", 0L) ?: 0L).coerceAtLeast(0L)
        )

        val preview = BackupPreview(
            schemaVersion = snapshot.schemaVersion,
            appVersion = snapshot.appVersion,
            exportedAtMs = snapshot.exportedAtMs,
            sectionCount = sectionCount,
            excludedAppsCount = snapshot.excludedPackages.size,
            hasCustomEngines = !snapshot.searchEnginesJson.isNullOrBlank(),
            appLanguageCode = snapshot.appLanguageCode,
            themeMode = snapshot.themeConfig.themeMode
        )

        return ParseResult.Valid(snapshot, preview)
    }

    fun applyToPreferences(snapshot: BackupSnapshot, preferences: BubblePreferences): RestoreSummary {
        val prevLang = preferences.appLanguageCode
        val prevTheme = preferences.themeConfig

        preferences.appLanguageCode = snapshot.appLanguageCode
        preferences.lastActionMode = snapshot.lastActionMode
        preferences.autoQrScanEnabled = snapshot.autoQrScanEnabled
        preferences.autoLinkDetectEnabled = snapshot.autoLinkDetectEnabled
        preferences.autoEmailDetectEnabled = snapshot.autoEmailDetectEnabled
        preferences.autoPhoneDetectEnabled = snapshot.autoPhoneDetectEnabled
        preferences.autoUnitConvertEnabled = snapshot.autoUnitConvertEnabled
        preferences.autoCurrencyConvertEnabled = snapshot.autoCurrencyConvertEnabled
        preferences.targetCurrencyCode = snapshot.targetCurrencyCode
        preferences.autoCurrencyRateSyncEnabled = snapshot.autoCurrencyRateSyncEnabled

        preferences.sourceLanguageCode = snapshot.sourceLanguageCode
        preferences.targetLanguageCode = snapshot.targetLanguageCode
        preferences.autoDetectLanguage = snapshot.autoDetectLanguage
        preferences.autoTranslateSelection = snapshot.autoTranslateSelection
        preferences.translateEntireScreen = snapshot.translateEntireScreen
        preferences.translationOverlayStyle = snapshot.translationOverlayStyle
        preferences.translationQualityMode = snapshot.translationQualityMode
        preferences.translationContextProfile = snapshot.translationContextProfile
        preferences.preferredSourceLanguages = snapshot.preferredSourceLanguages
        preferences.fallbackLanguageCode = snapshot.fallbackLanguageCode
        preferences.activeTesseractLang = snapshot.activeTesseractLang
        preferences.activePaddlePack = snapshot.activePaddlePack
        preferences.ocrEngineMode = snapshot.ocrEngineMode
        preferences.translationEngineMode = snapshot.translationEngineMode
        preferences.confirmBeforeModelDownload = snapshot.confirmBeforeModelDownload

        if (snapshot.searchEnginesJson != null) {
            preferences.searchEnginesJson = snapshot.searchEnginesJson
        }
        preferences.defaultVisualEngineId = snapshot.defaultVisualEngineId
        preferences.defaultTextEngineId = snapshot.defaultTextEngineId
        preferences.lastUsedVisualEngineId = snapshot.lastUsedVisualEngineId
        preferences.rememberLastSearchEngine = snapshot.rememberLastSearchEngine
        preferences.searchImageQuality = snapshot.searchImageQuality
        preferences.searchImageFormat = snapshot.searchImageFormat
        preferences.searchMaxResolutionPx = snapshot.searchMaxResolutionPx
        preferences.searchCompressionQuality = snapshot.searchCompressionQuality
        preferences.confirmBeforeImageUpload = snapshot.confirmBeforeImageUpload
        preferences.preferredSearchBrowser = snapshot.preferredSearchBrowser
        preferences.autoSearchAfterSelection = snapshot.autoSearchAfterSelection
        preferences.visualSearchDelayMs = snapshot.visualSearchDelayMs
        preferences.webAdBlockerEnabled = snapshot.webAdBlockerEnabled

        preferences.selectionConfig = snapshot.selectionConfig
        preferences.actionPanelConfig = snapshot.actionPanelConfig
        preferences.themeConfig = snapshot.themeConfig

        preferences.safeModeEnabled = snapshot.safeModeEnabled
        preferences.excludedPackages = snapshot.excludedPackages
        preferences.autoUpdateCheckEnabled = snapshot.autoUpdateCheckEnabled
        preferences.checkUpdateOnLaunch = snapshot.checkUpdateOnLaunch
        preferences.updateCheckInterval = snapshot.updateCheckInterval
        preferences.updateWifiOnly = snapshot.updateWifiOnly
        preferences.includePrereleaseUpdates = snapshot.includePrereleaseUpdates
        if (snapshot.donationFirstUseTimestampMs > 0L) {
            preferences.donationFirstUseTimestampMs = snapshot.donationFirstUseTimestampMs
        }
        if (snapshot.donationLastAcceptedTimestampMs > 0L) {
            preferences.donationLastAcceptedTimestampMs = snapshot.donationLastAcceptedTimestampMs
        }

        return RestoreSummary(
            languageChanged = prevLang != snapshot.appLanguageCode,
            themeChanged = prevTheme != snapshot.themeConfig
        )
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String?, fallback: T): T {
        if (raw.isNullOrBlank()) return fallback
        return runCatching { enumValueOf<T>(raw.trim()) }.getOrDefault(fallback)
    }
}
