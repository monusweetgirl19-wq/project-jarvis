package com.jarvis.core

import android.util.Log

/**
 * Sanitizing logger that ensures OpenRouter API keys and bearer tokens are never written to logcat.
 */
object JarvisLogger {
    private val keyPattern = Regex("(sk-or-[a-zA-Z0-9_-]{8,}|Bearer\\s+[a-zA-Z0-9._-]{12,})")

    fun sanitize(message: String): String {
        return message.replace(keyPattern, "[REDACTED]")
    }

    fun d(tag: String, message: String) {
        safeLog { Log.d("JARVIS/$tag", sanitize(message)) }
    }

    fun i(tag: String, message: String) {
        safeLog { Log.i("JARVIS/$tag", sanitize(message)) }
    }

    fun w(tag: String, message: String, throwable: Throwable? = null) {
        safeLog {
            if (throwable != null) {
                Log.w("JARVIS/$tag", sanitize(message), throwable)
            } else {
                Log.w("JARVIS/$tag", sanitize(message))
            }
        }
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        safeLog {
            if (throwable != null) {
                Log.e("JARVIS/$tag", sanitize(message), throwable)
            } else {
                Log.e("JARVIS/$tag", sanitize(message))
            }
        }
    }

    private inline fun safeLog(block: () -> Unit) {
        try {
            block()
        } catch (_: RuntimeException) {
            // JVM unit tests do not provide android.util.Log implementations.
        }
    }
}
