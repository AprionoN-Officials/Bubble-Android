package com.bubble.screentools.ui.main.tabs

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.bubble.screentools.R
import com.bubble.screentools.data.BubblePreferences
import com.bubble.screentools.data.ChangelogBadgeManager
import com.bubble.screentools.theme.ThemePaletteGenerator
import com.bubble.screentools.ui.main.UiKit
import com.bubble.screentools.util.CurrencyRateManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Tab 3 — Detection / Deteksi (NEVER gated by Donation Reminder):
 * Dedicated home for all passive/automatic on-screen detectors & offline converters:
 * - Card 1: QR Code & Smart Links (Auto-Scan QR, Auto-Detect Links with multi-line repair)
 * - Card 2: Email & Phone Detection (100% offline)
 * - Card 3: Quick Unit, Temperature & Offline-First Currency Converter (cached local rates)
 */
object DetectionTabBuilder {

    interface Callbacks {
        fun onChanged()
        fun onRefreshCurrencyRates()
        fun onDismissBadge(badgeKey: String)
    }

    fun render(
        context: Context,
        container: LinearLayout,
        preferences: BubblePreferences,
        palette: ThemePaletteGenerator.BubblePalette,
        badgeManager: ChangelogBadgeManager,
        isSyncingRates: Boolean,
        callbacks: Callbacks
    ) {
        container.removeAllViews()
        val dp = { v: Float -> UiKit.dp(context, v) }

        fun dismissDetectionBadges() {
            callbacks.onDismissBadge(ChangelogBadgeManager.BADGE_DETECTION_TAB)
            callbacks.onDismissBadge(ChangelogBadgeManager.BADGE_SMART_DETECTION_CARD)
        }

        // 1. QR Code & Smart Links Card
        val (qrLinkCard, qrLinkBox) = UiKit.createExpressiveCard(context, palette)
        qrLinkBox.addView(
            UiKit.createSectionHeaderRow(
                context = context,
                text = context.getString(R.string.section_detection_qr_links),
                palette = palette,
                showNewBadge = badgeManager.hasAnyVisibleBadge(ChangelogBadgeManager.TAB_DETECTION_BADGES)
            )
        )
        qrLinkBox.addView(UiKit.createSubtitle(context, context.getString(R.string.smart_detection_subtitle), palette))
        qrLinkBox.addView(
            UiKit.createSwitchRow(
                context = context,
                label = context.getString(R.string.switch_auto_qr),
                checked = preferences.autoQrScanEnabled,
                palette = palette,
                subtitle = context.getString(R.string.auto_qr_subtitle)
            ) {
                preferences.autoQrScanEnabled = it
                dismissDetectionBadges()
            }
        )
        qrLinkBox.addView(
            UiKit.createSwitchRow(
                context = context,
                label = context.getString(R.string.switch_auto_link_detect),
                checked = preferences.autoLinkDetectEnabled,
                palette = palette,
                subtitle = context.getString(R.string.auto_link_detect_subtitle)
            ) {
                preferences.autoLinkDetectEnabled = it
                dismissDetectionBadges()
            }
        )
        qrLinkBox.addView(UiKit.createDivider(context, palette))
        qrLinkBox.addView(
            UiKit.createSwitchRow(
                context = context,
                label = context.getString(R.string.switch_pause_auto_translate_on_detect),
                checked = preferences.pauseAutoTranslateOnSmartDetect,
                palette = palette,
                subtitle = context.getString(R.string.pause_auto_translate_on_detect_subtitle)
            ) {
                preferences.pauseAutoTranslateOnSmartDetect = it
                dismissDetectionBadges()
            }
        )
        container.addView(qrLinkCard)

        // 2. Email & Phone Detection Card
        val (contactCard, contactBox) = UiKit.createExpressiveCard(context, palette)
        contactBox.addView(UiKit.createSectionTitle(context, context.getString(R.string.section_detection_contacts), palette))
        contactBox.addView(
            UiKit.createSwitchRow(
                context = context,
                label = context.getString(R.string.switch_auto_email_detect),
                checked = preferences.autoEmailDetectEnabled,
                palette = palette,
                subtitle = context.getString(R.string.auto_email_detect_subtitle)
            ) {
                preferences.autoEmailDetectEnabled = it
                dismissDetectionBadges()
            }
        )
        contactBox.addView(
            UiKit.createSwitchRow(
                context = context,
                label = context.getString(R.string.switch_auto_phone_detect),
                checked = preferences.autoPhoneDetectEnabled,
                palette = palette,
                subtitle = context.getString(R.string.auto_phone_detect_subtitle)
            ) {
                preferences.autoPhoneDetectEnabled = it
                dismissDetectionBadges()
            }
        )
        container.addView(contactCard)

        // 3. Unit, Temperature & Offline-First Currency Converter Card
        val (convCard, convBox) = UiKit.createExpressiveCard(context, palette)
        convBox.addView(
            UiKit.createSectionHeaderRow(
                context = context,
                text = context.getString(R.string.section_detection_converters),
                palette = palette,
                showNewBadge = badgeManager.isBadgeVisible(ChangelogBadgeManager.BADGE_SMART_DETECTION_CARD)
            )
        )
        convBox.addView(
            UiKit.createSwitchRow(
                context = context,
                label = context.getString(R.string.switch_auto_unit_convert),
                checked = preferences.autoUnitConvertEnabled,
                palette = palette,
                subtitle = context.getString(R.string.auto_unit_convert_subtitle)
            ) {
                preferences.autoUnitConvertEnabled = it
                dismissDetectionBadges()
            }
        )
        convBox.addView(
            UiKit.createSwitchRow(
                context = context,
                label = context.getString(R.string.switch_auto_currency_convert),
                checked = preferences.autoCurrencyConvertEnabled,
                palette = palette,
                subtitle = context.getString(R.string.auto_currency_convert_subtitle)
            ) {
                preferences.autoCurrencyConvertEnabled = it
                dismissDetectionBadges()
                callbacks.onChanged()
            }
        )

        if (preferences.autoCurrencyConvertEnabled) {
            convBox.addView(UiKit.createDivider(context, palette))
            convBox.addView(UiKit.createLabel(context, context.getString(R.string.label_target_currency), palette))
            val quickCurrencies = listOf("IDR", "USD", "EUR", "JPY", "MYR", "SGD", "SAR", "GBP", "KRW")
            val activeTarget = preferences.targetCurrencyCode
            val chipItems = if (activeTarget in quickCurrencies) {
                quickCurrencies
            } else {
                listOf(activeTarget) + quickCurrencies
            }.map { it to it }
            convBox.addView(
                UiKit.createChoiceChips(
                    context = context,
                    items = chipItems,
                    selected = activeTarget,
                    palette = palette,
                    scrollable = true
                ) { picked ->
                    preferences.targetCurrencyCode = picked
                    callbacks.onChanged()
                }
            )

            val rateTable = CurrencyRateManager.resolveRateTable(
                preferences.cachedCurrencyRatesJson,
                preferences.cachedCurrencyRatesDate
            )
            val rateStatus = if (rateTable.isBundledBaseline) {
                context.getString(R.string.currency_rates_bundled_fmt, rateTable.dateLabel, rateTable.ratesFromUsd.size)
            } else {
                context.getString(R.string.currency_rates_cached_fmt, rateTable.dateLabel, rateTable.ratesFromUsd.size)
            }
            convBox.addView(TextView(context).apply {
                text = rateStatus
                textSize = 12f
                setTextColor(palette.onSurfaceVariant)
                setPadding(0, dp(6f), 0, dp(6f))
            })

            convBox.addView(
                UiKit.createSwitchRow(
                    context = context,
                    label = context.getString(R.string.switch_auto_currency_sync),
                    checked = preferences.autoCurrencyRateSyncEnabled,
                    palette = palette,
                    subtitle = context.getString(R.string.auto_currency_sync_subtitle)
                ) { preferences.autoCurrencyRateSyncEnabled = it }
            )

            val rateBtnRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isBaselineAligned = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4f) }
            }
            rateBtnRow.addView(
                UiKit.createPillButton(
                    context,
                    if (isSyncingRates) context.getString(R.string.btn_updating_currency_rates)
                    else context.getString(R.string.btn_update_currency_rates),
                    UiKit.ButtonVariant.TONAL,
                    palette,
                    callbacks::onRefreshCurrencyRates
                ).apply {
                    isEnabled = !isSyncingRates
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                        marginEnd = dp(6f)
                    }
                }
            )
            rateBtnRow.addView(
                UiKit.createPillButton(
                    context,
                    context.getString(R.string.btn_more_currencies),
                    UiKit.ButtonVariant.OUTLINED,
                    palette
                ) {
                    val allCodes = CurrencyRateManager.POPULAR_TARGET_CURRENCIES
                    MaterialAlertDialogBuilder(context)
                        .setTitle(context.getString(R.string.dialog_pick_target_currency))
                        .setItems(allCodes.toTypedArray()) { _, idx ->
                            preferences.targetCurrencyCode = allCodes[idx]
                            callbacks.onChanged()
                        }
                        .show()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT)
                }
            )
            convBox.addView(rateBtnRow)
        }
        container.addView(convCard)
    }
}
