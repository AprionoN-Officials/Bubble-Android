package com.bubble.screentools

import com.bubble.screentools.data.ChangelogBadgeManager
import com.bubble.screentools.ocr.TextBlockRegionFilter
import com.bubble.screentools.translation.ScriptLanguageResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for Bubble v1.2.3 hotfix (Issue #28):
 * 1. AUTO mode must NOT hallucinate random Latin/non-Latin languages on short UI words when ocrLangHint == null.
 * 2. Drawing or adjusting a custom selection box must strictly scope translation to that region.
 * 3. Upgrading v1.2.1 -> v1.2.2 -> v1.2.3 always shows the 1x post-update What's New dialog without badge spam.
 */
class V123HotfixRegressionTest {

    @Test
    fun autoModeDoesNotHallucinateEsperantoRomanianOrCjkOnShortLatinUiTextWithNullHint() {
        // Exact v1.2.2 bug: ML Kit OCR sets ocrLangHint = null, and Language-ID guesses eo/ro/sw with low confidence
        val eoResolved = ScriptLanguageResolver.resolveSourceLanguagePure(
            text = "Menu",
            sourceLangPref = "auto",
            targetLangPref = "id",
            autoDetect = true,
            mlKitCode = "eo",
            mlKitConfidence = 0.34f,
            ocrLangHint = null,
            preferredSources = listOf("en", "ja", "ko", "zh"),
            fallbackSourceLang = "en"
        )
        assertEquals("en", eoResolved)

        val roResolved = ScriptLanguageResolver.resolveSourceLanguagePure(
            text = "Save now",
            sourceLangPref = "auto",
            targetLangPref = "id",
            autoDetect = true,
            mlKitCode = "ro",
            mlKitConfidence = 0.72f,
            ocrLangHint = null,
            preferredSources = listOf("en", "ja"),
            fallbackSourceLang = "en"
        )
        assertEquals("en", roResolved)

        // Short Latin word misclassified as Japanese/Arabic without any non-Latin Unicode characters
        val fakeJaResolved = ScriptLanguageResolver.resolveSourceLanguagePure(
            text = "Kawai",
            sourceLangPref = "auto",
            targetLangPref = "id",
            autoDetect = true,
            mlKitCode = "ja",
            mlKitConfidence = 0.81f,
            ocrLangHint = null,
            preferredSources = listOf("en", "ja"),
            fallbackSourceLang = "en"
        )
        assertEquals("en", fakeJaResolved)
    }

    @Test
    fun autoModeStillDetectsGenuineMultiWordUnexpectedForeignLanguages() {
        val frenchSentence = ScriptLanguageResolver.resolveSourceLanguagePure(
            text = "Bonjour tout le monde, comment allez-vous aujourd'hui?",
            sourceLangPref = "auto",
            targetLangPref = "id",
            autoDetect = true,
            mlKitCode = "fr",
            mlKitConfidence = 0.97f,
            ocrLangHint = null,
            preferredSources = listOf("en", "ja"),
            fallbackSourceLang = "en"
        )
        assertEquals("fr", frenchSentence)

        val longGermanWord = ScriptLanguageResolver.resolveSourceLanguagePure(
            text = "Einstellungen",
            sourceLangPref = "auto",
            targetLangPref = "id",
            autoDetect = true,
            mlKitCode = "de",
            mlKitConfidence = 0.96f,
            ocrLangHint = null,
            preferredSources = listOf("en"),
            fallbackSourceLang = "en"
        )
        assertEquals("de", longGermanWord)
    }

    @Test
    fun customSelectionStrictlyOverridesTranslateEntireScreenPreference() {
        assertTrue(TextBlockRegionFilter.shouldTranslateEntireScreen(prefTranslateEntireScreen = true, userModifiedSelectionInSession = false))
        assertFalse(TextBlockRegionFilter.shouldTranslateEntireScreen(prefTranslateEntireScreen = true, userModifiedSelectionInSession = true))
        assertFalse(TextBlockRegionFilter.shouldTranslateEntireScreen(prefTranslateEntireScreen = false, userModifiedSelectionInSession = false))
        assertFalse(TextBlockRegionFilter.shouldTranslateEntireScreen(prefTranslateEntireScreen = false, userModifiedSelectionInSession = true))
    }

    @Test
    fun upgradeFromV121AndV122ToV123AlwaysShowsWhatsNewDialogOnce() {
        val now = 100_000_000L

        // Path A: v1.2.1 (19) -> v1.2.3 (21) shows What's New AND activates v1.2.2 badges
        val storageFrom121 = object : ChangelogBadgeManager.Storage {
            override var lastSeenChangelogVersionCode: Int = ChangelogBadgeManager.VERSION_CODE_V121
            override var badgesActivatedAtMs: Long = 0L
            override var dismissedBadges: Set<String> = emptySet()
            override val hasExistingUsageHistory: Boolean = true
        }
        val mgr121 = ChangelogBadgeManager(storageFrom121, clockMs = { now })
        val eval121 = mgr121.evaluateOnAppStart(ChangelogBadgeManager.VERSION_CODE_V123)
        assertTrue(eval121.shouldShowWhatsNewDialog)
        assertTrue(eval121.isUpgrade)
        assertTrue(ChangelogBadgeManager.BADGE_BYOR_ONLINE in eval121.newlyActivatedBadgeKeys)
        assertFalse(mgr121.evaluateOnAppStart(ChangelogBadgeManager.VERSION_CODE_V123).shouldShowWhatsNewDialog)

        // Path B: v1.2.2 (20) -> v1.2.3 (21) hotfix STILL shows What's New once, with zero NEW badge spam
        val storageFrom122 = object : ChangelogBadgeManager.Storage {
            override var lastSeenChangelogVersionCode: Int = ChangelogBadgeManager.VERSION_CODE_V122
            override var badgesActivatedAtMs: Long = 0L
            override var dismissedBadges: Set<String> = emptySet()
            override val hasExistingUsageHistory: Boolean = true
        }
        val mgr122 = ChangelogBadgeManager(storageFrom122, clockMs = { now })
        val eval122 = mgr122.evaluateOnAppStart(ChangelogBadgeManager.VERSION_CODE_V123)
        assertTrue(eval122.shouldShowWhatsNewDialog)
        assertTrue(eval122.isUpgrade)
        assertTrue(eval122.newlyActivatedBadgeKeys.isEmpty())
        assertFalse(mgr122.evaluateOnAppStart(ChangelogBadgeManager.VERSION_CODE_V123).shouldShowWhatsNewDialog)
    }
}
