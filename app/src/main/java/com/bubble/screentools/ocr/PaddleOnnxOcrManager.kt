package com.bubble.screentools.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import android.provider.OpenableColumns
import com.bubble.screentools.model.TextBlockResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * PaddleOCR Mobile (PP-OCRv4 / PP-OCRv5) Engine powered by ONNX Runtime (`onnxruntime-android`).
 * - Coexists permanently alongside ML Kit and Tesseract 5 (Tesseract is never removed).
 * - Pure Kotlin DBNet post-processing & CTC decoding (zero OpenCV bloat, zero C++/NDK).
 * - Built-in downloadable `.onnx` detection & language packs stored privately in `filesDir/paddle_ocr/`.
 * - v1.2.1 Imported Model Manager: manages multiple named custom Detection (`.onnx`) and paired
 *   Recognition (`.onnx` + `.txt` bound together as 1 atomic model) with ONNX/dictionary vocab
 *   validation, model switching, clean deletion, and remote update checks.
 */
class PaddleOnnxOcrManager(private val context: Context) {

    data class PaddleLanguagePack(
        val id: String,
        val displayName: String,
        val recUrl: String,
        val dictUrl: String,
        val approxMb: Int
    )

    data class InstalledPackStatus(
        val pack: PaddleLanguagePack,
        val installed: Boolean,
        val sizeBytes: Long
    )

    enum class ImportedModelKind {
        RECOGNITION,
        DETECTION
    }

    data class ImportedPaddleModel(
        val id: String,
        val name: String,
        val kind: ImportedModelKind,
        val onnxFileName: String,
        val dictFileName: String?,
        val dictCharCount: Int,
        val onnxVocabSize: Int,
        val sizeBytes: Long,
        val importedAtMs: Long,
        val sourceTag: String = "local"
    )

    data class ModelUpdateInfo(
        val id: String,
        val displayName: String,
        val remoteBytes: Long,
        val localBytes: Long,
        val hasUpdate: Boolean
    )

    data class ModelUpdateCheckResult(
        val checkedCount: Int,
        val updatableIds: List<String>,
        val details: List<ModelUpdateInfo>,
        val online: Boolean,
        val errorMessage: String? = null
    )

    private val lock = Any()
    private var env: OrtEnvironment? = null
    private var detSession: OrtSession? = null
    private var loadedDetId: String? = null
    private var recSession: OrtSession? = null
    private var loadedPackId: String? = null
    private var loadedDict: List<String> = emptyList()

    suspend fun recognizeBitmap(
        bitmap: Bitmap,
        cropOffsetLeft: Float,
        cropOffsetTop: Float,
        scaleX: Float,
        scaleY: Float,
        packId: String,
        detId: String = BUILTIN_DET_ID
    ): List<TextBlockResult> = withContext(Dispatchers.Default) {
        if (bitmap.isRecycled) return@withContext emptyList()
        val effectivePack = packId.trim().ifBlank { DEFAULT_PACK_ID }
        val effectiveDet = detId.trim().ifBlank { BUILTIN_DET_ID }
        if (!isReadyForPack(context, effectivePack, effectiveDet)) return@withContext emptyList()

        val safeBmp = if (bitmap.config != Bitmap.Config.ARGB_8888) {
            runCatching { bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return@withContext emptyList()
        } else {
            bitmap
        }

        try {
            if (!isActive) return@withContext emptyList()
            synchronized(lock) {
                if (!isActive) return@synchronized emptyList()
                val environment = env ?: OrtEnvironment.getEnvironment().also { env = it }
                val det = getOrInitDetSessionLocked(environment, effectiveDet) ?: return@synchronized emptyList()
                val rec = getOrInitRecSessionLocked(environment, effectivePack) ?: return@synchronized emptyList()
                val dict = loadedDict
                if (dict.isEmpty() || !isActive) return@synchronized emptyList()

                // 1. Run DBNet text detection
                val boxes = runDetectionLocked(environment, det, safeBmp)
                if (boxes.isEmpty() || !isActive) return@synchronized emptyList()

                val safeScaleX = if (scaleX.isFinite() && scaleX > 0f) scaleX else 1f
                val safeScaleY = if (scaleY.isFinite() && scaleY > 0f) scaleY else 1f
                val results = ArrayList<TextBlockResult>(boxes.size)

                // 2. Crop each detected text line and run SVTR-LCNet recognition (cancelable between lines!)
                for (box in boxes.take(MAX_BOXES_PER_SCAN)) {
                    if (!isActive) break
                    // Add 2px breathing margin around tight DBNet boxes so ascenders/descenders aren't clipped
                    val cLeft = (box.left.roundToInt() - 2).coerceIn(0, safeBmp.width - 1)
                    val cTop = (box.top.roundToInt() - 2).coerceIn(0, safeBmp.height - 1)
                    val cRight = (box.right.roundToInt() + 2).coerceIn(cLeft + 1, safeBmp.width)
                    val cBottom = (box.bottom.roundToInt() + 2).coerceIn(cTop + 1, safeBmp.height)
                    val cW = cRight - cLeft
                    val cH = cBottom - cTop
                    if (cW < 6 || cH < 6) continue

                    val lineCrop = runCatching { Bitmap.createBitmap(safeBmp, cLeft, cTop, cW, cH) }.getOrNull()
                        ?: continue
                    val decoded = try {
                        runRecognitionLocked(environment, rec, lineCrop, dict)
                    } finally {
                        if (!lineCrop.isRecycled) lineCrop.recycle()
                    }

                    if (decoded.text.isNotBlank()) {
                        val mapped = RectF(
                            cropOffsetLeft + box.left / safeScaleX,
                            cropOffsetTop + box.top / safeScaleY,
                            cropOffsetLeft + box.right / safeScaleX,
                            cropOffsetTop + box.bottom / safeScaleY
                        )
                        results.add(
                            TextBlockResult(
                                text = decoded.text,
                                boundingBox = mapped,
                                fromAccessibility = false
                            )
                        )
                    }
                }
                results
            }
        } catch (_: Throwable) {
            emptyList()
        } finally {
            if (safeBmp !== bitmap && !safeBmp.isRecycled) {
                safeBmp.recycle()
            }
        }
    }

    private fun runDetectionLocked(
        environment: OrtEnvironment,
        session: OrtSession,
        source: Bitmap
    ): List<PaddleOcrPostProcessor.DetectedBox> {
        val maxSide = 736
        val ratio = if (max(source.width, source.height) > maxSide) {
            maxSide.toFloat() / max(source.width, source.height).toFloat()
        } else {
            1f
        }
        val resizedW = PaddleOcrPostProcessor.roundUpToMultipleOf32((source.width * ratio).roundToInt(), 32, maxSide)
        val resizedH = PaddleOcrPostProcessor.roundUpToMultipleOf32((source.height * ratio).roundToInt(), 32, maxSide)

        val resized = if (resizedW == source.width && resizedH == source.height) {
            source
        } else {
            Bitmap.createScaledBitmap(source, resizedW, resizedH, true)
        }

        try {
            val hw = resizedW * resizedH
            val pixels = IntArray(hw)
            resized.getPixels(pixels, 0, resizedW, 0, 0, resizedW, resizedH)

            // PaddleOCR DBNet normalization: OpenCV BGR channel order -> NCHW float32
            val inputData = FloatArray(3 * hw)
            val mean0 = 0.485f; val mean1 = 0.456f; val mean2 = 0.406f
            val std0 = 0.229f; val std1 = 0.224f; val std2 = 0.225f
            for (i in 0 until hw) {
                val px = pixels[i]
                val r = ((px shr 16) and 0xFF) / 255f
                val g = ((px shr 8) and 0xFF) / 255f
                val b = (px and 0xFF) / 255f
                inputData[i] = (b - mean0) / std0
                inputData[hw + i] = (g - mean1) / std1
                inputData[2 * hw + i] = (r - mean2) / std2
            }

            val inputName = session.inputNames.firstOrNull() ?: return emptyList()
            val shape = longArrayOf(1L, 3L, resizedH.toLong(), resizedW.toLong())
            OnnxTensor.createTensor(environment, FloatBuffer.wrap(inputData), shape).use { tensor ->
                session.run(mapOf(inputName to tensor)).use { result ->
                    val outTensor = result[0] as? OnnxTensor ?: return emptyList()
                    val outShape = outTensor.info.shape
                    val outH = if (outShape.size >= 4) outShape[2].toInt() else resizedH
                    val outW = if (outShape.size >= 4) outShape[3].toInt() else resizedW
                    val buf = outTensor.floatBuffer ?: return emptyList()
                    val probMap = FloatArray(buf.remaining())
                    buf.get(probMap)
                    return PaddleOcrPostProcessor.extractBoxesFromProbMap(
                        probMap = probMap,
                        mapWidth = outW,
                        mapHeight = outH,
                        srcWidth = source.width,
                        srcHeight = source.height
                    )
                }
            }
        } finally {
            if (resized !== source && !resized.isRecycled) {
                resized.recycle()
            }
        }
    }

    private fun runRecognitionLocked(
        environment: OrtEnvironment,
        session: OrtSession,
        crop: Bitmap,
        dict: List<String>
    ): PaddleOcrPostProcessor.DecodedText {
        val targetH = 48
        val aspect = crop.width.toFloat() / max(1, crop.height).toFloat()
        val targetW = (targetH * aspect).roundToInt().coerceIn(32, 1280)
        val resized = Bitmap.createScaledBitmap(crop, targetW, targetH, true)

        try {
            val hw = targetW * targetH
            val pixels = IntArray(hw)
            resized.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)

            // PP-OCRv4 / PP-OCRv5 recognition normalization: (val/255 - 0.5) / 0.5 -> [-1, 1] in NCHW (BGR)
            val inputData = FloatArray(3 * hw)
            for (i in 0 until hw) {
                val px = pixels[i]
                val r = (((px shr 16) and 0xFF) / 255f - 0.5f) / 0.5f
                val g = (((px shr 8) and 0xFF) / 255f - 0.5f) / 0.5f
                val b = ((px and 0xFF) / 255f - 0.5f) / 0.5f
                inputData[i] = b
                inputData[hw + i] = g
                inputData[2 * hw + i] = r
            }

            val inputName = session.inputNames.firstOrNull() ?: return PaddleOcrPostProcessor.DecodedText("", 0f)
            val shape = longArrayOf(1L, 3L, targetH.toLong(), targetW.toLong())
            OnnxTensor.createTensor(environment, FloatBuffer.wrap(inputData), shape).use { tensor ->
                session.run(mapOf(inputName to tensor)).use { result ->
                    val outTensor = result[0] as? OnnxTensor ?: return PaddleOcrPostProcessor.DecodedText("", 0f)
                    val outShape = outTensor.info.shape
                    if (outShape.size < 3) return PaddleOcrPostProcessor.DecodedText("", 0f)
                    val steps = outShape[1].toInt()
                    val vocab = outShape[2].toInt()
                    val buf = outTensor.floatBuffer ?: return PaddleOcrPostProcessor.DecodedText("", 0f)
                    val flat = FloatArray(buf.remaining())
                    buf.get(flat)
                    if (flat.size < steps * vocab) return PaddleOcrPostProcessor.DecodedText("", 0f)
                    val logits = Array(steps) { t ->
                        val row = FloatArray(vocab)
                        System.arraycopy(flat, t * vocab, row, 0, vocab)
                        row
                    }
                    return PaddleOcrPostProcessor.decodeCtc(logits, dict)
                }
            }
        } finally {
            if (!resized.isRecycled) resized.recycle()
        }
    }

    private fun getOrInitDetSessionLocked(environment: OrtEnvironment, detId: String): OrtSession? {
        val resolvedDetId = resolveActiveDetId(context, detId)
        if (detSession != null && loadedDetId == resolvedDetId) return detSession
        runCatching { detSession?.close() }
        detSession = null
        loadedDetId = null

        val detFile = getDetModelFile(context, resolvedDetId)
        if (!detFile.exists() || detFile.length() < MIN_ONNX_BYTES) return null
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
        }
        return runCatching {
            environment.createSession(detFile.absolutePath, opts).also {
                detSession = it
                loadedDetId = resolvedDetId
            }
        }.getOrNull()
    }

    private fun getOrInitRecSessionLocked(environment: OrtEnvironment, packId: String): OrtSession? {
        ensureLegacyCustomMigrated(context)
        if (recSession != null && loadedPackId == packId && loadedDict.isNotEmpty()) {
            return recSession
        }
        runCatching { recSession?.close() }
        recSession = null
        loadedPackId = null
        loadedDict = emptyList()

        val recFile = getRecModelFile(context, packId)
        val dictFile = getDictFile(context, packId)
        if (!recFile.exists() || recFile.length() < MIN_ONNX_BYTES || !dictFile.exists()) return null

        val dict = runCatching {
            dictFile.readLines(Charsets.UTF_8).filter { it.isNotEmpty() }
        }.getOrNull().orEmpty()
        if (dict.isEmpty()) return null

        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
        }
        return runCatching {
            environment.createSession(recFile.absolutePath, opts).also {
                recSession = it
                loadedPackId = packId
                loadedDict = dict
            }
        }.getOrNull()
    }

    fun release() {
        synchronized(lock) {
            runCatching { detSession?.close() }
            runCatching { recSession?.close() }
            detSession = null
            loadedDetId = null
            recSession = null
            loadedPackId = null
            loadedDict = emptyList()
        }
    }

    companion object {
        const val DEFAULT_PACK_ID = "latin"
        const val CUSTOM_PACK_ID = "custom"
        const val BUILTIN_DET_ID = "builtin_det_v4"
        const val IMPORTED_REC_PREFIX = "imp_rec_"
        const val IMPORTED_DET_PREFIX = "imp_det_"
        const val LEGACY_MIGRATED_REC_ID = "${IMPORTED_REC_PREFIX}legacy"
        const val MIN_ONNX_BYTES = 100 * 1024L
        const val MAX_ONNX_BYTES = 120 * 1024 * 1024L
        const val MIN_DICT_LINES = 10
        private const val MAX_BOXES_PER_SCAN = 32
        private const val IMPORTED_REGISTRY_FILE = "imported_models.json"
        private const val REMOTE_VERSIONS_FILE = "remote_versions.json"

        @Volatile
        private var sharedInstance: PaddleOnnxOcrManager? = null

        fun getShared(context: Context): PaddleOnnxOcrManager {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: PaddleOnnxOcrManager(context.applicationContext).also {
                    sharedInstance = it
                }
            }
        }

        fun invalidateSharedSessions() {
            sharedInstance?.release()
        }

        private val NON_LATIN_SOURCE_CODES = setOf(
            "ja", "zh", "zh-cn", "zh-tw", "ko", "ar", "fa", "ur", "he", "iw",
            "ru", "uk", "bg", "be", "mk", "sr", "el", "th", "lo", "my", "km",
            "hi", "bn", "ta", "te", "ml", "kn", "gu", "mr", "pa", "ne", "si",
            "ka", "hy", "am"
        )

        /**
         * Returns true when a source language code uses a non-Latin script (Japanese, Chinese,
         * Korean, Arabic, Cyrillic, Thai, Indic, etc.) that a Latin-only PaddleOCR model cannot read.
         */
        fun isNonLatinSourceLanguage(langCode: String): Boolean {
            val clean = langCode.trim().lowercase()
            if (clean.isBlank() || clean == "auto") return false
            return clean in NON_LATIN_SOURCE_CODES
        }

        /**
         * Returns true if the given PaddleOCR pack only covers Latin characters (not CJK/Arabic/Korean).
         */
        fun isLatinOnlyPack(packId: String, dictCharCount: Int = 0, displayName: String = ""): Boolean {
            val clean = packId.trim().lowercase()
            if (clean == "latin" || clean == "en") return true
            if (clean == "ch" || clean == "ar" || clean == "ko") return false
            val lowName = displayName.lowercase()
            if (lowName.contains("cjk") || lowName.contains("japan") || lowName.contains("chinese") ||
                lowName.contains("kanji") || lowName.contains("korean") || lowName.contains("arabic")
            ) {
                return false
            }
            // CJK/multilingual dicts have > 2,000 characters; Latin dicts (incl. PP-OCRv5 836 chars) have < 1,500
            return dictCharCount in 1..1500 || lowName.contains("latin") || lowName.contains("english")
        }

        fun isActivePackLatinOnly(context: Context, packId: String): Boolean {
            val clean = packId.trim().lowercase()
            if (clean == "latin" || clean == "en") return true
            if (clean == "ch" || clean == "ar" || clean == "ko") return false
            val imported = listImportedModels(context, ImportedModelKind.RECOGNITION)
                .firstOrNull { it.id == clean || (clean == CUSTOM_PACK_ID && it.id == LEGACY_MIGRATED_REC_ID) }
            return if (imported != null) {
                isLatinOnlyPack(imported.id, imported.dictCharCount, imported.name)
            } else {
                false
            }
        }

        const val DET_MODEL_URL =
            "https://huggingface.co/SWHL/RapidOCR/resolve/main/PP-OCRv4/ch_PP-OCRv4_det_infer.onnx"

        val AVAILABLE_PACKS: List<PaddleLanguagePack> = listOf(
            PaddleLanguagePack(
                id = "latin",
                displayName = "Latin / Indonesian / European (PP-OCR)",
                recUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/latin/rec.onnx",
                dictUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/latin/dict.txt",
                approxMb = 8
            ),
            PaddleLanguagePack(
                id = "en",
                displayName = "English (PP-OCRv4)",
                recUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/english/rec.onnx",
                dictUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/english/dict.txt",
                approxMb = 8
            ),
            PaddleLanguagePack(
                id = "ch",
                displayName = "Chinese / English / Kanji (PP-OCRv4)",
                recUrl = "https://huggingface.co/SWHL/RapidOCR/resolve/main/PP-OCRv4/ch_PP-OCRv4_rec_infer.onnx",
                dictUrl = "https://raw.githubusercontent.com/PaddlePaddle/PaddleOCR/release/2.7/ppocr/utils/ppocr_keys_v1.txt",
                approxMb = 11
            ),
            PaddleLanguagePack(
                id = "ar",
                displayName = "Arabic / العربية (PP-OCR)",
                recUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/arabic/rec.onnx",
                dictUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/arabic/dict.txt",
                approxMb = 9
            ),
            PaddleLanguagePack(
                id = "ko",
                displayName = "Korean / 한국어 (PP-OCR)",
                recUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/korean/rec.onnx",
                dictUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/korean/dict.txt",
                approxMb = 13
            )
        )

        fun getModelsDir(context: Context): File =
            File(context.filesDir, "paddle_ocr").apply { mkdirs() }

        fun getImportedRootDir(context: Context): File =
            File(getModelsDir(context), "imported").apply { mkdirs() }

        fun getImportedModelDir(context: Context, modelId: String): File =
            File(getImportedRootDir(context), sanitizeModelId(modelId))

        fun getDetModelFile(context: Context): File =
            File(getModelsDir(context), "det_v4.onnx")

        fun getDetModelFile(context: Context, detId: String): File {
            val clean = detId.trim()
            return if (clean.startsWith(IMPORTED_DET_PREFIX)) {
                File(getImportedModelDir(context, clean), "det.onnx")
            } else {
                getDetModelFile(context)
            }
        }

        fun getRecModelFile(context: Context, packId: String): File {
            val clean = packId.trim().lowercase()
            return when {
                clean.startsWith(IMPORTED_REC_PREFIX) -> File(getImportedModelDir(context, clean), "rec.onnx")
                clean == CUSTOM_PACK_ID -> {
                    val migrated = File(getImportedModelDir(context, LEGACY_MIGRATED_REC_ID), "rec.onnx")
                    if (migrated.exists()) migrated else File(getModelsDir(context), "rec_$CUSTOM_PACK_ID.onnx")
                }
                else -> File(getModelsDir(context), "rec_$clean.onnx")
            }
        }

        fun getDictFile(context: Context, packId: String): File {
            val clean = packId.trim().lowercase()
            return when {
                clean.startsWith(IMPORTED_REC_PREFIX) -> File(getImportedModelDir(context, clean), "dict.txt")
                clean == CUSTOM_PACK_ID -> {
                    val migrated = File(getImportedModelDir(context, LEGACY_MIGRATED_REC_ID), "dict.txt")
                    if (migrated.exists()) migrated else File(getModelsDir(context), "dict_$CUSTOM_PACK_ID.txt")
                }
                else -> File(getModelsDir(context), "dict_$clean.txt")
            }
        }

        fun isBuiltinDetectionInstalled(context: Context): Boolean {
            val f = getDetModelFile(context)
            return f.exists() && f.length() >= MIN_ONNX_BYTES
        }

        fun isDetectionModelInstalled(context: Context, detId: String = BUILTIN_DET_ID): Boolean {
            val specific = getDetModelFile(context, detId)
            if (specific.exists() && specific.length() >= MIN_ONNX_BYTES) return true
            if (detId != BUILTIN_DET_ID && isBuiltinDetectionInstalled(context)) return true
            return listImportedModels(context, ImportedModelKind.DETECTION).any {
                val f = getDetModelFile(context, it.id)
                f.exists() && f.length() >= MIN_ONNX_BYTES
            }
        }

        fun resolveActiveDetId(context: Context, preferredDetId: String): String {
            val clean = preferredDetId.trim().ifBlank { BUILTIN_DET_ID }
            val chosen = getDetModelFile(context, clean)
            if (chosen.exists() && chosen.length() >= MIN_ONNX_BYTES) return clean
            if (isBuiltinDetectionInstalled(context)) return BUILTIN_DET_ID
            val firstImportedDet = listImportedModels(context, ImportedModelKind.DETECTION).firstOrNull {
                val f = getDetModelFile(context, it.id)
                f.exists() && f.length() >= MIN_ONNX_BYTES
            }
            return firstImportedDet?.id ?: BUILTIN_DET_ID
        }

        fun isPackInstalled(context: Context, packId: String): Boolean {
            ensureLegacyCustomMigrated(context)
            val rec = getRecModelFile(context, packId)
            val dict = getDictFile(context, packId)
            return rec.exists() && rec.length() >= MIN_ONNX_BYTES && dict.exists() && dict.length() > 8L
        }

        fun isReadyForPack(context: Context, packId: String, detId: String = BUILTIN_DET_ID): Boolean {
            return isDetectionModelInstalled(context, detId) && isPackInstalled(context, packId)
        }

        fun listInstalledPackIds(context: Context): List<String> {
            ensureLegacyCustomMigrated(context)
            val builtin = AVAILABLE_PACKS.map { it.id }.filter { isPackInstalled(context, it) }
            val imported = listImportedModels(context, ImportedModelKind.RECOGNITION)
                .map { it.id }
                .filter { isPackInstalled(context, it) }
            return (builtin + imported).distinct()
        }

        fun listAllPackStatuses(context: Context): List<InstalledPackStatus> {
            return AVAILABLE_PACKS.map { pack ->
                val rec = getRecModelFile(context, pack.id)
                val installed = isPackInstalled(context, pack.id)
                InstalledPackStatus(pack, installed, if (installed) rec.length() else 0L)
            }
        }

        fun getDisplayNameForPack(context: Context, packId: String): String {
            ensureLegacyCustomMigrated(context)
            val clean = packId.trim()
            AVAILABLE_PACKS.firstOrNull { it.id == clean }?.let { return it.displayName }
            val lookupId = if (clean == CUSTOM_PACK_ID) LEGACY_MIGRATED_REC_ID else clean
            listImportedModels(context, ImportedModelKind.RECOGNITION)
                .firstOrNull { it.id == lookupId }
                ?.let { return it.name }
            return clean.ifBlank { DEFAULT_PACK_ID }
        }

        fun getDisplayNameForDet(context: Context, detId: String): String {
            val clean = detId.trim().ifBlank { BUILTIN_DET_ID }
            if (clean == BUILTIN_DET_ID) return "PP-OCRv4 Detection (Built-in)"
            listImportedModels(context, ImportedModelKind.DETECTION)
                .firstOrNull { it.id == clean }
                ?.let { return it.name }
            return "PP-OCRv4 Detection (Built-in)"
        }

        fun deletePack(context: Context, packId: String): Boolean {
            invalidateSharedSessions()
            if (packId.startsWith(IMPORTED_REC_PREFIX)) {
                return deleteImportedModel(context, packId)
            }
            val rec = getRecModelFile(context, packId)
            val dict = getDictFile(context, packId)
            val ok1 = !rec.exists() || rec.delete()
            val ok2 = !dict.exists() || dict.delete()
            return ok1 && ok2
        }

        /**
         * Migrates legacy `rec_custom.onnx` + `dict_custom.txt` (from v1.2.0) into the new
         * Imported Model Manager registry so users never lose previously imported custom models.
         */
        fun ensureLegacyCustomMigrated(context: Context) {
            val legacyRec = File(getModelsDir(context), "rec_$CUSTOM_PACK_ID.onnx")
            val legacyDict = File(getModelsDir(context), "dict_$CUSTOM_PACK_ID.txt")
            if (!legacyRec.exists() || !legacyDict.exists()) return
            if (legacyRec.length() < MIN_ONNX_BYTES || legacyDict.length() <= 8L) return

            val current = readImportedRegistry(context).toMutableList()
            if (current.any { it.id == LEGACY_MIGRATED_REC_ID }) return

            val destDir = getImportedModelDir(context, LEGACY_MIGRATED_REC_ID).apply { mkdirs() }
            val destRec = File(destDir, "rec.onnx")
            val destDict = File(destDir, "dict.txt")
            val movedRec = legacyRec.renameTo(destRec) || runCatching { legacyRec.copyTo(destRec, overwrite = true); legacyRec.delete() }.getOrDefault(false)
            val movedDict = legacyDict.renameTo(destDict) || runCatching { legacyDict.copyTo(destDict, overwrite = true); legacyDict.delete() }.getOrDefault(false)
            if (!movedRec || !movedDict) return

            val dictCount = runCatching { destDict.readLines(Charsets.UTF_8).count { it.isNotEmpty() } }.getOrDefault(0)
            current.add(
                ImportedPaddleModel(
                    id = LEGACY_MIGRATED_REC_ID,
                    name = "Custom Recognition (Migrated)",
                    kind = ImportedModelKind.RECOGNITION,
                    onnxFileName = "rec_custom.onnx",
                    dictFileName = "dict_custom.txt",
                    dictCharCount = dictCount,
                    onnxVocabSize = -1,
                    sizeBytes = destRec.length() + destDict.length(),
                    importedAtMs = System.currentTimeMillis(),
                    sourceTag = "migrated"
                )
            )
            writeImportedRegistry(context, current)
        }

        fun listImportedModels(
            context: Context,
            kindFilter: ImportedModelKind? = null
        ): List<ImportedPaddleModel> {
            ensureLegacyCustomMigrated(context)
            val all = readImportedRegistry(context)
            val valid = all.filter { entry ->
                when (entry.kind) {
                    ImportedModelKind.RECOGNITION -> {
                        val dir = getImportedModelDir(context, entry.id)
                        val rec = File(dir, "rec.onnx")
                        val dict = File(dir, "dict.txt")
                        rec.exists() && rec.length() >= MIN_ONNX_BYTES && dict.exists() && dict.length() > 8L
                    }
                    ImportedModelKind.DETECTION -> {
                        val det = File(getImportedModelDir(context, entry.id), "det.onnx")
                        det.exists() && det.length() >= MIN_ONNX_BYTES
                    }
                }
            }
            if (valid.size != all.size) {
                writeImportedRegistry(context, valid)
            }
            val sorted = valid.sortedByDescending { it.importedAtMs }
            return if (kindFilter == null) sorted else sorted.filter { it.kind == kindFilter }
        }

        fun deleteImportedModel(context: Context, modelId: String): Boolean {
            invalidateSharedSessions()
            val dir = getImportedModelDir(context, modelId)
            val deletedDir = !dir.exists() || dir.deleteRecursively()
            val updated = readImportedRegistry(context).filterNot { it.id == modelId }
            writeImportedRegistry(context, updated)
            return deletedDir
        }

        /**
         * Pure compatibility helper verifying ONNX recognition output vocabulary size
         * against `.txt` dictionary character count (PP-OCRv4 / PP-OCRv5 CTC heads use
         * index 0 = blank, 1..N = dict chars, and optional N+1 = space char).
         */
        fun isVocabCompatibleWithDict(onnxVocabSize: Int, dictCharCount: Int): Boolean {
            if (dictCharCount < MIN_DICT_LINES) return false
            if (onnxVocabSize <= 0) return true // Dynamic dimension in ONNX graph metadata
            return onnxVocabSize in (dictCharCount + 1)..(dictCharCount + 2)
        }

        fun serializeImportedModelsJson(models: List<ImportedPaddleModel>): String {
            val arr = JSONArray()
            for (m in models) {
                arr.put(JSONObject().apply {
                    put("id", m.id)
                    put("name", m.name)
                    put("kind", m.kind.name)
                    put("onnxFileName", m.onnxFileName)
                    put("dictFileName", m.dictFileName ?: JSONObject.NULL)
                    put("dictCharCount", m.dictCharCount)
                    put("onnxVocabSize", m.onnxVocabSize)
                    put("sizeBytes", m.sizeBytes)
                    put("importedAtMs", m.importedAtMs)
                    put("sourceTag", m.sourceTag)
                })
            }
            return arr.toString()
        }

        fun parseImportedModelsJson(raw: String): List<ImportedPaddleModel> {
            if (raw.isBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                val out = ArrayList<ImportedPaddleModel>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "").trim()
                    if (id.isBlank()) continue
                    val kind = runCatching {
                        ImportedModelKind.valueOf(obj.optString("kind", ImportedModelKind.RECOGNITION.name))
                    }.getOrDefault(ImportedModelKind.RECOGNITION)
                    out.add(
                        ImportedPaddleModel(
                            id = id,
                            name = obj.optString("name", id).ifBlank { id },
                            kind = kind,
                            onnxFileName = obj.optString("onnxFileName", "model.onnx"),
                            dictFileName = if (obj.isNull("dictFileName")) null else obj.optString("dictFileName", "").ifBlank { null },
                            dictCharCount = obj.optInt("dictCharCount", 0),
                            onnxVocabSize = obj.optInt("onnxVocabSize", -1),
                            sizeBytes = obj.optLong("sizeBytes", 0L),
                            importedAtMs = obj.optLong("importedAtMs", 0L),
                            sourceTag = obj.optString("sourceTag", "local")
                        )
                    )
                }
                out
            }.getOrDefault(emptyList())
        }

        fun resolveDisplayName(context: Context, uri: Uri): String {
            return runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull().orEmpty()
        }

        /**
         * Atomically imports a paired Recognition model (`.onnx` + `.txt`) as 1 unified model entry,
         * validating that ONNX Runtime loads the `.onnx` file and that its output vocabulary matches
         * the `.txt` dictionary line count.
         */
        suspend fun importRecognitionPack(
            context: Context,
            displayName: String?,
            onnxUri: Uri,
            dictUri: Uri
        ): Result<ImportedPaddleModel> = withContext(Dispatchers.IO) {
            val tmpDir = File(getImportedRootDir(context), ".tmp_rec_${System.currentTimeMillis()}").apply { mkdirs() }
            try {
                val onnxName = resolveDisplayName(context, onnxUri).ifBlank { "rec.onnx" }
                val dictName = resolveDisplayName(context, dictUri).ifBlank { "dict.txt" }
                require(onnxName.lowercase().endsWith(".onnx")) {
                    "Recognition model file must end with .onnx (got: $onnxName)."
                }
                require(dictName.lowercase().endsWith(".txt")) {
                    "Dictionary file must end with .txt (got: $dictName)."
                }

                val tmpRec = File(tmpDir, "rec.onnx")
                val tmpDict = File(tmpDir, "dict.txt")
                val recBytes = copyUriToFile(context, onnxUri, tmpRec, MIN_ONNX_BYTES, MAX_ONNX_BYTES)
                val dictBytes = copyUriToFile(context, dictUri, tmpDict, 8L, 10 * 1024 * 1024L)

                val dictLines = tmpDict.readLines(Charsets.UTF_8).filter { it.isNotEmpty() }
                require(dictLines.size >= MIN_DICT_LINES) {
                    "Dictionary .txt has too few characters (${dictLines.size}). Expected at least $MIN_DICT_LINES lines."
                }

                val vocabSize = inspectRecognitionOnnxVocab(tmpRec)
                if (!isVocabCompatibleWithDict(vocabSize, dictLines.size)) {
                    throw IllegalArgumentException(
                        "Model & dictionary mismatch: ONNX vocab=$vocabSize vs dict=${dictLines.size} chars (expected ${dictLines.size + 1} or ${dictLines.size + 2}). Select the matching .onnx and .txt pair."
                    )
                }

                val modelId = "${IMPORTED_REC_PREFIX}${System.currentTimeMillis()}"
                val finalDir = getImportedModelDir(context, modelId)
                if (finalDir.exists()) finalDir.deleteRecursively()
                check(tmpDir.renameTo(finalDir)) { "Failed to finalize imported recognition model." }

                val cleanName = displayName?.trim()?.takeIf { it.isNotBlank() }
                    ?: onnxName.removeSuffix(".onnx").replace('_', ' ').ifBlank { "Custom Recognition" }
                val entry = ImportedPaddleModel(
                    id = modelId,
                    name = cleanName,
                    kind = ImportedModelKind.RECOGNITION,
                    onnxFileName = onnxName,
                    dictFileName = dictName,
                    dictCharCount = dictLines.size,
                    onnxVocabSize = vocabSize,
                    sizeBytes = recBytes + dictBytes,
                    importedAtMs = System.currentTimeMillis(),
                    sourceTag = "local"
                )
                val current = readImportedRegistry(context).toMutableList()
                current.add(entry)
                writeImportedRegistry(context, current)
                Result.success(entry)
            } catch (t: Throwable) {
                tmpDir.deleteRecursively()
                Result.failure(t)
            }
        }

        /**
         * Atomically imports a custom Detection `.onnx` model as a named entry in Imported Model Manager.
         */
        suspend fun importDetectionModel(
            context: Context,
            displayName: String?,
            onnxUri: Uri
        ): Result<ImportedPaddleModel> = withContext(Dispatchers.IO) {
            val tmpDir = File(getImportedRootDir(context), ".tmp_det_${System.currentTimeMillis()}").apply { mkdirs() }
            try {
                val onnxName = resolveDisplayName(context, onnxUri).ifBlank { "det.onnx" }
                require(onnxName.lowercase().endsWith(".onnx")) {
                    "Detection model file must end with .onnx (got: $onnxName)."
                }

                val tmpDet = File(tmpDir, "det.onnx")
                val detBytes = copyUriToFile(context, onnxUri, tmpDet, MIN_ONNX_BYTES, MAX_ONNX_BYTES)
                validateDetectionOnnx(tmpDet)

                val modelId = "${IMPORTED_DET_PREFIX}${System.currentTimeMillis()}"
                val finalDir = getImportedModelDir(context, modelId)
                if (finalDir.exists()) finalDir.deleteRecursively()
                check(tmpDir.renameTo(finalDir)) { "Failed to finalize imported detection model." }

                val cleanName = displayName?.trim()?.takeIf { it.isNotBlank() }
                    ?: onnxName.removeSuffix(".onnx").replace('_', ' ').ifBlank { "Custom Detection" }
                val entry = ImportedPaddleModel(
                    id = modelId,
                    name = cleanName,
                    kind = ImportedModelKind.DETECTION,
                    onnxFileName = onnxName,
                    dictFileName = null,
                    dictCharCount = 0,
                    onnxVocabSize = -1,
                    sizeBytes = detBytes,
                    importedAtMs = System.currentTimeMillis(),
                    sourceTag = "local"
                )
                val current = readImportedRegistry(context).toMutableList()
                current.add(entry)
                writeImportedRegistry(context, current)
                Result.success(entry)
            } catch (t: Throwable) {
                tmpDir.deleteRecursively()
                Result.failure(t)
            }
        }

        suspend fun downloadDetectionModel(context: Context): Result<File> = withContext(Dispatchers.IO) {
            downloadFileAtomic(DET_MODEL_URL, getDetModelFile(context), MIN_ONNX_BYTES).also { res ->
                if (res.isSuccess) {
                    val meta = probeRemoteMetadata(DET_MODEL_URL)
                    saveRemoteVersion(context, "det", meta.first, res.getOrNull()?.length() ?: meta.second)
                }
            }
        }

        suspend fun downloadPack(context: Context, packId: String): Result<String> = withContext(Dispatchers.IO) {
            val pack = AVAILABLE_PACKS.firstOrNull { it.id == packId }
                ?: return@withContext Result.failure(IllegalArgumentException("Unknown PaddleOCR pack: $packId"))
            if (!isDetectionModelInstalled(context)) {
                downloadDetectionModel(context).onFailure { return@withContext Result.failure(it) }
            }
            val recFile = getRecModelFile(context, pack.id)
            downloadFileAtomic(pack.recUrl, recFile, MIN_ONNX_BYTES)
                .onFailure { return@withContext Result.failure(it) }
            downloadFileAtomic(pack.dictUrl, getDictFile(context, pack.id), 16L)
                .onFailure { return@withContext Result.failure(it) }
            val meta = probeRemoteMetadata(pack.recUrl)
            saveRemoteVersion(context, "pack_${pack.id}", meta.first, recFile.length())
            Result.success(pack.id)
        }

        /**
         * Performs lightweight HTTP HEAD checks on installed built-in PaddleOCR models
         * to determine whether newer remote versions are available for download.
         */
        suspend fun checkModelUpdates(context: Context): ModelUpdateCheckResult = withContext(Dispatchers.IO) {
            val checks = mutableListOf<Triple<String, String, Pair<String, Long>>>()
            if (isBuiltinDetectionInstalled(context)) {
                checks.add(
                    Triple(
                        BUILTIN_DET_ID,
                        "PP-OCRv4 Detection (Built-in)",
                        DET_MODEL_URL to getDetModelFile(context).length()
                    )
                )
            }
            for (pack in AVAILABLE_PACKS) {
                if (isPackInstalled(context, pack.id)) {
                    checks.add(
                        Triple(
                            pack.id,
                            pack.displayName,
                            pack.recUrl to getRecModelFile(context, pack.id).length()
                        )
                    )
                }
            }
            if (checks.isEmpty()) {
                return@withContext ModelUpdateCheckResult(
                    checkedCount = 0,
                    updatableIds = emptyList(),
                    details = emptyList(),
                    online = true
                )
            }

            val savedVersions = readRemoteVersions(context)
            val details = mutableListOf<ModelUpdateInfo>()
            val updatable = mutableListOf<String>()
            var anyOnline = false
            var lastErr: String? = null

            for ((id, name, urlAndLocal) in checks) {
                val (url, localBytes) = urlAndLocal
                try {
                    val (remoteEtag, remoteBytes) = probeRemoteMetadataStrict(url)
                    anyOnline = true
                    val versionKey = if (id == BUILTIN_DET_ID) "det" else "pack_$id"
                    val cached = savedVersions.optJSONObject(versionKey)
                    val cachedEtag = cached?.optString("etag", "").orEmpty()
                    val hasUpdate = when {
                        remoteEtag.isNotBlank() && cachedEtag.isNotBlank() -> remoteEtag != cachedEtag
                        remoteBytes > 0L && localBytes > 0L -> abs(remoteBytes - localBytes) > 1024L
                        else -> false
                    }
                    if (hasUpdate) updatable.add(id)
                    details.add(ModelUpdateInfo(id, name, remoteBytes, localBytes, hasUpdate))
                } catch (t: Throwable) {
                    lastErr = t.message ?: "Network error"
                }
            }

            ModelUpdateCheckResult(
                checkedCount = details.size,
                updatableIds = updatable,
                details = details,
                online = anyOnline,
                errorMessage = if (!anyOnline) lastErr else null
            )
        }

        private fun inspectRecognitionOnnxVocab(file: File): Int {
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(1)
            }
            env.createSession(file.absolutePath, opts).use { session ->
                val outInfo = session.outputInfo.values.firstOrNull()?.info as? TensorInfo
                    ?: return -1
                val shape = outInfo.shape
                if (shape.size == 4 && shape[1] == 1L) {
                    throw IllegalArgumentException(
                        "Selected .onnx appears to be a Detection model (4D output map), not a Recognition model."
                    )
                }
                if (shape.size < 3) {
                    throw IllegalArgumentException(
                        "Selected .onnx output rank (${shape.size}) is not compatible with PaddleOCR Recognition."
                    )
                }
                return shape.last().toInt()
            }
        }

        private fun validateDetectionOnnx(file: File) {
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(1)
            }
            env.createSession(file.absolutePath, opts).use { session ->
                val outInfo = session.outputInfo.values.firstOrNull()?.info as? TensorInfo
                    ?: return
                val shape = outInfo.shape
                if (shape.size == 3 && shape.last() > 10L) {
                    throw IllegalArgumentException(
                        "Selected .onnx appears to be a Recognition model (vocab=${shape.last()}), not a Detection model."
                    )
                }
            }
        }

        private fun copyUriToFile(
            context: Context,
            uri: Uri,
            dest: File,
            minBytes: Long,
            maxBytes: Long
        ): Long {
            var total = 0L
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > maxBytes) {
                            throw IllegalArgumentException("File exceeds ${maxBytes / (1024 * 1024)} MB safety limit.")
                        }
                        out.write(buf, 0, read)
                    }
                }
            } ?: error("Cannot open selected file.")
            if (total < minBytes) {
                dest.delete()
                throw IllegalArgumentException("File is too small or corrupted ($total bytes).")
            }
            return total
        }

        private fun readImportedRegistry(context: Context): List<ImportedPaddleModel> {
            val file = File(getModelsDir(context), IMPORTED_REGISTRY_FILE)
            if (!file.exists()) return emptyList()
            val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
            return parseImportedModelsJson(raw)
        }

        private fun writeImportedRegistry(context: Context, models: List<ImportedPaddleModel>) {
            val file = File(getModelsDir(context), IMPORTED_REGISTRY_FILE)
            val tmp = File(file.parentFile, "${file.name}.tmp")
            runCatching {
                tmp.writeText(serializeImportedModelsJson(models), Charsets.UTF_8)
                if (file.exists()) file.delete()
                tmp.renameTo(file)
            }
        }

        private fun readRemoteVersions(context: Context): JSONObject {
            val file = File(getModelsDir(context), REMOTE_VERSIONS_FILE)
            if (!file.exists()) return JSONObject()
            return runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrDefault(JSONObject())
        }

        private fun saveRemoteVersion(context: Context, key: String, etag: String, length: Long) {
            runCatching {
                val root = readRemoteVersions(context)
                root.put(key, JSONObject().apply {
                    put("etag", etag)
                    put("contentLength", length)
                    put("checkedAtMs", System.currentTimeMillis())
                })
                File(getModelsDir(context), REMOTE_VERSIONS_FILE).writeText(root.toString(), Charsets.UTF_8)
            }
        }

        private fun probeRemoteMetadata(urlStr: String): Pair<String, Long> {
            return runCatching { probeRemoteMetadataStrict(urlStr) }.getOrDefault("" to -1L)
        }

        private fun probeRemoteMetadataStrict(urlStr: String): Pair<String, Long> {
            var conn: HttpURLConnection? = null
            return try {
                conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    requestMethod = "HEAD"
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "Bubble-Android/1.2.1")
                }
                val code = conn.responseCode
                check(code in 200..399) { "HTTP $code" }
                val etag = conn.getHeaderField("ETag")?.trim().orEmpty()
                val len = conn.contentLengthLong
                etag to len
            } finally {
                conn?.disconnect()
            }
        }

        private fun sanitizeModelId(id: String): String {
            return id.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "custom" }
        }

        private fun downloadFileAtomic(urlStr: String, target: File, minBytes: Long): Result<File> = runCatching {
            val tmp = File(target.parentFile, "${target.name}.part")
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 60_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "Bubble-Android/1.2.1")
                }
                val status = conn.responseCode
                check(status in 200..299) { "HTTP $status while downloading ${target.name}" }
                var total = 0L
                conn.inputStream.use { input ->
                    FileOutputStream(tmp).use { out ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            total += read
                            if (total > MAX_ONNX_BYTES) error("Download exceeds 120 MB limit")
                            out.write(buf, 0, read)
                        }
                    }
                }
                check(total >= minBytes) { "Downloaded file too small ($total bytes)" }
                if (target.exists()) target.delete()
                check(tmp.renameTo(target)) { "Failed to finalize ${target.name}" }
                target
            } catch (t: Throwable) {
                tmp.delete()
                throw t
            } finally {
                conn?.disconnect()
            }
        }
    }
}
