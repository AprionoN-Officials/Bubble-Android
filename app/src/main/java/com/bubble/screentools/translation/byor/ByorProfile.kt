package com.bubble.screentools.translation.byor

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class ByorPresetType(val displayName: String) {
    GEMINI("Google Gemini"),
    OPENAI_COMPATIBLE("ChatGPT (OpenAI-Compatible)"),
    DEEPL("DeepL API"),
    LIBRETRANSLATE("LibreTranslate"),
    CUSTOM("Custom REST Endpoint")
}

/**
 * BYOR (Bring Your Own Request) profile metadata.
 * API keys are NEVER stored in this data class so they can never leak into JSON backups or logs.
 */
data class ByorProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val preset: ByorPresetType = ByorPresetType.CUSTOM,
    val modelName: String = "",
    val endpointUrl: String,
    val method: String = "POST",
    val headersJson: String = "{}",
    val bodyTemplate: String = "",
    val responseJsonPath: String = "",
    val allowCleartextLocal: Boolean = false,
    val timeoutMs: Int = 12_000,
    val maxBatchBlocks: Int = 12
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("preset", preset.name)
        put("modelName", modelName)
        put("endpointUrl", endpointUrl)
        put("method", method)
        put("headersJson", headersJson)
        put("bodyTemplate", bodyTemplate)
        put("responseJsonPath", responseJsonPath)
        put("allowCleartextLocal", allowCleartextLocal)
        put("timeoutMs", timeoutMs)
        put("maxBatchBlocks", maxBatchBlocks)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): ByorProfile? {
            val id = obj.optString("id", "").trim().ifBlank { UUID.randomUUID().toString() }
            val name = obj.optString("name", "").trim()
            val url = obj.optString("endpointUrl", "").trim()
            if (name.isBlank() || url.isBlank()) return null
            val preset = runCatching {
                ByorPresetType.valueOf(obj.optString("preset", ByorPresetType.CUSTOM.name))
            }.getOrDefault(ByorPresetType.CUSTOM)
            return ByorProfile(
                id = id,
                name = name,
                preset = preset,
                modelName = obj.optString("modelName", "").trim(),
                endpointUrl = url,
                method = obj.optString("method", "POST").uppercase().ifBlank { "POST" },
                headersJson = obj.optString("headersJson", "{}"),
                bodyTemplate = obj.optString("bodyTemplate", ""),
                responseJsonPath = obj.optString("responseJsonPath", ""),
                allowCleartextLocal = obj.optBoolean("allowCleartextLocal", false),
                timeoutMs = obj.optInt("timeoutMs", 12_000).coerceIn(3_000, 60_000),
                maxBatchBlocks = obj.optInt("maxBatchBlocks", 12).coerceIn(1, 24)
            )
        }

        fun serializeList(profiles: List<ByorProfile>): String {
            val arr = JSONArray()
            profiles.forEach { arr.put(it.toJsonObject()) }
            return arr.toString()
        }

        fun deserializeList(raw: String?): List<ByorProfile> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                val out = ArrayList<ByorProfile>(arr.length())
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i)?.let { fromJsonObject(it) }
                    if (item != null) out.add(item)
                }
                out
            }.getOrDefault(emptyList())
        }
    }
}

object ByorPresets {

    fun createTemplate(preset: ByorPresetType, modelOverride: String? = null): ByorProfile = when (preset) {
        ByorPresetType.OPENAI_COMPATIBLE -> {
            val model = modelOverride?.trim()?.ifBlank { null } ?: "gpt-4o-mini"
            ByorProfile(
                name = "ChatGPT ($model)",
                preset = preset,
                modelName = model,
                endpointUrl = "https://api.openai.com/v1/chat/completions",
                method = "POST",
                headersJson = """{"Authorization":"Bearer {{api_key}}","Content-Type":"application/json"}""",
                bodyTemplate = """{"model":"{{model}}","temperature":0.1,"messages":[{"role":"system","content":"Translate the user text from {{source_lang}} to {{target_lang}}. Preserve any <<<B_N>>> delimiter lines exactly. Output only the translation."},{"role":"user","content":"{{text}}"}]}""",
                responseJsonPath = "choices[0].message.content",
                allowCleartextLocal = false
            )
        }
        ByorPresetType.GEMINI -> {
            val model = modelOverride?.trim()?.ifBlank { null } ?: "gemini-2.5-flash"
            ByorProfile(
                name = "Gemini ($model)",
                preset = preset,
                modelName = model,
                endpointUrl = "https://generativelanguage.googleapis.com/v1beta/models/{{model}}:generateContent?key={{api_key}}",
                method = "POST",
                headersJson = """{"Content-Type":"application/json"}""",
                bodyTemplate = """{"contents":[{"parts":[{"text":"Translate from {{source_lang}} to {{target_lang}}. Keep any <<<B_N>>> delimiter lines unchanged. Return only the translated text:\n{{text}}"}]}]}""",
                responseJsonPath = "candidates[0].content.parts[0].text",
                allowCleartextLocal = false
            )
        }
        ByorPresetType.DEEPL -> ByorProfile(
            name = "DeepL API",
            preset = preset,
            modelName = "",
            endpointUrl = "https://api-free.deepl.com/v2/translate",
            method = "POST",
            headersJson = """{"Authorization":"DeepL-Auth-Key {{api_key}}","Content-Type":"application/json"}""",
            bodyTemplate = """{"text":["{{text}}"],"target_lang":"{{target_lang_upper}}"}""",
            responseJsonPath = "translations[0].text",
            allowCleartextLocal = false
        )
        ByorPresetType.LIBRETRANSLATE -> ByorProfile(
            name = "LibreTranslate",
            preset = preset,
            modelName = "",
            endpointUrl = "https://libretranslate.com/translate",
            method = "POST",
            headersJson = """{"Content-Type":"application/json"}""",
            bodyTemplate = """{"q":"{{text}}","source":"{{source_lang}}","target":"{{target_lang}}","format":"text","api_key":"{{api_key}}"}""",
            responseJsonPath = "translatedText",
            allowCleartextLocal = true
        )
        ByorPresetType.CUSTOM -> ByorProfile(
            name = "Custom Endpoint",
            preset = preset,
            modelName = "",
            endpointUrl = "https://example.com/translate",
            method = "POST",
            headersJson = """{"Authorization":"Bearer {{api_key}}","Content-Type":"application/json"}""",
            bodyTemplate = """{"text":"{{text}}","source":"{{source_lang}}","target":"{{target_lang}}"}""",
            responseJsonPath = "translatedText",
            allowCleartextLocal = false
        )
    }
}
