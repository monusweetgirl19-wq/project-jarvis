package com.jarvis.overlay

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.jarvis.core.JarvisLogger
import com.jarvis.core.PermissionHelper

object OverlayServiceController {

    fun start(context: Context) {
        if (!PermissionHelper.hasOverlayPermission(context)) {
            JarvisLogger.w("OverlayController", "Overlay permission not granted yet; skipping service start")
            return
        }
        val intent = Intent(context, JarvisOverlayService::class.java)
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (t: Throwable) {
            JarvisLogger.e("OverlayController", "Failed starting overlay foreground service", t)
        }
    }

    fun stop(context: Context) {
        val intent = Intent(context, JarvisOverlayService::class.java)
            .setAction(JarvisOverlayService.ACTION_STOP)
        try {
            context.startService(intent)
        } catch (_: Throwable) {
            runCatching { context.stopService(Intent(context, JarvisOverlayService::class.java)) }
        }
    }

    fun refreshNotification(context: Context) {
        val intent = Intent(context, JarvisOverlayService::class.java)
            .setAction(JarvisOverlayService.ACTION_REFRESH_NOTIFICATION)
        runCatching { context.startService(intent) }
    }
}
