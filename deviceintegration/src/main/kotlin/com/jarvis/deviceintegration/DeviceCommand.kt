package com.jarvis.deviceintegration

sealed interface DeviceCommand {
    data class OpenApp(val appName: String) : DeviceCommand
    data class SetAlarm(val hour: Int, val minute: Int, val label: String? = null) : DeviceCommand
    data class SetTimer(val durationSeconds: Int, val label: String? = null) : DeviceCommand
    data class SetFlashlight(val enabled: Boolean) : DeviceCommand
    data object SystemDiagnostics : DeviceCommand
    data class CheckMessages(val app: MessagingApp = MessagingApp.ANY) : DeviceCommand
    data class ReplyToMessage(
        val recipient: String?,
        val replyText: String,
        val app: MessagingApp = MessagingApp.ANY
    ) : DeviceCommand
    data object ConfirmPendingReply : DeviceCommand
    data object CancelPendingReply : DeviceCommand
    data class WebSearch(val query: String) : DeviceCommand
    data class OpenUrl(val url: String) : DeviceCommand
    data class OpenSettings(val section: SettingsSection) : DeviceCommand
    data object TellTime : DeviceCommand
    data object TellDate : DeviceCommand
    data object ReadClipboard : DeviceCommand
    data class AccessibilityAction(val action: GlobalDeviceAction) : DeviceCommand
}

enum class SettingsSection(val label: String) {
    GENERAL("Settings"),
    WIFI("Wi-Fi settings"),
    BLUETOOTH("Bluetooth settings"),
    DISPLAY("Display settings"),
    SOUND("Sound settings"),
    BATTERY("Battery settings"),
    APPS("Apps settings"),
    ACCESSIBILITY("Accessibility settings")
}

enum class GlobalDeviceAction(val label: String) {
    HOME("going home"),
    BACK("going back"),
    RECENTS("opening recent apps"),
    NOTIFICATIONS("opening notifications"),
    QUICK_SETTINGS("opening quick settings"),
    SCREENSHOT("taking a screenshot")
}

data class DeviceExecutionResult(
    val handled: Boolean,
    val reply: String,
    val succeeded: Boolean = true,
    val needsConfirmation: Boolean = false
)
