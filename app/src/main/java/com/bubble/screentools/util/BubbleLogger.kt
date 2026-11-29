package com.bubble.screentools.util

import android.content.Context
import android.os.Build
import com.bubble.screentools.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Privacy-Safe Local Diagnostic Logger (Issue #13).
 *
 * Strict Privacy Contract:
 * - Bounded rolling ring buffer (max 400 lines / ~128 KB) stored locally in app-private filesDir.
 * - Records ONLY technical metadata (timestamps, app version, SDK, mode, active engines, language codes,
 *   latencies in ms, block counts, download statuses, and exception types/stack traces).
 * - NEVER logs user screen text, OCR text content, translation output, or screenshots.
 */
object BubbleLogger {

    const val MAX_LINES = 400
    const val MAX_FILE_BYTES = 128 * 1024
    const val MAX_MESSAGE_CHARS = 180
    private const val LOG_FILE_NAME = "bubble_diagnostic.log"

    enum class Level { INFO, WARN, ERROR }

    data class LogEntry(
        val timestampMs: Long,
        val level: Level,
        val tag: String,
        val message: String
    ) {
        fun formatLine(): String {
            val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
            return "${fmt.format(Date(timestampMs))} [${level.name.first()}] [$tag] $message"
        }
    }

    /** Pure JVM-testable bounded ring buffer core. */
    class RingBufferCore(
        private val maxLines: Int = MAX_LINES
    ) {
        private val entries = ArrayDeque<LogEntry>(maxLines + 8)

        @Synchronized
        fun append(level: Level, tag: String, message: String, timestampMs: Long = System.currentTimeMillis()): LogEntry {
            val safeTag = sanitizeToken(tag, 24).ifBlank { "APP" }
            val safeMsg = sanitizeMetadata(message)
            val entry = LogEntry(timestampMs, level, safeTag, safeMsg)
            entries.addLast(entry)
            while (entries.size > maxLines) {
                entries.removeFirst()
            }
            return entry
        }

        @Synchronized
        fun snapshot(errorsOnly: Boolean = false): List<LogEntry> {
            return if (errorsOnly) {
                entries.filter { it.level == Level.ERROR || it.level == Level.WARN }
            } else {
                entries.toList()
            }
        }

        @Synchronized
        fun size(): Int = entries.size

        @Synchronized
        fun clear() {
            entries.clear()
        }

        @Synchronized
        fun loadFormattedLines(lines: List<String>) {
            entries.clear()
            for (line in lines.takeLast(maxLines)) {
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue
                val level = when {
                    trimmed.contains(" [E] ") -> Level.ERROR
                    trimmed.contains(" [W] ") -> Level.WARN
                    else -> Level.INFO
                }
                entries.addLast(LogEntry(0L, level, "LOG", trimmed))
            }
        }
    }

    private val core = RingBufferCore(MAX_LINES)
    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "BubbleLoggerIO").apply { isDaemon = true }
    }
    @Volatile
    private var logFile: File? = null
    @Volatile
    private var crashHandlerInstalled = false

    fun init(context: Context) {
        val appCtx = context.applicationContext
        val file = File(appCtx.filesDir, LOG_FILE_NAME)
        logFile = file
        synchronized(this) {
            if (file.exists() && core.size() == 0) {
                runCatching {
                    val lines = file.readLines(Charsets.UTF_8).takeLast(MAX_LINES)
                    core.loadFormattedLines(lines)
                }
            }
            if (!crashHandlerInstalled) {
                crashHandlerInstalled = true
                val prev = Thread.getDefaultUncaughtExceptionHandler()
                Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                    runCatching {
                        logCrash(thread.name, throwable)
                    }
                    prev?.uncaughtException(thread, throwable)
                }
            }
        }
        info(
            "APP",
            "Startup v${BuildConfig.VERSION_NAME} (code=${BuildConfig.VERSION_CODE}, sdk=${Build.VERSION.SDK_INT})"
        )
    }

    fun info(tag: String, message: String) = record(Level.INFO, tag, message)

    fun warn(tag: String, message: String) = record(Level.WARN, tag, message)

    fun error(tag: String, message: String, throwable: Throwable? = null) {
        val suffix = throwable?.let { " | ${it.javaClass.simpleName}: ${sanitizeMetadata(it.message.orEmpty())}" }.orEmpty()
        record(Level.ERROR, tag, "$message$suffix")
    }

    fun logOcrMetrics(engine: String, blockCount: Int, durationMs: Long, usedAccessibilityFallback: Boolean = false) {
        info(
            "OCR",
            "engine=$engine blocks=$blockCount latency=${durationMs}ms a11yFallback=$usedAccessibilityFallback"
        )
    }

    fun logTranslationMetrics(
        engine: String,
        sourceLang: String,
        targetLang: String,
        blockCount: Int,
        translatedCount: Int,
        missingModels: Set<String>,
        durationMs: Long
    ) {
        val missingStr = if (missingModels.isEmpty()) "none" else missingModels.sorted().joinToString(",")
        info(
            "TRANSLATE",
            "engine=$engine pair=$sourceLang->$targetLang blocks=$blockCount ok=$translatedCount missing=$missingStr latency=${durationMs}ms"
        )
    }

    fun logModelDownload(engine: String, modelId: String, outcome: String) {
        info("MODEL", "engine=$engine model=$modelId status=$outcome")
    }

    fun logCrash(threadName: String, throwable: Throwable) {
        val topFrames = throwable.stackTrace
            .take(5)
            .joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        val entry = core.append(
            Level.ERROR,
            "CRASH",
            "thread=$threadName ex=${throwable.javaClass.simpleName} at $topFrames"
        )
        // Synchronous flush on fatal crash so the trace survives process exit
        persistLineNow(entry.formatLine())
    }

    private fun record(level: Level, tag: String, message: String) {
        val entry = core.append(level, tag, message)
        val formatted = entry.formatLine()
        runCatching {
            ioExecutor.execute { persistLineNow(formatted) }
        }
    }

    private fun persistLineNow(line: String) {
        val file = logFile ?: return
        synchronized(this) {
            runCatching {
                file.appendText("$line\n", Charsets.UTF_8)
                if (file.length() > MAX_FILE_BYTES) {
                    val trimmed = file.readLines(Charsets.UTF_8).takeLast(MAX_LINES)
                    file.writeText(trimmed.joinToString("\n") + "\n", Charsets.UTF_8)
                }
            }
        }
    }

    fun getDisplayLines(errorsOnly: Boolean = false): List<String> {
        return core.snapshot(errorsOnly).map { entry ->
            if (entry.timestampMs == 0L && entry.tag == "LOG") entry.message else entry.formatLine()
        }
    }

    fun getEntryCount(): Int = core.size()

    fun clear() {
        core.clear()
        val file = logFile ?: return
        runCatching {
            ioExecutor.execute {
                synchronized(this) {
                    runCatching {
                        if (file.exists()) file.writeText("", Charsets.UTF_8)
                    }
                }
            }
        }
    }

    fun buildExportReport(errorsOnly: Boolean = false): String {
        val lines = getDisplayLines(errorsOnly)
        val abis = Build.SUPPORTED_ABIS?.joinToString(",") ?: "unknown"
        return buildString {
            appendLine("=== Bubble Android Diagnostic Report (Privacy-Safe) ===")
            appendLine("App Version : ${BuildConfig.VERSION_NAME} (versionCode=${BuildConfig.VERSION_CODE})")
            appendLine("Build Type  : ${if (BuildConfig.DEBUG) "debug" else "release"}")
            appendLine("Device      : ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android     : ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("ABIs        : $abis")
            appendLine("Filter      : ${if (errorsOnly) "Errors & Warnings" else "All"} (${lines.size} lines)")
            appendLine("Privacy Note: Contains technical metadata only. No screen text or images.")
            appendLine("=======================================================")
            if (lines.isEmpty()) {
                appendLine("(No diagnostic events recorded yet)")
            } else {
                for (l in lines) appendLine(l)
            }
        }
    }

    fun sanitizeToken(raw: String, maxLen: Int = 24): String {
        return raw.replace(Regex("[^A-Za-z0-9_.-]"), "").take(maxLen)
    }

    fun sanitizeMetadata(raw: String): String {
        return raw
            .replace('\n', ' ')
            .replace('\r', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(MAX_MESSAGE_CHARS)
    }
}
