package com.bubble.screentools

import com.bubble.screentools.data.SettingsBackupManager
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round-trip & validation unit tests for Issue #6 (Local Settings Backup JSON).
 */
class SettingsBackupManagerTest {

    @Test
    fun roundTripSerializeAndParsePreservesAllCustomizations() {
        val original = SettingsBackupManager.BackupSnapshot(
            schemaVersion = SettingsBackupManager.CURRENT_SCHEMA_VERSION,
            appVersion = "1.2.0-debug",
            exportedAtMs = 1795860000000L,
            appLanguageCode = "ar",
            lastActionMode = ActionMode.VISUAL_SEARCH,
            autoQrScanEnabled = false,
            autoLinkDetectEnabled = true,
            sourceLanguageCode = "ja",
            targetLanguageCode = "id",
            autoDetectLanguage = false,
            autoTranslateSelection = true,
            translateEntireScreen = true,
            translationOverlayStyle = TranslationOverlayStyle.SEMI_TRANSPARENT_BOX,
            translationQualityMode = TranslationQualityMode.ACCURATE,
            translationContextProfile = TranslationContextProfile.MANGA_GAME,
            preferredSourceLanguages = listOf("ja", "ko", "en"),
            fallbackLanguageCode = "ja",
            useTesseractOcr = true,
            activeTesseractLang = "jpn",
            defaultVisualEngineId = "visual_yandex",
            defaultTextEngineId = "text_duckduckgo",
            lastUsedVisualEngineId = "visual_saucenao",
            rememberLastSearchEngine = false,
            searchEnginesJson = """[{"id":"custom_1","name":"MyEngine"}]""",
            searchImageQuality = SearchImageQuality.ORIGINAL,
            searchImageFormat = SearchImageFormat.WEBP,
            searchMaxResolutionPx = 2160,
            searchCompressionQuality = 92,
            confirmBeforeImageUpload = true,
            preferredSearchBrowser = "org.mozilla.firefox",
            autoSearchAfterSelection = false,
            visualSearchDelayMs = 5000L,
            webAdBlockerEnabled = false,
            selectionConfig = SelectionConfig(
                shape = SelectionShape.ELLIPSE,
                colorMode = SelectionColorMode.CUSTOM,
                borderColor = 0xFFE91E63.toInt(),
                borderThicknessDp = 5.0f,
                cornerRadiusDp = 24f,
                curvatureLevel = 0.8f,
                fillOpacity = 0.25f,
                outerDimOpacity = 0.55f,
                borderStyle = SelectionBorderStyle.DASHED,
                showResizeHandles = false,
                handleSizeDp = 10f,
                handleColor = 0xFFFFFFFF.toInt(),
                handleUseAccentStroke = false,
                smoothFreeformPath = false,
                edgeSmoothing = true,
                animationEnabled = false,
                minSelectionSizeDp = 64f
            ),
            actionPanelConfig = ActionPanelConfig(
                enabledButtons = listOf(
                    ActionPanelButtonType.TRANSLATE,
                    ActionPanelButtonType.SEARCH_IMAGE,
                    ActionPanelButtonType.SELECT_TEXT,
                    ActionPanelButtonType.FULL_SCREEN
                ),
                layoutMode = ActionPanelLayoutMode.TWO_ROWS,
                showLabels = false,
                position = ActionPanelPosition.TOP,
                buttonSize = ActionPanelButtonSize.LARGE,
                panelWidthPercent = 85,
                overallScale = 1.15f,
                panelOpacity = 0.88f,
                showSearchEngineSelector = false
            ),
            themeConfig = ThemeConfig(
                themeMode = ThemeMode.AMOLED_BLACK,
                useDynamicColor = false,
                preset = ThemePreset.LAVENDER,
                customSeedColor = 0xFF7C3AED.toInt(),
                applyToMainUi = true,
                applyToOverlay = false,
                applyToSelection = true
            ),
            safeModeEnabled = true,
            excludedPackages = setOf("com.bca", "id.dana", "com.custom.bank"),
            autoUpdateCheckEnabled = false,
            checkUpdateOnLaunch = false,
            updateCheckInterval = UpdateCheckInterval.DAYS_7,
            updateWifiOnly = true,
            includePrereleaseUpdates = true
        )

        val json = SettingsBackupManager.serialize(original)
        assertFalse("Backup must never include sensitive screen bitmaps", json.contains("screenshot"))

        val parsed = SettingsBackupManager.parseAndValidate(json)
        assertTrue("Valid backup JSON must parse cleanly", parsed is SettingsBackupManager.ParseResult.Valid)
        val valid = parsed as SettingsBackupManager.ParseResult.Valid
        assertEquals(7, valid.preview.sectionCount)
        assertEquals(3, valid.preview.excludedAppsCount)
        assertTrue(valid.preview.hasCustomEngines)
        assertEquals(original.appLanguageCode, valid.snapshot.appLanguageCode)
        assertEquals(original.lastActionMode, valid.snapshot.lastActionMode)
        assertEquals(original.translationContextProfile, valid.snapshot.translationContextProfile)
        assertEquals(original.preferredSearchBrowser, valid.snapshot.preferredSearchBrowser)
        assertEquals(original.visualSearchDelayMs, valid.snapshot.visualSearchDelayMs)
        assertEquals(original.selectionConfig.shape, valid.snapshot.selectionConfig.shape)
        assertEquals(original.selectionConfig.borderStyle, valid.snapshot.selectionConfig.borderStyle)
        assertEquals(original.actionPanelConfig.enabledButtons, valid.snapshot.actionPanelConfig.enabledButtons)
        assertEquals(original.themeConfig, valid.snapshot.themeConfig)
        assertEquals(original.excludedPackages, valid.snapshot.excludedPackages)
        assertEquals(original.updateCheckInterval, valid.snapshot.updateCheckInterval)
    }

    @Test
    fun rejectsMalformedOrUnsupportedBackupFilesSafely() {
        assertTrue(SettingsBackupManager.parseAndValidate("") is SettingsBackupManager.ParseResult.Invalid)
        assertTrue(SettingsBackupManager.parseAndValidate("{not-json") is SettingsBackupManager.ParseResult.Invalid)
        assertTrue(
            SettingsBackupManager.parseAndValidate("""{"app":"OtherApp","schemaVersion":1}""")
                is SettingsBackupManager.ParseResult.Invalid
        )
        assertTrue(
            SettingsBackupManager.parseAndValidate("""{"app":"Bubble-Android","schemaVersion":99,"general":{}}""")
                is SettingsBackupManager.ParseResult.Invalid
        )
    }

    @Test
    fun clampsOutOfRangeValuesAndFallsBackOnUnknownEnums() {
        val partialJson = """
        {
          "app": "Bubble-Android",
          "schemaVersion": 1,
          "appVersion": "1.1.1",
          "general": { "lastActionMode": "NON_EXISTENT_MODE" },
          "search": { "searchMaxResolutionPx": 99999, "visualSearchDelayMs": -500, "searchEnginesJson": "BROKEN_JSON" },
          "privacyAndUpdates": { "excludedPackages": ["com.valid.app", "invalid_no_dot", ""] }
        }
        """.trimIndent()
        val parsed = SettingsBackupManager.parseAndValidate(partialJson)
        assertTrue(parsed is SettingsBackupManager.ParseResult.Valid)
        val snap = (parsed as SettingsBackupManager.ParseResult.Valid).snapshot
        assertEquals(ActionMode.TRANSLATE, snap.lastActionMode)
        assertEquals(3000, snap.searchMaxResolutionPx)
        assertEquals(0L, snap.visualSearchDelayMs)
        assertEquals(null, snap.searchEnginesJson)
        assertEquals(setOf("com.valid.app"), snap.excludedPackages)
        assertEquals(BrowserIntegrationHelper.MODE_AUTO_PRIVACY, snap.preferredSearchBrowser)
    }
}
