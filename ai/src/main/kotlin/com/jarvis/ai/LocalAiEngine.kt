package com.jarvis.ai

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DeviceAiCapability(
    val totalRamGb: Double,
    val availableRamGb: Double,
    val cpuCores: Int,
    val freeStorageGb: Double,
    val supportsSmallLocalLlm: Boolean,
    val recommendation: String
)

/**
 * Free, zero-download offline fallback engine.
 *
 * Inspects device RAM/CPU/storage honestly for optional local model compatibility
 * (e.g., user-supplied MediaPipe `.task` or `llama.cpp` `.gguf` files) and provides
 * an immediate built-in offline assistant for calculations, memory recall, time/date,
 * greetings, and system status without requiring internet or paid APIs.
 */
class LocalAiEngine(private val context: Context) {

    fun inspectCapability(): DeviceAiCapability {
        val (totalRamGb, availRamGb) = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)
            (memInfo.totalMem / (1024.0 * 1024.0 * 1024.0)) to (memInfo.availMem / (1024.0 * 1024.0 * 1024.0))
        }.getOrDefault(0.0 to 0.0)
        val cores = Runtime.getRuntime().availableProcessors()
        val freeStorageGb = runCatching {
            val stat = StatFs(context.filesDir.absolutePath)
            (stat.availableBlocksLong * stat.blockSizeLong) / (1024.0 * 1024.0 * 1024.0)
        }.getOrDefault(0.0)

        val supported = totalRamGb >= 5.5 && freeStorageGb >= 3.0 && cores >= 6
        val recommendation = when {
            totalRamGb >= 7.5 && freeStorageGb >= 5.0 ->
                "Capable of running 1B–3B quantized local models (e.g. Gemma 2B / Llama 3.2 1B via MediaPipe or llama.cpp)."
            supported ->
                "Capable of lightweight 1B quantized models. Expect moderate speed."
            else ->
                "Limited RAM/storage detected. Recommended to use OpenRouter free cloud models with C.Y.R.U.S.'s built-in offline command engine."
        }

        return DeviceAiCapability(
            totalRamGb = totalRamGb,
            availableRamGb = availRamGb,
            cpuCores = cores,
            freeStorageGb = freeStorageGb,
            supportsSmallLocalLlm = supported,
            recommendation = recommendation
        )
    }

    fun hasCustomLocalModel(path: String): Boolean {
        if (path.isBlank()) return false
        val file = File(path)
        return file.exists() && file.canRead() && file.length() > 10_000_000L
    }

    fun respondOffline(
        userMessage: String,
        memories: List<String>,
        reason: String
    ): AiReply {
        val text = userMessage.trim()
        val lower = text.lowercase()

        // 1. Safe arithmetic evaluator
        evaluateSimpleMath(text)?.let { answer ->
            return AiReply(
                text = "By my local calculation, that is $answer.",
                modelUsed = MODEL_ID,
                isOffline = true
            )
        }

        // 2. Greetings & status
        val reply = when {
            lower in setOf("hi", "hello", "hey", "hey cyrus", "cyrus", "good morning", "good evening", "good afternoon") ->
                "Good to hear from you. I'm Cyrus, currently running in local offline mode, so device commands, alarms, time, calculations, and saved memory are fully operational."

            lower.contains("who are you") || lower.contains("what can you do") || lower.contains("what does cyrus stand for") ->
                "I'm C.Y.R.U.S. — Cognitive Yield-based Responsive Utility System. Even offline, I can open apps, set alarms and timers, toggle the flashlight, read WhatsApp and Instagram messages, tell the time and date, solve calculations, and recall saved memories."

            lower.contains("time") ->
                "Locally, the time is ${SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())}."

            lower.contains("date") || lower.contains("day is it") ->
                "Today is ${SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(Date())}."

            lower.contains("remember") || lower.contains("my memory") || lower.contains("what do you know about me") -> {
                if (memories.isEmpty()) {
                    "I don't have any saved memories yet. You can tell me facts like \"remember that I prefer dark coffee\" or add them in Settings > Memory."
                } else {
                    "Here is what I currently have in local memory: " + memories.take(5).joinToString("; ") + "."
                }
            }

            else ->
                "I'm operating in Local Mode ($reason). I couldn't reach a free cloud model for open-ended reasoning, though you can still ask me to open apps, set alarms, check the time or date, read your clipboard, run calculations, or manage your memories."
        }

        return AiReply(
            text = reply,
            modelUsed = MODEL_ID,
            isOffline = true
        )
    }

    /**
     * Evaluates basic arithmetic expressions like "what is 125 * 4 + 18" safely without eval/reflection.
     */
    internal fun evaluateSimpleMath(input: String): String? {
        val cleaned = input.lowercase()
            .replace(Regex("^(?:what(?:'s| is)|calculate|compute|solve)\\s+"), "")
            .replace("times", "*")
            .replace("multiplied by", "*")
            .replace("divided by", "/")
            .replace("plus", "+")
            .replace("minus", "-")
            .replace("x", "*")
            .replace("?", "")
            .trim()

        if (!cleaned.matches(Regex("""^[0-9+\-*/().\s]+$"""))) return null
        if (!cleaned.any { it in "+-*/" }) return null

        return runCatching {
            val result = ArithmeticParser(cleaned).parse()
            if (result.isNaN() || result.isInfinite()) return null
            if (result == Math.rint(result)) {
                result.toLong().toString()
            } else {
                String.format(Locale.US, "%.4f", result).trimEnd('0').trimEnd('.')
            }
        }.getOrNull()
    }

    private class ArithmeticParser(private val expr: String) {
        private var pos = 0

        fun parse(): Double {
            val value = parseExpression()
            skipWhitespace()
            if (pos != expr.length) throw IllegalArgumentException("Unexpected char")
            return value
        }

        private fun parseExpression(): Double {
            var x = parseTerm()
            while (true) {
                skipWhitespace()
                x = when {
                    consume('+') -> x + parseTerm()
                    consume('-') -> x - parseTerm()
                    else -> return x
                }
            }
        }

        private fun parseTerm(): Double {
            var x = parseFactor()
            while (true) {
                skipWhitespace()
                x = when {
                    consume('*') -> x * parseFactor()
                    consume('/') -> x / parseFactor()
                    else -> return x
                }
            }
        }

        private fun parseFactor(): Double {
            skipWhitespace()
            if (consume('+')) return parseFactor()
            if (consume('-')) return -parseFactor()
            val value: Double
            if (consume('(')) {
                value = parseExpression()
                if (!consume(')')) throw IllegalArgumentException("Missing ')'")
            } else {
                val start = pos
                while (pos < expr.length && (expr[pos].isDigit() || expr[pos] == '.')) pos++
                if (start == pos) throw IllegalArgumentException("Number expected")
                value = expr.substring(start, pos).toDouble()
            }
            return value
        }

        private fun skipWhitespace() {
            while (pos < expr.length && expr[pos].isWhitespace()) pos++
        }

        private fun consume(c: Char): Boolean {
            if (pos < expr.length && expr[pos] == c) {
                pos++
                return true
            }
            return false
        }
    }

    companion object {
        const val MODEL_ID = "cyrus/local-offline"
    }
}
