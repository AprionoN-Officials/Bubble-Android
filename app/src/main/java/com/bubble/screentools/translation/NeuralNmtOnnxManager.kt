package com.bubble.screentools.translation

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.LongBuffer

/**
 * Optional Offline Neural NMT Engine powered by ONNX Runtime (`com.microsoft.onnxruntime:onnxruntime-android`)
 * using quantized MarianMT / Opus-MT encoder-decoder models downloaded on demand inside the app.
 *
 * Key guarantees:
 * - Zero bytes bundled in the APK; all packs are strictly opt-in downloads stored under `filesDir/neural_nmt/`.
 * - Supports direct pairs (e.g. `en->id`, `id->en`) AND automatic 2-step offline pivot via English
 *   (e.g. `ja->en` + `en->id` translates Japanese -> Indonesian fully offline!).
 * - Never replaces ML Kit: if a pair isn't installed in Neural NMT, TranslationManager seamlessly falls back to ML Kit.
 */
class NeuralNmtOnnxManager(private val context: Context) {

    data class NmtPackInfo(
        val id: String,
        val sourceLang: String,
        val targetLang: String,
        val displayName: String,
        val repoId: String,
        val approxMb: Int
    ) {
        val encoderUrl: String get() = "https://huggingface.co/$repoId/resolve/main/onnx/encoder_model_quantized.onnx"
        val decoderUrl: String get() = "https://huggingface.co/$repoId/resolve/main/onnx/decoder_model_quantized.onnx"
        val tokenizerUrl: String get() = "https://huggingface.co/$repoId/resolve/main/tokenizer.json"
        val configUrl: String get() = "https://huggingface.co/$repoId/resolve/main/config.json"
    }

    data class PackStatus(
        val pack: NmtPackInfo,
        val installed: Boolean,
        val sizeBytes: Long
    )

    private class LoadedPack(
        val packId: String,
        val encoderSession: OrtSession,
        val decoderSession: OrtSession,
        val tokenizer: UnigramTokenizer
    ) {
        fun close() {
            runCatching { encoderSession.close() }
            runCatching { decoderSession.close() }
        }
    }

    private val mutex = Mutex()
    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private var loadedPack: LoadedPack? = null

    fun canTranslate(sourceLang: String, targetLang: String): Boolean {
        return resolveRoute(sourceLang, targetLang, listInstalledPackIds(context)) != null
    }

    suspend fun translate(sourceLang: String, targetLang: String, text: String): String? = withContext(Dispatchers.Default) {
        val clean = text.trim()
        if (clean.isEmpty()) return@withContext clean

        val installed = listInstalledPackIds(context)
        val route = resolveRoute(sourceLang, targetLang, installed) ?: return@withContext null

        var current = clean
        for (packId in route) {
            val stepResult = runCatching { translateSinglePack(packId, current) }.getOrNull()
            if (stepResult.isNullOrBlank()) return@withContext null
            current = stepResult
        }
        current
    }

    private suspend fun translateSinglePack(packId: String, text: String): String? = mutex.withLock {
        val loaded = getOrLoadPack(packId) ?: return@withLock null
        val tokenizer = loaded.tokenizer
        val inputIds = tokenizer.encode(text)
        val srcLen = inputIds.size.toLong()
        val attentionMask = LongArray(inputIds.size) { 1L }

        val inputIdsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(inputIds), longArrayOf(1L, srcLen))
        val attnMaskTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(attentionMask), longArrayOf(1L, srcLen))

        try {
            val encInputs = HashMap<String, OnnxTensor>(2)
            for (name in loaded.encoderSession.inputNames) {
                when {
                    name.contains("attention", ignoreCase = true) -> encInputs[name] = attnMaskTensor
                    else -> encInputs[name] = inputIdsTensor
                }
            }
            if (encInputs.isEmpty()) {
                encInputs["input_ids"] = inputIdsTensor
                encInputs["attention_mask"] = attnMaskTensor
            }

            loaded.encoderSession.run(encInputs).use { encResult ->
                val hiddenStateTensor = encResult[0] as? OnnxTensor ?: return@withLock null
                val maxNewTokens = (inputIds.size * 3 + 12).coerceIn(24, MAX_OUTPUT_TOKENS)
                val generated = ArrayList<Long>(maxNewTokens + 1)
                generated.add(tokenizer.decoderStartTokenId.toLong())

                val decInputNames = loaded.decoderSession.inputNames
                val vocabSize = tokenizer.vocabSize
                val eosId = tokenizer.eosTokenId
                val padId = tokenizer.padTokenId

                for (step in 0 until maxNewTokens) {
                    val decLen = generated.size.toLong()
                    val decIdsArr = LongArray(generated.size) { generated[it] }
                    OnnxTensor.createTensor(env, LongBuffer.wrap(decIdsArr), longArrayOf(1L, decLen)).use { decIdsTensor ->
                        val decInputs = HashMap<String, OnnxTensor>(3)
                        for (name in decInputNames) {
                            when {
                                name.contains("hidden", ignoreCase = true) -> decInputs[name] = hiddenStateTensor
                                name.contains("attention", ignoreCase = true) -> decInputs[name] = attnMaskTensor
                                else -> decInputs[name] = decIdsTensor
                            }
                        }
                        if (decInputs.isEmpty()) {
                            decInputs["input_ids"] = decIdsTensor
                            decInputs["encoder_attention_mask"] = attnMaskTensor
                            decInputs["encoder_hidden_states"] = hiddenStateTensor
                        }

                        loaded.decoderSession.run(decInputs).use { decResult ->
                            val logitsTensor = decResult[0] as? OnnxTensor ?: return@withLock null
                            val fb = logitsTensor.floatBuffer ?: return@withLock null
                            val logitsShape = logitsTensor.info.shape
                            val actualVocab = if (logitsShape.size >= 3) logitsShape[2].toInt() else vocabSize
                            val lastStepOffset = (generated.size - 1) * actualVocab
                            if (lastStepOffset + actualVocab > fb.limit()) return@withLock null

                            val nextId = selectNextTokenGreedy(
                                logitsBuffer = fb,
                                offset = lastStepOffset,
                                vocabSize = actualVocab,
                                padTokenId = padId,
                                generatedSoFar = generated
                            )
                            if (nextId < 0 || nextId == eosId) {
                                return@withLock tokenizer.decode(generated.map { it.toInt() })
                            }
                            generated.add(nextId.toLong())
                        }
                    }
                }
                return@withLock tokenizer.decode(generated.map { it.toInt() })
            }
        } finally {
            runCatching { inputIdsTensor.close() }
            runCatching { attnMaskTensor.close() }
        }
    }

    private fun getOrLoadPack(packId: String): LoadedPack? {
        loadedPack?.let { current ->
            if (current.packId == packId) return current
            current.close()
            loadedPack = null
        }

        val dir = packDir(context, packId)
        val encFile = File(dir, FILE_ENCODER)
        val decFile = File(dir, FILE_DECODER)
        val tokFile = File(dir, FILE_TOKENIZER)
        val cfgFile = File(dir, FILE_CONFIG)
        if (!encFile.exists() || !decFile.exists() || !tokFile.exists()) return null

        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
        }
        return try {
            val tokenizer = UnigramTokenizer.loadFromFiles(tokFile, cfgFile)
            val encSession = env.createSession(encFile.absolutePath, opts)
            val decSession = try {
                env.createSession(decFile.absolutePath, opts)
            } catch (t: Throwable) {
                runCatching { encSession.close() }
                throw t
            }
            LoadedPack(packId, encSession, decSession, tokenizer).also { loadedPack = it }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { opts.close() }
        }
    }

    fun release() {
        loadedPack?.close()
        loadedPack = null
    }

    companion object {
        private const val DIR_NAME = "neural_nmt"
        private const val FILE_ENCODER = "encoder_model_quantized.onnx"
        private const val FILE_DECODER = "decoder_model_quantized.onnx"
        private const val FILE_TOKENIZER = "tokenizer.json"
        private const val FILE_CONFIG = "config.json"
        private const val MAX_OUTPUT_TOKENS = 128

        /**
         * Curated catalog of verified HTTP 200 quantized MarianMT / Opus-MT ONNX packs.
         * Downloaded strictly on demand inside the app (0 bytes in APK).
         */
        val CATALOG: List<NmtPackInfo> = listOf(
            NmtPackInfo("en-id", "en", "id", "English → Indonesian (EN → ID)", "Xenova/opus-mt-en-id", 98),
            NmtPackInfo("id-en", "id", "en", "Indonesian → English (ID → EN)", "Xenova/opus-mt-id-en", 98),
            NmtPackInfo("ja-en", "ja", "en", "Japanese → English (JA → EN)", "Xenova/opus-mt-ja-en", 103),
            NmtPackInfo("ko-en", "ko", "en", "Korean → English (KO → EN)", "Xenova/opus-mt-ko-en", 108),
            NmtPackInfo("zh-en", "zh", "en", "Chinese → English (ZH → EN)", "Xenova/opus-mt-zh-en", 108),
            NmtPackInfo("ar-en", "ar", "en", "Arabic → English (AR → EN)", "Xenova/opus-mt-ar-en", 105),
            NmtPackInfo("en-ar", "en", "ar", "English → Arabic (EN → AR)", "Xenova/opus-mt-en-ar", 105),
            NmtPackInfo("en-zh", "en", "zh", "English → Chinese (EN → ZH)", "Xenova/opus-mt-en-zh", 108)
        )

        /**
         * Pure-Kotlin route resolver (JVM unit-testable):
         * 1. Direct installed pack `src-tgt` -> `listOf("src-tgt")`
         * 2. Two-step English pivot when `src != "en"` and `tgt != "en"` and both `src-en` & `en-tgt` are installed
         * 3. Otherwise `null` (caller falls back to ML Kit cleanly).
         */
        fun resolveRoute(
            sourceLang: String,
            targetLang: String,
            installedPackIds: Set<String>
        ): List<String>? {
            val src = sourceLang.trim().lowercase()
            val tgt = targetLang.trim().lowercase()
            if (src.isEmpty() || tgt.isEmpty() || src == tgt) return null

            val direct = "$src-$tgt"
            if (direct in installedPackIds) {
                return listOf(direct)
            }
            if (src != "en" && tgt != "en") {
                val leg1 = "$src-en"
                val leg2 = "en-$tgt"
                if (leg1 in installedPackIds && leg2 in installedPackIds) {
                    return listOf(leg1, leg2)
                }
            }
            return null
        }

        /**
         * Pure greedy argmax with pad masking and simple repetition-loop guard.
         */
        internal fun selectNextTokenGreedy(
            logitsBuffer: java.nio.FloatBuffer,
            offset: Int,
            vocabSize: Int,
            padTokenId: Int,
            generatedSoFar: List<Long>
        ): Int {
            val bannedRepeatToken = if (generatedSoFar.size >= 3) {
                val last = generatedSoFar[generatedSoFar.size - 1]
                val prev = generatedSoFar[generatedSoFar.size - 2]
                if (last == prev) last.toInt() else -1
            } else {
                -1
            }

            var bestId = -1
            var bestScore = Float.NEGATIVE_INFINITY
            for (i in 0 until vocabSize) {
                if (i == padTokenId || i == bannedRepeatToken) continue
                val score = logitsBuffer.get(offset + i)
                if (score > bestScore) {
                    bestScore = score
                    bestId = i
                }
            }
            return bestId
        }

        fun rootDir(context: Context): File = File(context.filesDir, DIR_NAME)

        fun packDir(context: Context, packId: String): File = File(rootDir(context), packId.trim().lowercase())

        fun isPackInstalled(context: Context, packId: String): Boolean {
            val dir = packDir(context, packId)
            return File(dir, FILE_ENCODER).length() > 1_000_000L &&
                File(dir, FILE_DECODER).length() > 1_000_000L &&
                File(dir, FILE_TOKENIZER).length() > 10_000L &&
                File(dir, FILE_CONFIG).length() > 50L
        }

        fun listInstalledPackIds(context: Context): Set<String> {
            return CATALOG.filter { isPackInstalled(context, it.id) }.map { it.id }.toSet()
        }

        fun getPackStatuses(context: Context): List<PackStatus> {
            return CATALOG.map { pack ->
                val dir = packDir(context, pack.id)
                val installed = isPackInstalled(context, pack.id)
                val size = if (installed) {
                    (dir.listFiles()?.sumOf { it.length() } ?: 0L)
                } else {
                    0L
                }
                PackStatus(pack = pack, installed = installed, sizeBytes = size)
            }
        }

        fun deletePack(context: Context, packId: String): Boolean {
            val dir = packDir(context, packId)
            return if (dir.exists()) dir.deleteRecursively() else true
        }

        suspend fun downloadPack(
            context: Context,
            packId: String,
            onProgress: ((step: Int, totalSteps: Int) -> Unit)? = null
        ): Result<String> = withContext(Dispatchers.IO) {
            val pack = CATALOG.firstOrNull { it.id.equals(packId, ignoreCase = true) }
                ?: return@withContext Result.failure(IllegalArgumentException("Unknown Neural NMT pack: $packId"))

            val dir = packDir(context, pack.id)
            dir.mkdirs()

            val downloads = listOf(
                pack.configUrl to File(dir, FILE_CONFIG),
                pack.tokenizerUrl to File(dir, FILE_TOKENIZER),
                pack.encoderUrl to File(dir, FILE_ENCODER),
                pack.decoderUrl to File(dir, FILE_DECODER)
            )

            try {
                downloads.forEachIndexed { idx, (url, dest) ->
                    withContext(Dispatchers.Main) { onProgress?.invoke(idx + 1, downloads.size) }
                    downloadFileAtomically(url, dest)
                }
                if (!isPackInstalled(context, pack.id)) {
                    dir.deleteRecursively()
                    return@withContext Result.failure(IllegalStateException("Downloaded pack files appear incomplete."))
                }
                Result.success(pack.id)
            } catch (t: Throwable) {
                // Clean partial artifacts so storage isn't wasted on interrupted downloads
                dir.listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() }
                Result.failure(t)
            }
        }

        private fun downloadFileAtomically(urlStr: String, destFile: File) {
            val partFile = File(destFile.parentFile, "${destFile.name}.part")
            if (partFile.exists()) partFile.delete()

            var currentUrl = urlStr
            var redirects = 0
            var conn: HttpURLConnection? = null
            try {
                while (redirects < 6) {
                    val c = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 20_000
                        readTimeout = 45_000
                        instanceFollowRedirects = false
                        setRequestProperty("User-Agent", "Bubble-Android/1.2")
                    }
                    val code = c.responseCode
                    if (code in 301..308) {
                        val loc = c.getHeaderField("Location")
                        c.disconnect()
                        if (loc.isNullOrBlank()) throw IllegalStateException("Redirect missing Location header")
                        currentUrl = URL(URL(currentUrl), loc).toString()
                        redirects++
                        continue
                    }
                    if (code != HttpURLConnection.HTTP_OK) {
                        c.disconnect()
                        throw IllegalStateException("HTTP $code downloading ${destFile.name}")
                    }
                    conn = c
                    break
                }
                val activeConn = conn ?: throw IllegalStateException("Too many redirects for ${destFile.name}")
                activeConn.inputStream.use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                        }
                        output.flush()
                    }
                }
                if (destFile.exists()) destFile.delete()
                if (!partFile.renameTo(destFile)) {
                    partFile.copyTo(destFile, overwrite = true)
                    partFile.delete()
                }
            } finally {
                conn?.disconnect()
                if (partFile.exists()) partFile.delete()
            }
        }
    }
}
