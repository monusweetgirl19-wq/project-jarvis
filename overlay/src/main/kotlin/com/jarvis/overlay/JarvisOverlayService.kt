package com.jarvis.overlay

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import com.jarvis.core.AccentPalette
import com.jarvis.core.AssistantState
import com.jarvis.core.JarvisCommand
import com.jarvis.core.JarvisLogger
import com.jarvis.core.JarvisStateHolder
import com.jarvis.core.PermissionHelper
import com.jarvis.core.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Minimal, crash-hardened foreground service hosting ONLY the draggable C.Y.R.U.S. floating button.
 * Full-screen overlay animations are intentionally removed for maximum stability.
 */
class JarvisOverlayService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private lateinit var settingsRepository: SettingsRepository

    private var bubbleView: FloatingBubbleView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var currentBubbleSizePx: Int = 0
    private var lastNotificationMicState: Boolean? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        settingsRepository = SettingsRepository(this)
        createNotificationChannel()
        startForegroundSafely()
        JarvisStateHolder.setOverlayServiceRunning(true)

        observeState()
        JarvisLogger.i(TAG, "C.Y.R.U.S. Overlay Service started (minimal stable mode)")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_ACTIVATE -> {
                JarvisStateHolder.emitCommand(JarvisCommand.ActivateFromBubble)
            }
            ACTION_OPEN_APP -> {
                launchMainActivity()
            }
            ACTION_REFRESH_NOTIFICATION -> {
                updateNotification(JarvisStateHolder.isWakeWordListening.value)
            }
        }
        ensureBubbleOverlay()
        return START_STICKY
    }

    override fun onDestroy() {
        removeBubble()
        JarvisStateHolder.setOverlayServiceRunning(false)
        scope.cancel()
        super.onDestroy()
        JarvisLogger.i(TAG, "C.Y.R.U.S. Overlay Service stopped")
    }

    private fun observeState() {
        scope.launch {
            combine(
                JarvisStateHolder.assistantState,
                JarvisStateHolder.isWakeWordListening,
                JarvisStateHolder.settings,
                JarvisStateHolder.isUiVisible
            ) { state, wakeWord, settings, uiVisible ->
                OverlaySnapshot(state, wakeWord, settings, uiVisible)
            }.collect { snap ->
                val palette = AccentPalette.from(snap.settings.accentTheme, snap.settings.customAccentArgb)
                val primary = palette.primary.toArgb()
                val secondary = palette.secondary.toArgb()
                val glow = palette.glow.toArgb()

                if (PermissionHelper.hasOverlayPermission(this@JarvisOverlayService)) {
                    ensureBubbleOverlay()
                } else {
                    removeBubble()
                }

                bubbleView?.let { bubble ->
                    val showBubble = snap.settings.floatingBubbleEnabled && !snap.uiVisible
                    bubble.visibility = if (showBubble) android.view.View.VISIBLE else android.view.View.GONE
                    bubble.updatePalette(primary, secondary, glow)
                    bubble.updateVisualState(
                        newState = snap.state,
                        wakeWord = snap.wakeWord,
                        opacity = snap.settings.bubbleOpacity
                    )
                    updateBubbleSizeIfNeeded(snap.settings.bubbleSizeDp)
                }

                if (lastNotificationMicState != snap.wakeWord) {
                    updateNotification(snap.wakeWord)
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureBubbleOverlay() {
        if (bubbleView != null) return
        if (!PermissionHelper.hasOverlayPermission(this)) return

        val settings = JarvisStateHolder.settings.value
        val sizePx = dpToPx(settings.bubbleSizeDp.coerceIn(48f, 88f))
        currentBubbleSizePx = sizePx

        val view = FloatingBubbleView(this)
        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = settings.bubbleX.coerceAtLeast(0)
            y = settings.bubbleY.coerceAtLeast(dpToPx(40f))
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val longPressTimeoutMs = ViewConfiguration.getLongPressTimeout().toLong().coerceAtLeast(500L)
        var initialX = 0
        var initialY = 0
        var touchStartX = 0f
        var touchStartY = 0f
        var dragging = false
        var longPressTriggered = false
        var longPressRunnable: Runnable? = null

        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    dragging = false
                    longPressTriggered = false
                    longPressRunnable?.let { v.removeCallbacks(it) }
                    longPressRunnable = Runnable {
                        if (!dragging) {
                            longPressTriggered = true
                            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                            launchMainActivity()
                        }
                    }.also { v.postDelayed(it, longPressTimeoutMs) }
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchStartX).toInt()
                    val dy = (event.rawY - touchStartY).toInt()
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                        longPressRunnable?.let { v.removeCallbacks(it) }
                    }
                    if (dragging) {
                        val metrics = resources.displayMetrics
                        params.x = (initialX + dx).coerceIn(0, (metrics.widthPixels - sizePx).coerceAtLeast(0))
                        params.y = (initialY + dy).coerceIn(dpToPx(28f), (metrics.heightPixels - sizePx - dpToPx(28f)).coerceAtLeast(0))
                        runCatching { windowManager.updateViewLayout(view, params) }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    longPressRunnable?.let { v.removeCallbacks(it) }
                    longPressRunnable = null
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        if (!longPressTriggered && !dragging) {
                            v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                            JarvisStateHolder.emitCommand(JarvisCommand.ActivateFromBubble)
                        } else if (dragging) {
                            snapBubbleToEdge(view, params, currentBubbleSizePx)
                        }
                    }
                    true
                }

                else -> false
            }
        }

        try {
            windowManager.addView(view, params)
            bubbleView = view
            bubbleParams = params
        } catch (t: Throwable) {
            JarvisLogger.e(TAG, "Unable to attach floating button overlay", t)
        }
    }

    private fun snapBubbleToEdge(view: FloatingBubbleView, params: WindowManager.LayoutParams, sizePx: Int) {
        val metrics = resources.displayMetrics
        val margin = dpToPx(12f)
        val targetX = if (params.x + sizePx / 2 < metrics.widthPixels / 2) {
            margin
        } else {
            (metrics.widthPixels - sizePx - margin).coerceAtLeast(margin)
        }
        params.x = targetX
        runCatching { windowManager.updateViewLayout(view, params) }
        val finalY = params.y
        scope.launch {
            settingsRepository.update { it.copy(bubbleX = targetX, bubbleY = finalY) }
        }
    }

    private fun updateBubbleSizeIfNeeded(sizeDp: Float) {
        val view = bubbleView ?: return
        val params = bubbleParams ?: return
        val desiredPx = dpToPx(sizeDp.coerceIn(48f, 88f))
        if (desiredPx == currentBubbleSizePx) return
        currentBubbleSizePx = desiredPx
        params.width = desiredPx
        params.height = desiredPx
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun removeBubble() {
        bubbleView?.let { runCatching { windowManager.removeView(it) } }
        bubbleView = null
        bubbleParams = null
    }

    private fun launchMainActivity() {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (launchIntent != null) {
            runCatching { startActivity(launchIntent) }
                .onFailure { JarvisLogger.w(TAG, "Unable to open C.Y.R.U.S. UI from overlay", it) }
        }
    }

    private fun startForegroundSafely() {
        val notification = buildNotification(micActive = false)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            lastNotificationMicState = false
        } catch (t: Throwable) {
            JarvisLogger.e(TAG, "Foreground service start failed safely", t)
            stopSelf()
        }
    }

    private fun updateNotification(micActive: Boolean) {
        lastNotificationMicState = micActive
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildNotification(micActive))
        }
    }

    private fun buildNotification(micActive: Boolean): Notification {
        val openIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val contentPending = openIntent?.let {
            runCatching {
                PendingIntent.getActivity(
                    this, 0, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }.getOrNull()
        }

        val activatePending = PendingIntent.getService(
            this, 1,
            Intent(this, JarvisOverlayService::class.java).setAction(ACTION_ACTIVATE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopPending = PendingIntent.getService(
            this, 2,
            Intent(this, JarvisOverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val statusText = if (micActive) {
            "Mic active • Say \"Hey Cyrus\" or tap orb (hold to open app)"
        } else {
            "Ready • Tap orb to speak (hold to open app)"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("C.Y.R.U.S. Active")
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .apply { if (contentPending != null) setContentIntent(contentPending) }
            .addAction(0, "Speak", activatePending)
            .addAction(0, "Stop", stopPending)
            .build()
    }

    private fun createNotificationChannel() {
        runCatching {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "C.Y.R.U.S. Assistant Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps the floating C.Y.R.U.S. button active."
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun dpToPx(dp: Float): Int = (dp * resources.displayMetrics.density).toInt()

    private data class OverlaySnapshot(
        val state: AssistantState,
        val wakeWord: Boolean,
        val settings: com.jarvis.core.JarvisSettings,
        val uiVisible: Boolean
    )

    companion object {
        private const val TAG = "OverlayService"
        private const val CHANNEL_ID = "jarvis_overlay_channel"
        private const val NOTIFICATION_ID = 4201
        const val ACTION_STOP = "com.jarvis.overlay.ACTION_STOP"
        const val ACTION_ACTIVATE = "com.jarvis.overlay.ACTION_ACTIVATE"
        const val ACTION_OPEN_APP = "com.jarvis.overlay.ACTION_OPEN_APP"
        const val ACTION_REFRESH_NOTIFICATION = "com.jarvis.overlay.ACTION_REFRESH_NOTIFICATION"
        const val EXTRA_AUTO_LISTEN = "extra_auto_listen"
        const val EXTRA_FROM_OVERLAY = "extra_from_overlay"
    }
}
