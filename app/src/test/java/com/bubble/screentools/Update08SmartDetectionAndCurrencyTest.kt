package com.bubble.screentools

import com.bubble.screentools.data.SettingsBackupManager
import com.bubble.screentools.util.CurrencyRateManager
import com.bubble.screentools.util.SmartContentDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit verification for Update-08 (Issue #5):
 * - Offline Email & Phone detection with strict false-positive rejection (dates, IPv4, tracking codes)
 * - Exact offline Temperature & Unit conversions (with false-positive guards for "in", "5G", "$5M", "10 K")
 * - Offline-first Currency conversion, localized number parsing, public JSON feed parsing, and 24h refresh gate
 * - SettingsBackupManager round-trip for Smart Content Detection preferences
 */
class Update08SmartDetectionAndCurrencyTest {

    @Test
    fun detectsValidEmailsAndRejectsImageExtensions() {
        val emails = SmartContentDetector.extractEmails(
            "Contact support@bubble-tools.example or dev.team+v12@company.co.id — ignore icon@2x.png and broken..mail@test.com"
        )
        assertEquals(2, emails.size)
        assertEquals("support@bubble-tools.example", emails[0].address)
        assertEquals("dev.team+v12@company.co.id", emails[1].address)
    }

    @Test
    fun detectsPhonesAndRejectsDatesIpsAndTrackingCodes() {
        val phones = SmartContentDetector.extractPhones(
            "Call +62 812-3456-7890 or 0813-9876-5432 or +1 (415) 555-0199. " +
                "Ignore date 2026-11-29, IP 192.168.1.1, tracking BBL-2026-8849-XY, and zeros 0000000000."
        )
        assertEquals(3, phones.size)
        assertEquals("+6281234567890", phones[0].dialNumber)
        assertEquals("081398765432", phones[1].dialNumber)
        assertEquals("+14155550199", phones[2].dialNumber)
    }

    @Test
    fun convertsTemperatureAndUnitsAccuratelyWithFalsePositiveGuards() {
        val items = SmartContentDetector.extractUnitConversions(
            "Tokyo 32°C, fever 98.6°F, frost -5 °C, lab 300 K, drive 10.5 km at 65 mph, bag 5.5 lb, screen 6.5in. " +
                "Ignore 10 K followers, 5 in stock, 5G network, and $5M funding."
        )
        val map = items.associate { it.originalDisplay to it.convertedDisplay }
        assertEquals("89.6°F", map["32°C"])
        assertEquals("37°C", map["98.6°F"])
        assertEquals("23°F", map["-5°C"])
        assertEquals("26.9°C", map["300 K"])
        assertEquals("6.5 mi", map["10.5 km"])
        assertEquals("104.6 km/h", map["65 mph"])
        assertEquals("2.5 kg", map["5.5 lb"])
        assertEquals("16.5 cm", map["6.5 in"])
        assertFalse("10 K must not be treated as Kelvin", map.containsKey("10 K"))
        assertFalse("5 in stock must not be treated as inches", map.containsKey("5 in"))
        assertFalse("5G must not be treated as grams", map.containsKey("5 g"))
        assertFalse("\$5M must not be treated as meters", map.containsKey("5 m"))
    }

    @Test
    fun offlineCurrencyConversionParsesLocalizedAmountsAndHandlesSameCurrencyFallback() {
        val table = CurrencyRateManager.resolveRateTable(null, null)
        assertTrue(table.isBundledBaseline)
        assertEquals(CurrencyRateManager.BUNDLED_DATE, table.dateLabel)

        // Localized amount parsing checks
        assertEquals(250_000.0, SmartContentDetector.parseMoneyAmount("250.000", "IDR")!!, 0.01)
        assertEquals(1_250.50, SmartContentDetector.parseMoneyAmount("1.250,50", "EUR")!!, 0.01)
        assertEquals(4_800.0, SmartContentDetector.parseMoneyAmount("4,800", "JPY")!!, 0.01)
        assertEquals(49.99, SmartContentDetector.parseMoneyAmount("49.99", "USD")!!, 0.01)

        val items = SmartContentDetector.extractCurrencyConversions(
            "Price is $49.99, ticket ¥3,500, lunch €19.50, local Rp 250.000, Saudi SAR 100.",
            targetCurrencyCode = "IDR",
            rateTable = table
        )
        assertEquals(5, items.size)
        val usdItem = items.first { it.result.sourceCode == "USD" }
        assertEquals("IDR", usdItem.result.targetCode)
        assertTrue(usdItem.result.formattedTarget.startsWith("Rp "))

        // Same-currency fallback: Rp 250.000 with target IDR -> converts to USD instead of no-op!
        val idrItem = items.first { it.result.sourceCode == "IDR" }
        assertEquals("USD", idrItem.result.targetCode)
        assertTrue(idrItem.result.formattedTarget.startsWith("$"))
    }

    @Test
    fun publicCurrencyFeedParserAndRefreshGateWorkCorrectly() {
        val sampleOpenErApi = """
            {
              "result": "success",
              "time_last_update_unix": 1764374400,
              "base_code": "USD",
              "rates": {
                "USD": 1, "IDR": 16100.5, "EUR": 0.91, "JPY": 151.2, "GBP": 0.78,
                "SGD": 1.33, "MYR": 4.41, "KRW": 1380.0, "CNY": 7.21, "SAR": 3.75, "AUD": 1.52
              }
            }
        """.trimIndent()
        val parsed = CurrencyRateManager.parsePublicFeedJson(sampleOpenErApi)
        assertNotNull(parsed)
        val (rates, date) = parsed!!
        assertEquals(11, rates.size)
        assertEquals(16100.5, rates["IDR"]!!, 0.01)
        assertEquals(10, date.length)

        val serialized = CurrencyRateManager.serializeRatesMap(rates)
        val restoredTable = CurrencyRateManager.resolveRateTable(serialized, date)
        assertFalse(restoredTable.isBundledBaseline)
        assertEquals(16100.5, restoredTable.ratesFromUsd["IDR"]!!, 0.01)

        val now = 1_800_000_000_000L
        assertFalse(CurrencyRateManager.shouldAutoRefresh(now - 1000L, autoSyncEnabled = false, nowMs = now))
        assertFalse(CurrencyRateManager.shouldAutoRefresh(now - 60_000L, autoSyncEnabled = true, nowMs = now))
        assertTrue(CurrencyRateManager.shouldAutoRefresh(now - CurrencyRateManager.REFRESH_INTERVAL_MS, autoSyncEnabled = true, nowMs = now))
        assertTrue(CurrencyRateManager.shouldAutoRefresh(0L, autoSyncEnabled = true, nowMs = now))
    }

    @Test
    fun settingsBackupRoundTripsUpdate08SmartDetectionPreferences() {
        val original = SettingsBackupManager.BackupSnapshot(
            exportedAtMs = 1_764_374_400_000L,
            appVersion = "1.2.0-debug-u08",
            autoEmailDetectEnabled = false,
            autoPhoneDetectEnabled = true,
            autoUnitConvertEnabled = false,
            autoCurrencyConvertEnabled = true,
            targetCurrencyCode = "SAR",
            autoCurrencyRateSyncEnabled = false
        )
        val json = SettingsBackupManager.serialize(original)
        val parsed = SettingsBackupManager.parseAndValidate(json)
        assertTrue(parsed is SettingsBackupManager.ParseResult.Valid)
        val restored = (parsed as SettingsBackupManager.ParseResult.Valid).snapshot
        assertFalse(restored.autoEmailDetectEnabled)
        assertTrue(restored.autoPhoneDetectEnabled)
        assertFalse(restored.autoUnitConvertEnabled)
        assertTrue(restored.autoCurrencyConvertEnabled)
        assertEquals("SAR", restored.targetCurrencyCode)
        assertFalse(restored.autoCurrencyRateSyncEnabled)
    }
}
