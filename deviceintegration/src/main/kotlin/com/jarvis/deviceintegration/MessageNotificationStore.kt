package com.jarvis.deviceintegration

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.jarvis.core.JarvisLogger
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

enum class MessagingApp(val label: String, val packages: Set<String>) {
    ANY("messages", emptySet()),
    WHATSAPP("WhatsApp", setOf("com.whatsapp", "com.whatsapp.w4b")),
    INSTAGRAM("Instagram", setOf("com.instagram.android", "com.instagram.lite"));

    companion object {
        fun fromPackage(packageName: String): MessagingApp? = when {
            packageName in WHATSAPP.packages -> WHATSAPP
            packageName in INSTAGRAM.packages -> INSTAGRAM
            else -> null
        }
    }
}

data class IncomingMessage(
    val key: String,
    val app: MessagingApp,
    val packageName: String,
    val sender: String,
    val conversationTitle: String?,
    val text: String,
    val timestampMs: Long,
    val replyAction: Notification.Action? = null,
    val isRead: Boolean = false
) {
    val canReply: Boolean
        get() = replyAction?.remoteInputs?.any { it.allowFreeFormInput } == true

    fun displaySender(): String =
        if (!conversationTitle.isNullOrBlank() && !conversationTitle.equals(sender, ignoreCase = true)) {
            "$sender in $conversationTitle"
        } else {
            sender
        }
}

data class PendingReply(
    val target: IncomingMessage,
    val replyText: String,
    val createdAtMs: Long = System.currentTimeMillis()
)

sealed interface ReplySendResult {
    data class Sent(val appName: String, val recipient: String, val text: String) : ReplySendResult
    data class Failed(val reason: String) : ReplySendResult
}

/**
 * In-memory, privacy-respecting store for recent WhatsApp and Instagram notifications.
 * Messages stay strictly on-device and are never sent to OpenRouter or any external API.
 */
object MessageNotificationStore {

    private const val TAG = "MessageStore"
    private const val MAX_MESSAGES = 40
    private const val DEDUPE_WINDOW_MS = 5_000L

    private val lock = Any()
    private val backingList = mutableListOf<IncomingMessage>()

    private val _messages = MutableStateFlow<List<IncomingMessage>>(emptyList())
    val messages: StateFlow<List<IncomingMessage>> = _messages.asStateFlow()

    private val _pendingReply = MutableStateFlow<PendingReply?>(null)
    val pendingReply: StateFlow<PendingReply?> = _pendingReply.asStateFlow()

    private val _newMessageEvents = MutableSharedFlow<IncomingMessage>(extraBufferCapacity = 16)
    val newMessageEvents: SharedFlow<IncomingMessage> = _newMessageEvents.asSharedFlow()

    fun addOrUpdate(message: IncomingMessage) {
        var added = false
        synchronized(lock) {
            val now = message.timestampMs
            val isDuplicate = backingList.any { existing ->
                existing.packageName == message.packageName &&
                    existing.sender.equals(message.sender, ignoreCase = true) &&
                    existing.text == message.text &&
                    kotlin.math.abs(now - existing.timestampMs) <= DEDUPE_WINDOW_MS
            }
            if (isDuplicate) return

            backingList.removeAll { it.key == message.key && it.text == message.text }
            backingList.add(0, message)
            while (backingList.size > MAX_MESSAGES) {
                backingList.removeAt(backingList.lastIndex)
            }
            _messages.value = backingList.toList()
            added = true
        }
        if (added) {
            _newMessageEvents.tryEmit(message)
        }
    }

    fun removeByNotificationKey(notificationKey: String) {
        synchronized(lock) {
            val changed = backingList.removeAll { it.key == notificationKey }
            if (changed) {
                _messages.value = backingList.toList()
            }
        }
    }

    fun getUnread(app: MessagingApp = MessagingApp.ANY): List<IncomingMessage> = synchronized(lock) {
        backingList.filter { msg ->
            !msg.isRead && (app == MessagingApp.ANY || msg.app == app)
        }
    }

    fun markAllRead(app: MessagingApp = MessagingApp.ANY) {
        synchronized(lock) {
            var changed = false
            for (i in backingList.indices) {
                val msg = backingList[i]
                if (!msg.isRead && (app == MessagingApp.ANY || msg.app == app)) {
                    backingList[i] = msg.copy(isRead = true)
                    changed = true
                }
            }
            if (changed) {
                _messages.value = backingList.toList()
            }
        }
    }

    fun findBestTarget(recipient: String?, app: MessagingApp = MessagingApp.ANY): IncomingMessage? {
        synchronized(lock) {
            val pool = backingList.filter { msg ->
                (app == MessagingApp.ANY || msg.app == app)
            }
            if (pool.isEmpty()) return null
            if (recipient.isNullOrBlank()) {
                return pool.firstOrNull { it.canReply } ?: pool.firstOrNull()
            }
            val needle = recipient.trim().lowercase()
            // Prefer exact match -> startsWith -> contains -> conversationTitle match, favoring replyable actions
            val matchers: List<(IncomingMessage) -> Boolean> = listOf(
                { it.sender.equals(needle, ignoreCase = true) },
                { it.sender.lowercase().startsWith(needle) },
                { it.sender.lowercase().contains(needle) },
                { it.conversationTitle?.lowercase()?.contains(needle) == true }
            )
            for (matcher in matchers) {
                val replyable = pool.firstOrNull { it.canReply && matcher(it) }
                if (replyable != null) return replyable
                val any = pool.firstOrNull(matcher)
                if (any != null) return any
            }
            return null
        }
    }

    fun setPendingReply(reply: PendingReply?) {
        _pendingReply.value = reply
    }

    fun clearPendingReply() {
        _pendingReply.value = null
    }

    fun clearAll() {
        synchronized(lock) {
            backingList.clear()
            _messages.value = emptyList()
            _pendingReply.value = null
        }
    }

    /**
     * Dispatches a reply through Android's official notification RemoteInput PendingIntent.
     */
    fun sendReply(context: Context, target: IncomingMessage, replyText: String): ReplySendResult {
        val action = target.replyAction
        val remoteInputs = action?.remoteInputs
        val pendingIntent = action?.actionIntent

        if (action == null || remoteInputs.isNullOrEmpty() || pendingIntent == null) {
            return ReplySendResult.Failed(
                "${target.app.label} didn't attach a quick-reply action to that notification from ${target.sender}."
            )
        }

        val fillInIntent = Intent()
        val resultsBundle = Bundle()
        for (input in remoteInputs) {
            if (input.allowFreeFormInput) {
                resultsBundle.putCharSequence(input.resultKey, replyText)
            }
        }
        RemoteInput.addResultsToIntent(remoteInputs, fillInIntent, resultsBundle)

        return try {
            pendingIntent.send(context, 0, fillInIntent)
            markNotificationReplied(target.key)
            clearPendingReply()
            JarvisLogger.i(TAG, "Reply dispatched via RemoteInput to ${target.app.label}")
            ReplySendResult.Sent(target.app.label, target.displaySender(), replyText)
        } catch (e: PendingIntent.CanceledException) {
            clearPendingReply()
            JarvisLogger.w(TAG, "Reply PendingIntent expired for ${target.app.label}", e)
            ReplySendResult.Failed("That ${target.app.label} notification has expired, so I couldn't send the reply.")
        } catch (e: Exception) {
            JarvisLogger.e(TAG, "Failed sending RemoteInput reply", e)
            ReplySendResult.Failed("Android blocked sending the reply: ${e.message ?: "unknown error"}")
        }
    }

    private fun markNotificationReplied(key: String) {
        synchronized(lock) {
            for (i in backingList.indices) {
                if (backingList[i].key == key) {
                    backingList[i] = backingList[i].copy(isRead = true)
                }
            }
            _messages.value = backingList.toList()
        }
    }
}
