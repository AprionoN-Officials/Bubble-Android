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
        val translatedCount: Int = 0,
        val usedByorOnline: Boolean = false,
        val usedMangaVision: Boolean = false,
        val byorFallbackUsed: Boolean = false,
        val byorErrorMessage: String? = null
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
        onDownloadingModel: ((sourceLangCode: String, targetLangCode: String) -> Unit)? = null,
        byorProfile: com.bubble.screentools.translation.byor.ByorProfile? = null,
        byorApiKey: String = "",
        byorFallbackToOffline: Boolean = true,
        isNetworkConnected: Boolean = true,
        visionPanelJpegBase64: String? = null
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
        var byorFallbackUsed = false

        // Smart Network-Aware Priority (Issue #22 + Tahap A):
        // - If BYOR_ONLINE is active and Wi-Fi/Data is available: prioritize BYOR Online immediately.
        // - If BYOR_ONLINE is active and NO Wi-Fi/Data is detected: skip HTTP immediately (0 ms timeout) -> Offline.
        val shouldTryByorFirst = translationEngineMode == TranslationEngineMode.BYOR_ONLINE &&
            byorProfile != null && isNetworkConnected

        if (translationEngineMode == TranslationEngineMode.BYOR_ONLINE && byorProfile != null && !isNetworkConnected) {
            if (byorFallbackToOffline) {
                byorFallbackUsed = true
            } else {
                val passthrough = processedSpatial.map { b ->
                    TranslatedBlock(b.text, b.text, sourceLangPref, RectF(b.left, b.top, b.right, b.bottom))
                }
                return@withContext TranslationBatchResult(
                    blocks = passthrough,
                    translatedCount = 0,
                    usedByorOnline = false,
                    byorErrorMessage = "No internet connection"
                )
            }
        }

        if (shouldTryByorFirst && byorProfile != null) {
            val prebuilt = arrayOfNulls<TranslatedBlock>(processedSpatial.size)
            val srcForByor = if (sourceLangPref.equals("auto", ignoreCase = true) || sourceLangPref.isBlank()) {
                "auto"
            } else {
                sourceLangPref
            }
            val tgtForByor = targetLangPref.ifBlank { targetMlKit }

            // Deduplicate identical uncached strings so e.g. 5x "Follow" buttons cost 1 API entry
            val uncachedTextToIndices = LinkedHashMap<String, MutableList<Int>>()
            var byorTranslatedCount = 0

            for (idx in processedSpatial.indices) {
                val block = processedSpatial[idx]
                val box = RectF(block.left, block.top, block.right, block.bottom)
                if (!TranslationTextValidator.isTranslatable(block.text)) {
                    prebuilt[idx] = TranslatedBlock(block.text, block.text, targetMlKit, box)
                    continue
                }
                val normText = normalizeCacheText(block.text)
                val cacheKey = "BYOR|${byorProfile.id}|${byorProfile.modelName}|$srcForByor->$tgtForByor:$normText"
                val sharedKey = "SHARED|$tgtForByor:$normText"
                val cached = if (useCache) (memoryCache.get(cacheKey) ?: memoryCache.get(sharedKey)) else null
                if (cached != null) {
                    prebuilt[idx] = TranslatedBlock(block.text, cached, srcForByor, box)
                    byorTranslatedCount++
                } else {
                    uncachedTextToIndices.getOrPut(block.text) { ArrayList() }.add(idx)
                }
            }

            if (uncachedTextToIndices.isEmpty()) {
                return@withContext TranslationBatchResult(
                    blocks = prebuilt.filterNotNull(),
                    translatedCount = byorTranslatedCount,
                    usedByorOnline = true
                )
            }

            val uniqueTexts = uncachedTextToIndices.keys.toList()
            val canUseMangaVision = contextProfile == TranslationContextProfile.MANGA_GAME &&
                !visionPanelJpegBase64.isNullOrBlank() &&
                com.bubble.screentools.translation.byor.ByorTranslationClient.supportsVisionContext(byorProfile.preset)

            var usedVision = false
            val byorRes = if (canUseMangaVision && visionPanelJpegBase64 != null) {
                val visionRes = com.bubble.screentools.translation.byor.ByorTranslationClient.translateMangaWithVision(
                    profile = byorProfile,
                    apiKey = byorApiKey,
                    panelJpegBase64 = visionPanelJpegBase64,
                    texts = uniqueTexts,
                    sourceLang = srcForByor,
                    targetLang = tgtForByor
                )
                if (visionRes.success && visionRes.translatedTexts.size == uniqueTexts.size) {
                    usedVision = true
                    visionRes
                } else {
                    // Graceful fallback to text-only BYOR batch if Vision fails
                    com.bubble.screentools.translation.byor.ByorTranslationClient.translateBatch(
                        profile = byorProfile,
                        apiKey = byorApiKey,
                        texts = uniqueTexts,
                        sourceLang = srcForByor,
                        targetLang = tgtForByor
                    )
                }
            } else {
                com.bubble.screentools.translation.byor.ByorTranslationClient.translateBatch(
                    profile = byorProfile,
                    apiKey = byorApiKey,
                    texts = uniqueTexts,
                    sourceLang = srcForByor,
                    targetLang = tgtForByor
                )
            }
            if (byorRes.success && byorRes.translatedTexts.size == uniqueTexts.size) {
                for (j in uniqueTexts.indices) {
                    val originalText = uniqueTexts[j]
                    val sanitized = TranslationTextValidator.sanitizeOutput(originalText, byorRes.translatedTexts[j])
                        ?: originalText
                    if (useCache && sanitized != originalText) {
                        val normText = normalizeCacheText(originalText)
                        val cacheKey = "BYOR|${byorProfile.id}|${byorProfile.modelName}|$srcForByor->$tgtForByor:$normText"
                        val sharedKey = "SHARED|$tgtForByor:$normText"
                        memoryCache.put(cacheKey, sanitized)
                        memoryCache.put(sharedKey, sanitized)
                    }
                    val indices = uncachedTextToIndices[originalText].orEmpty()
                    for (idx in indices) {
                        val block = processedSpatial[idx]
                        val box = RectF(block.left, block.top, block.right, block.bottom)
                        prebuilt[idx] = TranslatedBlock(
                            originalText = block.text,
                            translatedText = sanitized,
                            detectedLangCode = srcForByor,
                            boundingBox = box
                        )
                        byorTranslatedCount++
                    }
                }
                return@withContext TranslationBatchResult(
                    blocks = prebuilt.filterNotNull(),
                    translatedCount = byorTranslatedCount,
                    usedByorOnline = true,
                    usedMangaVision = usedVision
                )
            } else if (!byorFallbackToOffline) {
                for (indices in uncachedTextToIndices.values) {
                    for (idx in indices) {
                        val block = processedSpatial[idx]
                        val box = RectF(block.left, block.top, block.right, block.bottom)
                        prebuilt[idx] = TranslatedBlock(block.text, block.text, srcForByor, box)
                    }
                }
                return@withContext TranslationBatchResult(
                    blocks = prebuilt.filterNotNull(),
                    translatedCount = byorTranslatedCount,
                    usedByorOnline = false,
                    byorErrorMessage = byorRes.errorMessage ?: "BYOR translation failed"
                )
            } else {
                byorFallbackUsed = true
            }
        }

        // In AUTO mode with multiple blocks in the same selection, infer a clean dominant language
        // from high-confidence / script-certain blocks so short 1-2 word sibling labels inherit it
        // instead of flipping to an unrelated fallback language.
        val effectivePreferredSources = if (autoDetect && processedSpatial.size >= 2) {
            val dominantLang = inferBatchDominantLanguage(
                blocks = processedSpatial,
                targetMlKit = targetMlKit,
                preferredSources = preferredSources
            )
            if (dominantLang != null && dominantLang != targetMlKit) {
                (listOf(dominantLang) + preferredSources).distinct()
            } else {
                preferredSources
            }
        } else {
            preferredSources
        }

        for (block in processedSpatial) {
            val box = RectF(block.left, block.top, block.right, block.bottom)

            // Skip non-translatable UI tokens (clocks, percentages, URLs, handles, 1-char artifacts)
            if (!TranslationTextValidator.isTranslatable(block.text)) {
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
                preferredSources = effectivePreferredSources,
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
            val normOfflineText = normalizeCacheText(block.text)
            val cacheKey = "$engineTag|$sourceMlKit->$targetMlKit|${qualityMode.name}|${contextProfile.name}:$normOfflineText"
            val sharedOfflineKey = "SHARED|$targetMlKit:$normOfflineText"
            val cached = if (useCache) (memoryCache.get(cacheKey) ?: memoryCache.get(sharedOfflineKey)) else null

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
                    if (useCache) {
                        memoryCache.put(cacheKey, joined)
                        memoryCache.put(sharedOfflineKey, joined)
                    }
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
            // Smart Offline -> BYOR Online Fallback: if local model isn't downloaded yet, device is online,
            // and user has a configured BYOR profile, seamlessly fulfill via BYOR instead of blocking on 30MB download.
            if (byorProfile != null && isNetworkConnected && translationEngineMode != TranslationEngineMode.BYOR_ONLINE) {
                val onlineFallback = translateBlocksDetailed(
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
                    translationEngineMode = TranslationEngineMode.BYOR_ONLINE,
                    allowAutoModelDownload = false,
                    byorProfile = byorProfile,
                    byorApiKey = byorApiKey,
                    byorFallbackToOffline = false,
                    isNetworkConnected = true
                )
                if (onlineFallback.usedByorOnline && onlineFallback.translatedCount > 0) {
                    return@withContext onlineFallback
                }
            }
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
            translatedCount = translatedCount,
            byorFallbackUsed = byorFallbackUsed
        )
    }

    private suspend fun inferBatchDominantLanguage(
        blocks: List<TranslationContextProcessor.SpatialTextBlock>,
        targetMlKit: String,
        preferredSources: List<String>
    ): String? {
        val votes = HashMap<String, Int>()
        val isSupported: (String) -> Boolean = { code -> mapToMlKitLanguage(code) != null }
        for (block in blocks) {
            val text = block.text.trim()
            if (text.isEmpty() || !TranslationTextValidator.isTranslatable(text)) continue
            val scriptLang = ScriptLanguageResolver.detectByUnicodeScript(text, preferredSources)
            if (scriptLang != null && scriptLang != targetMlKit && isSupported(scriptLang)) {
                votes[scriptLang] = (votes[scriptLang] ?: 0) + 3
                continue
            }
            val words = ScriptLanguageResolver.countAlphabeticWords(text)
            if (words >= ScriptLanguageResolver.UNEXPECTED_FOREIGN_MIN_WORDS) {
                val res = languageDetectionManager.detectWithConfidence(text)
                val code = res.code?.trim()?.lowercase()
                if (code != null && code != "und" && code != targetMlKit &&
                    isSupported(code) && res.confidence >= ScriptLanguageResolver.UNEXPECTED_FOREIGN_MIN_CONFIDENCE
                ) {
                    votes[code] = (votes[code] ?: 0) + 2
                }
            }
        }
        val best = votes.maxByOrNull { it.value } ?: return null
        return if (best.value >= 2) best.key else null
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
        private val memoryCache = LruCache<String, String>(1024)

        internal fun normalizeCacheText(raw: String): String =
            raw.trim().replace(Regex("\\s+"), " ")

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
