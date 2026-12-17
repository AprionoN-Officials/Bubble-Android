package com.bubble.screentools.data

/**
 * Post-Update Changelog & Cumulative Version-Aware "NEW" Tab/Feature Badge Manager (Update-08b / Issue #12).
 *
 * Behavior:
 * - Fresh install (no prior usage or version): silently seeds current versionCode so the
 *   "What's New" dialog and "NEW" badges never interrupt a brand-new user.
 * - Cumulative version jumps (e.g., v1.0 -> v1.2, skipping v1.1): activates ALL feature badges
 *   introduced AFTER the user's previous version (`introducedInVersionCode > previousCode`)
 *   so users jumping across versions still see every major feature they missed!
 * - Step-by-step upgrades (e.g., v1.1 -> v1.2): old v1.1 badges automatically disappear and
 *   are replaced ONLY by newly introduced v1.2 badges.
 * - Patch/bugfix updates with no new FeatureBadgeSpec entries (e.g., v1.2.0 -> v1.2.1):
 *   does NOT spam "NEW" pills again.
 * - Badges auto-clear when interacted with, after viewing the tab (~6s), or after 7 days.
 */
class ChangelogBadgeManager(
    private val storage: Storage,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {

    interface Storage {
        var lastSeenChangelogVersionCode: Int
        var badgesActivatedAtMs: Long
        var dismissedBadges: Set<String>
        val hasExistingUsageHistory: Boolean
    }

    data class FeatureBadgeSpec(
        val key: String,
        val introducedInVersionCode: Int,
        val releaseLabel: String
    )

    data class StartupEvaluation(
        val shouldShowWhatsNewDialog: Boolean,
        val isUpgrade: Boolean,
        val previousVersionCode: Int,
        val newlyActivatedBadgeKeys: Set<String> = emptySet(),
        val includedReleaseLabels: List<String> = emptyList()
    )

    fun evaluateOnAppStart(currentVersionCode: Int): StartupEvaluation {
        val lastSeen = storage.lastSeenChangelogVersionCode
        if (lastSeen <= 0) {
            return if (storage.hasExistingUsageHistory) {
                // Upgrading from an earlier v1.0 / v1.1 / pre-Update-07 build that had no changelog version stored
                val assumedOldCode = LEGACY_PRE_V12_VERSION_CODE
                val newSpecs = findSpecsBetween(assumedOldCode, currentVersionCode)
                activateBadgesForSpecs(newSpecs)
                storage.lastSeenChangelogVersionCode = currentVersionCode
                StartupEvaluation(
                    shouldShowWhatsNewDialog = true,
                    isUpgrade = true,
                    previousVersionCode = assumedOldCode,
                    newlyActivatedBadgeKeys = newSpecs.map { it.key }.toSet(),
                    includedReleaseLabels = newSpecs.map { it.releaseLabel }.distinct()
                )
            } else {
                // True fresh install: seed silently, no popup or badge spam
                storage.lastSeenChangelogVersionCode = currentVersionCode
                StartupEvaluation(
                    shouldShowWhatsNewDialog = false,
                    isUpgrade = false,
                    previousVersionCode = 0
                )
            }
        }

        if (currentVersionCode > lastSeen) {
            val newSpecs = findSpecsBetween(lastSeen, currentVersionCode)
            storage.lastSeenChangelogVersionCode = currentVersionCode
            return if (newSpecs.isNotEmpty()) {
                activateBadgesForSpecs(newSpecs)
                StartupEvaluation(
                    shouldShowWhatsNewDialog = true,
                    isUpgrade = true,
                    previousVersionCode = lastSeen,
                    newlyActivatedBadgeKeys = newSpecs.map { it.key }.toSet(),
                    includedReleaseLabels = newSpecs.map { it.releaseLabel }.distinct()
                )
            } else {
                // Patch / hotfix upgrade with zero new FeatureBadgeSpec entries:
                // still show the 1x What's New dialog so users see what was fixed, without spamming NEW tab pills!
                StartupEvaluation(
                    shouldShowWhatsNewDialog = true,
                    isUpgrade = true,
                    previousVersionCode = lastSeen
                )
            }
        }

        return StartupEvaluation(
            shouldShowWhatsNewDialog = false,
            isUpgrade = false,
            previousVersionCode = lastSeen
        )
    }

    private fun activateBadgesForSpecs(activeSpecs: List<FeatureBadgeSpec>) {
        if (activeSpecs.isEmpty()) return
        storage.badgesActivatedAtMs = clockMs()
        // Dismiss every feature NOT in the newly active set so old highlights immediately disappear
        // and get replaced exclusively by the new / skipped-upgrade features!
        val activeKeys = activeSpecs.map { it.key }.toSet()
        val oldKeysToClear = ALL_FEATURE_SPECS.map { it.key }.filter { it !in activeKeys }.toSet()
        storage.dismissedBadges = oldKeysToClear
    }

    fun isBadgeVisible(featureKey: String): Boolean {
        val activatedAt = storage.badgesActivatedAtMs
        if (activatedAt <= 0L) return false
        val elapsed = (clockMs() - activatedAt).coerceAtLeast(0L)
        if (elapsed >= BADGE_AUTO_EXPIRE_MS) return false
        return featureKey !in storage.dismissedBadges
    }

    fun hasAnyVisibleBadge(keys: Collection<String>): Boolean {
        return keys.any { isBadgeVisible(it) }
    }

    fun dismissBadge(featureKey: String) {
        val updated = storage.dismissedBadges.toMutableSet()
        if (updated.add(featureKey)) {
            storage.dismissedBadges = updated
        }
    }

    fun dismissBadges(keys: Collection<String>) {
        val updated = storage.dismissedBadges.toMutableSet()
        if (updated.addAll(keys)) {
            storage.dismissedBadges = updated
        }
    }

    companion object {
        const val BADGE_AUTO_EXPIRE_DAYS = 7L
        const val BADGE_AUTO_EXPIRE_MS = BADGE_AUTO_EXPIRE_DAYS * 24L * 60L * 60L * 1000L
        const val TAB_VIEW_AUTO_DISMISS_DELAY_MS = 6_000L

        /** Version thresholds for cumulative feature discovery across jumps (v1.0 -> v1.1 -> v1.2). */
        const val VERSION_CODE_V10 = 1
        const val VERSION_CODE_V11 = 4
        const val LEGACY_PRE_V12_VERSION_CODE = 5
        const val VERSION_CODE_V12_CORE = 14
        const val VERSION_CODE_V12_DETECTION = 15
        const val VERSION_CODE_V12_POLISH = 16
        const val VERSION_CODE_V121 = 19
        const val VERSION_CODE_V122 = 20
        const val VERSION_CODE_V123 = 21

        // v1.1 Highlights (shown ONLY if a user jumps straight from v1.0 -> v1.2, skipping v1.1)
        const val BADGE_V11_ACTION_PANEL = "v11_action_panel"
        const val BADGE_V11_APPEARANCE_THEME = "v11_appearance_theme"

        // v1.2 Highlights
        const val BADGE_ADAPTIVE_OVERLAY = "v12_adaptive_overlay"
        const val BADGE_NEURAL_AND_PADDLE = "v12_neural_and_paddle"
        const val BADGE_MODEL_DOWNLOAD_GUARD = "v12_model_download_guard"
        const val BADGE_BACKUP_AND_LOGS = "v12_backup_and_logs"
        const val BADGE_SMART_DETECTION_CARD = "v12_smart_detection_card"
        const val BADGE_DETECTION_TAB = "v12_detection_tab"
        const val BADGE_SAFE_MODE_APP_PICKER = "v12_safe_mode_app_picker"

        // v1.2.1 Highlights
        const val BADGE_IMPORTED_MODEL_MANAGER = "v121_imported_model_manager"

        // v1.2.2 Highlights
        const val BADGE_BYOR_ONLINE = "v122_byor_online"
        const val BADGE_AUTO_HIDE_PANEL = "v122_auto_hide_panel"

        val ALL_FEATURE_SPECS: List<FeatureBadgeSpec> = listOf(
            FeatureBadgeSpec(BADGE_V11_ACTION_PANEL, VERSION_CODE_V11, "v1.1"),
            FeatureBadgeSpec(BADGE_V11_APPEARANCE_THEME, VERSION_CODE_V11, "v1.1"),
            FeatureBadgeSpec(BADGE_ADAPTIVE_OVERLAY, VERSION_CODE_V12_CORE, "v1.2"),
            FeatureBadgeSpec(BADGE_NEURAL_AND_PADDLE, VERSION_CODE_V12_CORE, "v1.2"),
            FeatureBadgeSpec(BADGE_MODEL_DOWNLOAD_GUARD, VERSION_CODE_V12_CORE, "v1.2"),
            FeatureBadgeSpec(BADGE_BACKUP_AND_LOGS, VERSION_CODE_V12_CORE, "v1.2"),
            FeatureBadgeSpec(BADGE_SMART_DETECTION_CARD, VERSION_CODE_V12_DETECTION, "v1.2"),
            FeatureBadgeSpec(BADGE_DETECTION_TAB, VERSION_CODE_V12_POLISH, "v1.2"),
            FeatureBadgeSpec(BADGE_SAFE_MODE_APP_PICKER, VERSION_CODE_V12_POLISH, "v1.2"),
            FeatureBadgeSpec(BADGE_IMPORTED_MODEL_MANAGER, VERSION_CODE_V121, "v1.2.1"),
            FeatureBadgeSpec(BADGE_BYOR_ONLINE, VERSION_CODE_V122, "v1.2.2"),
            FeatureBadgeSpec(BADGE_AUTO_HIDE_PANEL, VERSION_CODE_V122, "v1.2.2")
        )

        val TAB_GENERAL_BADGES = emptyList<String>()
        val TAB_TRANSLATION_BADGES = listOf(
            BADGE_ADAPTIVE_OVERLAY,
            BADGE_NEURAL_AND_PADDLE,
            BADGE_MODEL_DOWNLOAD_GUARD,
            BADGE_IMPORTED_MODEL_MANAGER,
            BADGE_BYOR_ONLINE
        )
        val TAB_DETECTION_BADGES = listOf(
            BADGE_SMART_DETECTION_CARD,
            BADGE_DETECTION_TAB
        )
        val TAB_PANEL_BADGES = listOf(
            BADGE_V11_ACTION_PANEL,
            BADGE_AUTO_HIDE_PANEL
        )
        val TAB_APPEARANCE_BADGES = listOf(BADGE_V11_APPEARANCE_THEME)
        val TAB_MORE_BADGES = listOf(
            BADGE_BACKUP_AND_LOGS,
            BADGE_SAFE_MODE_APP_PICKER
        )

        fun findSpecsBetween(previousVersionCode: Int, currentVersionCode: Int): List<FeatureBadgeSpec> {
            if (currentVersionCode <= previousVersionCode) return emptyList()
            return ALL_FEATURE_SPECS.filter {
                it.introducedInVersionCode in (previousVersionCode + 1)..currentVersionCode
            }
        }

        fun fromPreferences(preferences: BubblePreferences): ChangelogBadgeManager {
            return ChangelogBadgeManager(
                storage = object : Storage {
                    override var lastSeenChangelogVersionCode: Int
                        get() = preferences.lastSeenChangelogVersionCode
                        set(value) { preferences.lastSeenChangelogVersionCode = value }
                    override var badgesActivatedAtMs: Long
                        get() = preferences.featureBadgesActivatedAtMs
                        set(value) { preferences.featureBadgesActivatedAtMs = value }
                    override var dismissedBadges: Set<String>
                        get() = preferences.dismissedFeatureBadges
                        set(value) { preferences.dismissedFeatureBadges = value }
                    override val hasExistingUsageHistory: Boolean
                        get() = preferences.donationFirstUseTimestampMs > 0L
                }
            )
        }
    }
}
