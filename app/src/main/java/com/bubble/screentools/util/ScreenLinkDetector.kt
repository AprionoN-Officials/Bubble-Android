package com.bubble.screentools.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.bubble.screentools.R
import com.bubble.screentools.model.TextBlockResult
import java.net.URI

/**
 * Pure-Kotlin safe URL & link detector for on-screen OCR / Accessibility text blocks.
 * - Detects explicit http:// and https:// URLs as well as bare domains with known public TLDs.
 * - Rejects unsafe schemes (javascript:, file:, intent:, content:, data:), email addresses,
 *   software versions (v1.1.0), and local filenames (photo.png, archive.zip).
 * - Launches links safely with FLAG_ACTIVITY_NEW_TASK (compatible with both Assistant Activity
 *   and Accessibility WindowManager Overlay modes).
 */
object ScreenLinkDetector {

    data class DetectedLink(
        val displayUrl: String,
        val normalizedUrl: String,
        val host: String,
        val startIndex: Int,
        val endIndex: Int
    )

    private val UNSAFE_SCHEMES = setOf(
        "javascript:", "file:", "intent:", "content:", "data:", "vbscript:", "about:"
    )

    private val BLOCKED_FILE_EXTENSIONS = setOf(
        "png", "jpg", "jpeg", "gif", "webp", "bmp", "svg", "ico",
        "pdf", "apk", "aab", "zip", "rar", "7z", "tar", "gz",
        "json", "csv", "txt", "xml", "yml", "yaml", "md", "log",
        "traineddata", "mp3", "mp4", "mkv", "wav", "ogg", "avi",
        "kt", "java", "py", "js", "ts", "css", "html", "htm", "exe", "dll", "so", "doc", "docx", "xls", "xlsx", "ppt", "pptx"
    )

    private val VALID_PUBLIC_TLDS = setOf(
        "com", "org", "net", "io", "id", "co", "edu", "gov", "dev", "app", "ai", "gg", "me",
        "tv", "xyz", "info", "biz", "uk", "jp", "kr", "de", "fr", "cn", "sg", "my", "au", "ca",
        "us", "eu", "be", "ly", "to", "cc", "sh", "so", "site", "online", "store", "tech", "cloud",
        "news", "page", "link", "live", "pro", "in", "ru", "br", "es", "it", "nl", "pl", "se",
        "ch", "at", "tw", "hk", "vn", "th", "ph", "nz", "mx", "ar", "cl", "pe", "tr", "ua",
        "moe", "wiki", "blog", "shop", "club", "fun", "lol", "top", "vip", "world", "space",
        "design", "studio", "games", "game", "art", "music", "video", "media", "press",
        "ac", "go", "or", "sch", "web", "watch", "bio", "fm", "click", "today", "asia",
        "bz", "gl", "gd", "cx", "vc", "im", "is", "la", "li", "nu", "ws", "cz", "dk", "fi",
        "no", "pt", "ro", "sk", "hu", "gr", "il", "za", "ae", "sa", "eg", "ng", "ke", "pk",
        "bd", "lk", "gy", "mp", "re"
    )

    /**
     * Well-known short/1-letter bare domains frequently rendered in social apps (e.g. Facebook cards
     * showing "X.COM", "T.CO", "FB.WATCH", "S.ID", "M.ME") without scheme or path.
     */
    private val KNOWN_SHORT_DOMAINS = setOf(
        "x.com", "t.co", "g.co", "a.co", "q.com", "m.me", "s.id", "v.gd", "is.gd",
        "fb.me", "fb.gg", "fb.watch", "wa.me", "youtu.be", "bit.ly", "lnkd.in",
        "rb.gy", "ow.ly", "j.mp", "g.page", "t.me"
    )

    // Matches explicit http(s):// URLs OR bare domain.tld(/path)? tokens
    private val URL_CANDIDATE_REGEX = Regex(
        pattern = """(?i)(?:https?://[^\s<>"'`]+)|(?<![@\w/])(?:www\.)?[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+\.[a-z]{2,15}(?::\d{2,5})?(?:/[^\s<>"'`]*)?|(?<![@\w/])[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.[a-z]{2,15}(?::\d{2,5})?(?:/[^\s<>"'`]*)?"""
    )

    fun extractLinks(text: String): List<DetectedLink> {
        val all = extractAllLinkOccurrencesRaw(repairOcrUrlSpacing(text))
        if (all.isEmpty()) return emptyList()
        val found = ArrayList<DetectedLink>(all.size)
        val seen = HashSet<String>(all.size)
        for (link in all) {
            val dedupeKey = link.normalizedUrl.lowercase().trimEnd('/')
            if (seen.add(dedupeKey)) {
                found.add(link)
            }
        }
        return found
    }

    /**
     * Returns every safe URL occurrence in [text] (without deduplication) with exact character offsets
     * matching [text] directly so rich text views can highlight and make repeated URLs clickable.
     */
    fun extractAllLinkOccurrences(text: String): List<DetectedLink> {
        if (text.isBlank()) return emptyList()
        return extractAllLinkOccurrencesRaw(text)
    }

    private fun extractAllLinkOccurrencesRaw(text: String): List<DetectedLink> {
        if (text.isBlank()) return emptyList()
        val found = ArrayList<DetectedLink>()

        for (match in URL_CANDIDATE_REGEX.findAll(text)) {
            val rawStart = match.range.first
            val rawToken = match.value

            // Inspect the contiguous non-whitespace prefix right before the match to reject
            // emails with subdomains (e.g. user@sub.example.org) and unsafe URI schemes
            // including data:text/html,https://... or javascript:https://...
            var tokenStart = rawStart
            while (tokenStart > 0) {
                val ch = text[tokenStart - 1]
                if (ch.isWhitespace() || ch == '(' || ch == '[' || ch == '{' || ch == '<' || ch == '"' || ch == '\'') {
                    break
                }
                tokenStart--
            }
            val tokenPrefix = text.substring(tokenStart, rawStart).lowercase()
            if (tokenPrefix.contains('@')) continue
            if (rawToken.contains('@') && !rawToken.startsWith("http://", true) && !rawToken.startsWith("https://", true)) {
                continue
            }
            if (UNSAFE_SCHEMES.any { tokenPrefix.startsWith(it) || tokenPrefix.contains(it) }) {
                continue
            }

            val cleaned = trimTrailingPunctuation(rawToken)
            if (cleaned.length < 4) continue

            val hasScheme = cleaned.startsWith("http://", ignoreCase = true) ||
                cleaned.startsWith("https://", ignoreCase = true)

            val normalized = if (hasScheme) {
                val schemeEnd = cleaned.indexOf("://")
                cleaned.substring(0, schemeEnd).lowercase() + cleaned.substring(schemeEnd)
            } else {
                "https://$cleaned"
            }

            val parsedUri = parseSafeUri(normalized) ?: continue
            val scheme = parsedUri.scheme?.lowercase() ?: continue
            if (scheme != "http" && scheme != "https") continue

            val host = parsedUri.host?.lowercase()?.trimEnd('.') ?: continue
            if (host.isBlank() || !host.contains('.')) continue
            if (host.startsWith('.') || host.contains("..")) continue

            val isIpv4 = isValidIpv4Host(host)
            if (isIpv4) {
                // Only accept IPv4 hosts when an explicit http:// or https:// scheme was present
                if (!hasScheme) continue
            } else {
                val labels = host.split('.')
                val tld = labels.lastOrNull().orEmpty()
                if (tld.length < 2 || !tld.all { it in 'a'..'z' }) continue

                if (!hasScheme) {
                    // Reject common local filenames (photo.png, data.json, model.traineddata)
                    if (tld in BLOCKED_FILE_EXTENSIONS) continue
                    // Reject version-like tokens (e.g. v1.1.0 or 2.0.com where first label is digits-only and no path/www)
                    if (labels.all { it.all { ch -> ch.isDigit() } }) continue
                    // Require recognized TLD for bare domains to prevent OCR prose false positives
                    if (tld !in VALID_PUBLIC_TLDS) continue
                    // Reject very short ambiguous bare tokens like "a.to" unless it's a known short domain (e.g. x.com, t.co, s.id)
                    val baseDomain = labels.dropLast(1).lastOrNull().orEmpty()
                    if (baseDomain.length < 2 &&
                        host !in KNOWN_SHORT_DOMAINS &&
                        !cleaned.startsWith("www.", true) &&
                        !cleaned.contains('/')
                    ) {
                        continue
                    }
                }
            }

            found.add(
                DetectedLink(
                    displayUrl = cleaned,
                    normalizedUrl = normalized,
                    host = host,
                    startIndex = rawStart,
                    endIndex = rawStart + cleaned.length
                )
            )
        }
        return found
    }

    /**
     * Repairs common OCR whitespace glitches inside URLs without altering ordinary prose:
     * - "https: //github.com/..." -> "https://github.com/..."
     * - "t.me /BubbleAndroid" or "t.me/ BubbleAndroid" -> "t.me/BubbleAndroid"
     * - "github.com /user/repo" -> "github.com/user/repo"
     */
    fun repairOcrUrlSpacing(text: String): String {
        if (text.isBlank()) return text
        var out = text
        // 1. Repair spaces inside explicit scheme ("https: //foo" or "https:// foo")
        out = out.replace(OCR_SCHEME_SPACE_REGEX, "$1://")
        // 1b. Repair OCR space right after "www." ("www. example.org" -> "www.example.org")
        out = out.replace(OCR_WWW_SPACE_REGEX, "$1.$2")
        // 2. Repair OCR space right after a dot inside explicit scheme or www. hosts ("https://github. com" -> "https://github.com")
        out = OCR_SCHEME_HOST_DOT_SPACE_REGEX.replace(out) { m ->
            val prefix = m.groupValues[1]
            val tld = m.groupValues[2]
            if (tld.lowercase() in VALID_PUBLIC_TLDS) "$prefix.$tld" else m.value
        }
        // 3. Repair OCR space directly before/after slash after a valid domain.tld (e.g., "t.me /BubbleAndroid")
        out = OCR_DOMAIN_SLASH_SPACE_REGEX.replace(out) { m ->
            val host = m.groupValues[1]
            val tld = host.substringAfterLast('.').lowercase()
            val pathPart = m.groupValues[2]
            if (tld in VALID_PUBLIC_TLDS || host.lowercase() in KNOWN_SHORT_DOMAINS) {
                "$host/$pathPart"
            } else {
                m.value
            }
        }
        return out
    }

    data class SpatialTextFragment(
        val text: String,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) {
        val height: Float get() = (bottom - top).coerceAtLeast(16f)
        val centerY: Float get() = (top + bottom) * 0.5f
    }

    /**
     * Spatial line-wrap stitching for OCR / Accessibility blocks:
     * Reassembles URLs wrapped across adjacent lines (including mid-word wraps like
     * "https://github.com/AprionoN-" + "Officials/Bubble-Android/releases" or
     * "https://github.com/AprionoN-Official" + "s/Bubble-Android") before link extraction,
     * and suppresses truncated prefix duplicates when a full stitched URL exists.
     */
    fun extractLinksFromBlocks(blocks: List<TextBlockResult>): List<DetectedLink> {
        if (blocks.isEmpty()) return emptyList()
        return extractLinksFromSpatialFragments(
            blocks.map {
                SpatialTextFragment(
                    text = it.text,
                    left = it.boundingBox.left,
                    top = it.boundingBox.top,
                    right = it.boundingBox.right,
                    bottom = it.boundingBox.bottom
                )
            }
        )
    }

    fun extractLinksFromSpatialFragments(fragments: List<SpatialTextFragment>): List<DetectedLink> {
        if (fragments.isEmpty()) return emptyList()

        val sorted = fragments
            .filter { it.text.isNotBlank() }
            .sortedWith(compareBy<SpatialTextFragment> { it.top }.thenBy { it.left })

        val stitchedTexts = stitchWrappedUrlFragments(sorted)
        val deduped = ArrayList<DetectedLink>(stitchedTexts.size)
        val seen = HashSet<String>(stitchedTexts.size)
        for (lineText in stitchedTexts) {
            for (link in extractLinks(lineText)) {
                val key = link.normalizedUrl.lowercase().trimEnd('/')
                if (seen.add(key)) {
                    deduped.add(link)
                }
            }
        }
        return deduped
    }

    /**
     * Pure spatial stitcher for consecutive text fragments that form a line-wrapped URL.
     * Exposed publicly for deterministic JVM regression testing.
     */
    fun stitchWrappedUrlFragments(sortedFragments: List<SpatialTextFragment>): List<String> {
        if (sortedFragments.isEmpty()) return emptyList()
        val out = ArrayList<String>(sortedFragments.size)
        var i = 0
        while (i < sortedFragments.size) {
            var currentText = repairOcrUrlSpacing(sortedFragments[i].text.trim())
            var prevFrag = sortedFragments[i]
            var j = i + 1

            while (j < sortedFragments.size) {
                val nextFrag = sortedFragments[j]
                val nextText = repairOcrUrlSpacing(nextFrag.text.trim())
                if (nextText.isEmpty()) {
                    j++
                    continue
                }

                val avgHeight = (prevFrag.height + nextFrag.height) * 0.5f
                val verticalGap = nextFrag.top - prevFrag.bottom
                val sameLineHorizontally = kotlin.math.abs(nextFrag.centerY - prevFrag.centerY) <= avgHeight * 0.65f &&
                    nextFrag.left >= prevFrag.right - avgHeight * 0.6f &&
                    nextFrag.left <= prevFrag.right + avgHeight * 2.5f
                val wrappedBelow = verticalGap in (-avgHeight * 0.5f)..(avgHeight * 2.0f) &&
                    nextFrag.left <= prevFrag.right + avgHeight * 1.5f

                if ((sameLineHorizontally || wrappedBelow) && shouldStitchUrlFragments(currentText, nextText, sameLineHorizontally)) {
                    currentText = currentText.trimEnd() + nextText
                    prevFrag = nextFrag
                    j++
                } else {
                    break
                }
            }
            out.add(currentText)
            i = j
        }
        return out
    }

    private fun shouldStitchUrlFragments(prevText: String, nextText: String, sameLine: Boolean): Boolean {
        val prevLastToken = prevText.trimEnd().substringAfterLast(' ').substringAfterLast('\n')
        if (prevLastToken.length < 4) return false

        val prevEndsWithUrlCandidate =
            prevLastToken.startsWith("http://", ignoreCase = true) ||
                prevLastToken.startsWith("https://", ignoreCase = true) ||
                prevLastToken.startsWith("www.", ignoreCase = true) ||
                extractLinks(prevLastToken).isNotEmpty()
        if (!prevEndsWithUrlCandidate) return false

        val nextFirstToken = nextText.trimStart().substringBefore(' ').substringBefore('\n')
        if (nextFirstToken.isEmpty()) return false
        // Do not glue two separate full URLs together!
        if (nextFirstToken.startsWith("http://", true) || nextFirstToken.startsWith("https://", true)) return false
        if (extractLinks(nextFirstToken).isNotEmpty() && !nextFirstToken.startsWith("/")) return false

        // Same-line horizontal split like "t.me" + "/BubbleAndroid"
        if (sameLine && nextFirstToken.startsWith("/")) return true

        val prevHasOpenContinuation = prevLastToken.last() in setOf('-', '/', '_', '?', '&', '=', '%', '.', '#', '~', ':')
        val prevInUrlPath = prevLastToken.indexOf("://").let { idx ->
            if (idx >= 0) prevLastToken.indexOf('/', idx + 3) >= 0 else prevLastToken.contains('/')
        }
        val nextLooksLikePathContinuation = nextFirstToken.contains('/') ||
            nextFirstToken.contains('?') ||
            nextFirstToken.contains('&') ||
            nextFirstToken.contains('=') ||
            nextFirstToken.contains('_') ||
            nextFirstToken.startsWith("-") ||
            (prevInUrlPath && nextFirstToken.contains('-')) ||
            (prevHasOpenContinuation && URL_CONTINUATION_TOKEN_REGEX.matches(nextFirstToken))

        // Mid-word wrap right inside a path segment: e.g. ".../AprionoN-Official" + "s/Bubble-Android"
        return nextLooksLikePathContinuation && URL_CONTINUATION_TOKEN_REGEX.matches(nextFirstToken)
    }

    private val OCR_SCHEME_SPACE_REGEX = Regex("""(?i)\b(https?)\s*:\s*/\s*/\s*""")
    private val OCR_WWW_SPACE_REGEX = Regex("""(?i)\b(www)\s*\.\s+([a-z0-9])""")
    private val OCR_SCHEME_HOST_DOT_SPACE_REGEX = Regex(
        """(?i)((?:https?://|www\.)[a-z0-9-]+(?:\.[a-z0-9-]+)*)\s*\.\s*([a-z]{2,15})(?=$|[\s/?#:,;)\]])"""
    )
    private val OCR_DOMAIN_SLASH_SPACE_REGEX = Regex(
        """(?i)(?<![@\w/])((?:www\.)?[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)*\.[a-z]{2,15})\s*/\s*([A-Za-z0-9._~:/?#\[\]@!$&'()*+,;=%-]+)"""
    )
    private val URL_CONTINUATION_TOKEN_REGEX = Regex("""^[A-Za-z0-9._~:/?#\[\]@!$&'()*+,;=%-]+$""")

    fun containsLink(text: String): Boolean = extractLinks(text).isNotEmpty()

    /**
     * Returns true when the text consists almost entirely of detected link(s)
     * (used to adapt Select Text action labels cleanly to "Copy Link").
     */
    fun isPrimarilyLink(text: String): Boolean {
        val compact = text.trim()
        if (compact.isEmpty()) return false
        val links = extractAllLinkOccurrences(compact)
        if (links.isEmpty()) return false
        val linkChars = links.sumOf { it.displayUrl.length }
        val nonWsChars = compact.count { !it.isWhitespace() }.coerceAtLeast(1)
        return linkChars.toFloat() / nonWsChars.toFloat() >= 0.72f
    }

    fun openLink(context: Context, normalizedUrl: String): Boolean {
        val trimmed = normalizedUrl.trim()
        val parsed = parseSafeUri(trimmed) ?: return false
        val scheme = parsed.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return false

        val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(
            viewIntent,
            context.getString(R.string.overlay_pick_app_open_title)
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(chooser)
            true
        }.getOrElse {
            runCatching {
                context.startActivity(viewIntent)
                true
            }.onFailure {
                Toast.makeText(
                    context,
                    context.getString(R.string.overlay_no_app_for_link),
                    Toast.LENGTH_SHORT
                ).show()
            }.getOrDefault(false)
        }
    }

    private fun parseSafeUri(url: String): URI? {
        runCatching { URI(url) }.getOrNull()?.let { return it }
        // Encode brackets/braces/pipes that commonly appear unencoded in e-commerce/PHP query params
        val escaped = buildString(url.length + 12) {
            for (ch in url) {
                when (ch) {
                    '[' -> append("%5B")
                    ']' -> append("%5D")
                    '{' -> append("%7B")
                    '}' -> append("%7D")
                    '|' -> append("%7C")
                    '^' -> append("%5E")
                    '\\' -> append("%5C")
                    else -> append(ch)
                }
            }
        }
        return runCatching { URI(escaped) }.getOrNull()
    }

    private fun isValidIpv4Host(host: String): Boolean {
        val octets = host.split('.')
        if (octets.size != 4) return false
        return octets.all { part ->
            if (part.isEmpty() || part.length > 3 || !part.all { it.isDigit() }) return@all false
            val num = part.toIntOrNull() ?: return@all false
            num in 0..255
        }
    }

    private fun trimTrailingPunctuation(token: String): String {
        var result = token
        while (result.isNotEmpty()) {
            val last = result.last()
            val shouldTrim = when (last) {
                '.', ',', ';', ':', '!', '?', '"', '\'', '>' -> true
                ')' -> result.count { it == ')' } > result.count { it == '(' }
                ']' -> result.count { it == ']' } > result.count { it == '[' }
                '}' -> result.count { it == '}' } > result.count { it == '{' }
                else -> false
            }
            if (shouldTrim) {
                result = result.dropLast(1)
            } else {
                break
            }
        }
        return result
    }
}
