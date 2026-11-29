package com.bubble.screentools.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import android.provider.OpenableColumns
import com.bubble.screentools.model.TextBlockResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * PaddleOCR Mobile (PP-OCRv4) Engine powered by ONNX Runtime (`onnxruntime-android`) — Issue #9.
 * - Coexists permanently alongside ML Kit and Tesseract 5 (Tesseract is never removed).
 * - Pure Kotlin DBNet post-processing & CTC decoding (zero OpenCV bloat, zero C++/NDK).
 * - On-demand downloadable `.onnx` detection & language packs stored privately in `filesDir/paddle_ocr/`.
 * - Supports importing custom user/fine-tuned `.onnx` & `.txt` dictionary files via Android SAF.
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

    private val lock = Any()
    private var env: OrtEnvironment? = null
    private var detSession: OrtSession? = null
    private var recSession: OrtSession? = null
    private var loadedPackId: String? = null
    private var loadedDict: List<String> = emptyList()

    suspend fun recognizeBitmap(
        bitmap: Bitmap,
        cropOffsetLeft: Float,
        cropOffsetTop: Float,
        scaleX: Float,
        scaleY: Float,
        packId: String
    ): List<TextBlockResult> = withContext(Dispatchers.Default) {
        if (bitmap.isRecycled) return@withContext emptyList()
        val effectivePack = packId.trim().ifBlank { DEFAULT_PACK_ID }
        if (!isReadyForPack(context, effectivePack)) return@withContext emptyList()

        val safeBmp = if (bitmap.config != Bitmap.Config.ARGB_8888) {
            runCatching { bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return@withContext emptyList()
        } else {
            bitmap
        }

        try {
            synchronized(lock) {
                val environment = env ?: OrtEnvironment.getEnvironment().also { env = it }
                val det = getOrInitDetSessionLocked(environment) ?: return@synchronized emptyList()
                val rec = getOrInitRecSessionLocked(environment, effectivePack) ?: return@synchronized emptyList()
                val dict = loadedDict
                if (dict.isEmpty()) return@synchronized emptyList()

                // 1. Run DBNet text detection
                val boxes = runDetectionLocked(environment, det, safeBmp)
                if (boxes.isEmpty()) return@synchronized emptyList()

                val safeScaleX = if (scaleX.isFinite() && scaleX > 0f) scaleX else 1f
                val safeScaleY = if (scaleY.isFinite() && scaleY > 0f) scaleY else 1f
                val results = ArrayList<TextBlockResult>(boxes.size)

                // 2. Crop each detected text line and run SVTR-LCNet recognition
                for (box in boxes.take(MAX_BOXES_PER_SCAN)) {
                    val cLeft = box.left.roundToInt().coerceIn(0, safeBmp.width - 1)
                    val cTop = box.top.roundToInt().coerceIn(0, safeBmp.height - 1)
                    val cW = (box.right - box.left).roundToInt().coerceIn(1, safeBmp.width - cLeft)
                    val cH = (box.bottom - box.top).roundToInt().coerceIn(1, safeBmp.height - cTop)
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
        val maxSide = 960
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

            // ImageNet normalization (RGB -> NCHW float32)
            val inputData = FloatArray(3 * hw)
            val meanR = 0.485f; val meanG = 0.456f; val meanB = 0.406f
            val stdR = 0.229f; val stdG = 0.224f; val stdB = 0.225f
            for (i in 0 until hw) {
                val px = pixels[i]
                val r = ((px shr 16) and 0xFF) / 255f
                val g = ((px shr 8) and 0xFF) / 255f
                val b = (px and 0xFF) / 255f
                inputData[i] = (r - meanR) / stdR
                inputData[hw + i] = (g - meanG) / stdG
                inputData[2 * hw + i] = (b - meanB) / stdB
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

            // PP-OCRv4 recognition normalization: (val/255 - 0.5) / 0.5 -> [-1, 1] in NCHW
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

    private fun getOrInitDetSessionLocked(environment: OrtEnvironment): OrtSession? {
        if (detSession != null) return detSession
        val detFile = getDetModelFile(context)
        if (!detFile.exists() || detFile.length() < MIN_ONNX_BYTES) return null
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        return runCatching {
            environment.createSession(detFile.absolutePath, opts).also { detSession = it }
        }.getOrNull()
    }

    private fun getOrInitRecSessionLocked(environment: OrtEnvironment, packId: String): OrtSession? {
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
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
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
            recSession = null
            loadedPackId = null
            loadedDict = emptyList()
        }
    }

    companion object {
        const val DEFAULT_PACK_ID = "latin"
        const val CUSTOM_PACK_ID = "custom"
        const val MIN_ONNX_BYTES = 100 * 1024L
        const val MAX_ONNX_BYTES = 120 * 1024 * 1024L
        private const val MAX_BOXES_PER_SCAN = 64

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

        fun getDetModelFile(context: Context): File =
            File(getModelsDir(context), "det_v4.onnx")

        fun getRecModelFile(context: Context, packId: String): File =
            File(getModelsDir(context), "rec_${packId.trim().lowercase()}.onnx")

        fun getDictFile(context: Context, packId: String): File =
            File(getModelsDir(context), "dict_${packId.trim().lowercase()}.txt")

        fun isDetectionModelInstalled(context: Context): Boolean {
            val f = getDetModelFile(context)
            return f.exists() && f.length() >= MIN_ONNX_BYTES
        }

        fun isPackInstalled(context: Context, packId: String): Boolean {
            val rec = getRecModelFile(context, packId)
            val dict = getDictFile(context, packId)
            return rec.exists() && rec.length() >= MIN_ONNX_BYTES && dict.exists() && dict.length() > 8L
        }

        fun isReadyForPack(context: Context, packId: String): Boolean {
            return isDetectionModelInstalled(context) && isPackInstalled(context, packId)
        }

        fun listInstalledPackIds(context: Context): List<String> {
            return AVAILABLE_PACKS.map { it.id }.filter { isPackInstalled(context, it) } +
                if (isPackInstalled(context, CUSTOM_PACK_ID)) listOf(CUSTOM_PACK_ID) else emptyList()
        }

        fun listAllPackStatuses(context: Context): List<InstalledPackStatus> {
            return AVAILABLE_PACKS.map { pack ->
                val rec = getRecModelFile(context, pack.id)
                val installed = isPackInstalled(context, pack.id)
                InstalledPackStatus(pack, installed, if (installed) rec.length() else 0L)
            }
        }

        fun deletePack(context: Context, packId: String): Boolean {
            val rec = getRecModelFile(context, packId)
            val dict = getDictFile(context, packId)
            val ok1 = !rec.exists() || rec.delete()
            val ok2 = !dict.exists() || dict.delete()
            return ok1 && ok2
        }

        suspend fun downloadDetectionModel(context: Context): Result<File> = withContext(Dispatchers.IO) {
            downloadFileAtomic(DET_MODEL_URL, getDetModelFile(context), MIN_ONNX_BYTES)
        }

        suspend fun downloadPack(context: Context, packId: String): Result<String> = withContext(Dispatchers.IO) {
            val pack = AVAILABLE_PACKS.firstOrNull { it.id == packId }
                ?: return@withContext Result.failure(IllegalArgumentException("Unknown PaddleOCR pack: $packId"))
            if (!isDetectionModelInstalled(context)) {
                downloadDetectionModel(context).onFailure { return@withContext Result.failure(it) }
            }
            downloadFileAtomic(pack.recUrl, getRecModelFile(context, pack.id), MIN_ONNX_BYTES)
                .onFailure { return@withContext Result.failure(it) }
            downloadFileAtomic(pack.dictUrl, getDictFile(context, pack.id), 16L)
                .onFailure { return@withContext Result.failure(it) }
            Result.success(pack.id)
        }

        suspend fun importCustomModelFile(context: Context, uri: Uri, isDetection: Boolean): Result<String> =
            withContext(Dispatchers.IO) {
                runCatching {
                    val cr = context.contentResolver
                    val name = cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }.orEmpty()
                    val lower = name.lowercase()
                    val target = when {
                        isDetection -> {
                            require(lower.endsWith(".onnx")) { "Detection model must be an .onnx file." }
                            getDetModelFile(context)
                        }
                        lower.endsWith(".txt") -> getDictFile(context, CUSTOM_PACK_ID)
                        lower.endsWith(".onnx") -> getRecModelFile(context, CUSTOM_PACK_ID)
                        else -> throw IllegalArgumentException("Select a .onnx model or .txt dictionary file.")
                    }
                    val tmp = File(target.parentFile, "${target.name}.tmp")
                    var total = 0L
                    cr.openInputStream(uri)?.use { input ->
                        FileOutputStream(tmp).use { out ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                total += read
                                if (total > MAX_ONNX_BYTES) {
                                    throw IllegalArgumentException("File exceeds 120 MB safety limit.")
                                }
                                out.write(buf, 0, read)
                            }
                        }
                    } ?: error("Cannot open selected file.")
                    val minSize = if (lower.endsWith(".txt")) 8L else MIN_ONNX_BYTES
                    if (total < minSize) {
                        tmp.delete()
                        throw IllegalArgumentException("File is too small or corrupted.")
                    }
                    if (target.exists()) target.delete()
                    check(tmp.renameTo(target)) { "Failed to save imported file." }
                    name.ifBlank { target.name }
                }
            }

        private fun downloadFileAtomic(urlStr: String, target: File, minBytes: Long): Result<File> = runCatching {
            val tmp = File(target.parentFile, "${target.name}.part")
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 60_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "Bubble-Android/1.2")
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
