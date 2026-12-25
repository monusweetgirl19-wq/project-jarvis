package com.jarvis.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.jarvis.core.JarvisLogger
import com.jarvis.core.PermissionHelper
import com.jarvis.core.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val settings = SettingsRepository(context).current()
                if (settings.startOnBoot && settings.floatingBubbleEnabled && PermissionHelper.hasOverlayPermission(context)) {
                    JarvisLogger.i("BootReceiver", "Auto-starting C.Y.R.U.S. overlay service on boot")
                    OverlayServiceController.start(context)
                }
            } catch (t: Throwable) {
                JarvisLogger.w("BootReceiver", "Failed boot auto-start", t)
            } finally {
                runCatching { pendingResult.finish() }
            }
        }
    }
}
