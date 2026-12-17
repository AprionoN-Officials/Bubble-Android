package com.bubble.screentools.translation.byor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ByorTranslationClientTest {

    @Test
    fun validateEndpointUrl_enforcesHttpsByDefault_andAllowsPrivateLanWhenOptedIn() {
        assertTrue(ByorTranslationClient.validateEndpointUrl("https://api.openai.com/v1/chat/completions", false).valid)
        assertFalse(ByorTranslationClient.validateEndpointUrl("http://api.openai.com/v1/chat/completions", false).valid)
        assertFalse(ByorTranslationClient.validateEndpointUrl("http://192.168.1.10:5000/translate", false).valid)
        assertTrue(ByorTranslationClient.validateEndpointUrl("http://192.168.1.10:5000/translate", true).valid)
        assertTrue(ByorTranslationClient.validateEndpointUrl("http://localhost:11434/v1/chat/completions", true).valid)
        assertFalse(ByorTranslationClient.validateEndpointUrl("http://example.com/translate", true).valid)
    }

    @Test
    fun smartBatchPayloadAndParsing_roundTripsMultipleBlocks() {
        val inputs = listOf("Save", "Cancel", "Settings & Privacy")
        val payload = ByorTranslationClient.buildBatchPayload(inputs)
        val simulatedResponse = "<<<B_0>>>\nSimpan\n<<<B_1>>>\nBatal\n<<<B_2>>>\nPengaturan & Privasi"
        val parsed = ByorTranslationClient.parseBatchResponse(simulatedResponse, inputs.size)
        assertEquals(listOf("Simpan", "Batal", "Pengaturan & Privasi"), parsed)
        assertTrue(payload.contains("<<<B_2>>>"))
    }

    @Test
    fun smartBatchParsing_returnsNullWhenDelimitersDropped() {
        val parsed = ByorTranslationClient.parseBatchResponse("Simpan Batal", 2)
        assertNull(parsed)
    }

    @Test
    fun extractJsonPath_handlesNestedObjectsAndArrayIndices() {
        val openAiResp = """{"choices":[{"message":{"content":"Halo Dunia"}}]}"""
        assertEquals("Halo Dunia", ByorTranslationClient.extractJsonPath(openAiResp, "choices[0].message.content"))

        val geminiResp = """{"candidates":[{"content":{"parts":[{"text":"Selamat Pagi"}]}}]}"""
        assertEquals("Selamat Pagi", ByorTranslationClient.extractJsonPath(geminiResp, "candidates[0].content.parts[0].text"))

        val deepLResp = """{"translations":[{"text":"Terima kasih"}]}"""
        assertEquals("Terima kasih", ByorTranslationClient.extractJsonPath(deepLResp, "translations[0].text"))

        val libreResp = """{"translatedText":"Keluar"}"""
        assertEquals("Keluar", ByorTranslationClient.extractJsonPath(libreResp, "translatedText"))
    }

    @Test
    fun renderTemplate_escapesQuotesAndNewlinesForJson() {
        val tpl = """{"text":"{{text}}","src":"{{source_lang}}","tgt":"{{target_lang_upper}}"}"""
        val out = ByorTranslationClient.renderTemplate(
            template = tpl,
            text = "Line 1\n\"Quoted\"",
            sourceLang = "en",
            targetLang = "id",
            apiKey = "secret",
            escapeForJson = true
        )
        assertTrue(out.contains("""Line 1\n\"Quoted\""""))
        assertTrue(out.contains(""""tgt":"ID""""))
    }

    @Test
    fun parseModels_extractsGeminiAndOpenAiChatModels() {
        val geminiJson = """{"models":[
            {"name":"models/embedding-001","supportedGenerationMethods":["embedContent"]},
            {"name":"models/gemini-2.0-flash","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent","countTokens"]}
        ]}"""
        val geminiModels = ByorTranslationClient.parseGeminiModelsJson(geminiJson)
        assertEquals(listOf("gemini-2.5-flash", "gemini-2.0-flash"), geminiModels)

        val openAiJson = """{"data":[
            {"id":"tts-1"},
            {"id":"gpt-4o-mini"},
            {"id":"gpt-4.1-mini"}
        ]}"""
        val openAiModels = ByorTranslationClient.parseOpenAiModelsJson(openAiJson, "https://api.openai.com/v1/chat/completions")
        assertEquals(listOf("gpt-4.1-mini", "gpt-4o-mini"), openAiModels)
    }

    @Test
    fun renderTemplate_substitutesModelPlaceholder() {
        val tpl = """{"model":"{{model}}","text":"{{text}}"}"""
        val rendered = ByorTranslationClient.renderTemplate(
            template = tpl,
            text = "Hello",
            sourceLang = "en",
            targetLang = "id",
            apiKey = "k",
            escapeForJson = true,
            modelName = "gemini-2.5-pro"
        )
        assertTrue(rendered.contains(""""model":"gemini-2.5-pro""""))
    }

    @Test
    fun parseIndexedJsonResponse_handlesRawAndMarkdownFencedMangaOutputs() {
        val fenced = "```json\n{\"0\": \"Hey, berikan Burkeyoun itu!\", \"1\": \"Terima kasih, Burkeyoun menyelamatkanku!\"}\n```"
        val parsed = ByorTranslationClient.parseIndexedJsonResponse(fenced, 2)
        assertEquals(
            listOf("Hey, berikan Burkeyoun itu!", "Terima kasih, Burkeyoun menyelamatkanku!"),
            parsed
        )
        assertNull(ByorTranslationClient.parseIndexedJsonResponse("{\"0\": \"Only one\"}", 2))

        val partialWithFallback = ByorTranslationClient.parseIndexedJsonResponse(
            "{\"0\": \"Serang!\"}",
            2,
            fallbackTexts = listOf("Attack!", "WHOOSH")
        )
        assertEquals(listOf("Serang!", "WHOOSH"), partialWithFallback)

        val arrayResponse = ByorTranslationClient.parseIndexedJsonResponse("[\"Satu\", \"Dua\"]", 2)
        assertEquals(listOf("Satu", "Dua"), arrayResponse)
    }

    @Test
    fun parseVisionDetectedItems_extractsAndClampsBoundingBoxes() {
        val raw = """
            ```json
            {
              "items": [
                {"orig": "HEY!", "trans": "Hei!", "x": 12.5, "y": 20, "w": 30, "h": 15},
                {"orig": "", "trans": "", "x": 10, "y": 10, "w": 20, "h": 10},
                {"orig": "STOP", "trans": "Berhenti!", "x": 90, "y": 92, "w": 25, "h": 20}
              ]
            }
            ```
        """.trimIndent()
        val items = ByorTranslationClient.parseVisionDetectedItems(raw)
        assertEquals(2, items.size)
        assertEquals("Hei!", items[0].translatedText)
        assertEquals(12.5f, items[0].xPct)
        assertEquals("Berhenti!", items[1].translatedText)
        assertEquals(10f, items[1].wPct)
        assertEquals(8f, items[1].hPct)
    }
}
