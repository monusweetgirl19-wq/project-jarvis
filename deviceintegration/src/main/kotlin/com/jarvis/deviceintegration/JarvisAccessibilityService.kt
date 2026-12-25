package com.jarvis.deviceintegration

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import com.jarvis.core.JarvisLogger

/**
 * Optional, user-consented Accessibility Service limited strictly to global navigation
 * and system panel actions (Home, Back, Recents, Notifications, Quick Settings, Screenshot).
 * It never reads screen text, messages, passwords, or personal data.
 */
class JarvisAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        JarvisLogger.i(TAG, "C.Y.R.U.S. Accessibility Service connected (global actions only)")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally no-op: JARVIS does not scrape or monitor screen contents.
    }

    override fun onInterrupt() {
        // No continuous feedback to interrupt.
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun executeGlobalAction(action: GlobalDeviceAction): Boolean {
        val code = when (action) {
            GlobalDeviceAction.HOME -> GLOBAL_ACTION_HOME
            GlobalDeviceAction.BACK -> GLOBAL_ACTION_BACK
            GlobalDeviceAction.RECENTS -> GLOBAL_ACTION_RECENTS
            GlobalDeviceAction.NOTIFICATIONS -> GLOBAL_ACTION_NOTIFICATIONS
            GlobalDeviceAction.QUICK_SETTINGS -> GLOBAL_ACTION_QUICK_SETTINGS
            GlobalDeviceAction.SCREENSHOT -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    GLOBAL_ACTION_TAKE_SCREENSHOT
                } else {
                    return false
                }
            }
        }
        return try {
            performGlobalAction(code)
        } catch (e: Exception) {
            JarvisLogger.w(TAG, "Global action failed: $action", e)
            false
        }
    }

    companion object {
        private const val TAG = "AccessibilityService"

        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set

        val isRunning: Boolean
            get() = instance != null
    }
}
