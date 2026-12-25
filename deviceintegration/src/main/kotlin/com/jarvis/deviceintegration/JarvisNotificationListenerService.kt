package com.jarvis.deviceintegration

import android.app.Notification
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.jarvis.core.JarvisLogger
import com.jarvis.core.JarvisStateHolder

/**
 * Official, user-consented Android NotificationListenerService scoped strictly to
 * WhatsApp (standard & Business) and Instagram (standard & Lite).
 *
 * Extracts sender, message text, and the inline RemoteInput reply action so JARVIS
 * can read messages aloud and send replies strictly when the user instructs it to.
 */
class JarvisNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        JarvisLogger.i(TAG, "Notification Listener connected (WhatsApp & Instagram only)")
        // Seed any currently active WhatsApp/Instagram notifications on connect
        runCatching {
            activeNotifications?.forEach { processNotification(it) }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (!JarvisStateHolder.settings.value.messageNotificationsEnabled) return
        processNotification(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val app = MessagingApp.fromPackage(sbn.packageName) ?: return
        if (app != MessagingApp.ANY) {
            MessageNotificationStore.removeByNotificationKey(sbn.key)
        }
    }

    private fun processNotification(sbn: StatusBarNotification) {
        try {
            val app = MessagingApp.fromPackage(sbn.packageName) ?: return
            val notification = sbn.notification ?: return

            // Skip group summary placeholders (e.g., "3 messages from 2 chats")
            if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

            val extras = notification.extras ?: return
            val (sender, conversationTitle, messageText) = extractMessageDetails(extras, app) ?: return

            if (shouldIgnoreSystemText(messageText)) return

            val replyAction = findReplyAction(notification)
            val msg = IncomingMessage(
                key = sbn.key,
                app = app,
                packageName = sbn.packageName,
                sender = sender,
                conversationTitle = conversationTitle,
                text = messageText,
                timestampMs = sbn.postTime,
                replyAction = replyAction,
                isRead = false
            )
            MessageNotificationStore.addOrUpdate(msg)
        } catch (t: Throwable) {
            JarvisLogger.w(TAG, "Skipped malformed notification from ${sbn.packageName}", t)
        }
    }

    private fun extractMessageDetails(
        extras: Bundle,
        app: MessagingApp
    ): Triple<String, String?, String>? {
        val convTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim()?.ifBlank { null }

        // 1. Prefer structured MessagingStyle messages (used by WhatsApp & Instagram DMs)
        val rawMessages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelableArray(Notification.EXTRA_MESSAGES, Bundle::class.java)
        } else {
            @Suppress("DEPRECATION")
            extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        }
        val latestBundle = rawMessages?.lastOrNull() as? Bundle
        if (latestBundle != null) {
            val text = latestBundle.getCharSequence("text")?.toString()?.trim().orEmpty()
            val sender = latestBundle.getCharSequence("sender")?.toString()?.trim()
                ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
                ?: app.label
            if (text.isNotBlank()) {
                return Triple(sender, convTitle, text)
            }
        }

        // 2. Fallback to standard notification title/text
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString()?.trim().orEmpty()

        if (title.isBlank() || text.isBlank()) return null

        // WhatsApp group fallback often formats title as "Group Name: Sender"
        val (parsedSender, parsedConv) = if (app == MessagingApp.WHATSAPP && title.contains(": ")) {
            val conv = title.substringBefore(": ").trim()
            val person = title.substringAfter(": ").trim()
            person to (convTitle ?: conv)
        } else {
            title to convTitle
        }

        return Triple(parsedSender, parsedConv, text)
    }

    private fun findReplyAction(notification: Notification): Notification.Action? {
        // Standard notification actions
        notification.actions?.firstOrNull { action ->
            action.remoteInputs?.any { it.allowFreeFormInput } == true && action.actionIntent != null
        }?.let { return it }

        // Check WearableExtender actions (some apps attach RemoteInput here)
        val wearableActions = Notification.WearableExtender(notification).actions
        return wearableActions.firstOrNull { action ->
            action.remoteInputs?.any { it.allowFreeFormInput } == true && action.actionIntent != null
        }
    }

    private fun shouldIgnoreSystemText(text: String): Boolean {
        val lower = text.lowercase()
        return lower.isBlank() ||
            lower.startsWith("checking for new messages") ||
            lower.startsWith("whatsapp web is currently active") ||
            lower.startsWith("syncing messages") ||
            lower.matches(Regex("""^\d+\s+new\s+messages?$"""))
    }

    companion object {
        private const val TAG = "NotificationListener"
    }
}
