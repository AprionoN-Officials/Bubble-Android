package com.bubble.screentools.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Offline-First Currency Rate Store & Optional Lightweight Public Sync (Update-08 / Issue #5).
 *
 * Strict Privacy & Offline Contract:
 * - Overlay conversions are ALWAYS 100% OFFLINE (0 ms latency, zero network calls).
 * - Ships with a ~2 KB bundled baseline table for 25 major currencies so conversion works
 *   immediately even in airplane mode on first install.
 * - Optional cache refresh fetches a tiny ~2-3 KB public JSON feed (no API key, no account,
 *   no tracking) only when the user taps "Update Rates" or allows quiet daily refresh in Settings.
 * - Every converted result carries its exact rate date so the UI stays 100% transparent.
 */
object CurrencyRateManager {

    const val BUNDLED_DATE = "2026-11-29"
    const val REFRESH_INTERVAL_MS = 24L * 60L * 60L * 1000L
    private const val MAX_RESPONSE_BYTES = 64 * 1024
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 8_000

    private const val PRIMARY_RATES_URL = "https://open.er-api.com/v6/latest/USD"
    private const val FALLBACK_RATES_URL = "https://api.frankfurter.dev/v1/latest?base=USD"

    data class RateTable(
        val ratesFromUsd: Map<String, Double>,
        val dateLabel: String,
        val isBundledBaseline: Boolean
    )

    data class ConversionResult(
        val sourceAmount: Double,
        val sourceCode: String,
        val targetAmount: Double,
        val targetCode: String,
        val formattedSource: String,
        val formattedTarget: String,
        val rateDateLabel: String,
        val isBundledBaseline: Boolean
    )

    sealed class SyncOutcome {
        data class Updated(
            val ratesJson: String,
            val dateLabel: String,
            val currencyCount: Int,
            val sourceName: String
        ) : SyncOutcome()

        data class Failed(val reason: String) : SyncOutcome()
    }

    /** Supported target currencies ordered by popularity for quick Settings picker. */
    val POPULAR_TARGET_CURRENCIES = listOf(
        "IDR", "USD", "EUR", "JPY", "MYR", "SGD", "SAR", "GBP", "KRW", "CNY",
        "AUD", "AED", "THB", "PHP", "VND", "INR", "CAD", "CHF", "TWD", "HKD",
        "NZD", "TRY", "BRL", "MXN", "RUB"
    )

    private val ZERO_DECIMAL_CURRENCIES = setOf("IDR", "JPY", "KRW", "VND")

    /**
     * Bundled reference baseline rates (1 USD = X currency) so offline conversion works
     * immediately out-of-the-box before any online sync.
     */
    val BUNDLED_USD_RATES: Map<String, Double> = linkedMapOf(
        "USD" to 1.0,
        "IDR" to 16_250.0,
        "EUR" to 0.92,
        "JPY" to 153.0,
        "GBP" to 0.79,
        "SGD" to 1.34,
        "MYR" to 4.45,
        "KRW" to 1_395.0,
        "CNY" to 7.24,
        "SAR" to 3.75,
        "AED" to 3.67,
        "AUD" to 1.54,
        "CAD" to 1.40,
        "CHF" to 0.88,
        "THB" to 34.6,
        "PHP" to 58.6,
        "VND" to 25_400.0,
        "INR" to 84.5,
        "TWD" to 32.5,
        "HKD" to 7.78,
        "NZD" to 1.69,
        "TRY" to 34.6,
        "BRL" to 5.85,
        "MXN" to 20.3,
        "RUB" to 99.0
    )

    fun defaultTargetCurrencyForLocale(locale: Locale = Locale.getDefault()): String {
        return when (locale.country.uppercase(Locale.US)) {
            "ID" -> "IDR"
            "US" -> "USD"
            "MY" -> "MYR"
            "SG" -> "SGD"
            "JP" -> "JPY"
            "KR" -> "KRW"
            "SA" -> "SAR"
            "AE" -> "AED"
            "GB" -> "GBP"
            "AU" -> "AUD"
            "TH" -> "THB"
            "PH" -> "PHP"
            "VN" -> "VND"
            "IN" -> "INR"
            "CN" -> "CNY"
            "DE", "FR", "ES", "IT", "NL", "BE", "AT", "PT", "FI", "IE", "GR" -> "EUR"
            else -> if (locale.language.equals("id", true) || locale.language.equals("in", true)) "IDR" else "USD"
        }
    }

    fun resolveRateTable(cachedJson: String?, cachedDate: String?): RateTable {
        if (!cachedJson.isNullOrBlank()) {
            val parsed = parseStoredRatesJson(cachedJson)
            if (parsed.size >= 10 && parsed["USD"] == 1.0) {
                return RateTable(
                    ratesFromUsd = parsed,
                    dateLabel = cachedDate?.takeIf { it.isNotBlank() } ?: BUNDLED_DATE,
                    isBundledBaseline = false
                )
            }
        }
        return RateTable(
            ratesFromUsd = BUNDLED_USD_RATES,
            dateLabel = BUNDLED_DATE,
            isBundledBaseline = true
        )
    }

    fun convertOffline(
        amount: Double,
        sourceCodeRaw: String,
        preferredTargetCodeRaw: String,
        rateTable: RateTable
    ): ConversionResult? {
        if (!amount.isFinite() || amount <= 0.0) return null
        val src = sourceCodeRaw.uppercase(Locale.US)
        val prefTarget = preferredTargetCodeRaw.uppercase(Locale.US)
        // Bidirectional smart fallback: if user selects a price already in their target currency,
        // convert to USD (or IDR if target is USD) so the card stays genuinely helpful!
        val tgt = if (src == prefTarget) {
            if (prefTarget == "USD") "IDR" else "USD"
        } else {
            prefTarget
        }

        val srcRate = rateTable.ratesFromUsd[src] ?: return null
        val tgtRate = rateTable.ratesFromUsd[tgt] ?: return null
        if (srcRate <= 0.0 || tgtRate <= 0.0) return null

        val converted = (amount / srcRate) * tgtRate
        if (!converted.isFinite() || converted <= 0.0) return null

        return ConversionResult(
            sourceAmount = amount,
            sourceCode = src,
            targetAmount = converted,
            targetCode = tgt,
            formattedSource = formatMoney(amount, src),
            formattedTarget = formatMoney(converted, tgt),
            rateDateLabel = rateTable.dateLabel,
            isBundledBaseline = rateTable.isBundledBaseline
        )
    }

    fun formatMoney(amount: Double, currencyCode: String): String {
        val code = currencyCode.uppercase(Locale.US)
        val isZeroDec = code in ZERO_DECIMAL_CURRENCIES
        val useDotThousands = code == "IDR" || code == "VND"
        val symbols = DecimalFormatSymbols(Locale.US).apply {
            groupingSeparator = if (useDotThousands) '.' else ','
            decimalSeparator = if (useDotThousands) ',' else '.'
        }
        val pattern = when {
            isZeroDec -> "#,##0"
            abs(amount) >= 1000.0 -> "#,##0.00"
            abs(amount) < 0.1 -> "#,##0.000"
            else -> "#,##0.00"
        }
        val numStr = if (isZeroDec) {
            DecimalFormat(pattern, symbols).format(amount.roundToLong())
        } else {
            DecimalFormat(pattern, symbols).format(amount)
        }
        return when (code) {
            "IDR" -> "Rp $numStr"
            "USD" -> "$$numStr"
            "EUR" -> "€$numStr"
            "GBP" -> "£$numStr"
            "JPY" -> "¥$numStr"
            "KRW" -> "₩$numStr"
            "CNY" -> "CN¥$numStr"
            "SGD" -> "S$$numStr"
            "AUD" -> "A$$numStr"
            "MYR" -> "RM $numStr"
            "THB" -> "฿$numStr"
            "PHP" -> "₱$numStr"
            "INR" -> "₹$numStr"
            "VND" -> "₫$numStr"
            else -> "$code $numStr"
        }
    }

    fun shouldAutoRefresh(
        lastUpdatedAtMs: Long,
        autoSyncEnabled: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (!autoSyncEnabled) return false
        if (lastUpdatedAtMs <= 0L) return true
        val elapsed = (nowMs - lastUpdatedAtMs).coerceAtLeast(0L)
        return elapsed >= REFRESH_INTERVAL_MS
    }

    const val STALE_RATE_DAYS = 14L
    const val STALE_RATE_MS = STALE_RATE_DAYS * 24L * 60L * 60L * 1000L

    /**
     * Returns true if the rate table is still the built-in baseline or older than 14 days,
     * so the overlay can append a transparent "(estimated)" indicator.
     */
    fun isRateStaleOrEstimated(
        dateLabel: String,
        isBundledBaseline: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (isBundledBaseline) return true
        val parsedMs = runCatching {
            SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dateLabel)?.time
        }.getOrNull() ?: return true
        return (nowMs - parsedMs) >= STALE_RATE_MS
    }

    fun parsePublicFeedJson(rawJson: String): Pair<Map<String, Double>, String>? {
        return runCatching {
            val root = JSONObject(rawJson)
            val ratesObj = root.optJSONObject("rates") ?: return null
            val out = LinkedHashMap<String, Double>()
            out["USD"] = 1.0
            val keys = ratesObj.keys()
            while (keys.hasNext()) {
                val k = keys.next().uppercase(Locale.US)
                if (k.length != 3 || !k.all { it in 'A'..'Z' }) continue
                val v = ratesObj.optDouble(k, Double.NaN)
                if (v.isFinite() && v > 0.0) {
                    out[k] = v
                }
            }
            if (out.size < 10) return null

            val dateStr = root.optString("date").takeIf { it.length >= 10 }?.take(10)
                ?: root.optLong("time_last_update_unix", 0L).takeIf { it > 0L }?.let { unixSec ->
                    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(unixSec * 1000L))
                }
                ?: SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

            out to dateStr
        }.getOrNull()
    }

    fun serializeRatesMap(rates: Map<String, Double>): String {
        val obj = JSONObject()
        for ((k, v) in rates) {
            if (v.isFinite() && v > 0.0) obj.put(k.uppercase(Locale.US), v)
        }
        return obj.toString()
    }

    fun parseStoredRatesJson(json: String): Map<String, Double> {
        return runCatching {
            val obj = JSONObject(json)
            val out = LinkedHashMap<String, Double>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next().uppercase(Locale.US)
                val v = obj.optDouble(k, Double.NaN)
                if (v.isFinite() && v > 0.0) {
                    out[k] = v
                }
            }
            out
        }.getOrDefault(emptyMap())
    }

    /**
     * Fetches the latest public exchange rates (zero API key, zero tracking, ~2-3 KB).
     * NEVER call this from overlay UI — call only from MainActivity when user taps Update
     * or quiet daily launch refresh.
     */
    suspend fun fetchLatestRates(): SyncOutcome = withContext(Dispatchers.IO) {
        val primary = fetchFromUrl(PRIMARY_RATES_URL, "open.er-api")
        if (primary is SyncOutcome.Updated) return@withContext primary

        val fallback = fetchFromUrl(FALLBACK_RATES_URL, "frankfurter")
        if (fallback is SyncOutcome.Updated) return@withContext fallback

        val reason = (primary as? SyncOutcome.Failed)?.reason
            ?: (fallback as? SyncOutcome.Failed)?.reason
            ?: "Network unavailable"
        BubbleLogger.warn("RATES", "sync=failed reason=$reason")
        SyncOutcome.Failed(reason)
    }

    private fun fetchFromUrl(urlStr: String, sourceName: String): SyncOutcome {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "BubbleAndroid/1.2")
            }
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                return SyncOutcome.Failed("HTTP $code ($sourceName)")
            }
            val bytes = BufferedInputStream(conn.inputStream).use { input ->
                val buf = ByteArray(4096)
                val out = java.io.ByteArrayOutputStream()
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_RESPONSE_BYTES) {
                        return SyncOutcome.Failed("Payload too large ($sourceName)")
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
            val parsed = parsePublicFeedJson(bytes.toString(Charsets.UTF_8))
                ?: return SyncOutcome.Failed("Invalid JSON ($sourceName)")
            val (ratesMap, dateLabel) = parsed
            val serialized = serializeRatesMap(ratesMap)
            BubbleLogger.info("RATES", "sync=ok source=$sourceName count=${ratesMap.size} date=$dateLabel")
            SyncOutcome.Updated(
                ratesJson = serialized,
                dateLabel = dateLabel,
                currencyCount = ratesMap.size,
                sourceName = sourceName
            )
        } catch (e: Exception) {
            SyncOutcome.Failed("${e.javaClass.simpleName}: ${e.message ?: "error"}")
        } finally {
            conn?.disconnect()
        }
    }
}
