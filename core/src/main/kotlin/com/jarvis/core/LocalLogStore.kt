package com.jarvis.core

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileWriter
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Thread-safe, privacy-sanitized, rolling local log file stored at:
 *   `<filesDir>/logs/cyrus_logs.txt`
 *
 * Captures app lifecycle events, warnings, errors, OpenRouter diagnostics, wake-word status,
 * TTS/SpeechRecognizer events, and every uncaught crash across sessions.
 * Never uploads logs anywhere and strips API keys/Bearer tokens via JarvisLogger.sanitize().
 */
object LocalLogStore {

    private const val LOG_DIR = "logs"
    private const val LOG_FILE_NAME = "cyrus_logs.txt"
    private const val MAX_BYTES = 256L * 1024L // 256 KB rolling cap
    private const val TRIM_TARGET_BYTES = 128L * 1024L

    private val lock = Any()
    private val tsFormat = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    }

    @Volatile
    private var initialized = false
    @Volatile
    private var logFileRef: File? = null

    fun init(context: Context, appVersion: String) {
        val appContext = context.applicationContext
        val file = getLogFile(appContext)
        logFileRef = file

        if (!initialized) {
            initialized = true
            JarvisLogger.attachFileSink { level, tag, message, throwable ->
                appendInternal(file, level, tag, message, throwable, maxTraceChars = 1500)
            }
        }

        val header = buildString {
            appendLine()
            appendLine("========== SESSION START ==========")
            appendLine("App: C.Y.R.U.S. v$appVersion")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            append("ABIs: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
        }
        appendInternal(file, "I", "Session", header, null, maxTraceChars = 0)
    }

    fun getLogFile(context: Context): File {
        val dir = File(context.applicationContext.filesDir, LOG_DIR)
        if (!dir.exists()) {
            runCatching { dir.mkdirs() }
        }
        return File(dir, LOG_FILE_NAME)
    }

    fun writeCrash(context: Context, threadName: String, throwable: Throwable) {
        val file = getLogFile(context.applicationContext)
        val msg = buildString {
            appendLine()
            appendLine("!!!!!!!! UNCAUGHT CRASH !!!!!!!!")
            appendLine("Thread: $threadName")
            append("Error: ${throwable::class.java.simpleName}: ${throwable.message}")
        }
        appendInternal(file, "CRASH", "UncaughtException", msg, throwable, maxTraceChars = 4000)
    }

    fun readLogs(context: Context, maxChars: Int = 32_000): String {
        return synchronized(lock) {
            runCatching {
                val file = getLogFile(context)
                if (!file.exists() || file.length() == 0L) return@runCatching ""
                val text = file.readText(Charsets.UTF_8)
                if (text.length > maxChars) {
                    "… (showing latest entries) …\n" + text.takeLast(maxChars)
                } else {
                    text
                }
            }.getOrDefault("")
        }
    }

    fun getFileSizeLabel(context: Context): String {
        val bytes = runCatching {
            val f = getLogFile(context)
            if (f.exists()) f.length() else 0L
        }.getOrDefault(0L)
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
            else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }

    fun clear(context: Context) {
        synchronized(lock) {
            runCatching {
                val file = getLogFile(context)
                if (file.exists()) file.writeText("", Charsets.UTF_8)
            }
        }
    }

    /**
     * Copies the local log file into the device's Downloads folder without requiring
     * storage permissions on Android 10+ (uses MediaStore.Downloads).
     */
    fun saveCopyToDownloads(context: Context): Result<String> = runCatching {
        val appContext = context.applicationContext
        val content = readLogs(appContext, maxChars = MAX_BYTES.toInt())
            .ifBlank { "No C.Y.R.U.S. log entries recorded yet." }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val exportName = "CYRUS-logs-$stamp.txt"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, exportName)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = appContext.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Could not create file in Downloads.")
            resolver.openOutputStream(uri)?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("Could not open Downloads output stream.")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            "Downloads/$exportName"
        } else {
            val dir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: appContext.filesDir
            if (!dir.exists()) dir.mkdirs()
            val outFile = File(dir, exportName)
            outFile.writeText(content, Charsets.UTF_8)
            outFile.absolutePath
        }
    }

    private fun appendInternal(
        file: File,
        level: String,
        tag: String,
        message: String,
        throwable: Throwable?,
        maxTraceChars: Int
    ) {
        synchronized(lock) {
            runCatching {
                file.parentFile?.let { if (!it.exists()) it.mkdirs() }
                trimIfNeededLocked(file)

                val timestamp = tsFormat.get()?.format(Date()).orEmpty()
                val safeMessage = JarvisLogger.sanitize(message)
                val line = buildString {
                    append("[$timestamp] [$level/$tag] $safeMessage\n")
                    if (throwable != null && maxTraceChars > 0) {
                        val sw = StringWriter()
                        throwable.printStackTrace(PrintWriter(sw))
                        val trace = JarvisLogger.sanitize(sw.toString()).take(maxTraceChars)
                        append(trace)
                        if (!trace.endsWith("\n")) append("\n")
                    }
                }
                FileWriter(file, true).use { writer ->
                    writer.write(line)
                    writer.flush()
                }
            }
        }
    }

    private fun trimIfNeededLocked(file: File) {
        if (!file.exists() || file.length() <= MAX_BYTES) return
        val fullText = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return
        val keepStart = (fullText.length - TRIM_TARGET_BYTES.toInt()).coerceAtLeast(0)
        val newlineIdx = fullText.indexOf('\n', keepStart)
        val trimmed = if (newlineIdx in keepStart until fullText.length) {
            fullText.substring(newlineIdx + 1)
        } else {
            fullText.takeLast(TRIM_TARGET_BYTES.toInt())
        }
        file.writeText("… (older logs trimmed to stay compact) …\n$trimmed", Charsets.UTF_8)
    }
}
