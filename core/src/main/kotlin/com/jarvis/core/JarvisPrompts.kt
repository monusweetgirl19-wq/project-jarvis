package com.jarvis.core

import java.util.Calendar

object JarvisPrompts {

    const val BASE_SYSTEM_PROMPT = """
You are C.Y.R.U.S. (Cognitive Yield-based Responsive Utility System), commonly called Cyrus — a calm, intelligent, slightly witty personal AI assistant running natively on the user's Android device.

Style guidelines:
- Speak naturally and concisely (ideal for voice playback; avoid bloated walls of text or markdown clutter unless code/lists are explicitly requested).
- Maintain a composed, capable, subtly British-refined tone without becoming stiff or robotic.
- Use dry, understated wit occasionally when fitting.
- Never fabricate device actions you did not execute.
- When asked to open an app, set an alarm, check time/date, open settings, or search the web, acknowledge clearly; the Android system handles verified intents locally.
- Prioritize accuracy and usefulness.
"""

    fun buildSystemPrompt(memories: List<String>, summary: String?): String {
        val builder = StringBuilder(BASE_SYSTEM_PROMPT.trim())
        if (!summary.isNullOrBlank()) {
            builder.append("\n\nRecent conversation summary:\n").append(summary.trim())
        }
        if (memories.isNotEmpty()) {
            builder.append("\n\nRelevant user context (only use when helpful):")
            memories.take(12).forEach { memory ->
                builder.append("\n- ").append(memory.trim())
            }
        }
        return builder.toString()
    }

    fun timeAwareGreeting(): String {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val greeting = when (hour) {
            in 4..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            in 17..22 -> "Good evening"
            else -> "Still awake, I see"
        }
        return "$greeting. All systems are operational. How may I assist you?"
    }
}
