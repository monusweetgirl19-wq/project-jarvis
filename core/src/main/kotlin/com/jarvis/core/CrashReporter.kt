package com.jarvis.core

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lightweight local crash logger that captures uncaught exceptions to internal storage
 * so the user can view or copy the exact stack trace inside the app instead of guessing.
 * Never uploads crash data anywhere.
 */
object CrashReporter {

    private const val FILE_NAME = "last_crash.txt"
    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                LocalLogStore.writeCrash(appContext, thread.name, throwable)
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
                val report = buildString {
                    appendLine("Time: $timestamp")
                    appendLine("Thread: ${thread.name}")
                    appendLine("Error: ${throwable::class.java.simpleName}: ${throwable.message}")
                    appendLine("---")
                    append(JarvisLogger.sanitize(sw.toString()).take(3500))
                }
                File(appContext.filesDir, FILE_NAME).writeText(report)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun readLastCrash(context: Context): String? {
        return runCatching {
            val file = File(context.filesDir, FILE_NAME)
            if (file.exists() && file.length() > 0L) file.readText() else null
        }.getOrNull()
    }

    fun clearLastCrash(context: Context) {
        runCatching {
            File(context.filesDir, FILE_NAME).delete()
        }
    }
}
