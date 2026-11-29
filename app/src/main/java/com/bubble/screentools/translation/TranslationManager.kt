package com.bubble.screentools.translation

import android.content.Context
import android.graphics.RectF
import android.util.LruCache
import com.bubble.screentools.model.TextBlockResult
import com.bubble.screentools.model.TranslatedBlock
import com.bubble.screentools.model.TranslationContextProfile
import com.bubble.screentools.model.TranslationEngineMode
import com.bubble.screentools.model.TranslationQualityMode
import com.bubble.screentools.util.BubbleLogger
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Enhanced On-Device ML Kit Translation Manager with Smart Translation Bridge (Layer 1):
 * - Deterministic Unicode Script-First language detection + OCR pack hint + short-text guard
 * - Quality-mode aware context reconstruction (FAST / ACCURATE / NATURAL)
 * - Context profile processing (GENERAL / LITERAL / NATURAL / MANGA_GAME)
 * - Transparent model download progress & offline missing-model reporting (no silent fallback)
 * - In-memory 256-entry LRU cache (only caches verified successful translations)
 */
class TranslationManager(
    private val languageDetectionManager: LanguageDetectionManager,
    context: Context? = null
) {

    private val appContext: Context? = context?.applicationContext
    private var neuralNmtManager: NeuralNmtOnnxManager? = null

    private fun getOrCreateNeuralNmt(): NeuralNmtOnnxManager? {
        val ctx = appContext ?: return null
        return neuralNmtManager ?: NeuralNmtOnnxManager(ctx).also { neuralNmtManager = it }
    }

    data class TranslationBatchResult(
        val blocks: List<TranslatedBlock>,
        val missingModelLangs: Set<String> = emptySet(),
        val confirmationRequiredLangs: Set<String> = emptySet(),
        val translatedCount: Int = 0
    )

    private sealed class SegmentTranslationOutcome {
        data class Success(val text: String) : SegmentTranslationOutcome()
        data object ModelMissing : SegmentTranslationOutcome()
        data object Failed : SegmentTranslationOutcome()
    }

    private val activeTranslators = HashMap<String, Translator>()

    suspend fun translateBlocks(
        blocks: List<TextBlockResult>,
        sourceLangPref: String,
        targetLangPref: String,
        autoDetect: Boolean,
        useCache: Boolean,
        qualityMode: TranslationQualityMode = TranslationQualityMode.NATURAL,
        contextProfile: TranslationContextProfile = TranslationContextProfile.NATURAL,
        preferredSources: List<String> = emptyList(),
        fallbackSourceLang: String = "en",
        ocrLangHint: String? = null,
        translationEngineMode: TranslationEngineMode = TranslationEngineMode.ML_KIT
    ): List<TranslatedBlock> = translateBlocksDetailed(
        blocks = blocks,
        sourceLangPref = sourceLangPref,
        targetLangPref = targetLangPref,
        autoDetect = autoDetect,
        useCache = useCache,
        qualityMode = qualityMode,
        contextProfile = contextProfile,
        preferredSources = preferredSources,
        fallbackSourceLang = fallbackSourceLang,
        ocrLangHint = ocrLangHint,
        translationEngineMode = translationEngineMode
    ).blocks

    suspend fun translateBlocksDetailed(
        blocks: List<TextBlockResult>,
        sourceLangPref: String,
        targetLangPref: String,
        autoDetect: Boolean,
        useCache: Boolean,
        qualityMode: TranslationQualityMode = TranslationQualityMode.NATURAL,
        contextProfile: TranslationContextProfile = TranslationContextProfile.NATURAL,
        preferredSources: List<String> = emptyList(),
        fallbackSourceLang: String = "en",
        ocrLangHint: String? = null,
        translationEngineMode: TranslationEngineMode = TranslationEngineMode.ML_KIT,
        allowAutoModelDownload: Boolean = true,
        onDownloadingModel: ((sourceLangCode: String, targetLangCode: String) -> Unit)? = null
    ): TranslationBatchResult = withContext(Dispatchers.Default) {
        val startedAtMs = System.currentTimeMillis()
        val targetMlKit = mapToMlKitLanguage(targetLangPref) ?: TranslateLanguage.INDONESIAN

        // Run context reconstruction pipeline tailored to qualityMode & contextProfile
        val processedSpatial = TranslationContextProcessor.processBlocks(
            blocks = blocks.map {
                TranslationContextProcessor.SpatialTextBlock(
                    text = it.text,
                    left = it.boundingBox.left,
                    top = it.boundingBox.top,
                    right = it.boundingBox.right,
                    bottom = it.boundingBox.bottom,
                    fromAccessibility = it.fromAccessibility
                )
            },
            qualityMode = qualityMode,
            contextProfile = contextProfile
        )

        val downloadedModels = getDownloadedModels().toMutableSet()
        val notifiedPairs = HashSet<String>()
        val missingModelLangs = LinkedHashSet<String>()
        val confirmationRequiredLangs = LinkedHashSet<String>()
        val out = ArrayList<TranslatedBlock>(processedSpatial.size)
        var translatedCount = 0
        var usedNeuralCount = 0
        var primaryDetectedSource = sourceLangPref

        for (block in processedSpatial) {
            val box = RectF(block.left, block.top, block.right, block.bottom)

            // Skip purely numeric/symbolic tokens (e.g. "12:30", "+25%", "---") without calling translator
            if (!block.text.any { it.isLetter() }) {
                out.add(
                    TranslatedBlock(
                        originalText = block.text,
                        translatedText = block.text,
                        detectedLangCode = targetMlKit,
                        boundingBox = box
                    )
                )
                continue
            }

            val detected = resolveSourceLanguage(
                text = block.text,
                sourceLangPref = sourceLangPref,
                targetLangPref = targetMlKit,
                autoDetect = autoDetect,
                ocrLangHint = ocrLangHint,
                preferredSources = preferredSources,
                fallbackSourceLang = fallbackSourceLang
            )

            val sourceMlKit = mapToMlKitLanguage(detected)
                ?: mapToMlKitLanguage(fallbackSourceLang)
                ?: TranslateLanguage.ENGLISH

            if (sourceMlKit != targetMlKit && primaryDetectedSource == sourceLangPref) {
                primaryDetectedSource = sourceMlKit
            }

            if (sourceMlKit == targetMlKit) {
                out.add(
                    TranslatedBlock(
                        originalText = block.text,
                        translatedText = block.text,
                        detectedLangCode = detected,
                        boundingBox = box
                    )
                )
                continue
            }

            val useNeuralForPair = translationEngineMode == TranslationEngineMode.NEURAL_ONNX &&
                (getOrCreateNeuralNmt()?.canTranslate(sourceMlKit, targetMlKit) == true)
            val engineTag = if (useNeuralForPair) "NEURAL" else "MLKIT"
            val cacheKey = "$engineTag|$sourceMlKit->$targetMlKit|${qualityMode.name}|${contextProfile.name}:${block.text}"
            val cached = if (useCache) memoryCache.get(cacheKey) else null

            val translated = if (cached != null) {
                translatedCount++
                if (useNeuralForPair) usedNeuralCount++
                cached
            } else {
                val missingForPair = findMissingMlKitModels(
                    sourceLang = sourceMlKit,
                    targetLang = targetMlKit,
                    downloadedModels = downloadedModels,
                    useNeuralForPair = useNeuralForPair
                )

                // Guard: never silently download ML Kit models when user confirmation is required
                if (!allowAutoModelDownload && missingForPair.isNotEmpty()) {
                    confirmationRequiredLangs.addAll(missingForPair)
                    continue
                }

                // If an earlier block already paused for confirmation, only collect remaining missing models
                if (confirmationRequiredLangs.isNotEmpty()) {
                    continue
                }

                val pairKey = "$sourceMlKit->$targetMlKit"
                if (missingForPair.isNotEmpty() && notifiedPairs.add(pairKey)) {
                    onDownloadingModel?.invoke(sourceMlKit, targetMlKit)
                }

                val segments = if (qualityMode == TranslationQualityMode.NATURAL) {
                    TranslationContextProcessor.detectMixedScriptSegments(block.text)
                } else {
                    listOf(block.text)
                }

                var allSegmentsSucceeded = true
                val translatedSegments = ArrayList<String>(segments.size)

                for (segment in segments) {
                    val neuralResult = if (useNeuralForPair) {
                        getOrCreateNeuralNmt()?.translate(sourceMlKit, targetMlKit, segment)?.takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                    if (neuralResult != null) {
                        usedNeuralCount++
                        translatedSegments.add(neuralResult)
                        continue
                    }

                    // If Neural NMT returned null and fell back to ML Kit, still respect download confirmation guard
                    if (!allowAutoModelDownload) {
                        val fallbackMissing = findMissingMlKitModels(
                            sourceLang = sourceMlKit,
                            targetLang = targetMlKit,
                            downloadedModels = downloadedModels,
                            useNeuralForPair = false
                        )
                        if (fallbackMissing.isNotEmpty()) {
                            confirmationRequiredLangs.addAll(fallbackMissing)
                            allSegmentsSucceeded = false
                            break
                        }
                    }

                    when (val outcome = runTranslatorDetailed(sourceMlKit, targetMlKit, segment)) {
                        is SegmentTranslationOutcome.Success -> {
                            downloadedModels.add(sourceMlKit)
                            downloadedModels.add(targetMlKit)
                            translatedSegments.add(outcome.text)
                        }
                        SegmentTranslationOutcome.ModelMissing -> {
                            allSegmentsSucceeded = false
                            if (sourceMlKit !in downloadedModels) missingModelLangs.add(sourceMlKit)
                            if (targetMlKit !in downloadedModels) missingModelLangs.add(targetMlKit)
                            if (missingModelLangs.isEmpty()) {
                                missingModelLangs.add(sourceMlKit)
                                missingModelLangs.add(targetMlKit)
                            }
                            translatedSegments.add(segment)
                        }
                        SegmentTranslationOutcome.Failed -> {
                            allSegmentsSucceeded = false
                            translatedSegments.add(segment)
                        }
                    }
                }

                if (confirmationRequiredLangs.isNotEmpty()) {
                    continue
                }

                val joined = translatedSegments.joinToString(" ")
                if (allSegmentsSucceeded) {
                    translatedCount++
                    if (useCache) memoryCache.put(cacheKey, joined)
                }
                joined
            }

            out.add(
                TranslatedBlock(
                    originalText = block.text,
                    translatedText = translated,
                    detectedLangCode = detected,
                    boundingBox = box
                )
            )
        }

        val engineLabel = if (usedNeuralCount > 0 && translationEngineMode == TranslationEngineMode.NEURAL_ONNX) {
            "NEURAL_ONNX"
        } else {
            "ML_KIT"
        }
        BubbleLogger.logTranslationMetrics(
            engine = engineLabel,
            sourceLang = primaryDetectedSource,
            targetLang = targetMlKit,
            blockCount = processedSpatial.size,
            translatedCount = if (confirmationRequiredLangs.isNotEmpty()) 0 else translatedCount,
            missingModels = missingModelLangs + confirmationRequiredLangs,
            durationMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
        )

        if (confirmationRequiredLangs.isNotEmpty()) {
            return@withContext TranslationBatchResult(
                blocks = emptyList(),
                missingModelLangs = emptySet(),
                confirmationRequiredLangs = confirmationRequiredLangs,
                translatedCount = 0
            )
        }

        TranslationBatchResult(
            blocks = out,
            missingModelLangs = missingModelLangs,
            confirmationRequiredLangs = emptySet(),
            translatedCount = translatedCount
        )
    }

    private suspend fun resolveSourceLanguage(
        text: String,
        sourceLangPref: String,
        targetLangPref: String,
        autoDetect: Boolean,
        ocrLangHint: String?,
        preferredSources: List<String>,
        fallbackSourceLang: String
    ): String {
        val isSupported: (String) -> Boolean = { code -> mapToMlKitLanguage(code) != null }

        // Fast-path: manual source lock or unambiguous non-Latin Unicode script skips async ML Kit ID
        if (!autoDetect && sourceLangPref != "auto" && isSupported(sourceLangPref)) {
            return sourceLangPref.lowercase()
        }
        val scriptFirst = ScriptLanguageResolver.detectByUnicodeScript(text, preferredSources)
        if (scriptFirst != null && isSupported(scriptFirst)) {
            return scriptFirst
        }

        val mlKitResult = languageDetectionManager.detectWithConfidence(text)
        return ScriptLanguageResolver.resolveSourceLanguagePure(
            text = text,
            sourceLangPref = sourceLangPref,
            targetLangPref = targetLangPref,
            autoDetect = autoDetect,
            mlKitCode = mlKitResult.code,
            mlKitConfidence = mlKitResult.confidence,
            ocrLangHint = ocrLangHint,
            preferredSources = preferredSources,
            fallbackSourceLang = fallbackSourceLang,
            isSupportedCode = isSupported
        )
    }

    private suspend fun runTranslatorDetailed(
        sourceLang: String,
        targetLang: String,
        text: String
    ): SegmentTranslationOutcome {
        val key = "$sourceLang->$targetLang"
        val translator = activeTranslators[key] ?: Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(sourceLang)
                .setTargetLanguage(targetLang)
                .build()
        ).also { activeTranslators[key] = it }

        val downloaded = ensureModelDownloaded(translator)
        if (!downloaded) return SegmentTranslationOutcome.ModelMissing

        val translated = suspendCancellableCoroutine<String?> { cont ->
            translator.translate(text)
                .addOnSuccessListener { cont.resume(it) }
                .addOnFailureListener { cont.resume(null) }
        }
        return if (translated != null) {
            SegmentTranslationOutcome.Success(translated)
        } else {
            SegmentTranslationOutcome.Failed
        }
    }

    private suspend fun ensureModelDownloaded(translator: Translator): Boolean =
        suspendCancellableCoroutine { cont ->
            val conditions = DownloadConditions.Builder().build()
            translator.downloadModelIfNeeded(conditions)
                .addOnSuccessListener { cont.resume(true) }
                .addOnFailureListener { cont.resume(false) }
        }

    suspend fun getDownloadedModels(): Set<String> = suspendCancellableCoroutine { cont ->
        RemoteModelManager.getInstance()
            .getDownloadedModels(TranslateRemoteModel::class.java)
            .addOnSuccessListener { models ->
                cont.resume(models.map { it.language }.toSet())
            }
            .addOnFailureListener {
                cont.resume(emptySet())
            }
    }

    suspend fun downloadLanguageModel(langCode: String): Boolean {
        val mlKitLang = mapToMlKitLanguage(langCode) ?: return false
        val model = TranslateRemoteModel.Builder(mlKitLang).build()
        val conditions = DownloadConditions.Builder().build()
        val ok = suspendCancellableCoroutine { cont ->
            RemoteModelManager.getInstance()
                .download(model, conditions)
                .addOnSuccessListener { cont.resume(true) }
                .addOnFailureListener { cont.resume(false) }
        }
        BubbleLogger.logModelDownload("ML_KIT", mlKitLang, if (ok) "ok" else "failed")
        return ok
    }

    suspend fun downloadLanguageModels(
        langCodes: Set<String>,
        onProgress: ((langCode: String) -> Unit)? = null
    ): Boolean {
        var allSucceeded = true
        for (code in langCodes) {
            onProgress?.invoke(code)
            if (!downloadLanguageModel(code)) {
                allSucceeded = false
            }
        }
        return allSucceeded
    }

    suspend fun deleteLanguageModel(langCode: String): Boolean {
        val mlKitLang = mapToMlKitLanguage(langCode) ?: return false
        val model = TranslateRemoteModel.Builder(mlKitLang).build()
        val ok = suspendCancellableCoroutine { cont ->
            RemoteModelManager.getInstance()
                .deleteDownloadedModel(model)
                .addOnSuccessListener { cont.resume(true) }
                .addOnFailureListener { cont.resume(false) }
        }
        BubbleLogger.logModelDownload("ML_KIT", mlKitLang, if (ok) "deleted" else "delete_failed")
        return ok
    }

    suspend fun deleteUnusedModels(keepCodes: Set<String>): Int {
        val downloaded = getDownloadedModels()
        val normalizedKeep = keepCodes.mapNotNull { mapToMlKitLanguage(it) }.toSet()
        var deletedCount = 0
        for (modelCode in downloaded) {
            if (modelCode !in normalizedKeep) {
                if (deleteLanguageModel(modelCode)) {
                    deletedCount++
                }
            }
        }
        return deletedCount
    }

    fun release() {
        activeTranslators.values.forEach { it.close() }
        activeTranslators.clear()
        neuralNmtManager?.release()
        neuralNmtManager = null
    }

    companion object {
        const val ESTIMATED_MLKIT_MODEL_SIZE_MB = 30
        private val memoryCache = LruCache<String, String>(256)

        fun clearMemoryCache() {
            memoryCache.evictAll()
        }

        fun mapToMlKitLanguage(code: String): String? {
            return TranslateLanguage.fromLanguageTag(code.lowercase())
        }

        /**
         * Pure helper for determining which ML Kit models are missing before translation.
         * Returns empty set when Neural NMT ONNX handles the pair directly or all models are present.
         */
        fun findMissingMlKitModels(
            sourceLang: String,
            targetLang: String,
            downloadedModels: Set<String>,
            useNeuralForPair: Boolean
        ): Set<String> {
            if (useNeuralForPair || sourceLang == targetLang) return emptySet()
            val missing = LinkedHashSet<String>()
            if (sourceLang !in downloadedModels) missing.add(sourceLang)
            if (targetLang !in downloadedModels) missing.add(targetLang)
            return missing
        }

        fun estimateDownloadSizeMb(langCount: Int): Int {
            return langCount.coerceAtLeast(1) * ESTIMATED_MLKIT_MODEL_SIZE_MB
        }
    }
}
