package com.bubble.screentools.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.bubble.screentools.R
import com.bubble.screentools.model.TextBlockResult
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure-Kotlin 100% Offline Smart Content Detector (Update-08 / Issue #5):
 * - Email addresses (with strict syntax & TLD validation)
 * - Phone numbers (international +E.164 & Indonesian local formats with date/IP/code guards)
 * - Exact offline Unit & Temperature conversions (°C/°F/K, km/mi, m/ft, cm/in, kg/lb, g/oz, mph/km/h, L/gal)
 * - Offline-first Currency conversions using CurrencyRateManager local rate cache
 *
 * Strict False-Positive Guards:
 * - Never treats dates (2026-11-29), times (14:30:00), IPv4s, OTP/tracking codes (BBL-2026-8849),
 *   or English words ("in 2026", "10K likes") as phone numbers or units.
 */
object SmartContentDetector {

    data class DetectionConfig(
        val detectEmails: Boolean = true,
        val detectPhones: Boolean = true,
        val detectUnits: Boolean = true,
        val detectCurrencies: Boolean = true,
        val targetCurrencyCode: String = "IDR",
        val rateTable: CurrencyRateManager.RateTable = CurrencyRateManager.resolveRateTable(null, null)
    )

    sealed class SmartItem {
        abstract val dedupeKey: String
        abstract val priorityRank: Int

        data class Email(
            val address: String
        ) : SmartItem() {
            override val dedupeKey: String = "email:${address.lowercase(Locale.US)}"
            override val priorityRank: Int = 1
        }

        data class Phone(
            val displayNumber: String,
            val dialNumber: String
        ) : SmartItem() {
            override val dedupeKey: String = "phone:$dialNumber"
            override val priorityRank: Int = 2
        }

        data class UnitConversion(
            val category: UnitCategory,
            val originalDisplay: String,
            val convertedDisplay: String,
            val copyValue: String
        ) : SmartItem() {
            override val dedupeKey: String = "unit:${category.name}:${originalDisplay.lowercase(Locale.US)}"
            override val priorityRank: Int = 3
        }

        data class CurrencyConversion(
            val result: CurrencyRateManager.ConversionResult
        ) : SmartItem() {
            override val dedupeKey: String = "currency:${result.sourceCode}:${result.formattedSource}"
            override val priorityRank: Int = 4
        }
    }

    enum class UnitCategory { TEMPERATURE, LENGTH, WEIGHT, SPEED, VOLUME }

    // -------------------------------------------------------------------------
    // Email Detection
    // -------------------------------------------------------------------------
    private val EMAIL_REGEX = Regex(
        """(?i)(?<![A-Za-z0-9._%+-])([A-Za-z0-9](?:[A-Za-z0-9._%+-]{0,62}[A-Za-z0-9])?@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*\.[A-Za-z]{2,15})(?![A-Za-z0-9._%+-])"""
    )

    private val BLOCKED_EMAIL_TLDS = setOf("png", "jpg", "jpeg", "webp", "svg", "gif", "mp4")

    // Repairs common OCR whitespace glitches inside email addresses (e.g. "support @bubble.app", "hello@ bubble .app")
    private val OCR_EMAIL_AT_SPACE_REGEX = Regex(
        """(?i)([A-Za-z0-9._%+-]{1,64})\s*@\s*([A-Za-z0-9-]{1,63}(?:\s*\.\s*[A-Za-z0-9-]{1,63})*\s*\.\s*[A-Za-z]{2,15})"""
    )

    fun repairOcrEmailSpacing(text: String): String {
        if (text.isBlank() || !text.contains('@')) return text
        return OCR_EMAIL_AT_SPACE_REGEX.replace(text) { m ->
            val local = m.groupValues[1]
            val domain = m.groupValues[2].replace(Regex("""\s*\.\s*"""), ".")
            "$local@$domain"
        }
    }

    fun extractEmails(text: String): List<SmartItem.Email> {
        if (text.isBlank() || !text.contains('@')) return emptyList()
        val repaired = repairOcrEmailSpacing(text)
        val out = ArrayList<SmartItem.Email>()
        val seen = HashSet<String>()
        for (m in EMAIL_REGEX.findAll(repaired)) {
            val addr = m.groupValues[1]
            if (addr.contains("..")) continue
            val tld = addr.substringAfterLast('.').lowercase(Locale.US)
            if (tld in BLOCKED_EMAIL_TLDS) continue
            val key = addr.lowercase(Locale.US)
            if (seen.add(key)) {
                out.add(SmartItem.Email(addr))
            }
        }
        return out
    }

    // -------------------------------------------------------------------------
    // Phone Number Detection (with strict Date / IP / Code false-positive guards)
    // -------------------------------------------------------------------------
    private val PHONE_CANDIDATE_REGEX = Regex(
        """(?<![A-Za-z0-9+])(\+\d{1,3}[\s.-]?(?:\(\d{1,4}\)[\s.-]?)?\d(?:[\s.-]?\d){6,14}|\(0?\d{2,4}\)[\s.-]?\d{3,4}[\s.-]?\d{3,5}|08\d{1,2}[\s.-]?\d{3,4}[\s.-]?\d{3,5}|0\d{2,3}[\s.-]\d{3,4}[\s.-]\d{3,5})(?![A-Za-z0-9])"""
    )
    private val DATE_LIKE_REGEX = Regex("""^\d{4}[-/.]\d{1,2}[-/.]\d{1,2}$|^\d{1,2}[-/.]\d{1,2}[-/.]\d{2,4}$""")
    private val IPV4_LIKE_REGEX = Regex("""^\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3}$""")

    fun extractPhones(text: String): List<SmartItem.Phone> {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<SmartItem.Phone>()
        val seen = HashSet<String>()
        for (m in PHONE_CANDIDATE_REGEX.findAll(text)) {
            val raw = m.groupValues[1].trim()
            if (DATE_LIKE_REGEX.matches(raw) || IPV4_LIKE_REGEX.matches(raw)) continue
            // Reject tokens surrounded by letters/hyphens like tracking codes "BBL-2026-8849"
            val startIdx = m.range.first
            if (startIdx > 0 && text[startIdx - 1] == '-') continue
            val hasPlus = raw.startsWith("+")
            val digitsOnly = raw.filter { it.isDigit() }
            if (hasPlus) {
                if (digitsOnly.length !in 8..15) continue
            } else {
                if (digitsOnly.length !in 9..14) continue
            }
            // Reject trivial all-identical digits (e.g. 0000000000)
            if (digitsOnly.toSet().size <= 1) continue
            val dial = if (hasPlus) "+$digitsOnly" else digitsOnly
            if (seen.add(dial)) {
                out.add(SmartItem.Phone(displayNumber = raw, dialNumber = dial))
            }
        }
        return out
    }

    // -------------------------------------------------------------------------
    // Unit & Temperature Conversion (100% Exact Offline Math)
    // -------------------------------------------------------------------------
    private val TEMP_REGEX = Regex(
        """(?<![A-Za-z0-9.])(-?\d+(?:[.,]\d+)?)\s*(?:°\s*([CcFf])|([℃℉])|\s(K)\b)"""
    )
    private val SPEED_REGEX = Regex(
        """(?i)(?<![A-Za-z0-9.])(\d+(?:[.,]\d+)?)\s*(mph|km/h|kph)(?![A-Za-z0-9/])"""
    )
    private val LENGTH_REGEX = Regex(
        """(?i)(?<![A-Za-z0-9.])(\d+(?:[.,]\d+)?)\s*(km|miles|mile|mi|cm|mm|inches|inch|feet|foot|ft|yards|yard|yd|m)(?![A-Za-z0-9/])"""
    )
    private val INCH_COMPACT_REGEX = Regex(
        """(?i)(?<![A-Za-z0-9.])(\d+(?:[.,]\d+)?)(in)(?![A-Za-z0-9/])"""
    )
    private val WEIGHT_REGEX = Regex(
        """(?i)(?<![A-Za-z0-9.])(\d+(?:[.,]\d+)?)\s*(kg|lbs|lb|pounds|pound|oz|ounces|ounce|g)(?![A-Za-z0-9/])"""
    )
    private val VOLUME_REGEX = Regex(
        """(?i)(?<![A-Za-z0-9.])(\d+(?:[.,]\d+)?)\s*(gallons|gallon|gal|liters|liter|litres|litre|ml|L)(?![A-Za-z0-9/])"""
    )

    fun extractUnitConversions(text: String): List<SmartItem.UnitConversion> {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<SmartItem.UnitConversion>()
        val seen = HashSet<String>()

        fun addItem(item: SmartItem.UnitConversion) {
            if (seen.add(item.dedupeKey)) out.add(item)
        }

        // 1. Temperature
        for (m in TEMP_REGEX.findAll(text)) {
            val num = parseSimpleDecimal(m.groupValues[1]) ?: continue
            val degUnit = m.groupValues[2].uppercase(Locale.US)
            val symUnit = m.groupValues[3]
            val kelvinUnit = m.groupValues[4]
            when {
                degUnit == "C" || symUnit == "℃" -> {
                    if (num < -273.15 || num > 2000.0) continue
                    val f = num * 9.0 / 5.0 + 32.0
                    val orig = "${formatNum(num)}°C"
                    val conv = "${formatNum(f)}°F"
                    addItem(SmartItem.UnitConversion(UnitCategory.TEMPERATURE, orig, conv, conv))
                }
                degUnit == "F" || symUnit == "℉" -> {
                    if (num < -459.67 || num > 3500.0) continue
                    val c = (num - 32.0) * 5.0 / 9.0
                    val orig = "${formatNum(num)}°F"
                    val conv = "${formatNum(c)}°C"
                    addItem(SmartItem.UnitConversion(UnitCategory.TEMPERATURE, orig, conv, conv))
                }
                kelvinUnit == "K" -> {
                    // Guard against "10 K" follower counts: require realistic scientific Kelvin range [150..2000]
                    if (num < 150.0 || num > 2000.0) continue
                    val c = num - 273.15
                    val orig = "${formatNum(num)} K"
                    val conv = "${formatNum(c)}°C"
                    addItem(SmartItem.UnitConversion(UnitCategory.TEMPERATURE, orig, conv, conv))
                }
            }
        }

        // 2. Speed (before length so km/h isn't parsed as km)
        for (m in SPEED_REGEX.findAll(text)) {
            val num = parseSimpleDecimal(m.groupValues[1]) ?: continue
            if (num <= 0.0) continue
            val u = m.groupValues[2].lowercase(Locale.US)
            if (u == "mph") {
                val kmh = num * 1.60934
                val orig = "${formatNum(num)} mph"
                val conv = "${formatNum(kmh)} km/h"
                addItem(SmartItem.UnitConversion(UnitCategory.SPEED, orig, conv, conv))
            } else {
                val mph = num / 1.60934
                val orig = "${formatNum(num)} km/h"
                val conv = "${formatNum(mph)} mph"
                addItem(SmartItem.UnitConversion(UnitCategory.SPEED, orig, conv, conv))
            }
        }

        // 3. Length
        for (m in LENGTH_REGEX.findAll(text)) {
            val num = parseSimpleDecimal(m.groupValues[1]) ?: continue
            if (num <= 0.0) continue
            val u = m.groupValues[2].lowercase(Locale.US)
            // Guard against bare single-letter "m" inside money/follower abbreviations (e.g., "$5M", "10M views")
            if (u == "m") {
                val origChar = m.groupValues[2]
                if (origChar == "M") continue
                val startIdx = m.range.first
                if (startIdx > 0 && text[startIdx - 1] in setOf('$', '€', '£', '¥')) continue
            }
            val item = when (u) {
                "km" -> SmartItem.UnitConversion(UnitCategory.LENGTH, "${formatNum(num)} km", "${formatNum(num * 0.621371)} mi", "${formatNum(num * 0.621371)} mi")
                "mi", "mile", "miles" -> SmartItem.UnitConversion(UnitCategory.LENGTH, "${formatNum(num)} mi", "${formatNum(num * 1.60934)} km", "${formatNum(num * 1.60934)} km")
                "cm" -> SmartItem.UnitConversion(UnitCategory.LENGTH, "${formatNum(num)} cm", "${formatNum(num / 2.54)} in", "${formatNum(num / 2.54)} in")
                "mm" -> SmartItem.UnitConversion(UnitCategory.LENGTH, "${formatNum(num)} mm", "${formatNum(num / 25.4)} in", "${formatNum(num / 25.4)} in")
                "inch", "inches" -> SmartItem.UnitConversion(UnitCategory.LENGTH, "${formatNum(num)} in", "${formatNum(num * 2.54)} cm", "${formatNum(num * 2.54)} cm")
                "ft", "foot", "feet" -> SmartItem.UnitConversion(UnitCategory.LENGTH, "${formatNum(num)} ft", "${formatNum(num * 0.3048)} m", "${formatNum(num * 0.3048)} m")
                "yd", "yard", "yards" -> SmartItem.UnitConversion(UnitCategory.LENGTH, "${formatNum(num)} yd", "${formatNum(num * 0.9144)} m", "${formatNum(num * 0.9144)} m")
                "m" -> SmartItem.UnitConversion(UnitCategory.LENGTH, "${formatNum(num)} m", "${formatNum(num * 3.28084)} ft", "${formatNum(num * 3.28084)} ft")
                else -> null
            }
            if (item != null) addItem(item)
        }
        // Compact inch (no space: "6.5in" — avoids English preposition "5 in stock")
        for (m in INCH_COMPACT_REGEX.findAll(text)) {
            val num = parseSimpleDecimal(m.groupValues[1]) ?: continue
            if (num <= 0.0) continue
            val conv = "${formatNum(num * 2.54)} cm"
            addItem(SmartItem.UnitConversion(UnitCategory.LENGTH, "${formatNum(num)} in", conv, conv))
        }

        // 4. Weight
        for (m in WEIGHT_REGEX.findAll(text)) {
            val num = parseSimpleDecimal(m.groupValues[1]) ?: continue
            if (num <= 0.0) continue
            val u = m.groupValues[2].lowercase(Locale.US)
            // Guard against "5G" cellular network label
            if (u == "g" && m.groupValues[2] == "G") continue
            val item = when (u) {
                "kg" -> SmartItem.UnitConversion(UnitCategory.WEIGHT, "${formatNum(num)} kg", "${formatNum(num * 2.20462)} lb", "${formatNum(num * 2.20462)} lb")
                "lb", "lbs", "pound", "pounds" -> SmartItem.UnitConversion(UnitCategory.WEIGHT, "${formatNum(num)} lb", "${formatNum(num * 0.453592)} kg", "${formatNum(num * 0.453592)} kg")
                "oz", "ounce", "ounces" -> SmartItem.UnitConversion(UnitCategory.WEIGHT, "${formatNum(num)} oz", "${formatNum(num * 28.3495)} g", "${formatNum(num * 28.3495)} g")
                "g" -> SmartItem.UnitConversion(UnitCategory.WEIGHT, "${formatNum(num)} g", "${formatNum(num / 28.3495)} oz", "${formatNum(num / 28.3495)} oz")
                else -> null
            }
            if (item != null) addItem(item)
        }

        // 5. Volume
        for (m in VOLUME_REGEX.findAll(text)) {
            val num = parseSimpleDecimal(m.groupValues[1]) ?: continue
            if (num <= 0.0) continue
            val u = m.groupValues[2].lowercase(Locale.US)
            val item = when (u) {
                "gal", "gallon", "gallons" -> SmartItem.UnitConversion(UnitCategory.VOLUME, "${formatNum(num)} gal", "${formatNum(num * 3.78541)} L", "${formatNum(num * 3.78541)} L")
                "l", "liter", "liters", "litre", "litres" -> SmartItem.UnitConversion(UnitCategory.VOLUME, "${formatNum(num)} L", "${formatNum(num * 0.264172)} gal", "${formatNum(num * 0.264172)} gal")
                "ml" -> SmartItem.UnitConversion(UnitCategory.VOLUME, "${formatNum(num)} ml", "${formatNum(num * 0.033814)} fl oz", "${formatNum(num * 0.033814)} fl oz")
                else -> null
            }
            if (item != null) addItem(item)
        }

        return out
    }

    // -------------------------------------------------------------------------
    // Offline-First Currency Detection
    // -------------------------------------------------------------------------
    private val SYMBOL_CURRENCY_REGEX = Regex(
        """(?<![A-Za-z0-9])(US\$|S\$|A\$|C\$|HK\$|NT\$|CN¥|RM|Rp\.?|\$|€|£|¥|￥|₩|฿|₱|₹|₫)\s*(\d{1,3}(?:[.,]\d{3})*(?:[.,]\d{1,2})?|\d+(?:[.,]\d{1,2})?)(?![A-Za-z0-9])"""
    )

    private val ISO_CODES_PATTERN = "USD|IDR|EUR|JPY|GBP|SGD|MYR|KRW|CNY|SAR|AED|AUD|CAD|CHF|THB|PHP|VND|INR|TWD|HKD|NZD|TRY|BRL|MXN|RUB"
    private val ISO_PREFIX_REGEX = Regex(
        """(?<![A-Za-z0-9])($ISO_CODES_PATTERN)\s+(\d{1,3}(?:[.,]\d{3})*(?:[.,]\d{1,2})?|\d+(?:[.,]\d{1,2})?)(?![A-Za-z0-9])"""
    )
    private val ISO_SUFFIX_REGEX = Regex(
        """(?<![A-Za-z0-9])(\d{1,3}(?:[.,]\d{3})*(?:[.,]\d{1,2})?|\d+(?:[.,]\d{1,2})?)\s+($ISO_CODES_PATTERN)(?![A-Za-z0-9])"""
    )

    fun extractCurrencyConversions(
        text: String,
        targetCurrencyCode: String,
        rateTable: CurrencyRateManager.RateTable
    ): List<SmartItem.CurrencyConversion> {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<SmartItem.CurrencyConversion>()
        val seen = HashSet<String>()

        fun tryAdd(code: String, rawNum: String) {
            val amount = parseMoneyAmount(rawNum, code) ?: return
            val result = CurrencyRateManager.convertOffline(amount, code, targetCurrencyCode, rateTable) ?: return
            val item = SmartItem.CurrencyConversion(result)
            if (seen.add(item.dedupeKey)) {
                out.add(item)
            }
        }

        for (m in SYMBOL_CURRENCY_REGEX.findAll(text)) {
            val sym = m.groupValues[1]
            val num = m.groupValues[2]
            val code = mapSymbolToCurrency(sym) ?: continue
            tryAdd(code, num)
        }
        for (m in ISO_PREFIX_REGEX.findAll(text)) {
            tryAdd(m.groupValues[1], m.groupValues[2])
        }
        for (m in ISO_SUFFIX_REGEX.findAll(text)) {
            tryAdd(m.groupValues[2], m.groupValues[1])
        }
        return out
    }

    private fun mapSymbolToCurrency(symbol: String): String? = when (symbol) {
        "$", "US$" -> "USD"
        "S$" -> "SGD"
        "A$" -> "AUD"
        "C$" -> "CAD"
        "HK$" -> "HKD"
        "NT$" -> "TWD"
        "€" -> "EUR"
        "£" -> "GBP"
        "¥", "￥" -> "JPY"
        "CN¥" -> "CNY"
        "₩" -> "KRW"
        "Rp", "Rp." -> "IDR"
        "RM" -> "MYR"
        "฿" -> "THB"
        "₱" -> "PHP"
        "₹" -> "INR"
        "₫" -> "VND"
        else -> null
    }

    /**
     * Parses localized currency numbers accurately:
     * - "250.000" (IDR/VND/EUR thousands) -> 250000.0
     * - "1.250,50" (European decimal) -> 1250.50
     * - "4,800" / "1,250.50" (US/JPY thousands) -> 4800.0 / 1250.50
     * - "49.99" -> 49.99
     */
    fun parseMoneyAmount(raw: String, currencyCode: String): Double? {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return null
        val hasComma = cleaned.contains(',')
        val hasDot = cleaned.contains('.')
        val normalized = when {
            hasComma && hasDot -> {
                // Whichever separator appears LAST is the decimal separator
                if (cleaned.lastIndexOf(',') > cleaned.lastIndexOf('.')) {
                    cleaned.replace(".", "").replace(',', '.')
                } else {
                    cleaned.replace(",", "")
                }
            }
            hasComma -> {
                val afterComma = cleaned.substringAfterLast(',')
                if (afterComma.length == 3) {
                    cleaned.replace(",", "")
                } else {
                    cleaned.replace(',', '.')
                }
            }
            hasDot -> {
                val dotCount = cleaned.count { it == '.' }
                val afterDot = cleaned.substringAfterLast('.')
                if (dotCount > 1 || (afterDot.length == 3 && currencyCode in setOf("IDR", "VND", "EUR", "BRL", "TRY"))) {
                    cleaned.replace(".", "")
                } else {
                    cleaned
                }
            }
            else -> cleaned
        }
        return normalized.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
    }

    // -------------------------------------------------------------------------
    // Unified Extraction across Text / TextBlockResults
    // -------------------------------------------------------------------------
    fun extractAll(text: String, config: DetectionConfig): List<SmartItem> {
        if (text.isBlank()) return emptyList()
        val items = ArrayList<SmartItem>()
        if (config.detectEmails) items.addAll(extractEmails(text))
        if (config.detectPhones) items.addAll(extractPhones(text))
        if (config.detectUnits) items.addAll(extractUnitConversions(text))
        if (config.detectCurrencies) {
            items.addAll(extractCurrencyConversions(text, config.targetCurrencyCode, config.rateTable))
        }
        return deduplicateAndSort(items)
    }

    fun extractFromBlocks(blocks: List<TextBlockResult>, config: DetectionConfig): List<SmartItem> {
        if (blocks.isEmpty()) return emptyList()
        val items = ArrayList<SmartItem>()
        for (block in blocks) {
            items.addAll(extractAll(block.text, config))
        }
        return deduplicateAndSort(items)
    }

    private fun deduplicateAndSort(items: List<SmartItem>): List<SmartItem> {
        if (items.isEmpty()) return emptyList()
        val seen = HashSet<String>(items.size)
        val out = ArrayList<SmartItem>(items.size)
        for (item in items) {
            if (seen.add(item.dedupeKey)) out.add(item)
        }
        out.sortBy { it.priorityRank }
        return out
    }

    // -------------------------------------------------------------------------
    // Safe Intent Dispatchers (100% compatible with Overlay & Assistant modes)
    // -------------------------------------------------------------------------
    fun openEmailComposer(context: Context, email: String): Boolean {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(email)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(
                Intent.createChooser(intent, context.getString(R.string.smart_action_send_email))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        }.getOrElse {
            Toast.makeText(context, context.getString(R.string.overlay_no_app_for_link), Toast.LENGTH_SHORT).show()
            false
        }
    }

    fun openDialer(context: Context, dialNumber: String): Boolean {
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(dialNumber)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrElse {
            Toast.makeText(context, context.getString(R.string.overlay_no_app_for_link), Toast.LENGTH_SHORT).show()
            false
        }
    }

    private fun parseSimpleDecimal(raw: String): Double? {
        return raw.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    private fun formatNum(value: Double): String {
        val rounded = (value * 10.0).roundToInt() / 10.0
        return if (abs(rounded - rounded.toInt()) < 0.0001) {
            rounded.toInt().toString()
        } else {
            String.format(Locale.US, "%.1f", rounded)
        }
    }
}
