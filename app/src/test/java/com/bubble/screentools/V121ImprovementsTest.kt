package com.bubble.screentools

import com.bubble.screentools.data.ChangelogBadgeManager
import com.bubble.screentools.donation.DonationReminderManager
import com.bubble.screentools.model.ActionMode
import com.bubble.screentools.model.ActionPanelButtonType
import com.bubble.screentools.model.ActionPanelConfig
import com.bubble.screentools.ocr.PaddleOcrPostProcessor
import com.bubble.screentools.ocr.PaddleOnnxOcrManager
import com.bubble.screentools.translation.ScriptLanguageResolver
import com.bubble.screentools.ui.overlay.OverlayLanguageBarHelper
import com.bubble.screentools.util.ScreenLinkDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests covering Bubble v1.2.1 improvements:
 * - Standalone Smart Detection action button & mode
 * - Paired PaddleOCR ONNX + .txt dictionary vocab compatibility validation
 * - Imported Model Manager JSON registry round-trip serialization & fault tolerance
 */
class V121ImprovementsTest {

    @Test
    fun smartDetectButtonAndModeAreRegisteredWithoutChangingDefaultPanel() {
        assertEquals(ActionPanelButtonType.SMART_DETECT, ActionPanelButtonType.fromId("smart_detect"))
        assertFalse(ActionPanelButtonType.SMART_DETECT.isDefaultEnabled)
        assertTrue(ActionMode.entries.contains(ActionMode.SMART_DETECT))

        val defaultConfig = ActionPanelConfig()
        assertFalse(defaultConfig.enabledButtons.contains(ActionPanelButtonType.SMART_DETECT))

        val customConfig = ActionPanelConfig(
            enabledButtons = listOf(
                ActionPanelButtonType.TRANSLATE,
                ActionPanelButtonType.SMART_DETECT,
                ActionPanelButtonType.SEARCH_IMAGE
            )
        ).sanitized()
        assertEquals(
            listOf(
                ActionPanelButtonType.TRANSLATE,
                ActionPanelButtonType.SMART_DETECT,
                ActionPanelButtonType.SEARCH_IMAGE
            ),
            customConfig.enabledButtons
        )
    }

    @Test
    fun paddleVocabCompatibilityAcceptsPairedBlankAndSpaceHeadsAndRejectsMismatches() {
        // PP-OCRv5 fine-tuned Latin dict (836 chars + blank + space = 838 vocab)
        assertTrue(PaddleOnnxOcrManager.isVocabCompatibleWithDict(838, 836))
        // PP-OCRv4 / CTC without extra space token (dict + blank = dict + 1)
        assertTrue(PaddleOnnxOcrManager.isVocabCompatibleWithDict(837, 836))
        // Dynamic output dimension (-1) allowed when dict is valid
        assertTrue(PaddleOnnxOcrManager.isVocabCompatibleWithDict(-1, 836))

        // Mismatched pairs MUST be rejected
        assertFalse(PaddleOnnxOcrManager.isVocabCompatibleWithDict(6625, 836))
        assertFalse(PaddleOnnxOcrManager.isVocabCompatibleWithDict(836, 836))
        assertFalse(PaddleOnnxOcrManager.isVocabCompatibleWithDict(839, 836))
        assertFalse(PaddleOnnxOcrManager.isVocabCompatibleWithDict(97, 5))
    }

    @Test
    fun importedModelsJsonRoundTripPreservesPairedRecognitionAndDetectionEntries() {
        val sample = listOf(
            PaddleOnnxOcrManager.ImportedPaddleModel(
                id = "imp_rec_1796000000000",
                name = "Bubble Latin v5 Fine-Tuned",
                kind = PaddleOnnxOcrManager.ImportedModelKind.RECOGNITION,
                onnxFileName = "bubble_latin_v5_finetuned.onnx",
                dictFileName = "bubble_latin_v5_dict.txt",
                dictCharCount = 836,
                onnxVocabSize = 838,
                sizeBytes = 8_045_120L,
                importedAtMs = 1796000000000L,
                sourceTag = "local"
            ),
            PaddleOnnxOcrManager.ImportedPaddleModel(
                id = "imp_det_1796000001000",
                name = "Custom DBNet v5 Det",
                kind = PaddleOnnxOcrManager.ImportedModelKind.DETECTION,
                onnxFileName = "ch_PP-OCRv5_det.onnx",
                dictFileName = null,
                dictCharCount = 0,
                onnxVocabSize = -1,
                sizeBytes = 4_912_000L,
                importedAtMs = 1796000001000L,
                sourceTag = "local"
            )
        )

        val serialized = PaddleOnnxOcrManager.serializeImportedModelsJson(sample)
        val restored = PaddleOnnxOcrManager.parseImportedModelsJson(serialized)

        assertEquals(2, restored.size)
        val rec = restored[0]
        assertEquals("imp_rec_1796000000000", rec.id)
        assertEquals("Bubble Latin v5 Fine-Tuned", rec.name)
        assertEquals(PaddleOnnxOcrManager.ImportedModelKind.RECOGNITION, rec.kind)
        assertEquals("bubble_latin_v5_finetuned.onnx", rec.onnxFileName)
        assertEquals("bubble_latin_v5_dict.txt", rec.dictFileName)
        assertEquals(836, rec.dictCharCount)
        assertEquals(838, rec.onnxVocabSize)
        assertEquals(8_045_120L, rec.sizeBytes)

        val det = restored[1]
        assertEquals("imp_det_1796000001000", det.id)
        assertEquals(PaddleOnnxOcrManager.ImportedModelKind.DETECTION, det.kind)
        assertNull(det.dictFileName)
    }

    @Test
    fun importedModelsJsonHandlesBlankAndCorruptInputSafely() {
        assertTrue(PaddleOnnxOcrManager.parseImportedModelsJson("").isEmpty())
        assertTrue(PaddleOnnxOcrManager.parseImportedModelsJson("not-json").isEmpty())
        assertTrue(PaddleOnnxOcrManager.parseImportedModelsJson("{}").isEmpty())
    }

    @Test
    fun nonLatinScriptDetectionTriggersMlKitAutoFallbackForLatinPaddlePacks() {
        assertTrue(PaddleOnnxOcrManager.isNonLatinSourceLanguage("ja"))
        assertTrue(PaddleOnnxOcrManager.isNonLatinSourceLanguage("zh"))
        assertTrue(PaddleOnnxOcrManager.isNonLatinSourceLanguage("ko"))
        assertTrue(PaddleOnnxOcrManager.isNonLatinSourceLanguage("ar"))
        assertFalse(PaddleOnnxOcrManager.isNonLatinSourceLanguage("auto"))
        assertFalse(PaddleOnnxOcrManager.isNonLatinSourceLanguage("en"))
        assertFalse(PaddleOnnxOcrManager.isNonLatinSourceLanguage("id"))

        assertTrue(PaddleOnnxOcrManager.isLatinOnlyPack("latin"))
        assertTrue(PaddleOnnxOcrManager.isLatinOnlyPack("en"))
        assertTrue(PaddleOnnxOcrManager.isLatinOnlyPack("imp_rec_123", dictCharCount = 836, displayName = "Bubble Latin v5"))
        assertFalse(PaddleOnnxOcrManager.isLatinOnlyPack("ch"))
        assertFalse(PaddleOnnxOcrManager.isLatinOnlyPack("ko"))
        assertFalse(PaddleOnnxOcrManager.isLatinOnlyPack("ar"))
        assertFalse(PaddleOnnxOcrManager.isLatinOnlyPack("imp_rec_999", dictCharCount = 6623, displayName = "PP-OCRv4 CJK"))
    }

    @Test
    fun ctcDecoderHandlesBothSoftmaxProbabilitiesAndRawLogits() {
        val dict = listOf("H", "i", "!")
        // Raw logits (negative & > 1.0) should still produce high softmax probability and decode "Hi!"
        val rawLogits = arrayOf(
            floatArrayOf(-4.0f, 6.0f, -3.0f, -3.0f, -4.0f), // index 1 -> "H"
            floatArrayOf(-4.0f, -3.0f, 5.5f, -3.0f, -4.0f), // index 2 -> "i"
            floatArrayOf(-4.0f, -3.0f, -3.0f, 5.0f, -4.0f)  // index 3 -> "!"
        )
        val decoded = PaddleOcrPostProcessor.decodeCtc(rawLogits, dict)
        assertEquals("Hi!", decoded.text)
        assertTrue(decoded.confidence > 0.9f)
    }

    @Test
    fun urlNormalizationCollapsesCaseAndTrailingSlashForQrLinkDeduplication() {
        val fullNorm = OverlayLanguageBarHelper.normalizeComparableUrl("HTTPS://github.com/AprionoN-Officials/Bubble-Android/")
        val wrappedNorm = OverlayLanguageBarHelper.normalizeComparableUrl("https://github.com/AprionoN-Officials/Bubbl")
        val distinctNorm = OverlayLanguageBarHelper.normalizeComparableUrl("https://github.com/AprionoN-Officials/OtherRepo")
        assertTrue(OverlayLanguageBarHelper.isDuplicateOrTruncatedUrl(wrappedNorm, fullNorm))
        assertTrue(OverlayLanguageBarHelper.isDuplicateOrTruncatedUrl(fullNorm, wrappedNorm))
        assertFalse(OverlayLanguageBarHelper.isDuplicateOrTruncatedUrl(distinctNorm, fullNorm))
    }

    @Test
    fun donationGateCoversAllSixRequestedTabsAndKeepsGeneralAndMoreFree() {
        val gatedTabs = listOf(
            DonationReminderManager.GateDestination.TRANSLATION_SETTINGS_MAIN,
            DonationReminderManager.GateDestination.SEARCH_SETTINGS_MAIN,
            DonationReminderManager.GateDestination.DETECTION_SETTINGS,
            DonationReminderManager.GateDestination.SELECTION_CUSTOMIZATION,
            DonationReminderManager.GateDestination.ACTION_PANEL_CUSTOMIZATION,
            DonationReminderManager.GateDestination.APPEARANCE_THEME_CUSTOMIZATION
        )
        for (dest in gatedTabs) {
            assertTrue("Expected $dest to be gated", dest.isPersonalizationEligible)
        }
        assertFalse(DonationReminderManager.GateDestination.GENERAL_DASHBOARD.isPersonalizationEligible)
        assertFalse(DonationReminderManager.GateDestination.SAFE_MODE_AND_PRIVACY.isPersonalizationEligible)
        assertFalse(DonationReminderManager.GateDestination.OVERLAY_CORE_FEATURES.isPersonalizationEligible)
    }

    @Test
    fun importedModelManagerNewBadgeActivatesOnV121UpgradeAndAutoDismisses() {
        var now = 1_000_000L
        val storage = object : ChangelogBadgeManager.Storage {
            override var lastSeenChangelogVersionCode: Int = 18
            override var badgesActivatedAtMs: Long = 0L
            override var dismissedBadges: Set<String> = emptySet()
            override val hasExistingUsageHistory: Boolean = true
        }
        val manager = ChangelogBadgeManager(storage, clockMs = { now })
        val eval = manager.evaluateOnAppStart(currentVersionCode = ChangelogBadgeManager.VERSION_CODE_V121)
        assertTrue(eval.isUpgrade)
        assertTrue(manager.isBadgeVisible(ChangelogBadgeManager.BADGE_IMPORTED_MODEL_MANAGER))

        manager.dismissBadge(ChangelogBadgeManager.BADGE_IMPORTED_MODEL_MANAGER)
        assertFalse(manager.isBadgeVisible(ChangelogBadgeManager.BADGE_IMPORTED_MODEL_MANAGER))
    }

    @Test
    fun mixedEnglishHeaderWithJapaneseOrKoreanBodyResolvesNonLatinScript() {
        assertEquals(
            "ja",
            ScriptLanguageResolver.detectByUnicodeScript("Bubble Test Lab v1.2 • こんにちは世界テスト")
        )
        assertEquals(
            "ko",
            ScriptLanguageResolver.detectByUnicodeScript("Bubble Test Lab v1.2 • 안녕하세요 반갑습니다")
        )
    }

    @Test
    fun wrappedHyphenatedGithubUrlStitchesIntoSingleCompleteLink() {
        val links = ScreenLinkDetector.extractLinksFromSpatialFragments(
            listOf(
                ScreenLinkDetector.SpatialTextFragment(
                    text = "https://github.com/AprionoN-Officials/Bubbl",
                    left = 40f, top = 500f, right = 900f, bottom = 532f
                ),
                ScreenLinkDetector.SpatialTextFragment(
                    text = "e-Android",
                    left = 400f, top = 540f, right = 560f, bottom = 572f
                )
            )
        )
        assertEquals(1, links.size)
        assertEquals("https://github.com/AprionoN-Officials/Bubble-Android", links.first().normalizedUrl)
    }
}
