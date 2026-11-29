package com.bubble.screentools

import com.bubble.screentools.data.ChangelogBadgeManager
import com.bubble.screentools.data.SettingsBackupManager
import com.bubble.screentools.translation.TranslationManager
import com.bubble.screentools.util.BubbleLogger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit verification for Update-07 (Issues #12 & #13):
 * - BubbleLogger bounded ring buffer, error filter, and metadata sanitization
 * - ChangelogBadgeManager fresh-install silence, upgrade trigger, tap dismiss, and 7-day auto-expiry
 * - TranslationManager ML Kit download confirmation guard helper
 * - SettingsBackupManager round-trip for confirmBeforeModelDownload + donation reminder timestamps
 */
class Update07UxAndDiagnosticsTest {

    private class FakeBadgeStorage(
        override var lastSeenChangelogVersionCode: Int = 0,
        override var badgesActivatedAtMs: Long = 0L,
        override var dismissedBadges: Set<String> = emptySet(),
        override val hasExistingUsageHistory: Boolean = false
    ) : ChangelogBadgeManager.Storage

    @Test
    fun freshInstallNeverShowsWhatsNewOrBadges() {
        val now = 10_000_000L
        val storage = FakeBadgeStorage(lastSeenChangelogVersionCode = 0, hasExistingUsageHistory = false)
        val manager = ChangelogBadgeManager(storage, clockMs = { now })

        val eval = manager.evaluateOnAppStart(currentVersionCode = 14)
        assertFalse(eval.shouldShowWhatsNewDialog)
        assertFalse(eval.isUpgrade)
        assertEquals(14, storage.lastSeenChangelogVersionCode)
        assertFalse(manager.isBadgeVisible(ChangelogBadgeManager.BADGE_ADAPTIVE_OVERLAY))
        assertFalse(manager.hasAnyVisibleBadge(ChangelogBadgeManager.TAB_TRANSLATION_BADGES))
    }

    @Test
    fun upgradeFromPreUpdate07ShowsWhatsNewOnceAndActivatesBadges() {
        var now = 20_000_000L
        val storage = FakeBadgeStorage(lastSeenChangelogVersionCode = 0, hasExistingUsageHistory = true)
        val manager = ChangelogBadgeManager(storage, clockMs = { now })

        val firstEval = manager.evaluateOnAppStart(currentVersionCode = 14)
        assertTrue(firstEval.shouldShowWhatsNewDialog)
        assertTrue(firstEval.isUpgrade)
        assertEquals(14, storage.lastSeenChangelogVersionCode)
        assertTrue(manager.isBadgeVisible(ChangelogBadgeManager.BADGE_ADAPTIVE_OVERLAY))
        assertTrue(manager.isBadgeVisible(ChangelogBadgeManager.BADGE_MODEL_DOWNLOAD_GUARD))
        assertTrue(manager.hasAnyVisibleBadge(ChangelogBadgeManager.TAB_MORE_BADGES))

        // Second app launch on same versionCode -> NO popup again
        val secondEval = manager.evaluateOnAppStart(currentVersionCode = 14)
        assertFalse(secondEval.shouldShowWhatsNewDialog)

        // Manual tap dismissal clears only that badge
        manager.dismissBadge(ChangelogBadgeManager.BADGE_ADAPTIVE_OVERLAY)
        assertFalse(manager.isBadgeVisible(ChangelogBadgeManager.BADGE_ADAPTIVE_OVERLAY))
        assertTrue(manager.isBadgeVisible(ChangelogBadgeManager.BADGE_MODEL_DOWNLOAD_GUARD))

        // Auto-expiry after 7 days clears all remaining badges
        now += ChangelogBadgeManager.BADGE_AUTO_EXPIRE_MS
        assertFalse(manager.isBadgeVisible(ChangelogBadgeManager.BADGE_MODEL_DOWNLOAD_GUARD))
        assertFalse(manager.hasAnyVisibleBadge(ChangelogBadgeManager.TAB_MORE_BADGES))
    }

    @Test
    fun upgradeVersionCodeBumpReTriggersWhatsNewAndResetsBadges() {
        val now = 30_000_000L
        val storage = FakeBadgeStorage(
            lastSeenChangelogVersionCode = 13,
            badgesActivatedAtMs = 1_000L,
            dismissedBadges = setOf(ChangelogBadgeManager.BADGE_BACKUP_AND_LOGS),
            hasExistingUsageHistory = true
        )
        val manager = ChangelogBadgeManager(storage, clockMs = { now })

        val eval = manager.evaluateOnAppStart(currentVersionCode = 14)
        assertTrue(eval.shouldShowWhatsNewDialog)
        assertTrue(eval.isUpgrade)
        assertTrue(manager.isBadgeVisible(ChangelogBadgeManager.BADGE_BACKUP_AND_LOGS))
    }

    @Test
    fun loggerRingBufferEnforcesMaxLinesAndErrorsOnlyFilter() {
        val core = BubbleLogger.RingBufferCore(maxLines = 5)
        for (i in 1..8) {
            val level = if (i % 3 == 0) BubbleLogger.Level.ERROR else BubbleLogger.Level.INFO
            core.append(level, "TEST", "event=$i\nline2", timestampMs = i * 1000L)
        }
        assertEquals(5, core.size())
        val all = core.snapshot(errorsOnly = false)
        assertEquals(5, all.size)
        // Oldest kept must be event=4 (since 1..3 evicted)
        assertTrue(all.first().message.startsWith("event=4"))
        // Newlines sanitized out of metadata
        assertFalse(all.first().message.contains("\n"))

        val errors = core.snapshot(errorsOnly = true)
        assertEquals(1, errors.size) // Only event=6 in 4..8 is divisible by 3
        assertTrue(errors.first().message.startsWith("event=6"))

        core.clear()
        assertEquals(0, core.size())
    }

    @Test
    fun downloadGuardIdentifiesMissingMlKitModelsAndSkipsNeuralPairs() {
        val downloaded = setOf("en")

        // Pair EN -> ID with ID missing -> prompts for ID (~30 MB)
        val missingId = TranslationManager.findMissingMlKitModels(
            sourceLang = "en",
            targetLang = "id",
            downloadedModels = downloaded,
            useNeuralForPair = false
        )
        assertEquals(setOf("id"), missingId)
        assertEquals(30, TranslationManager.estimateDownloadSizeMb(missingId.size))

        // Pair JA -> ID with both missing -> prompts for JA & ID (~60 MB)
        val missingBoth = TranslationManager.findMissingMlKitModels(
            sourceLang = "ja",
            targetLang = "id",
            downloadedModels = downloaded,
            useNeuralForPair = false
        )
        assertEquals(setOf("ja", "id"), missingBoth)
        assertEquals(60, TranslationManager.estimateDownloadSizeMb(missingBoth.size))

        // When Neural NMT ONNX handles the pair -> zero ML Kit models needed!
        val neuralHandled = TranslationManager.findMissingMlKitModels(
            sourceLang = "ja",
            targetLang = "id",
            downloadedModels = emptySet(),
            useNeuralForPair = true
        )
        assertTrue(neuralHandled.isEmpty())
    }

    @Test
    fun settingsBackupRoundTripsDownloadGuardAndDonationTimestamps() {
        val original = SettingsBackupManager.BackupSnapshot(
            exportedAtMs = 1_700_000_000_000L,
            appVersion = "1.2.0-debug-u07",
            confirmBeforeModelDownload = false,
            donationFirstUseTimestampMs = 1_690_000_000_000L,
            donationLastAcceptedTimestampMs = 1_695_000_000_000L
        )
        val json = SettingsBackupManager.serialize(original)
        val parsed = SettingsBackupManager.parseAndValidate(json)
        assertTrue(parsed is SettingsBackupManager.ParseResult.Valid)
        val restored = (parsed as SettingsBackupManager.ParseResult.Valid).snapshot
        assertFalse(restored.confirmBeforeModelDownload)
        assertEquals(1_690_000_000_000L, restored.donationFirstUseTimestampMs)
        assertEquals(1_695_000_000_000L, restored.donationLastAcceptedTimestampMs)
    }
}
