package com.jarvis.overlay

import android.animation.ValueAnimator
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
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import com.jarvis.animations.EdgeGlowView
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
 * Foreground service hosting:
 *  1. Draggable Arc Reactor floating bubble above other applications.
 *  2. Touch-transparent Gemini-style full-screen glowing edge border overlay.
 *
 * Explicitly notifies the user whenever background microphone / wake-word monitoring is active.
 */
class JarvisOverlayService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private lateinit var settingsRepository: SettingsRepository

    private var bubbleView: FloatingBubbleView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var edgeGlowView: EdgeGlowView? = null

    private var currentBubbleSizePx: Int = 0
    private var lastNotificationMicState: Boolean? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        settingsRepository = SettingsRepository(this)
        createNotificationChannel()
        startForegroundSafely(micActive = JarvisStateHolder.isWakeWordListening.value)
        JarvisStateHolder.setOverlayServiceRunning(true)

        observeState()
        JarvisLogger.i(TAG, "C.Y.R.U.S. Overlay Service started")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_ACTIVATE -> {
                // Activate strictly in the floating orb + edge glow without opening the full app
                JarvisStateHolder.triggerWakePulse()
                edgeGlowView?.triggerWakeBurst()
                JarvisStateHolder.emitCommand(JarvisCommand.ActivateFromBubble)
            }
            ACTION_OPEN_APP -> {
                launchMainActivity()
            }
            ACTION_REFRESH_NOTIFICATION -> {
                updateNotification(JarvisStateHolder.isWakeWordListening.value)
            }
        }
        ensureOverlays()
        return START_STICKY
    }

    override fun onDestroy() {
        removeOverlays()
        JarvisStateHolder.setOverlayServiceRunning(false)
        scope.cancel()
        super.onDestroy()
        JarvisLogger.i(TAG, "C.Y.R.U.S. Overlay Service stopped")
    }

    private fun observeState() {
        // Structural state only (decoupled from high-frequency audioLevel!)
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
                    ensureOverlays()
                } else {
                    removeOverlays()
                }

                // Floating bubble updates (hidden softly while full JARVIS UI is already open)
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

                // Gemini-style GPU full-screen edge glow (auto-hides in IDLE, never blocks touches!)
                edgeGlowView?.let { edge ->
                    edge.updatePalette(primary, secondary, glow)
                    edge.updateState(
                        state = snap.state,
                        animEnabled = snap.settings.listeningAnimationEnabled,
                        animIntensity = snap.settings.animationIntensity
                    )
                }

                // Only update notification text (NEVER re-call startForeground in a state loop!)
                if (lastNotificationMicState != snap.wakeWord) {
                    updateNotification(snap.wakeWord)
                }
            }
        }

        // High-frequency audio level piped directly to view fields (zero layout/notification churn!)
        scope.launch {
            JarvisStateHolder.audioLevel.collect { level ->
                val state = JarvisStateHolder.assistantState.value
                if (state != AssistantState.IDLE) {
                    bubbleView?.updateAudioLevel(level)
                    edgeGlowView?.updateAudioLevel(level)
                }
            }
        }

        scope.launch {
            JarvisStateHolder.wakePulseSequence.collect { seq ->
                if (seq > 0L) {
                    edgeGlowView?.triggerWakeBurst()
                }
            }
        }
    }

    private fun ensureOverlays() {
        if (!PermissionHelper.hasOverlayPermission(this)) return
        ensureEdgeGlowOverlay()
        ensureBubbleOverlay()
    }

    private fun ensureEdgeGlowOverlay() {
        if (edgeGlowView != null) return
        val view = EdgeGlowView(this)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        try {
            windowManager.addView(view, params)
            edgeGlowView = view
        } catch (e: Exception) {
            JarvisLogger.e(TAG, "Unable to attach edge glow overlay", e)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureBubbleOverlay() {
        if (bubbleView != null) return
        val settings = JarvisStateHolder.settings.value
        val sizePx = dpToPx(settings.bubbleSizeDp)
        currentBubbleSizePx = sizePx

        val view = FloatingBubbleView(this)
        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = settings.bubbleX
            y = settings.bubbleY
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
                        val metrics = displayMetrics()
                        params.x = (initialX + dx).coerceIn(0, (metrics.widthPixels - sizePx).coerceAtLeast(0))
                        params.y = (initialY + dy).coerceIn(dpToPx(28f), (metrics.heightPixels - sizePx - dpToPx(28f)).coerceAtLeast(0))
                        try {
                            windowManager.updateViewLayout(view, params)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    longPressRunnable?.let { v.removeCallbacks(it) }
                    longPressRunnable = null
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        if (longPressTriggered) {
                            // Already opened full JARVIS app via long-press
                        } else if (!dragging) {
                            // Single tap: stay in background! Trigger orb + screen-edge listening glow
                            v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                            JarvisStateHolder.triggerWakePulse()
                            edgeGlowView?.triggerWakeBurst()
                            JarvisStateHolder.emitCommand(JarvisCommand.ActivateFromBubble)
                        } else {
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
        } catch (e: Exception) {
            JarvisLogger.e(TAG, "Unable to attach floating bubble overlay", e)
        }
    }

    private fun snapBubbleToEdge(view: FloatingBubbleView, params: WindowManager.LayoutParams, sizePx: Int) {
        val metrics = displayMetrics()
        val margin = dpToPx(12f)
        val targetX = if (params.x + sizePx / 2 < metrics.widthPixels / 2) {
            margin
        } else {
            (metrics.widthPixels - sizePx - margin).coerceAtLeast(margin)
        }
        val startX = params.x
        ValueAnimator.ofInt(startX, targetX).apply {
            duration = 210L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                params.x = anim.animatedValue as Int
                try {
                    windowManager.updateViewLayout(view, params)
                } catch (_: Exception) {
                }
            }
            start()
        }
        val finalY = params.y
        scope.launch {
            settingsRepository.update { it.copy(bubbleX = targetX, bubbleY = finalY) }
        }
    }

    private fun updateBubbleSizeIfNeeded(sizeDp: Float) {
        val view = bubbleView ?: return
        val params = bubbleParams ?: return
        val desiredPx = dpToPx(sizeDp.coerceIn(48f, 92f))
        if (desiredPx == currentBubbleSizePx) return
        currentBubbleSizePx = desiredPx
        params.width = desiredPx
        params.height = desiredPx
        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
    }

    private fun removeOverlays() {
        bubbleView?.let {
            runCatching { windowManager.removeView(it) }
        }
        bubbleView = null
        bubbleParams = null

        edgeGlowView?.let {
            runCatching { windowManager.removeView(it) }
        }
        edgeGlowView = null
    }

    private fun launchMainActivity() {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_FROM_OVERLAY, true)
        }
        if (launchIntent != null) {
            try {
                startActivity(launchIntent)
            } catch (e: Exception) {
                JarvisLogger.w(TAG, "Unable to open C.Y.R.U.S. UI from overlay", e)
            }
        }
    }

    private fun startForegroundSafely(micActive: Boolean) {
        val notification = buildNotification(micActive)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val hasMic = PermissionHelper.hasMicrophonePermission(this)
                val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    if (micActive && hasMic) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    } else {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    }
                } else {
                    if (micActive && hasMic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
                }
                startForeground(NOTIFICATION_ID, notification, fgsType)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            lastNotificationMicState = micActive
        } catch (e: Exception) {
            JarvisLogger.e(TAG, "Foreground service start failed safely", e)
        }
    }

    private fun updateNotification(micActive: Boolean) {
        lastNotificationMicState = micActive
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(micActive))
    }

    private fun buildNotification(micActive: Boolean): Notification {
        val openIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val contentPending = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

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
            "Arc Reactor ready • Tap orb to speak (hold to open app)"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("C.Y.R.U.S. Active")
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(contentPending)
            .addAction(0, "Activate", activatePending)
            .addAction(0, "Stop", stopPending)
            .build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "C.Y.R.U.S. Assistant Service",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps the floating C.Y.R.U.S. bubble and optional offline wake-word listener active."
            setShowBadge(false)
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
    }

    private fun dpToPx(dp: Float): Int = (dp * resources.displayMetrics.density).toInt()

    private fun displayMetrics(): DisplayMetrics {
        return resources.displayMetrics
    }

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
