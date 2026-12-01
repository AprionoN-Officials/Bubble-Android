package com.bubble.screentools.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.os.Build
import com.bubble.screentools.capture.BitmapCropHelper
import com.bubble.screentools.data.BubblePreferences
import com.bubble.screentools.model.TextBlockResult
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/**
 * 3-Engine Hybrid OCR Manager:
 * - ML Kit (Fast unbundled Google Play Services default / fallback — Latin + Japanese + Korean + Chinese)
 * - Tesseract 5 (Permanent built-in offline `.traineddata` engine — never removed)
 * - PaddleOCR Mobile ONNX Runtime (Optional neural scene-text DBNet + SVTR-LCNet engine — Issue #9)
 */
class OCRManager(
    private val context: Context? = null,
    private val preferences: BubblePreferences? = null
) {

    private var latinRecognizer: TextRecognizer? = null
    private var japaneseRecognizer: TextRecognizer? = null
    private var koreanRecognizer: TextRecognizer? = null
    private var chineseRecognizer: TextRecognizer? = null
    private var tesseractManager: TesseractOcrManager? = null
    private var paddleManager: PaddleOnnxOcrManager? = null

    private fun getOrCreateRecognizer(script: String): TextRecognizer = when (script) {
        SCRIPT_JAPANESE -> japaneseRecognizer ?: TextRecognition.getClient(
            JapaneseTextRecognizerOptions.Builder().build()
        ).also { japaneseRecognizer = it }
        SCRIPT_KOREAN -> koreanRecognizer ?: TextRecognition.getClient(
            KoreanTextRecognizerOptions.Builder().build()
        ).also { koreanRecognizer = it }
        SCRIPT_CHINESE -> chineseRecognizer ?: TextRecognition.getClient(
            ChineseTextRecognizerOptions.Builder().build()
        ).also { chineseRecognizer = it }
        else -> latinRecognizer ?: TextRecognition.getClient(
            TextRecognizerOptions.DEFAULT_OPTIONS
        ).also { latinRecognizer = it }
    }

    private fun getOrCreateTesseract(): TesseractOcrManager? {
        val ctx = context ?: return null
        return tesseractManager ?: TesseractOcrManager(ctx).also { tesseractManager = it }
    }

    private fun getOrCreatePaddle(): PaddleOnnxOcrManager? {
        val ctx = context ?: return null
        return paddleManager ?: PaddleOnnxOcrManager.getShared(ctx).also { paddleManager = it }
    }

    suspend fun recognizeBitmap(
        bitmap: Bitmap,
        cropOffsetLeft: Float,
        cropOffsetTop: Float,
        scaleFactor: Float = 1f,
        scaleX: Float = scaleFactor,
        scaleY: Float = scaleFactor,
        padPx: Int = 0,
        enableCjkFallback: Boolean = true,
        preferFastMlKit: Boolean = false
    ): List<TextBlockResult> {
        val prefs = preferences
        val ctx = context
        if (!preferFastMlKit && prefs != null && ctx != null) {
            when (prefs.ocrEngineMode) {
                com.bubble.screentools.model.OcrEngineMode.PADDLE_ONNX -> {
                    val pack = prefs.activePaddlePack
                    val detId = prefs.activePaddleDetId
                    val packIsLatinOnly = PaddleOnnxOcrManager.isActivePackLatinOnly(ctx, pack)
                    val explicitNonLatinSource = !prefs.autoDetectLanguage &&
                        PaddleOnnxOcrManager.isNonLatinSourceLanguage(prefs.sourceLanguageCode)
                    val paddle = getOrCreatePaddle()
                    if (!(packIsLatinOnly && explicitNonLatinSource) &&
                        paddle != null &&
                        PaddleOnnxOcrManager.isReadyForPack(ctx, pack, detId)
                    ) {
                        val paddleBlocks = paddle.recognizeBitmap(
                            bitmap = bitmap,
                            cropOffsetLeft = cropOffsetLeft - padPx / scaleX,
                            cropOffsetTop = cropOffsetTop - padPx / scaleY,
                            scaleX = scaleX,
                            scaleY = scaleY,
                            packId = pack,
                            detId = detId
                        )
                        if (paddleBlocks.isNotEmpty()) {
                            // In AUTO mode (or whenever Latin PaddleOCR output looks sparse), also check ML Kit CJK
                            // in parallel so Japanese/Korean/Chinese screens work reliably even when a Latin ONNX model is active!
                            if (packIsLatinOnly && enableCjkFallback && (prefs.autoDetectLanguage || shouldCascadeToCjk(paddleBlocks))) {
                                val scriptOrder = buildMlKitScriptOrder(
                                    autoDetect = prefs.autoDetectLanguage,
                                    sourceLangPref = prefs.sourceLanguageCode,
                                    preferredSources = prefs.preferredSourceLanguages
                                )
                                val cjkCandidates = runCjkRecognizersParallel(
                                    cjkScripts = scriptOrder.filter { it != SCRIPT_LATIN },
                                    bitmap = bitmap,
                                    cropOffsetLeft = cropOffsetLeft,
                                    cropOffsetTop = cropOffsetTop,
                                    scaleX = scaleX,
                                    scaleY = scaleY,
                                    padPx = padPx,
                                    lineLevel = true
                                )
                                val winner = selectBestMlKitCandidate(
                                    latinBlocks = paddleBlocks,
                                    cjkCandidates = cjkCandidates,
                                    scriptOrder = scriptOrder
                                )
                                if (winner !== paddleBlocks && countScriptChars(winner).totalCjkCount > 0) {
                                    return winner
                                }
                            }
                            return paddleBlocks
                        }
                    }
                }
                com.bubble.screentools.model.OcrEngineMode.TESSERACT -> {
                    if (prefs.activeTesseractLang.isNotBlank()) {
                        val tess = getOrCreateTesseract()
                        if (tess != null && TesseractOcrManager.hasAllRequestedModels(ctx, prefs.activeTesseractLang)) {
                            val tessBlocks = tess.recognizeBitmap(
                                bitmap = bitmap,
                                cropOffsetLeft = cropOffsetLeft - padPx / scaleX,
                                cropOffsetTop = cropOffsetTop - padPx / scaleY,
                                scaleFactor = scaleX,
                                langCode = prefs.activeTesseractLang,
                                scaleY = scaleY
                            )
                            if (tessBlocks.isNotEmpty()) {
                                return tessBlocks
                            }
                        }
                    }
                }
                com.bubble.screentools.model.OcrEngineMode.ML_KIT -> Unit
            }
        }

        // Line-level ML Kit gives tighter bounding boxes for Seamless In-Place Adaptive Translation (Issue #7)
        return recognizeWithMlKit(
            bitmap = bitmap,
            cropOffsetLeft = cropOffsetLeft,
            cropOffsetTop = cropOffsetTop,
            scaleX = scaleX,
            scaleY = scaleY,
            padPx = padPx,
            lineLevel = true,
            enableCjkFallback = enableCjkFallback
        )
    }

    /**
     * Scans the entire screen snapshot to detect accurate line-level selectable text blocks
     * in view coordinates. Always uses scene-text-capable ML Kit (not raw full-screen Tesseract)
     * and sanitizes giant/empty bounding boxes so Select Text works reliably.
     */
    suspend fun recognizeFullScreen(
        source: Bitmap,
        viewWidth: Int,
        viewHeight: Int,
        maxDimensionPx: Int = 1440
    ): List<TextBlockResult> {
        if (source.isRecycled) return emptyList()
        val safeSource = withContext(Dispatchers.Default) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && source.config == Bitmap.Config.HARDWARE) {
                source.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                source
            }
        }

        var workingBitmap = safeSource
        try {
            val effectiveViewW = if (viewWidth > 0) viewWidth else safeSource.width
            val effectiveViewH = if (viewHeight > 0) viewHeight else safeSource.height
            val viewToBmpX = safeSource.width.toFloat() / effectiveViewW.toFloat()
            val viewToBmpY = safeSource.height.toFloat() / effectiveViewH.toFloat()

            var bmpScale = BitmapCropHelper.computeScaleFactor(safeSource.width, safeSource.height, maxDimensionPx)
            if (bmpScale < 1f) {
                val targetW = (safeSource.width * bmpScale).roundToInt().coerceAtLeast(1)
                val targetH = (safeSource.height * bmpScale).roundToInt().coerceAtLeast(1)
                val actualScale = targetW.toFloat() / safeSource.width.toFloat()
                workingBitmap = withContext(Dispatchers.Default) {
                    Bitmap.createScaledBitmap(safeSource, targetW, targetH, true)
                }
                bmpScale = actualScale
            }

            // Always use fast, low-heat ML Kit for background full-screen scans (never CPU-heavy ONNX on every open!)
            val rawLines = recognizeWithMlKit(
                bitmap = workingBitmap,
                cropOffsetLeft = 0f,
                cropOffsetTop = 0f,
                scaleX = viewToBmpX * bmpScale,
                scaleY = viewToBmpY * bmpScale,
                padPx = 0,
                lineLevel = true,
                enableCjkFallback = false
            )
            return TextBlockSanitizer.sanitizeForSelectText(
                blocks = rawLines,
                viewWidth = effectiveViewW.toFloat(),
                viewHeight = effectiveViewH.toFloat()
            )
        } finally {
            if (workingBitmap !== safeSource && !workingBitmap.isRecycled) {
                workingBitmap.recycle()
            }
            if (safeSource !== source && !safeSource.isRecycled) {
                safeSource.recycle()
            }
        }
    }

    private suspend fun recognizeWithMlKit(
        bitmap: Bitmap,
        cropOffsetLeft: Float,
        cropOffsetTop: Float,
        scaleX: Float,
        scaleY: Float,
        padPx: Int,
        lineLevel: Boolean = false,
        enableCjkFallback: Boolean = true
    ): List<TextBlockResult> {
        if (bitmap.isRecycled) return emptyList()
        val scriptOrder = buildMlKitScriptOrder(
            autoDetect = preferences?.autoDetectLanguage ?: true,
            sourceLangPref = preferences?.sourceLanguageCode ?: "auto",
            preferredSources = preferences?.preferredSourceLanguages ?: emptyList()
        )
        val primaryScript = scriptOrder.first()
        val primaryBlocks = processWithSingleRecognizer(
            script = primaryScript,
            bitmap = bitmap,
            cropOffsetLeft = cropOffsetLeft,
            cropOffsetTop = cropOffsetTop,
            scaleX = scaleX,
            scaleY = scaleY,
            padPx = padPx,
            lineLevel = lineLevel
        )
        if (!enableCjkFallback) return primaryBlocks

        // Explicit CJK source language selected by user
        if (primaryScript != SCRIPT_LATIN) {
            if (primaryBlocks.isNotEmpty()) return primaryBlocks
            // Graceful fallback to Latin if Play Services CJK module is unavailable offline
            return processWithSingleRecognizer(
                script = SCRIPT_LATIN,
                bitmap = bitmap,
                cropOffsetLeft = cropOffsetLeft,
                cropOffsetTop = cropOffsetTop,
                scaleX = scaleX,
                scaleY = scaleY,
                padPx = padPx,
                lineLevel = lineLevel
            )
        }

        // In AUTO mode, ALWAYS check CJK recognizers in parallel (~45ms, translate-only — never on background scans!)
        // so Japanese, Korean, and Chinese text is reliably detected even alongside English headers/URLs or when
        // ML Kit Latin hallucinates Kanji/Hangul strokes as fake Latin letters.
        val isAutoMode = preferences?.autoDetectLanguage ?: true
        if (!isAutoMode && !shouldCascadeToCjk(primaryBlocks)) {
            return primaryBlocks
        }

        val cjkScripts = scriptOrder.filter { it != SCRIPT_LATIN }
        val cjkCandidates = runCjkRecognizersParallel(
            cjkScripts = cjkScripts,
            bitmap = bitmap,
            cropOffsetLeft = cropOffsetLeft,
            cropOffsetTop = cropOffsetTop,
            scaleX = scaleX,
            scaleY = scaleY,
            padPx = padPx,
            lineLevel = lineLevel
        )

        return selectBestMlKitCandidate(
            latinBlocks = primaryBlocks,
            cjkCandidates = cjkCandidates,
            scriptOrder = scriptOrder
        )
    }

    private suspend fun runCjkRecognizersParallel(
        cjkScripts: List<String>,
        bitmap: Bitmap,
        cropOffsetLeft: Float,
        cropOffsetTop: Float,
        scaleX: Float,
        scaleY: Float,
        padPx: Int,
        lineLevel: Boolean
    ): Map<String, List<TextBlockResult>> = coroutineScope {
        val jobs = cjkScripts.map { script ->
            script to async {
                if (bitmap.isRecycled) emptyList()
                else processWithSingleRecognizer(
                    script = script,
                    bitmap = bitmap,
                    cropOffsetLeft = cropOffsetLeft,
                    cropOffsetTop = cropOffsetTop,
                    scaleX = scaleX,
                    scaleY = scaleY,
                    padPx = padPx,
                    lineLevel = lineLevel
                )
            }
        }
        val out = LinkedHashMap<String, List<TextBlockResult>>(jobs.size)
        for ((script, deferred) in jobs) {
            out[script] = deferred.await()
        }
        out
    }

    private suspend fun processWithSingleRecognizer(
        script: String,
        bitmap: Bitmap,
        cropOffsetLeft: Float,
        cropOffsetTop: Float,
        scaleX: Float,
        scaleY: Float,
        padPx: Int,
        lineLevel: Boolean
    ): List<TextBlockResult> = suspendCancellableCoroutine { cont ->
        if (bitmap.isRecycled) {
            cont.resume(emptyList())
            return@suspendCancellableCoroutine
        }
        val safeScaleX = if (scaleX.isFinite() && scaleX > 0f) scaleX else 1f
        val safeScaleY = if (scaleY.isFinite() && scaleY > 0f) scaleY else 1f
        val image = InputImage.fromBitmap(bitmap, 0)
        getOrCreateRecognizer(script).process(image)
            .addOnSuccessListener { visionText ->
                val blocks = if (lineLevel) {
                    visionText.textBlocks.flatMap { block ->
                        if (block.lines.isNotEmpty()) {
                            block.lines.mapNotNull { line ->
                                val clean = line.text.trim()
                                val box = line.boundingBox ?: return@mapNotNull null
                                if (clean.isEmpty()) return@mapNotNull null
                                val mapped = RectF(
                                    cropOffsetLeft + (box.left - padPx) / safeScaleX,
                                    cropOffsetTop + (box.top - padPx) / safeScaleY,
                                    cropOffsetLeft + (box.right - padPx) / safeScaleX,
                                    cropOffsetTop + (box.bottom - padPx) / safeScaleY
                                )
                                TextBlockResult(
                                    text = clean,
                                    boundingBox = mapped,
                                    fromAccessibility = false
                                )
                            }
                        } else {
                            val clean = block.text.trim()
                            val box = block.boundingBox
                            if (clean.isNotEmpty() && box != null) {
                                listOf(
                                    TextBlockResult(
                                        text = clean,
                                        boundingBox = RectF(
                                            cropOffsetLeft + (box.left - padPx) / safeScaleX,
                                            cropOffsetTop + (box.top - padPx) / safeScaleY,
                                            cropOffsetLeft + (box.right - padPx) / safeScaleX,
                                            cropOffsetTop + (box.bottom - padPx) / safeScaleY
                                        ),
                                        fromAccessibility = false
                                    )
                                )
                            } else {
                                emptyList()
                            }
                        }
                    }
                } else {
                    visionText.textBlocks.mapNotNull { block ->
                        val clean = block.text.trim()
                        val box = block.boundingBox ?: return@mapNotNull null
                        if (clean.isEmpty()) return@mapNotNull null
                        val mapped = RectF(
                            cropOffsetLeft + (box.left - padPx) / safeScaleX,
                            cropOffsetTop + (box.top - padPx) / safeScaleY,
                            cropOffsetLeft + (box.right - padPx) / safeScaleX,
                            cropOffsetTop + (box.bottom - padPx) / safeScaleY
                        )
                        TextBlockResult(
                            text = clean,
                            boundingBox = mapped,
                            fromAccessibility = false
                        )
                    }
                }
                if (cont.isActive) cont.resume(blocks)
            }
            .addOnFailureListener {
                if (cont.isActive) cont.resume(emptyList())
            }
            .addOnCanceledListener {
                if (cont.isActive) cont.resume(emptyList())
            }
    }

    fun release() {
        latinRecognizer?.close()
        latinRecognizer = null
        japaneseRecognizer?.close()
        japaneseRecognizer = null
        koreanRecognizer?.close()
        koreanRecognizer = null
        chineseRecognizer?.close()
        chineseRecognizer = null
        tesseractManager?.release()
        tesseractManager = null
        // Keep process-shared PaddleOnnxOcrManager cached to avoid expensive ONNX re-compilation on every Bubble open
        paddleManager = null
    }

    companion object {
        const val SCRIPT_LATIN = "latin"
        const val SCRIPT_JAPANESE = "ja"
        const val SCRIPT_KOREAN = "ko"
        const val SCRIPT_CHINESE = "zh"

        private val DEFAULT_CJK_ORDER = listOf(SCRIPT_JAPANESE, SCRIPT_KOREAN, SCRIPT_CHINESE)

        data class ScriptCharCounts(
            val kanaCount: Int,
            val hangulCount: Int,
            val hanCount: Int,
            val latinAlnumCount: Int
        ) {
            val totalCjkCount: Int get() = kanaCount + hangulCount + hanCount
        }

        private fun normalizeCjkScript(code: String): String? {
            val lower = code.trim().lowercase()
            return when {
                lower == "ja" || lower == "jp" || lower == "jpn" -> SCRIPT_JAPANESE
                lower == "ko" || lower == "kr" || lower == "kor" -> SCRIPT_KOREAN
                lower == "zh" || lower.startsWith("zh-") || lower.startsWith("zh_") || lower == "chi" -> SCRIPT_CHINESE
                else -> null
            }
        }

        /**
         * Builds the ordered ML Kit recognizer dispatch queue:
         * - Explicit Japanese/Korean/Chinese source -> that CJK recognizer first, then Latin + remaining CJK.
         * - Auto-detect or Latin source -> Latin first, then CJK ordered by user's preferredSourceLanguages.
         */
        fun buildMlKitScriptOrder(
            autoDetect: Boolean,
            sourceLangPref: String,
            preferredSources: List<String> = emptyList()
        ): List<String> {
            val orderedCjk = ArrayList<String>(3)
            for (pref in preferredSources) {
                val mapped = normalizeCjkScript(pref)
                if (mapped != null && mapped !in orderedCjk) {
                    orderedCjk.add(mapped)
                }
            }
            for (fallback in DEFAULT_CJK_ORDER) {
                if (fallback !in orderedCjk) {
                    orderedCjk.add(fallback)
                }
            }

            if (!autoDetect) {
                val explicitCjk = normalizeCjkScript(sourceLangPref)
                if (explicitCjk != null) {
                    val result = ArrayList<String>(4)
                    result.add(explicitCjk)
                    result.add(SCRIPT_LATIN)
                    for (other in orderedCjk) {
                        if (other != explicitCjk) result.add(other)
                    }
                    return result
                }
            }
            return listOf(SCRIPT_LATIN) + orderedCjk
        }

        fun countScriptChars(blocks: List<TextBlockResult>): ScriptCharCounts {
            var kana = 0
            var hangul = 0
            var han = 0
            var latinAlnum = 0
            for (block in blocks) {
                for (ch in block.text) {
                    val code = ch.code
                    when {
                        code in 0x3040..0x309F || code in 0x30A0..0x30FF || code in 0xFF66..0xFF9F -> kana++
                        code in 0xAC00..0xD7AF || code in 0x1100..0x11FF || code in 0x3130..0x318F -> hangul++
                        code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF -> han++
                        ch.isLetterOrDigit() -> latinAlnum++
                    }
                }
            }
            return ScriptCharCounts(kana, hangul, han, latinAlnum)
        }

        /**
         * Returns true when Latin ML Kit output is empty, punctuation noise, or a tiny badge/header
         * (<= 2 lines and <= 24 alphanumeric chars) that might sit alongside unread CJK text.
         */
        fun shouldCascadeToCjk(latinBlocks: List<TextBlockResult>): Boolean {
            if (latinBlocks.isEmpty()) return true
            val nonWs = latinBlocks.joinToString("") { it.text }.filter { !it.isWhitespace() }
            if (nonWs.isEmpty()) return true
            val alnumCount = nonWs.count { it.isLetterOrDigit() }
            if (alnumCount == 0) return true
            if (alnumCount <= 2 && nonWs.length >= 4) return true
            return latinBlocks.size <= 2 && alnumCount <= 24
        }

        /**
         * Picks the winning ML Kit recognizer output using deterministic script-char scoring:
         * 1. Kana present -> Japanese wins immediately.
         * 2. Hangul present -> Korean wins immediately.
         * 3. Han (CJK ideographs) present -> compare Chinese vs Japanese Han yield (tie-break by preference).
         * 4. No CJK detected -> preserve crisp Latin result (or highest alphanumeric fallback).
         */
        fun selectBestMlKitCandidate(
            latinBlocks: List<TextBlockResult>,
            cjkCandidates: Map<String, List<TextBlockResult>>,
            scriptOrder: List<String> = listOf(SCRIPT_LATIN, SCRIPT_JAPANESE, SCRIPT_KOREAN, SCRIPT_CHINESE)
        ): List<TextBlockResult> {
            val jaBlocks = cjkCandidates[SCRIPT_JAPANESE].orEmpty()
            val koBlocks = cjkCandidates[SCRIPT_KOREAN].orEmpty()
            val zhBlocks = cjkCandidates[SCRIPT_CHINESE].orEmpty()

            val jaCounts = countScriptChars(jaBlocks)
            val koCounts = countScriptChars(koBlocks)
            val zhCounts = countScriptChars(zhBlocks)
            val latinAlnum = countScriptChars(latinBlocks).latinAlnumCount
            val minCjkToOverrideStrongLatin = if (latinAlnum >= 16) 2 else 1

            if (jaCounts.kanaCount >= minCjkToOverrideStrongLatin) return jaBlocks
            if (koCounts.hangulCount >= minCjkToOverrideStrongLatin) return koBlocks

            if (zhCounts.hanCount >= minCjkToOverrideStrongLatin || jaCounts.hanCount >= minCjkToOverrideStrongLatin) {
                return when {
                    zhCounts.hanCount > jaCounts.hanCount -> zhBlocks
                    jaCounts.hanCount > zhCounts.hanCount -> jaBlocks
                    else -> {
                        val jaIdx = scriptOrder.indexOf(SCRIPT_JAPANESE).let { if (it < 0) 99 else it }
                        val zhIdx = scriptOrder.indexOf(SCRIPT_CHINESE).let { if (it < 0) 99 else it }
                        if (jaIdx < zhIdx) jaBlocks else zhBlocks
                    }
                }
            }

            if (latinBlocks.isNotEmpty()) return latinBlocks
            return listOf(jaBlocks, koBlocks, zhBlocks)
                .maxByOrNull { countScriptChars(it).latinAlnumCount }
                .orEmpty()
        }
    }
}
