package com.jarvis.deviceintegration

import android.app.ActivityManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.Settings
import com.jarvis.core.JarvisLogger
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DeviceActionExecutor(private val context: Context) {

    @Volatile
    private var flashlightOn = false

    fun execute(command: DeviceCommand, confirmBeforeSendingReply: Boolean = true): DeviceExecutionResult {
        return when (command) {
            is DeviceCommand.TellTime -> {
                val time = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
                DeviceExecutionResult(true, "It is currently $time.")
            }

            is DeviceCommand.TellDate -> {
                val date = SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(Date())
                DeviceExecutionResult(true, "Today is $date.")
            }

            is DeviceCommand.ReadClipboard -> readClipboard()

            is DeviceCommand.OpenApp -> openApp(command.appName)

            is DeviceCommand.SetAlarm -> setAlarm(command)

            is DeviceCommand.SetTimer -> setTimer(command)

            is DeviceCommand.SetFlashlight -> setFlashlight(command.enabled)

            is DeviceCommand.SystemDiagnostics -> runDiagnostics()

            is DeviceCommand.CheckMessages -> checkMessages(command.app)

            is DeviceCommand.ReplyToMessage -> replyToMessage(command, confirmBeforeSendingReply)

            is DeviceCommand.ConfirmPendingReply -> confirmPendingReply()

            is DeviceCommand.CancelPendingReply -> cancelPendingReply()

            is DeviceCommand.WebSearch -> webSearch(command.query)

            is DeviceCommand.OpenUrl -> openUrl(command.url)

            is DeviceCommand.OpenSettings -> openSettings(command.section)

            is DeviceCommand.AccessibilityAction -> performAccessibilityAction(command.action)
        }
    }

    fun checkMessages(app: MessagingApp = MessagingApp.ANY): DeviceExecutionResult {
        if (!com.jarvis.core.PermissionHelper.isNotificationListenerEnabled(
                context,
                JarvisNotificationListenerService::class.java.name
            )
        ) {
            return DeviceExecutionResult(
                handled = true,
                reply = "To see your WhatsApp and Instagram messages, please enable Notification Access for C.Y.R.U.S. in Settings > Privacy & Permissions.",
                succeeded = false
            )
        }

        val unread = MessageNotificationStore.getUnread(app)
        if (unread.isEmpty()) {
            val allRecent = MessageNotificationStore.messages.value.filter {
                app == MessagingApp.ANY || it.app == app
            }
            if (allRecent.isEmpty()) {
                val label = if (app == MessagingApp.ANY) "WhatsApp or Instagram" else app.label
                return DeviceExecutionResult(true, "You have no new $label messages right now.")
            }
            val latest = allRecent.first()
            val appLabel = if (app == MessagingApp.ANY) "WhatsApp or Instagram" else app.label
            return DeviceExecutionResult(
                true,
                "No unread $appLabel messages. The most recent was from ${latest.displaySender()} on ${latest.app.label}: \"${latest.text}\"."
            )
        }

        val summary = unread.take(4).joinToString(" ") { msg ->
            "On ${msg.app.label}, ${msg.displaySender()} says: \"${msg.text}\"."
        }
        val extra = if (unread.size > 4) " And ${unread.size - 4} more." else ""
        val hint = if (unread.first().canReply) " You can tell me to reply anytime." else ""
        return DeviceExecutionResult(
            true,
            "You have ${unread.size} unread ${if (unread.size == 1) "message" else "messages"}. $summary$extra$hint"
        )
    }

    private fun replyToMessage(command: DeviceCommand.ReplyToMessage, confirmFirst: Boolean): DeviceExecutionResult {
        if (!com.jarvis.core.PermissionHelper.isNotificationListenerEnabled(
                context,
                JarvisNotificationListenerService::class.java.name
            )
        ) {
            return DeviceExecutionResult(
                handled = true,
                reply = "Please enable Notification Access for C.Y.R.U.S. in Settings > Privacy & Permissions so I can reply to messages.",
                succeeded = false
            )
        }

        val target = MessageNotificationStore.findBestTarget(command.recipient, command.app)
        if (target == null) {
            val who = command.recipient?.let { "from $it " } ?: ""
            val where = if (command.app == MessagingApp.ANY) "WhatsApp or Instagram" else command.app.label
            return DeviceExecutionResult(
                handled = true,
                reply = "I couldn't find an active $where notification ${who}to reply to.",
                succeeded = false
            )
        }
        if (!target.canReply) {
            return DeviceExecutionResult(
                handled = true,
                reply = "That ${target.app.label} notification from ${target.sender} doesn't allow quick replies.",
                succeeded = false
            )
        }

        return if (confirmFirst) {
            MessageNotificationStore.setPendingReply(PendingReply(target = target, replyText = command.replyText))
            DeviceExecutionResult(
                handled = true,
                reply = "Ready to reply to ${target.displaySender()} on ${target.app.label}: \"${command.replyText}\". Say confirm to send, or cancel.",
                needsConfirmation = true
            )
        } else {
            dispatchReply(target, command.replyText)
        }
    }

    fun confirmPendingReply(): DeviceExecutionResult {
        val pending = MessageNotificationStore.pendingReply.value
            ?: return DeviceExecutionResult(true, "There is no pending message reply to send.", succeeded = false)
        return dispatchReply(pending.target, pending.replyText)
    }

    fun cancelPendingReply(): DeviceExecutionResult {
        MessageNotificationStore.clearPendingReply()
        return DeviceExecutionResult(true, "Reply cancelled.")
    }

    private fun dispatchReply(target: IncomingMessage, replyText: String): DeviceExecutionResult {
        return when (val result = MessageNotificationStore.sendReply(context, target, replyText)) {
            is ReplySendResult.Sent ->
                DeviceExecutionResult(true, "Sent your ${result.appName} reply to ${result.recipient}.")
            is ReplySendResult.Failed ->
                DeviceExecutionResult(true, result.reason, succeeded = false)
        }
    }

    fun toggleFlashlight(): DeviceExecutionResult = setFlashlight(!flashlightOn)

    fun setFlashlight(enabled: Boolean): DeviceExecutionResult {
        return try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val torchCameraId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            if (torchCameraId == null) {
                return DeviceExecutionResult(true, "No flashlight hardware was detected on this device.", succeeded = false)
            }
            cm.setTorchMode(torchCameraId, enabled)
            flashlightOn = enabled
            DeviceExecutionResult(true, if (enabled) "Flashlight engaged." else "Flashlight turned off.")
        } catch (t: Throwable) {
            JarvisLogger.w("DeviceActions", "Torch toggle failed", t)
            DeviceExecutionResult(true, "Unable to control the flashlight right now — another app may be using the camera.", succeeded = false)
        }
    }

    private fun setTimer(command: DeviceCommand.SetTimer): DeviceExecutionResult {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, command.durationSeconds)
            command.label?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) }
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val humanDuration = formatDuration(command.durationSeconds)
        return try {
            context.startActivity(intent)
            val labelPart = command.label?.let { " for \"$it\"" } ?: ""
            DeviceExecutionResult(true, "Starting a $humanDuration timer$labelPart.")
        } catch (e: Exception) {
            JarvisLogger.w("DeviceActions", "Failed to start timer", e)
            DeviceExecutionResult(true, "No clock app responded to start a $humanDuration timer.", succeeded = false)
        }
    }

    fun runDiagnostics(): DeviceExecutionResult {
        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val statusInt = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = statusInt == BatteryManager.BATTERY_STATUS_CHARGING || statusInt == BatteryManager.BATTERY_STATUS_FULL
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val tempStr = if (tempTenths > 0) String.format(Locale.US, "%.1f°C", tempTenths / 10.0) else null

        val (availRamGb, totalRamGb) = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)
            (memInfo.availMem / (1024.0 * 1024.0 * 1024.0)) to (memInfo.totalMem / (1024.0 * 1024.0 * 1024.0))
        }.getOrDefault(0.0 to 0.0)

        val freeStorageGb = runCatching {
            val stat = StatFs(context.filesDir.absolutePath)
            (stat.availableBlocksLong * stat.blockSizeLong) / (1024.0 * 1024.0 * 1024.0)
        }.getOrDefault(0.0)

        val batterySummary = if (batteryPct >= 0) {
            val stateWord = if (charging) "charging" else "on battery"
            val tempPart = tempStr?.let { " at $it" } ?: ""
            "Battery is at $batteryPct% ($stateWord$tempPart)."
        } else {
            "Battery telemetry is unavailable."
        }

        val reply = String.format(
            Locale.US,
            "Systems diagnostic complete. %s Memory: %.1f GB free of %.1f GB. Storage: %.1f GB available. Android %s (API %d). All local subsystems are nominal.",
            batterySummary,
            availRamGb,
            totalRamGb,
            freeStorageGb,
            Build.VERSION.RELEASE,
            Build.VERSION.SDK_INT
        )
        return DeviceExecutionResult(true, reply)
    }

    private fun formatDuration(totalSeconds: Int): String {
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return buildList {
            if (h > 0) add("$h ${if (h == 1) "hour" else "hours"}")
            if (m > 0) add("$m ${if (m == 1) "minute" else "minutes"}")
            if (s > 0) add("$s ${if (s == 1) "second" else "seconds"}")
        }.joinToString(" ")
    }

    fun readClipboard(): DeviceExecutionResult {
        return try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = clipboard.primaryClip
            val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
            if (text.isNullOrBlank()) {
                DeviceExecutionResult(true, "Your clipboard appears to be empty right now.")
            } else {
                val preview = if (text.length > 260) text.take(260) + "…" else text
                DeviceExecutionResult(true, "Your clipboard contains: \"$preview\"")
            }
        } catch (t: Throwable) {
            JarvisLogger.w("DeviceActions", "Clipboard read denied or failed", t)
            DeviceExecutionResult(true, "Android restricted clipboard access. Please open C.Y.R.U.S. first and tap the clipboard button.", succeeded = false)
        }
    }

    private fun openApp(requestedName: String): DeviceExecutionResult {
        val normalizedTarget = requestedName.lowercase().trim()
        val pm = context.packageManager

        val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(launchIntent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(launchIntent, 0)
            }
        }.getOrDefault(emptyList())

        val labeledApps = apps.mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg)
            Triple(info, label, pkg)
        }

        val match = labeledApps.firstOrNull { (_, label, _) ->
            label.equals(normalizedTarget, ignoreCase = true)
        } ?: labeledApps.firstOrNull { (_, label, _) ->
            label.lowercase().contains(normalizedTarget)
        } ?: labeledApps.firstOrNull { (_, label, _) ->
            normalizedTarget.contains(label.lowercase()) && label.isNotBlank()
        } ?: labeledApps.firstOrNull { (_, _, pkg) ->
            pkg.lowercase().contains(normalizedTarget.replace(" ", ""))
        }

        if (match == null) {
            // Do not claim we opened an app that isn't installed; let AI answer or notify cleanly
            return DeviceExecutionResult(
                handled = true,
                reply = "I couldn't find an installed app matching \"$requestedName\".",
                succeeded = false
            )
        }

        val (_, label, pkg) = match
        val intent = pm.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?: return DeviceExecutionResult(true, "I found $label, but Android won't let me launch it.", succeeded = false)

        return try {
            context.startActivity(intent)
            DeviceExecutionResult(true, "Certainly. Opening $label.")
        } catch (e: Exception) {
            JarvisLogger.w("DeviceActions", "Failed to open $pkg", e)
            DeviceExecutionResult(true, "I wasn't able to open $label right now.", succeeded = false)
        }
    }

    private fun setAlarm(command: DeviceCommand.SetAlarm): DeviceExecutionResult {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, command.hour)
            putExtra(AlarmClock.EXTRA_MINUTES, command.minute)
            command.label?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) }
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val formattedTime = String.format(Locale.getDefault(), "%02d:%02d", command.hour, command.minute)
        return try {
            context.startActivity(intent)
            val suffix = command.label?.let { " labeled \"$it\"" } ?: ""
            DeviceExecutionResult(true, "Setting an alarm for $formattedTime$suffix.")
        } catch (e: Exception) {
            JarvisLogger.w("DeviceActions", "Failed to set alarm", e)
            DeviceExecutionResult(true, "No clock app responded to set an alarm for $formattedTime.", succeeded = false)
        }
    }

    private fun webSearch(query: String): DeviceExecutionResult {
        val url = "https://duckduckgo.com/?q=" + Uri.encode(query)
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            DeviceExecutionResult(true, "Searching the web for \"$query\".")
        } catch (e: Exception) {
            JarvisLogger.w("DeviceActions", "Failed to launch web search", e)
            DeviceExecutionResult(true, "I couldn't find a browser to run that search.", succeeded = false)
        }
    }

    private fun openUrl(url: String): DeviceExecutionResult {
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            DeviceExecutionResult(true, "Opening $url.")
        } catch (e: Exception) {
            JarvisLogger.w("DeviceActions", "Failed to open URL", e)
            DeviceExecutionResult(true, "I couldn't open that link — no compatible browser was found.", succeeded = false)
        }
    }

    private fun openSettings(section: SettingsSection): DeviceExecutionResult {
        val action = when (section) {
            SettingsSection.GENERAL -> Settings.ACTION_SETTINGS
            SettingsSection.WIFI -> Settings.ACTION_WIFI_SETTINGS
            SettingsSection.BLUETOOTH -> Settings.ACTION_BLUETOOTH_SETTINGS
            SettingsSection.DISPLAY -> Settings.ACTION_DISPLAY_SETTINGS
            SettingsSection.SOUND -> Settings.ACTION_SOUND_SETTINGS
            SettingsSection.BATTERY -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            SettingsSection.APPS -> Settings.ACTION_APPLICATION_SETTINGS
            SettingsSection.ACCESSIBILITY -> Settings.ACTION_ACCESSIBILITY_SETTINGS
        }
        return try {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            DeviceExecutionResult(true, "Opening ${section.label}.")
        } catch (e: Exception) {
            DeviceExecutionResult(true, "Could not open ${section.label}.", succeeded = false)
        }
    }

    private fun performAccessibilityAction(action: GlobalDeviceAction): DeviceExecutionResult {
        val service = JarvisAccessibilityService.instance
        if (service == null) {
            return DeviceExecutionResult(
                handled = true,
                reply = "To control system navigation like ${action.label}, please enable the optional C.Y.R.U.S. Accessibility Service in Settings > Privacy.",
                succeeded = false
            )
        }
        val ok = service.executeGlobalAction(action)
        return if (ok) {
            DeviceExecutionResult(true, "Certainly, ${action.label}.")
        } else {
            DeviceExecutionResult(true, "That action isn't supported on this Android version.", succeeded = false)
        }
    }
}
