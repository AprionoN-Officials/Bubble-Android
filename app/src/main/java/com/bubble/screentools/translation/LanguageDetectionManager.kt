package com.bubble.screentools.translation

import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentifier
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class LanguageDetectionManager {

    data class DetectionResult(
        val code: String,
        val confidence: Float
    )

    private var identifier: LanguageIdentifier? = null

    private fun client(): LanguageIdentifier {
        return identifier ?: LanguageIdentification.getClient().also { identifier = it }
    }

    /**
     * Returns top ML Kit Language-ID candidate alongside its confidence score (0f..1f).
     * Never silently fabricates `"en"` when undetermined — returns `DetectionResult("und", 0f)`
     * so [ScriptLanguageResolver] can apply OCR pack hints & preferred source rules accurately.
     */
    suspend fun detectWithConfidence(text: String): DetectionResult = suspendCancellableCoroutine { cont ->
        if (text.isBlank()) {
            cont.resume(DetectionResult("und", 0f))
            return@suspendCancellableCoroutine
        }
        client().identifyPossibleLanguages(text)
            .addOnSuccessListener { candidates ->
                val top = candidates.firstOrNull()
                if (top == null || top.languageTag == "und" || top.languageTag.isBlank()) {
                    cont.resume(DetectionResult("und", 0f))
                } else {
                    cont.resume(DetectionResult(top.languageTag.lowercase(), top.confidence))
                }
            }
            .addOnFailureListener {
                cont.resume(DetectionResult("und", 0f))
            }
    }

    suspend fun detectLanguageCode(text: String): String {
        val result = detectWithConfidence(text)
        return if (result.code == "und" || result.code.isBlank()) "en" else result.code
    }

    fun release() {
        identifier?.close()
        identifier = null
    }
}
