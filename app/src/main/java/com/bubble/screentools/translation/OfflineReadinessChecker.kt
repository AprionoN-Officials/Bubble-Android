package com.bubble.screentools.translation

import android.content.Context
import android.graphics.RectF
import android.os.SystemClock
import com.bubble.screentools.data.BubblePreferences
import com.bubble.screentools.model.OcrEngineMode
import com.bubble.screentools.model.TextBlockResult
import com.bubble.screentools.model.TranslationEngineMode
import com.bubble.screentools.ocr.PaddleOnnxOcrManager
import com.bubble.screentools.ocr.TesseractOcrManager

/**
 * Evaluates true offline readiness for a (source -> target) language pair across OCR and Translation
 * models, and runs a strictly offline self-test (allowAutoModelDownload = false) suitable for
 * Airplane Mode verification (Issue #21).
 */
object OfflineReadinessChecker {

    enum class OfflineReadinessState {
        OFFLINE_READY,
        MISSING_OCR,
        MISSING_TRANSLATION,
        MISSING_BOTH
    }

    data class PairReadiness(
        val sourceLang: String,
        val targetLang: String,
        val isAutoSource: Boolean,
        val state: OfflineReadinessState,
        val ocrEngineLabel: String,
        val translationEngineLabel: String,
        val missingItems: List<String>
    )

    data class OfflineSelfTestResult(
        val success: Boolean,
        val sampleInput: String,
        val sampleOutput: String,
        val engineUsed: String,
        val latencyMs: Long,
        val missingModelLangs: Set<String> = emptySet(),
        val errorMessage: String? = null
    )

    fun evaluate(
        context: Context,
        preferences: BubblePreferences,
        downloadedMlKitModels: Set<String>
    ): PairReadiness {
        val rawSource = preferences.sourceLanguageCode.trim().lowercase()
        val isAutoSource = rawSource.isBlank() || rawSource == "auto"
        val effectiveSource = if (isAutoSource) {
            preferences.fallbackLanguageCode.trim().lowercase().ifBlank { "en" }
        } else {
            rawSource
        }
        val effectiveTarget = preferences.targetLanguageCode.trim().lowercase().ifBlank { "id" }

        val missing = ArrayList<String>()

        // 1. OCR readiness
        val (ocrReady, ocrLabel) = when (preferences.ocrEngineMode) {
            OcrEngineMode.ML_KIT -> true to "ML Kit OCR"
            OcrEngineMode.TESSERACT -> {
                val spec = preferences.activeTesseractLang.ifBlank { "eng" }
                val ready = TesseractOcrManager.hasAllRequestedModels(context, spec)
                if (!ready) missing.add("Tesseract ($spec)")
                ready to "Tesseract ($spec)"
            }
            OcrEngineMode.PADDLE_ONNX -> {
                val packId = preferences.activePaddlePack.ifBlank { PaddleOnnxOcrManager.DEFAULT_PACK_ID }
                val detId = preferences.activePaddleDetId.ifBlank { PaddleOnnxOcrManager.BUILTIN_DET_ID }
                val ready = PaddleOnnxOcrManager.isReadyForPack(context, packId, detId)
                if (!ready) missing.add("PaddleOCR ($packId)")
                ready to "PaddleOCR ($packId)"
            }
        }

        // 2. Translation readiness (Offline ML Kit or Neural NMT ONNX)
        val sameLang = effectiveSource == effectiveTarget
        val neuralReady = if (!sameLang && preferences.translationEngineMode == TranslationEngineMode.NEURAL_ONNX) {
            NeuralNmtOnnxManager(context).canTranslate(effectiveSource, effectiveTarget)
        } else {
            false
        }

        val srcMlKit = TranslationManager.mapToMlKitLanguage(effectiveSource)
        val tgtMlKit = TranslationManager.mapToMlKitLanguage(effectiveTarget)
        val missingTranslationLangs = ArrayList<String>()
        if (!sameLang && !neuralReady) {
            if (srcMlKit == null || srcMlKit !in downloadedMlKitModels) {
                missingTranslationLangs.add(effectiveSource.uppercase())
            }
            if (tgtMlKit == null || tgtMlKit !in downloadedMlKitModels) {
                missingTranslationLangs.add(effectiveTarget.uppercase())
            }
        }

        val translationReady = sameLang || neuralReady || missingTranslationLangs.isEmpty()
        val translationLabel = when {
            sameLang -> "Same Language"
            neuralReady -> "Neural NMT ONNX"
            else -> "ML Kit Translate"
        }
        if (!translationReady) {
            missing.add("ML Kit (${missingTranslationLangs.joinToString(", ")})")
        }

        val state = when {
            ocrReady && translationReady -> OfflineReadinessState.OFFLINE_READY
            !ocrReady && !translationReady -> OfflineReadinessState.MISSING_BOTH
            !ocrReady -> OfflineReadinessState.MISSING_OCR
            else -> OfflineReadinessState.MISSING_TRANSLATION
        }

        return PairReadiness(
            sourceLang = effectiveSource,
            targetLang = effectiveTarget,
            isAutoSource = isAutoSource,
            state = state,
            ocrEngineLabel = ocrLabel,
            translationEngineLabel = translationLabel,
            missingItems = missing
        )
    }

    fun samplePhraseFor(sourceLang: String): String = when (sourceLang.trim().lowercase()) {
        "ja" -> "出口・搭乗口 4番"
        "ko" -> "출구 · 탑승구 4번"
        "zh", "zh-cn", "zh-tw" -> "出口 · 4号登机口"
        "id", "in" -> "Pintu Keluar · Gerbang Keberangkatan 4"
        "ar" -> "المخرج · بوابة المغادرة 4"
        "es" -> "Salida · Puerta de embarque 4"
        "fr" -> "Sortie · Porte d'embarquement 4"
        "de" -> "Ausgang · Flugsteig 4"
        "ru" -> "Выход · Выход на посадку 4"
        "th" -> "ทางออก · ประตูขึ้นเครื่อง 4"
        "vi" -> "Lối ra · Cổng lên máy bay 4"
        else -> "Exit · Departure Gate 4"
    }

    suspend fun runOfflineSelfTest(
        context: Context,
        preferences: BubblePreferences,
        translationManager: TranslationManager
    ): OfflineSelfTestResult {
        val rawSource = preferences.sourceLanguageCode.trim().lowercase()
        val effectiveSource = if (rawSource.isBlank() || rawSource == "auto") {
            preferences.fallbackLanguageCode.trim().lowercase().ifBlank { "en" }
        } else {
            rawSource
        }
        val effectiveTarget = preferences.targetLanguageCode.trim().lowercase().ifBlank { "id" }
        val sample = samplePhraseFor(effectiveSource)
        val offlineEngineMode = if (preferences.translationEngineMode == TranslationEngineMode.NEURAL_ONNX) {
            TranslationEngineMode.NEURAL_ONNX
        } else {
            TranslationEngineMode.ML_KIT
        }

        val startMs = SystemClock.elapsedRealtime()
        return try {
            val syntheticBlock = TextBlockResult(
                text = sample,
                boundingBox = RectF(0f, 0f, 300f, 60f),
                fromAccessibility = false
            )
            val batch = translationManager.translateBlocksDetailed(
                blocks = listOf(syntheticBlock),
                sourceLangPref = effectiveSource,
                targetLangPref = effectiveTarget,
                autoDetect = false,
                useCache = false,
                qualityMode = preferences.translationQualityMode,
                contextProfile = preferences.translationContextProfile,
                preferredSources = listOf(effectiveSource),
                fallbackSourceLang = effectiveSource,
                translationEngineMode = offlineEngineMode,
                allowAutoModelDownload = false
            )
            val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
            val missing = batch.missingModelLangs + batch.confirmationRequiredLangs
            val translated = batch.blocks.firstOrNull()?.translatedText.orEmpty()
            val engineLabel = if (offlineEngineMode == TranslationEngineMode.NEURAL_ONNX &&
                NeuralNmtOnnxManager(context).canTranslate(effectiveSource, effectiveTarget)
            ) {
                "Neural NMT ONNX"
            } else {
                "ML Kit Offline"
            }

            if (missing.isNotEmpty()) {
                OfflineSelfTestResult(
                    success = false,
                    sampleInput = sample,
                    sampleOutput = "",
                    engineUsed = engineLabel,
                    latencyMs = elapsed,
                    missingModelLangs = missing,
                    errorMessage = "Missing offline model: ${missing.joinToString(", ") { it.uppercase() }}"
                )
            } else if (translated.isBlank()) {
                OfflineSelfTestResult(
                    success = false,
                    sampleInput = sample,
                    sampleOutput = "",
                    engineUsed = engineLabel,
                    latencyMs = elapsed,
                    errorMessage = "Empty translation output"
                )
            } else {
                OfflineSelfTestResult(
                    success = true,
                    sampleInput = sample,
                    sampleOutput = translated,
                    engineUsed = engineLabel,
                    latencyMs = elapsed
                )
            }
        } catch (t: Throwable) {
            val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
            OfflineSelfTestResult(
                success = false,
                sampleInput = sample,
                sampleOutput = "",
                engineUsed = offlineEngineMode.name,
                latencyMs = elapsed,
                errorMessage = t.message ?: "Offline test failed"
            )
        }
    }
}
