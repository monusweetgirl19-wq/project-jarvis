package com.jarvis.deviceintegration

object DeviceCommandParser {

    private val openAppRegex = Regex("""^(?:please\s+)?(?:jarvis,?\s+)?(?:open|launch|start)\s+(.+?)\.?$""", RegexOption.IGNORE_CASE)
    private val alarmRegex = Regex(
        """(?:set\s+(?:an?\s+)?alarm|wake\s+me\s+up)\s+(?:for|at)\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm|a\.m\.|p\.m\.)?(?:\s+(?:called|labeled|for|named)\s+(.+))?""",
        RegexOption.IGNORE_CASE
    )
    private val timerRegex = Regex(
        """(?:set\s+(?:a\s+)?timer\s+(?:for\s+)?|timer\s+(?:for\s+)?)(\d+)\s*(hours?|hrs?|h|minutes?|mins?|m|seconds?|secs?|s)(?:\s+(?:called|labeled|for|named)\s+(.+))?""",
        RegexOption.IGNORE_CASE
    )
    private val replyWithRecipientRegex = Regex(
        """^(?:please\s+)?(?:jarvis,?\s+)?(?:send\s+(?:a\s+)?)?reply\s+to\s+(.+?)(?:\s+on\s+(whatsapp|whats app|instagram|insta))?\s+(?:saying|with|that|:)\s+(.+)$""",
        RegexOption.IGNORE_CASE
    )
    private val replyAppFirstRegex = Regex(
        """^(?:please\s+)?(?:jarvis,?\s+)?reply\s+on\s+(whatsapp|whats app|instagram|insta)(?:\s+to\s+(.+?))?\s*(?:saying|with|that|:)\s+(.+)$""",
        RegexOption.IGNORE_CASE
    )
    private val replyLastRegex = Regex(
        """^(?:please\s+)?(?:jarvis,?\s+)?(?:reply(?:\s+to\s+(?:it|that|them|him|her|the\s+last\s+message))?|tell\s+(?:him|her|them))\s*(?:saying|with|that|:)\s+(.+)$""",
        RegexOption.IGNORE_CASE
    )
    private val searchRegex = Regex(
        """^(?:please\s+)?(?:search(?:\s+the\s+web|\s+google|\s+online)?\s+for|google|look\s+up)\s+(.+?)\.?$""",
        RegexOption.IGNORE_CASE
    )
    private val urlRegex = Regex("""(?:https?://\S+|(?:[a-zA-Z0-9-]+\.)+(?:com|org|net|io|dev|in|co\.uk|edu|gov|ai)(?:/\S*)?)""")

    fun parse(input: String): DeviceCommand? {
        val text = input.trim()
        if (text.isBlank()) return null
        val lower = text.lowercase().trimEnd('.', '!', '?')

        // Pending reply confirmation / cancel (handled only if a reply is actually pending)
        if (MessageNotificationStore.pendingReply.value != null) {
            if (lower in setOf("confirm", "yes", "send it", "yes send it", "send", "go ahead", "confirm reply", "do it")) {
                return DeviceCommand.ConfirmPendingReply
            }
            if (lower in setOf("cancel", "no", "cancel reply", "don't send", "do not send", "stop", "never mind", "nevermind")) {
                return DeviceCommand.CancelPendingReply
            }
        }

        // Reply to a specific person (e.g. "reply to Rahul on WhatsApp saying I'm coming")
        replyWithRecipientRegex.find(text)?.let { match ->
            val rawRecipient = match.groupValues[1].trim()
            val appStr = match.groupValues[2].lowercase()
            val replyText = match.groupValues[3].trim()
            val app = parseMessagingApp(appStr)
            val recipient = if (rawRecipient.lowercase() in setOf("him", "her", "them", "it", "that", "the last message", "last message")) {
                null
            } else {
                rawRecipient
            }
            if (replyText.isNotBlank()) {
                return DeviceCommand.ReplyToMessage(recipient = recipient, replyText = replyText, app = app)
            }
        }

        // Reply specifying app first (e.g. "reply on Instagram saying sounds good")
        replyAppFirstRegex.find(text)?.let { match ->
            val app = parseMessagingApp(match.groupValues[1].lowercase())
            val recipient = match.groupValues[2].trim().ifBlank { null }
            val replyText = match.groupValues[3].trim()
            if (replyText.isNotBlank()) {
                return DeviceCommand.ReplyToMessage(recipient = recipient, replyText = replyText, app = app)
            }
        }

        // Reply to most recent message (e.g. "reply saying on my way" / "tell him I'll call later")
        replyLastRegex.find(text)?.let { match ->
            val replyText = match.groupValues[1].trim()
            if (replyText.isNotBlank()) {
                return DeviceCommand.ReplyToMessage(recipient = null, replyText = replyText, app = MessagingApp.ANY)
            }
        }

        // Check / read incoming WhatsApp & Instagram messages (flexible natural-language phrasing)
        val mentionsMessages = lower.contains("message") || lower.contains("text") ||
            lower.contains("dm") || lower.contains("notification")
        val isCheckIntent = lower.startsWith("check ") || lower.startsWith("read ") ||
            lower.startsWith("show ") || lower.startsWith("any ") ||
            lower.startsWith("do i have") || lower.startsWith("did i get") ||
            lower.startsWith("did anyone") || lower.startsWith("who ") ||
            lower in setOf("messages", "unread messages", "whatsapp messages", "instagram messages", "insta messages")

        when {
            (lower.contains("whatsapp") || lower.contains("whats app")) && (isCheckIntent || mentionsMessages) ->
                return DeviceCommand.CheckMessages(MessagingApp.WHATSAPP)

            (lower.contains("instagram") || Regex("""\binsta\b""").containsMatchIn(lower)) && (isCheckIntent || mentionsMessages) ->
                return DeviceCommand.CheckMessages(MessagingApp.INSTAGRAM)

            mentionsMessages && isCheckIntent ->
                return DeviceCommand.CheckMessages(MessagingApp.ANY)
        }

        // System diagnostics / battery / RAM
        if (lower in setOf(
                "system status", "system diagnostics", "diagnostics", "run diagnostics",
                "status report", "device status", "battery status", "battery level",
                "how is my battery", "whats my battery", "what's my battery",
                "ram usage", "memory usage", "check battery", "check system"
            )
        ) {
            return DeviceCommand.SystemDiagnostics
        }

        // Flashlight / torch toggle
        when {
            lower in setOf(
                "turn on flashlight", "turn on the flashlight", "flashlight on",
                "turn on torch", "turn on the torch", "torch on", "enable flashlight",
                "lights on"
            ) -> return DeviceCommand.SetFlashlight(true)

            lower in setOf(
                "turn off flashlight", "turn off the flashlight", "flashlight off",
                "turn off torch", "turn off the torch", "torch off", "disable flashlight",
                "lights off"
            ) -> return DeviceCommand.SetFlashlight(false)
        }

        // Timers
        timerRegex.find(text)?.let { match ->
            val amount = match.groupValues[1].toIntOrNull() ?: return@let
            val unit = match.groupValues[2].lowercase()
            val label = match.groupValues[3].trim().ifBlank { null }
            val seconds = when {
                unit.startsWith("h") -> amount * 3600
                unit.startsWith("m") -> amount * 60
                else -> amount
            }
            if (seconds in 1..86400) {
                return DeviceCommand.SetTimer(durationSeconds = seconds, label = label)
            }
        }

        // Time / Date
        if (lower in setOf(
                "what time is it", "what's the time", "whats the time",
                "current time", "tell me the time", "time"
            )
        ) {
            return DeviceCommand.TellTime
        }
        if (lower in setOf(
                "what's the date", "whats the date", "what date is it",
                "what is today's date", "today's date", "todays date",
                "what day is it", "current date", "date"
            )
        ) {
            return DeviceCommand.TellDate
        }

        // Clipboard
        if (lower.contains("read clipboard") || lower.contains("read my clipboard") ||
            lower.contains("what's in my clipboard") || lower.contains("what is on my clipboard")
        ) {
            return DeviceCommand.ReadClipboard
        }

        // Accessibility global actions
        when {
            lower in setOf("go home", "home screen") -> return DeviceCommand.AccessibilityAction(GlobalDeviceAction.HOME)
            lower in setOf("go back", "navigate back") -> return DeviceCommand.AccessibilityAction(GlobalDeviceAction.BACK)
            lower.contains("recent apps") || lower == "open recents" -> return DeviceCommand.AccessibilityAction(GlobalDeviceAction.RECENTS)
            lower.contains("show notifications") || lower.contains("open notifications") || lower.contains("notification shade") ->
                return DeviceCommand.AccessibilityAction(GlobalDeviceAction.NOTIFICATIONS)
            lower.contains("quick settings") -> return DeviceCommand.AccessibilityAction(GlobalDeviceAction.QUICK_SETTINGS)
            lower.contains("take a screenshot") || lower == "screenshot" ->
                return DeviceCommand.AccessibilityAction(GlobalDeviceAction.SCREENSHOT)
        }

        // Alarms
        alarmRegex.find(text)?.let { match ->
            var hour = match.groupValues[1].toIntOrNull() ?: return@let
            val minute = match.groupValues[2].toIntOrNull() ?: 0
            val amPm = match.groupValues[3].lowercase().replace(".", "")
            val label = match.groupValues[4].trim().ifBlank { null }

            if (amPm == "pm" && hour in 1..11) hour += 12
            if (amPm == "am" && hour == 12) hour = 0
            if (hour in 0..23 && minute in 0..59) {
                return DeviceCommand.SetAlarm(hour = hour, minute = minute, label = label)
            }
        }

        // Web search
        searchRegex.find(text)?.let { match ->
            val query = match.groupValues[1].trim()
            if (query.isNotBlank()) return DeviceCommand.WebSearch(query)
        }

        // Settings
        if (lower.contains("wifi settings") || lower.contains("wi-fi settings") || lower == "open wifi") {
            return DeviceCommand.OpenSettings(SettingsSection.WIFI)
        }
        if (lower.contains("bluetooth settings") || lower == "open bluetooth") {
            return DeviceCommand.OpenSettings(SettingsSection.BLUETOOTH)
        }
        if (lower.contains("display settings") || lower.contains("brightness settings")) {
            return DeviceCommand.OpenSettings(SettingsSection.DISPLAY)
        }
        if (lower.contains("sound settings") || lower.contains("volume settings")) {
            return DeviceCommand.OpenSettings(SettingsSection.SOUND)
        }
        if (lower.contains("battery settings")) {
            return DeviceCommand.OpenSettings(SettingsSection.BATTERY)
        }
        if (lower.contains("accessibility settings")) {
            return DeviceCommand.OpenSettings(SettingsSection.ACCESSIBILITY)
        }
        if (lower.contains("app settings") || lower.contains("application settings")) {
            return DeviceCommand.OpenSettings(SettingsSection.APPS)
        }
        if (lower == "open settings" || lower == "launch settings" || lower == "settings") {
            return DeviceCommand.OpenSettings(SettingsSection.GENERAL)
        }

        // Open URL or App
        openAppRegex.find(text)?.let { match ->
            val target = match.groupValues[1].trim()
            val urlMatch = urlRegex.find(target)
            if (urlMatch != null && (target.startsWith("http") || target.contains('.'))) {
                val rawUrl = urlMatch.value
                val normalized = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) {
                    rawUrl
                } else {
                    "https://$rawUrl"
                }
                return DeviceCommand.OpenUrl(normalized)
            }
            if (target.isNotBlank() && target.length <= 40 && !target.contains("?")) {
                // Exclude conversational phrases like "open up about..."
                if (!target.startsWith("up ") && target.lowercase() !in setOf("a conversation", "the door")) {
                    return DeviceCommand.OpenApp(target)
                }
            }
        }

        return null
    }

    private fun parseMessagingApp(raw: String): MessagingApp = when {
        raw.contains("whatsapp") || raw.contains("whats app") -> MessagingApp.WHATSAPP
        raw.contains("insta") -> MessagingApp.INSTAGRAM
        else -> MessagingApp.ANY
    }
}
