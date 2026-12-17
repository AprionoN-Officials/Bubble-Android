package com.bubble.screentools.translation.byor

import android.graphics.Bitmap
import android.graphics.RectF
import android.util.Base64
import com.bubble.screentools.model.TranslatedBlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

/**
 * Lightweight, zero-dependency HTTP client for BYOR (Bring Your Own Request) Online Translation (Issue #22).
 * - Enforces HTTPS by default; allows HTTP only for explicit local LAN / localhost opt-in.
 * - Safely JSON-escapes {{text}} and supports Smart Batching to avoid 15-20 separate HTTP calls per screen.
 * - Evaluates simple dot/index JSONPath expressions (e.g. choices[0].message.content, translations[0].text).
 */
object ByorTranslationClient {

    data class ByorResult(
        val success: Boolean,
        val translatedTexts: List<String> = emptyList(),
        val httpCode: Int = 0,
        val latencyMs: Long = 0L,
        val errorMessage: String? = null
    )

    data class UrlValidationResult(
        val valid: Boolean,
        val reason: String? = null
    )

    data class ModelListResult(
        val success: Boolean,
        val models: List<String> = emptyList(),
        val errorMessage: String? = null
    )

    fun validateEndpointUrl(rawUrl: String, allowCleartextLocal: Boolean): UrlValidationResult {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return UrlValidationResult(false, "Endpoint URL is empty")
        val uri = runCatching {
            URI(trimmed.replace("{{api_key}}", "placeholder").replace("{{model}}", "model"))
        }.getOrNull() ?: return UrlValidationResult(false, "Malformed URL")
        val scheme = uri.scheme?.lowercase() ?: return UrlValidationResult(false, "Missing URL scheme")
        val host = uri.host?.lowercase() ?: return UrlValidationResult(false, "Missing host")

        return when (scheme) {
            "https" -> UrlValidationResult(true)
            "http" -> {
                if (!allowCleartextLocal) {
                    UrlValidationResult(false, "HTTPS required (enable Local LAN HTTP for local servers)")
                } else if (isPrivateOrLocalHost(host)) {
                    UrlValidationResult(true)
                } else {
                    UrlValidationResult(false, "Cleartext HTTP is only allowed for localhost or private LAN IPs")
                }
            }
            else -> UrlValidationResult(false, "Unsupported URL scheme: $scheme")
        }
    }

    internal fun isPrivateOrLocalHost(host: String): Boolean {
        val clean = host.trim().lowercase()
        if (clean == "localhost" || clean == "127.0.0.1" || clean == "10.0.2.2" || clean == "::1") {
            return true
        }
        if (clean.endsWith(".local")) return true
        val parts = clean.split(".")
        if (parts.size == 4) {
            val nums = parts.map { it.toIntOrNull() ?: return false }
            if (nums.any { it !in 0..255 }) return false
            if (nums[0] == 10) return true
            if (nums[0] == 192 && nums[1] == 168) return true
            if (nums[0] == 172 && nums[1] in 16..31) return true
        }
        return false
    }

    suspend fun translateBatch(
        profile: ByorProfile,
        apiKey: String,
        texts: List<String>,
        sourceLang: String,
        targetLang: String
    ): ByorResult = withContext(Dispatchers.IO) {
        if (texts.isEmpty()) return@withContext ByorResult(true, emptyList())
        val validation = validateEndpointUrl(profile.endpointUrl, profile.allowCleartextLocal)
        if (!validation.valid) {
            return@withContext ByorResult(false, errorMessage = validation.reason)
        }

        val startedAt = System.currentTimeMillis()
        if (texts.size == 1) {
            val single = executeWithTransientRetry(profile, apiKey, texts[0], sourceLang, targetLang)
            return@withContext single.copy(latencyMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L))
        }

        // Smart Batching: pack up to maxBatchBlocks into 1 HTTP request using unique delimiter lines
        val results = ArrayList<String>(texts.size)
        val chunks = texts.chunked(profile.maxBatchBlocks.coerceIn(1, 24))
        for (chunk in chunks) {
            coroutineContext.ensureActive()
            val joined = buildBatchPayload(chunk)
            val batchResp = executeWithTransientRetry(profile, apiKey, joined, sourceLang, targetLang)
            if (!batchResp.success || batchResp.translatedTexts.isEmpty()) {
                return@withContext batchResp.copy(latencyMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L))
            }
            val parsed = parseBatchResponse(batchResp.translatedTexts[0], chunk.size)
            if (parsed != null) {
                results.addAll(parsed)
            } else {
                // Fallback to per-block calls if a custom endpoint strips delimiter markers
                for (item in chunk) {
                    coroutineContext.ensureActive()
                    val one = executeWithTransientRetry(profile, apiKey, item, sourceLang, targetLang)
                    if (!one.success || one.translatedTexts.isEmpty()) {
                        return@withContext one.copy(latencyMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L))
                    }
                    results.add(one.translatedTexts[0])
                }
            }
        }
        ByorResult(
            success = true,
            translatedTexts = results,
            httpCode = 200,
            latencyMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
        )
    }

    fun supportsVisionContext(preset: ByorPresetType): Boolean =
        preset == ByorPresetType.GEMINI || preset == ByorPresetType.OPENAI_COMPATIBLE

    data class VisionDetectedBubble(
        val originalText: String,
        val translatedText: String,
        val xPct: Float,
        val yPct: Float,
        val wPct: Float,
        val hPct: Float
    )

    data class VisionDetectResult(
        val success: Boolean,
        val items: List<VisionDetectedBubble> = emptyList(),
        val httpCode: Int = 0,
        val latencyMs: Long = 0L,
        val errorMessage: String? = null
    )

    /**
     * Compresses a manga panel bitmap to a crisp, token-efficient JPEG (<= 1024px longest edge, quality 78%).
     * Keeps stylized manga lettering and visual scene cues readable for Vision OCR + translation.
     */
    fun encodePanelBitmapToBase64Jpeg(
        bitmap: Bitmap,
        maxEdgePx: Int = 1024,
        jpegQuality: Int = 78
    ): String? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        val longest = max(bitmap.width, bitmap.height)
        val scaled = if (longest > maxEdgePx) {
            val ratio = maxEdgePx.toFloat() / longest.toFloat()
            val w = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
            val h = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, w, h, true)
        } else {
            bitmap
        }
        return try {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(40, 85), out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } catch (_: Throwable) {
            null
        } finally {
            if (scaled !== bitmap && !scaled.isRecycled) {
                scaled.recycle()
            }
        }
    }

    /**
     * 1-Shot Multimodal Manga Translation (Phase 3 / Issue #24).
     * Sends 1 compressed panel image + all numbered OCR bubbles in a single token-efficient JSON call
     * so AI understands scene context (objects vs names, tone, emotion) and returns natural comic dialogue.
     */
    suspend fun translateMangaWithVision(
        profile: ByorProfile,
        apiKey: String,
        panelJpegBase64: String,
        texts: List<String>,
        sourceLang: String,
        targetLang: String
    ): ByorResult = withContext(Dispatchers.IO) {
        if (texts.isEmpty()) return@withContext ByorResult(true, emptyList())
        if (!supportsVisionContext(profile.preset)) {
            return@withContext ByorResult(false, errorMessage = "Vision not supported for ${profile.preset.displayName}")
        }
        val validation = validateEndpointUrl(profile.endpointUrl, profile.allowCleartextLocal)
        if (!validation.valid) {
            return@withContext ByorResult(false, errorMessage = validation.reason)
        }

        val startedAt = System.currentTimeMillis()
        val src = sourceLang.trim().lowercase().ifBlank { "auto" }
        val tgt = targetLang.trim().lowercase().ifBlank { "id" }
        val numberedInput = JSONObject().apply {
            texts.forEachIndexed { i, s -> put(i.toString(), s) }
        }.toString()
        val prompt = buildMangaVisionPrompt(src, tgt, numberedInput)
        val effectiveModel = resolveEffectiveVisionModel(profile)
        val requestBody = buildVisionRequestBody(profile.preset, effectiveModel, prompt, panelJpegBase64)
            ?: return@withContext ByorResult(false, errorMessage = "Unsupported vision preset")

        val response = executeRawJsonWithRetry(profile, apiKey, effectiveModel, requestBody)
        val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
        if (!response.success || response.translatedTexts.isEmpty()) {
            return@withContext response.copy(latencyMs = elapsed)
        }

        val parsed = parseIndexedJsonResponse(response.translatedTexts[0], texts.size, fallbackTexts = texts)
            ?: return@withContext ByorResult(
                success = false,
                httpCode = response.httpCode,
                latencyMs = elapsed,
                errorMessage = "Could not parse Manga Vision JSON output"
            )

        ByorResult(
            success = true,
            translatedTexts = parsed,
            httpCode = response.httpCode,
            latencyMs = elapsed
        )
    }

    /**
     * Fallback 1-Shot Vision OCR + Translation when local OCR fails to detect stylized/handwritten manga fonts.
     * Returns detected bubbles with percentage bounding boxes relative to the cropped panel image.
     */
    suspend fun detectAndTranslateMangaWithVision(
        profile: ByorProfile,
        apiKey: String,
        panelJpegBase64: String,
        sourceLang: String,
        targetLang: String
    ): VisionDetectResult = withContext(Dispatchers.IO) {
        if (!supportsVisionContext(profile.preset)) {
            return@withContext VisionDetectResult(false, errorMessage = "Vision not supported for ${profile.preset.displayName}")
        }
        val validation = validateEndpointUrl(profile.endpointUrl, profile.allowCleartextLocal)
        if (!validation.valid) {
            return@withContext VisionDetectResult(false, errorMessage = validation.reason)
        }
        val startedAt = System.currentTimeMillis()
        val src = sourceLang.trim().lowercase().ifBlank { "auto" }
        val tgt = targetLang.trim().lowercase().ifBlank { "id" }
        val prompt = buildMangaVisionDetectPrompt(src, tgt)
        val effectiveModel = resolveEffectiveVisionModel(profile)
        val requestBody = buildVisionRequestBody(profile.preset, effectiveModel, prompt, panelJpegBase64)
            ?: return@withContext VisionDetectResult(false, errorMessage = "Unsupported vision preset")

        val response = executeRawJsonWithRetry(profile, apiKey, effectiveModel, requestBody)
        val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
        if (!response.success || response.translatedTexts.isEmpty()) {
            return@withContext VisionDetectResult(
                success = false,
                httpCode = response.httpCode,
                latencyMs = elapsed,
                errorMessage = response.errorMessage
            )
        }
        val items = parseVisionDetectedItems(response.translatedTexts[0])
        if (items.isEmpty()) {
            return@withContext VisionDetectResult(
                success = false,
                httpCode = response.httpCode,
                latencyMs = elapsed,
                errorMessage = "No manga text detected by Vision"
            )
        }
        VisionDetectResult(
            success = true,
            items = items,
            httpCode = response.httpCode,
            latencyMs = elapsed
        )
    }

    fun mapVisionBubblesToTranslatedBlocks(
        items: List<VisionDetectedBubble>,
        regionBounds: RectF,
        detectedLangCode: String
    ): List<TranslatedBlock> {
        val w = regionBounds.width().coerceAtLeast(1f)
        val h = regionBounds.height().coerceAtLeast(1f)
        return items.mapNotNull { item ->
            if (item.translatedText.isBlank()) return@mapNotNull null
            val left = regionBounds.left + (item.xPct / 100f) * w
            val top = regionBounds.top + (item.yPct / 100f) * h
            val right = (left + (item.wPct / 100f) * w).coerceAtMost(regionBounds.right)
            val bottom = (top + (item.hPct / 100f) * h).coerceAtMost(regionBounds.bottom)
            if (right <= left + 4f || bottom <= top + 4f) return@mapNotNull null
            TranslatedBlock(
                originalText = item.originalText.ifBlank { item.translatedText },
                translatedText = item.translatedText,
                detectedLangCode = detectedLangCode,
                boundingBox = RectF(left, top, right, bottom)
            )
        }
    }

    private fun resolveEffectiveVisionModel(profile: ByorProfile): String {
        return profile.modelName.trim().ifBlank {
            if (profile.preset == ByorPresetType.GEMINI) "gemini-2.5-flash" else "gpt-4o-mini"
        }
    }

    private fun buildVisionRequestBody(
        preset: ByorPresetType,
        effectiveModel: String,
        prompt: String,
        panelJpegBase64: String
    ): String? = when (preset) {
        ByorPresetType.GEMINI -> JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().apply {
                put("parts", JSONArray().apply {
                    put(JSONObject().put("text", prompt))
                    put(JSONObject().put("inline_data", JSONObject().apply {
                        put("mime_type", "image/jpeg")
                        put("data", panelJpegBase64)
                    }))
                })
            }))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.2)
                put("responseMimeType", "application/json")
            })
        }.toString()

        ByorPresetType.OPENAI_COMPATIBLE -> JSONObject().apply {
            put("model", effectiveModel)
            put("temperature", 0.2)
            put("response_format", JSONObject().put("type", "json_object"))
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("content", JSONArray().apply {
                    put(JSONObject().apply {
                        put("type", "text")
                        put("text", prompt)
                    })
                    put(JSONObject().apply {
                        put("type", "image_url")
                        put("image_url", JSONObject().apply {
                            put("url", "data:image/jpeg;base64,$panelJpegBase64")
                            put("detail", "auto")
                        })
                    })
                })
            }))
        }.toString()

        else -> null
    }

    internal fun buildMangaVisionPrompt(sourceLang: String, targetLang: String, numberedJson: String): String {
        return "You localize manga/comic panels from $sourceLang to $targetLang. " +
            "Look at the panel image for scene context (action, objects/weapons vs character names, speaker tone, emotion). " +
            "Local OCR may contain typos or garbled letters from stylized comic fonts—read the actual text in the image to fix OCR errors before translating. " +
            "Translate each numbered bubble into concise, natural comic dialogue matching the scene. " +
            "Keep proper nouns/skill names intact. Return ONLY a JSON object with the exact same numeric keys.\n" +
            numberedJson
    }

    internal fun buildMangaVisionDetectPrompt(sourceLang: String, targetLang: String): String {
        return "Read all speech bubbles and comic captions in this manga panel ($sourceLang -> $targetLang). " +
            "For each bubble, return its original text, concise natural $targetLang translation matching the scene, " +
            "and bounding box as percentages (0-100) of the image width/height. " +
            "Return ONLY JSON: {\"items\":[{\"orig\":\"...\",\"trans\":\"...\",\"x\":10,\"y\":15,\"w\":25,\"h\":14}]}"
    }

    internal fun parseVisionDetectedItems(rawText: String): List<VisionDetectedBubble> {
        val cleaned = stripMarkdownCodeFence(rawText)
        val firstBrace = cleaned.indexOf('{')
        val lastBrace = cleaned.lastIndexOf('}')
        if (firstBrace < 0 || lastBrace <= firstBrace) return emptyList()
        val obj = runCatching { JSONObject(cleaned.substring(firstBrace, lastBrace + 1)) }.getOrNull()
            ?: return emptyList()
        val arr = obj.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<VisionDetectedBubble>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val trans = item.optString("trans", "").trim()
            if (trans.isEmpty()) continue
            val orig = item.optString("orig", "").trim()
            val x = item.optDouble("x", Double.NaN).toFloat()
            val y = item.optDouble("y", Double.NaN).toFloat()
            val w = item.optDouble("w", Double.NaN).toFloat()
            val h = item.optDouble("h", Double.NaN).toFloat()
            if (!x.isFinite() || !y.isFinite() || !w.isFinite() || !h.isFinite()) continue
            val safeX = x.coerceIn(0f, 96f)
            val safeY = y.coerceIn(0f, 96f)
            val safeW = w.coerceIn(4f, 100f - safeX)
            val safeH = h.coerceIn(3f, 100f - safeY)
            out.add(VisionDetectedBubble(orig, trans, safeX, safeY, safeW, safeH))
        }
        return out
    }

    private fun stripMarkdownCodeFence(rawText: String): String {
        var cleaned = rawText.trim()
        if (cleaned.startsWith("```")) {
            cleaned = cleaned.removePrefix("```json").removePrefix("```JSON").removePrefix("```").trim()
            if (cleaned.endsWith("```")) {
                cleaned = cleaned.removeSuffix("```").trim()
            }
        }
        return cleaned
    }

    internal fun parseIndexedJsonResponse(
        rawText: String,
        expectedCount: Int,
        fallbackTexts: List<String>? = null
    ): List<String>? {
        if (expectedCount <= 0) return emptyList()
        val cleaned = stripMarkdownCodeFence(rawText)
        // Support JSONArray fallback if a model returns ["...", "..."] directly
        if (cleaned.startsWith("[")) {
            val arr = runCatching { JSONArray(cleaned) }.getOrNull()
            if (arr != null && arr.length() > 0) {
                val out = ArrayList<String>(expectedCount)
                var nonEmpty = 0
                for (i in 0 until expectedCount) {
                    val v = arr.optString(i, "").trim()
                    if (v.isNotEmpty()) {
                        nonEmpty++
                        out.add(v)
                    } else {
                        out.add(fallbackTexts?.getOrNull(i) ?: return null)
                    }
                }
                return if (nonEmpty > 0) out else null
            }
        }
        val firstBrace = cleaned.indexOf('{')
        val lastBrace = cleaned.lastIndexOf('}')
        if (firstBrace < 0 || lastBrace <= firstBrace) return null
        val jsonSlice = cleaned.substring(firstBrace, lastBrace + 1)
        val obj = runCatching { JSONObject(jsonSlice) }.getOrNull() ?: return null
        val out = ArrayList<String>(expectedCount)
        var nonEmptyCount = 0
        for (i in 0 until expectedCount) {
            val v = obj.optString(i.toString(), "").trim()
            if (v.isNotEmpty()) {
                nonEmptyCount++
                out.add(v)
            } else {
                val fb = fallbackTexts?.getOrNull(i)
                if (fb != null) out.add(fb) else return null
            }
        }
        return if (nonEmptyCount > 0) out else null
    }

    private suspend fun executeRawJsonWithRetry(
        profile: ByorProfile,
        apiKey: String,
        effectiveModel: String,
        rawJsonBody: String
    ): ByorResult {
        coroutineContext.ensureActive()
        val first = executeRawJsonRequest(profile, apiKey, effectiveModel, rawJsonBody)
        if (first.success || (first.httpCode != 429 && first.httpCode != 503)) {
            return first
        }
        delay(700L)
        coroutineContext.ensureActive()
        return executeRawJsonRequest(profile, apiKey, effectiveModel, rawJsonBody)
    }

    private fun executeRawJsonRequest(
        profile: ByorProfile,
        apiKey: String,
        effectiveModel: String,
        rawJsonBody: String
    ): ByorResult {
        var conn: HttpURLConnection? = null
        return try {
            val normalizedEndpoint = if (profile.preset == ByorPresetType.GEMINI && effectiveModel.isNotBlank() &&
                !profile.endpointUrl.contains("{{model}}")
            ) {
                profile.endpointUrl.replace(Regex("/models/[^:/?]+:generateContent"), "/models/$effectiveModel:generateContent")
            } else {
                profile.endpointUrl
            }
            val resolvedUrl = normalizedEndpoint
                .replace("{{model}}", URLEncoder.encode(effectiveModel, "UTF-8"))
                .replace("{{api_key}}", URLEncoder.encode(apiKey, "UTF-8"))

            conn = (URL(resolvedUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = profile.timeoutMs.coerceAtLeast(15_000)
                readTimeout = profile.timeoutMs.coerceAtLeast(18_000)
                doInput = true
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }

            if (profile.headersJson.isNotBlank()) {
                val headersObj = runCatching { JSONObject(profile.headersJson) }.getOrNull()
                if (headersObj != null) {
                    val keys = headersObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = headersObj.optString(k, "")
                            .replace("{{api_key}}", apiKey)
                            .replace("{{model}}", effectiveModel)
                        if (k.isNotBlank() && v.isNotBlank()) {
                            conn.setRequestProperty(k, v)
                        }
                    }
                }
            }

            conn.outputStream.use { os -> os.write(rawJsonBody.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val rawResponse = stream?.use {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText()
            }.orEmpty()

            if (code !in 200..299) {
                return ByorResult(
                    success = false,
                    httpCode = code,
                    errorMessage = "HTTP $code: ${rawResponse.take(180).replace("\n", " ")}"
                )
            }

            val extracted = extractJsonPath(rawResponse, profile.responseJsonPath)
            if (extracted.isNullOrBlank()) {
                ByorResult(false, httpCode = code, errorMessage = "Empty Vision response")
            } else {
                ByorResult(true, translatedTexts = listOf(extracted), httpCode = code)
            }
        } catch (t: Throwable) {
            ByorResult(false, errorMessage = t.message ?: t.javaClass.simpleName)
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun testConnection(
        profile: ByorProfile,
        apiKey: String,
        sourceLang: String = "en",
        targetLang: String = "id"
    ): ByorResult = translateBatch(
        profile = profile,
        apiKey = apiKey,
        texts = listOf("Hello"),
        sourceLang = sourceLang,
        targetLang = targetLang
    )

    internal fun buildBatchPayload(items: List<String>): String {
        return items.mapIndexed { idx, s -> "<<<B_$idx>>>\n$s" }.joinToString("\n")
    }

    internal fun parseBatchResponse(rawResponse: String, expectedCount: Int): List<String>? {
        if (expectedCount <= 0) return emptyList()
        val out = ArrayList<String>(expectedCount)
        for (i in 0 until expectedCount) {
            val startMarker = "<<<B_$i>>>"
            val startIdx = rawResponse.indexOf(startMarker)
            if (startIdx < 0) return null
            val contentStart = startIdx + startMarker.length
            val endIdx = if (i + 1 < expectedCount) {
                val nextIdx = rawResponse.indexOf("<<<B_${i + 1}>>>", contentStart)
                if (nextIdx < 0) return null
                nextIdx
            } else {
                rawResponse.length
            }
            out.add(rawResponse.substring(contentStart, endIdx).trim())
        }
        return out
    }

    internal fun renderTemplate(
        template: String,
        text: String,
        sourceLang: String,
        targetLang: String,
        apiKey: String,
        escapeForJson: Boolean,
        modelName: String = ""
    ): String {
        val safeText = if (escapeForJson) jsonInnerEscape(text) else text
        val safeKey = if (escapeForJson) jsonInnerEscape(apiKey) else apiKey
        val safeModel = if (escapeForJson) jsonInnerEscape(modelName.trim()) else modelName.trim()
        val src = sourceLang.trim().lowercase().ifBlank { "auto" }
        val tgt = targetLang.trim().lowercase().ifBlank { "en" }
        return template
            .replace("{{text}}", safeText)
            .replace("{{source_lang}}", src)
            .replace("{{source_lang_upper}}", src.uppercase())
            .replace("{{target_lang}}", tgt)
            .replace("{{target_lang_upper}}", tgt.uppercase())
            .replace("{{api_key}}", safeKey)
            .replace("{{model}}", safeModel)
    }

    suspend fun fetchAvailableModels(
        preset: ByorPresetType,
        endpointUrl: String,
        apiKey: String,
        allowCleartextLocal: Boolean = false
    ): ModelListResult = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (preset == ByorPresetType.GEMINI && trimmedKey.isBlank()) {
            return@withContext ModelListResult(false, errorMessage = "API key required")
        }
        val modelsUrl = when (preset) {
            ByorPresetType.GEMINI ->
                "https://generativelanguage.googleapis.com/v1beta/models?key=${URLEncoder.encode(trimmedKey, "UTF-8")}"
            ByorPresetType.OPENAI_COMPATIBLE -> deriveOpenAiModelsUrl(endpointUrl)
            else -> return@withContext ModelListResult(false, errorMessage = "Model listing not supported for ${preset.displayName}")
        }

        val validation = validateEndpointUrl(modelsUrl, allowCleartextLocal)
        if (!validation.valid) {
            return@withContext ModelListResult(false, errorMessage = validation.reason)
        }

        var conn: HttpURLConnection? = null
        try {
            conn = (URL(modelsUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                doInput = true
                if (preset == ByorPresetType.OPENAI_COMPATIBLE && trimmedKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $trimmedKey")
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText()
            }.orEmpty()
            if (code !in 200..299) {
                return@withContext ModelListResult(false, errorMessage = "HTTP $code: ${body.take(140).replace("\n", " ")}")
            }
            val parsed = when (preset) {
                ByorPresetType.GEMINI -> parseGeminiModelsJson(body)
                ByorPresetType.OPENAI_COMPATIBLE -> parseOpenAiModelsJson(body, endpointUrl)
                else -> emptyList()
            }
            if (parsed.isEmpty()) {
                ModelListResult(false, errorMessage = "No compatible models found")
            } else {
                ModelListResult(true, models = parsed)
            }
        } catch (t: Throwable) {
            ModelListResult(false, errorMessage = t.message ?: t.javaClass.simpleName)
        } finally {
            conn?.disconnect()
        }
    }

    internal fun deriveOpenAiModelsUrl(endpointUrl: String): String {
        val clean = endpointUrl.trim().ifBlank { "https://api.openai.com/v1/chat/completions" }
        val noQuery = clean.substringBefore("?")
        return when {
            noQuery.endsWith("/chat/completions") -> noQuery.removeSuffix("/chat/completions") + "/models"
            noQuery.endsWith("/completions") -> noQuery.removeSuffix("/completions") + "/models"
            noQuery.endsWith("/responses") -> noQuery.removeSuffix("/responses") + "/models"
            noQuery.endsWith("/v1") -> "$noQuery/models"
            noQuery.endsWith("/v1/") -> "${noQuery}models"
            else -> "https://api.openai.com/v1/models"
        }
    }

    internal fun parseGeminiModelsJson(rawBody: String): List<String> {
        val root = runCatching { JSONObject(rawBody) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("models") ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val methods = obj.optJSONArray("supportedGenerationMethods")
            var supportsGenerate = false
            if (methods != null) {
                for (m in 0 until methods.length()) {
                    if (methods.optString(m) == "generateContent") {
                        supportsGenerate = true
                        break
                    }
                }
            }
            if (!supportsGenerate) continue
            val id = obj.optString("name", "").removePrefix("models/").trim()
            if (id.isNotBlank() && !id.contains("embedding", ignoreCase = true) && !id.contains("aqa", ignoreCase = true)) {
                out.add(id)
            }
        }
        return out.distinct().sortedWith(
            compareByDescending<String> { it.startsWith("gemini-2.5") }
                .thenByDescending { it.startsWith("gemini-2.0") }
                .thenByDescending { it.contains("flash") }
                .thenBy { it }
        )
    }

    internal fun parseOpenAiModelsJson(rawBody: String, endpointUrl: String = ""): List<String> {
        val root = runCatching { JSONObject(rawBody) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("data") ?: return emptyList()
        val isOfficialOpenAi = endpointUrl.contains("api.openai.com", ignoreCase = true)
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val id = arr.optJSONObject(i)?.optString("id", "")?.trim().orEmpty()
            if (id.isBlank()) continue
            if (isOfficialOpenAi) {
                val low = id.lowercase()
                val isChatModel = low.startsWith("gpt-") || low.startsWith("chatgpt-") ||
                    low.startsWith("o1") || low.startsWith("o3") || low.startsWith("o4")
                val isExcluded = low.contains("realtime") || low.contains("audio") ||
                    low.contains("transcribe") || low.contains("tts") || low.contains("image")
                if (!isChatModel || isExcluded) continue
            }
            out.add(id)
        }
        return out.distinct().sortedWith(
            compareByDescending<String> { it.startsWith("gpt-4.1") || it.startsWith("gpt-4o") }
                .thenByDescending { it.contains("mini") }
                .thenBy { it }
        )
    }

    internal fun jsonInnerEscape(value: String): String {
        val quoted = JSONObject.quote(value)
        return if (quoted.length >= 2 && quoted.startsWith("\"") && quoted.endsWith("\"")) {
            quoted.substring(1, quoted.length - 1)
        } else {
            quoted
        }
    }

    internal fun extractJsonPath(rawBody: String, path: String): String? {
        val trimmedBody = rawBody.trim()
        if (trimmedBody.isEmpty()) return null
        if (path.isBlank()) return trimmedBody

        var current: Any? = when {
            trimmedBody.startsWith("{") -> runCatching { JSONObject(trimmedBody) }.getOrNull()
            trimmedBody.startsWith("[") -> runCatching { JSONArray(trimmedBody) }.getOrNull()
            else -> return trimmedBody
        } ?: return null

        val tokens = path.trim().removePrefix("$.").split(".")
        for (token in tokens) {
            if (token.isBlank()) continue
            val bracketIdx = token.indexOf('[')
            if (bracketIdx >= 0 && token.endsWith("]")) {
                val field = token.substring(0, bracketIdx)
                val index = token.substring(bracketIdx + 1, token.length - 1).toIntOrNull() ?: return null
                if (field.isNotEmpty()) {
                    current = (current as? JSONObject)?.opt(field) ?: return null
                }
                val arr = current as? JSONArray ?: return null
                if (index !in 0 until arr.length()) return null
                current = arr.opt(index)
            } else {
                current = (current as? JSONObject)?.opt(token) ?: return null
            }
        }
        return when (current) {
            null, JSONObject.NULL -> null
            is String -> current.trim()
            else -> current.toString().trim()
        }
    }

    private suspend fun executeWithTransientRetry(
        profile: ByorProfile,
        apiKey: String,
        text: String,
        sourceLang: String,
        targetLang: String
    ): ByorResult {
        coroutineContext.ensureActive()
        val first = executeSingleRequest(profile, apiKey, text, sourceLang, targetLang)
        if (first.success || (first.httpCode != 429 && first.httpCode != 503)) {
            return first
        }
        delay(700L)
        coroutineContext.ensureActive()
        return executeSingleRequest(profile, apiKey, text, sourceLang, targetLang)
    }

    private fun executeSingleRequest(
        profile: ByorProfile,
        apiKey: String,
        text: String,
        sourceLang: String,
        targetLang: String
    ): ByorResult {
        var conn: HttpURLConnection? = null
        return try {
            val effectiveModel = profile.modelName.trim()
            val normalizedEndpoint = if (profile.preset == ByorPresetType.GEMINI && effectiveModel.isNotBlank() &&
                !profile.endpointUrl.contains("{{model}}")
            ) {
                // Backward-compatible fix for older saved Gemini profiles that hardcoded a model in the URL
                profile.endpointUrl.replace(Regex("/models/[^:/?]+:generateContent"), "/models/$effectiveModel:generateContent")
            } else {
                profile.endpointUrl
            }
            val resolvedUrl = normalizedEndpoint
                .replace("{{model}}", URLEncoder.encode(effectiveModel, "UTF-8"))
                .replace("{{api_key}}", URLEncoder.encode(apiKey, "UTF-8"))
                .replace("{{text}}", URLEncoder.encode(text, "UTF-8"))
                .replace("{{source_lang}}", URLEncoder.encode(sourceLang, "UTF-8"))
                .replace("{{target_lang}}", URLEncoder.encode(targetLang, "UTF-8"))

            conn = (URL(resolvedUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = profile.method.uppercase().ifBlank { "POST" }
                connectTimeout = profile.timeoutMs
                readTimeout = profile.timeoutMs
                doInput = true
                instanceFollowRedirects = true
            }

            // Apply custom headers
            if (profile.headersJson.isNotBlank()) {
                val headersObj = runCatching { JSONObject(profile.headersJson) }.getOrNull()
                if (headersObj != null) {
                    val keys = headersObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = renderTemplate(
                            template = headersObj.optString(k, ""),
                            text = text,
                            sourceLang = sourceLang,
                            targetLang = targetLang,
                            apiKey = apiKey,
                            escapeForJson = false,
                            modelName = effectiveModel
                        )
                        if (k.isNotBlank() && v.isNotBlank()) {
                            conn.setRequestProperty(k, v)
                        }
                    }
                }
            }

            if (conn.requestMethod == "POST" || conn.requestMethod == "PUT") {
                conn.doOutput = true
                val normalizedBodyTemplate = if (profile.preset == ByorPresetType.OPENAI_COMPATIBLE &&
                    effectiveModel.isNotBlank() && !profile.bodyTemplate.contains("{{model}}")
                ) {
                    // Backward-compatible fix for older saved OpenAI profiles that hardcoded a model in JSON body
                    profile.bodyTemplate.replace(Regex("\"model\"\\s*:\\s*\"[^\"]+\""), "\"model\":\"{{model}}\"")
                } else {
                    profile.bodyTemplate
                }
                val body = renderTemplate(
                    template = normalizedBodyTemplate,
                    text = text,
                    sourceLang = sourceLang,
                    targetLang = targetLang,
                    apiKey = apiKey,
                    escapeForJson = true,
                    modelName = effectiveModel
                )
                conn.outputStream.use { os ->
                    os.write(body.toByteArray(Charsets.UTF_8))
                }
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val rawResponse = stream?.use {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText()
            }.orEmpty()

            if (code !in 200..299) {
                val snippet = rawResponse.take(180).replace("\n", " ")
                return ByorResult(
                    success = false,
                    httpCode = code,
                    errorMessage = "HTTP $code: $snippet"
                )
            }

            val extracted = extractJsonPath(rawResponse, profile.responseJsonPath)
            if (extracted.isNullOrBlank()) {
                ByorResult(
                    success = false,
                    httpCode = code,
                    errorMessage = "Response path '${profile.responseJsonPath}' returned empty"
                )
            } else {
                ByorResult(
                    success = true,
                    translatedTexts = listOf(extracted),
                    httpCode = code
                )
            }
        } catch (t: Throwable) {
            ByorResult(
                success = false,
                errorMessage = t.message ?: t.javaClass.simpleName
            )
        } finally {
            conn?.disconnect()
        }
    }
}
