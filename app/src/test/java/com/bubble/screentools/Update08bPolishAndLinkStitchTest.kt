package com.bubble.screentools

import com.bubble.screentools.data.ChangelogBadgeManager
import com.bubble.screentools.util.CurrencyRateManager
import com.bubble.screentools.util.ScreenLinkDetector
import com.bubble.screentools.util.ScreenLinkDetector.SpatialTextFragment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression & feature verification for Update-08b:
 * - Multi-line wrapped URL stitching (exact real screenshot cases)
 * - OCR whitespace repair around slashes/schemes ("t.me /BubbleAndroid")
 * - Cumulative version-aware NEW badge logic (v1.0 -> v1.2, v1.1 -> v1.2, patch silence)
 * - Currency stale/estimated rate detection (> 14 days / bundled baseline)
 */
class Update08bPolishAndLinkStitchTest {

    private class FakeBadgeStorage(
        override var lastSeenChangelogVersionCode: Int = 0,
        override var badgesActivatedAtMs: Long = 0L,
        override var dismissedBadges: Set<String> = emptySet(),
        override val hasExistingUsageHistory: Boolean = true
    ) : ChangelogBadgeManager.Storage

    @Test
    fun repairsOcrSpacesAroundSlashesWithoutTouchingNormalProse() {
        val repaired = ScreenLinkDetector.repairOcrUrlSpacing(
            "Gabung di t.me /BubbleAndroid atau https: //github.com/AprionoN-Officials/Bubble-Android sekarang."
        )
        assertTrue(repaired.contains("t.me/BubbleAndroid"))
        assertTrue(repaired.contains("https://github.com/AprionoN-Officials/Bubble-Android"))

        val links = ScreenLinkDetector.extractLinks(
            "Check t.me /BubbleAndroid and github.com/ AprionoN-Officials/Bubble-Android"
        )
        assertEquals(2, links.size)
        assertEquals("https://t.me/BubbleAndroid", links[0].normalizedUrl)
        assertEquals("https://github.com/AprionoN-Officials/Bubble-Android", links[1].normalizedUrl)
    }

    @Test
    fun stitchesWrappedGithubUrlAtHyphenAndMidWordWithoutPrefixDuplicates() {
        // Exact Case 1 & 2 from real on-device screenshots!
        val fragments = listOf(
            SpatialTextFragment("Unduh rilis terbaru di https://github.com/AprionoN-", 40f, 100f, 900f, 140f),
            SpatialTextFragment("Officials/Bubble-Android/releases atau bergabung", 40f, 148f, 900f, 188f),
            SpatialTextFragment("di t.me", 40f, 220f, 200f, 260f),
            SpatialTextFragment("/BubbleAndroid untuk laporan bug.", 205f, 220f, 700f, 260f),
            SpatialTextFragment("https://github.com/AprionoN-Official", 40f, 340f, 880f, 380f),
            SpatialTextFragment("s/Bubble-Android", 40f, 386f, 420f, 426f),
            SpatialTextFragment("https://developer.android.com/jetpack", 40f, 450f, 780f, 490f)
        )

        val links = ScreenLinkDetector.extractLinksFromSpatialFragments(fragments)
        val urls = links.map { it.normalizedUrl }

        assertTrue("Full releases URL must be stitched, got $urls", "https://github.com/AprionoN-Officials/Bubble-Android/releases" in urls)
        assertTrue("Full repo URL (mid-word wrap) must be stitched, got $urls", "https://github.com/AprionoN-Officials/Bubble-Android" in urls)
        assertTrue("Split t.me + /BubbleAndroid must be stitched, got $urls", "https://t.me/BubbleAndroid" in urls)
        assertTrue("Separate developer.android.com link must stay separate, got $urls", "https://developer.android.com/jetpack" in urls)
        assertFalse("Truncated prefix AprionoN- must be dropped", "https://github.com/AprionoN-" in urls)
        assertFalse("Truncated prefix AprionoN-Official must be dropped", "https://github.com/AprionoN-Official" in urls)
    }

    @Test
    fun cumulativeJumpV10ToV12IncludesV11AndV12WhileV11ToV12ClearsV11() {
        val now = 50_000_000L

        // Scenario A: Jump v1.0 (code 1) -> v1.2 (code 16) shows BOTH v1.1 & v1.2 highlights
        val jumpStorage = FakeBadgeStorage(lastSeenChangelogVersionCode = ChangelogBadgeManager.VERSION_CODE_V10)
        val jumpManager = ChangelogBadgeManager(jumpStorage, clockMs = { now })
        val jumpEval = jumpManager.evaluateOnAppStart(currentVersionCode = ChangelogBadgeManager.VERSION_CODE_V12_POLISH)
        assertTrue(jumpEval.shouldShowWhatsNewDialog)
        assertTrue("v1.1" in jumpEval.includedReleaseLabels)
        assertTrue("v1.2" in jumpEval.includedReleaseLabels)
        assertTrue(jumpManager.isBadgeVisible(ChangelogBadgeManager.BADGE_V11_ACTION_PANEL))
        assertTrue(jumpManager.isBadgeVisible(ChangelogBadgeManager.BADGE_DETECTION_TAB))

        // Scenario B: Step v1.1 (code 5) -> v1.2 (code 16) clears old v1.1 badges and shows ONLY v1.2
        val stepStorage = FakeBadgeStorage(lastSeenChangelogVersionCode = ChangelogBadgeManager.LEGACY_PRE_V12_VERSION_CODE)
        val stepManager = ChangelogBadgeManager(stepStorage, clockMs = { now })
        val stepEval = stepManager.evaluateOnAppStart(currentVersionCode = ChangelogBadgeManager.VERSION_CODE_V12_POLISH)
        assertTrue(stepEval.shouldShowWhatsNewDialog)
        assertFalse("v1.1" in stepEval.includedReleaseLabels)
        assertTrue("v1.2" in stepEval.includedReleaseLabels)
        assertFalse(stepManager.isBadgeVisible(ChangelogBadgeManager.BADGE_V11_ACTION_PANEL))
        assertTrue(stepManager.isBadgeVisible(ChangelogBadgeManager.BADGE_DETECTION_TAB))

        // Scenario C: Patch bugfix 16 -> 17 (no new feature specs) STILL shows 1x What's New dialog,
        // without re-triggering NEW tab pills!
        val patchEval = stepManager.evaluateOnAppStart(currentVersionCode = 17)
        assertTrue(patchEval.shouldShowWhatsNewDialog)
        assertTrue(patchEval.newlyActivatedBadgeKeys.isEmpty())

        // Re-launching on the same version (17 -> 17) must NOT show What's New again
        val sameVersionEval = stepManager.evaluateOnAppStart(currentVersionCode = 17)
        assertFalse(sameVersionEval.shouldShowWhatsNewDialog)
    }

    @Test
    fun staleCurrencyRateDetectionFlagsBundledAndOldDates() {
        val nowMs = 1_796_000_000_000L // ~2026-11-30
        assertTrue(CurrencyRateManager.isRateStaleOrEstimated("2026-11-29", isBundledBaseline = true, nowMs = nowMs))
        assertTrue(CurrencyRateManager.isRateStaleOrEstimated("2026-10-01", isBundledBaseline = false, nowMs = nowMs))
        assertFalse(CurrencyRateManager.isRateStaleOrEstimated("2026-11-29", isBundledBaseline = false, nowMs = nowMs))
    }
}
