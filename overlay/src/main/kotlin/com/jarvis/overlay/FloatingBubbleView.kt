package com.jarvis.overlay

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import com.jarvis.core.AssistantState
import kotlin.math.sin

/**
 * Lightweight, zero-overhead native Canvas Arc Reactor floating bubble view for WindowManager.
 * Avoids Compose WindowManager lifecycle crashes across OEMs while delivering 60 FPS glow animations.
 */
class FloatingBubbleView(context: Context) : View(context) {

    private var state: AssistantState = AssistantState.IDLE
    private var audioLevel: Float = 0f
    private var smoothedLevel: Float = 0f
    private var wakeWordActive: Boolean = false
    private var opacityFactor: Float = 0.94f
    private var primaryColor: Int = Color.parseColor("#00E5FF")
    private var secondaryColor: Int = Color.parseColor("#0091EA")
    private var glowColor: Int = Color.parseColor("#64FFDA")
    private var errorColor: Int = Color.parseColor("#FF5252")
    private var micDotColor: Int = Color.parseColor("#00E676")
    private var expandScale: Float = 1f
    private var activatingStartMs: Long = -1L

    private val rect = RectF()
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val housingPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#040914")
    }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun updatePalette(primary: Int, secondary: Int, glow: Int) {
        primaryColor = primary
        secondaryColor = secondary
        glowColor = glow
        invalidate()
    }

    fun updateVisualState(
        newState: AssistantState,
        level: Float,
        wakeWord: Boolean,
        opacity: Float
    ) {
        if (newState == AssistantState.ACTIVATING && state != AssistantState.ACTIVATING) {
            activatingStartMs = SystemClock.uptimeMillis()
        }
        state = newState
        audioLevel = level.coerceIn(0f, 1f)
        wakeWordActive = wakeWord
        opacityFactor = opacity.coerceIn(0.35f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w / 2f
        val cy = h / 2f
        val baseR = minOf(w, h) / 2f

        smoothedLevel += (audioLevel - smoothedLevel) * 0.25f

        val breathe = (sin(now / if (state == AssistantState.IDLE) 720.0 else 280.0) * 0.5 + 0.5).toFloat()
        val spinSpeed = when (state) {
            AssistantState.PROCESSING -> 210f
            AssistantState.ACTIVATING -> 280f
            AssistantState.LISTENING -> 125f
            AssistantState.SPEAKING -> 140f
            else -> 48f
        }
        val spin = (now * spinSpeed / 1000f) % 360f

        val activeScale = if (activatingStartMs > 0 && now - activatingStartMs < 550L) {
            val t = (now - activatingStartMs) / 550f
            1f + kotlin.math.sin(t * Math.PI).toFloat() * 0.22f
        } else {
            activatingStartMs = -1L
            1f
        }
        expandScale = activeScale

        val r = baseR * 0.90f * expandScale
        val activeRingColor = when (state) {
            AssistantState.ERROR -> errorColor
            AssistantState.ACTIVATING, AssistantState.SPEAKING -> glowColor
            else -> primaryColor
        }

        // 1. Atmospheric bloom halo
        haloPaint.shader = RadialGradient(
            cx, cy, r * (0.98f + breathe * 0.08f),
            intArrayOf(
                adjustAlpha(activeRingColor, (0.50f + smoothedLevel * 0.28f) * opacityFactor),
                adjustAlpha(secondaryColor, 0.22f * opacityFactor),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.25f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, haloPaint)

        // 2. Dark metallic Arc Reactor housing
        housingPaint.shader = RadialGradient(
            cx, cy, r * 0.74f,
            intArrayOf(
                adjustAlpha(Color.parseColor("#0D2140"), opacityFactor),
                adjustAlpha(Color.parseColor("#040A16"), opacityFactor)
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r * 0.74f, housingPaint)

        // 3. Outer subtle border rim
        ringPaint.color = adjustAlpha(activeRingColor, 0.42f * opacityFactor)
        ringPaint.strokeWidth = r * 0.038f
        ringPaint.maskFilter = null
        canvas.drawCircle(cx, cy, r * 0.74f, ringPaint)

        // 4. Rotating segmented reactor arcs
        canvas.save()
        canvas.rotate(spin, cx, cy)
        val arcR = r * 0.61f
        rect.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
        ringPaint.color = adjustAlpha(activeRingColor, 0.95f * opacityFactor)
        ringPaint.strokeWidth = r * 0.092f
        ringPaint.maskFilter = BlurMaskFilter(r * 0.06f, BlurMaskFilter.Blur.NORMAL)
        for (i in 0 until 4) {
            canvas.drawArc(rect, i * 90f, 52f, false, ringPaint)
        }
        ringPaint.maskFilter = null
        for (i in 0 until 4) {
            canvas.drawArc(rect, i * 90f + 4f, 44f, false, ringPaint)
        }
        canvas.restore()

        // 5. Glowing Arc core
        val coreR = r * (0.31f + breathe * 0.05f + smoothedLevel * 0.11f)
        corePaint.shader = RadialGradient(
            cx, cy, coreR * 1.45f,
            intArrayOf(
                adjustAlpha(Color.WHITE, 0.98f * opacityFactor),
                adjustAlpha(glowColor, 0.90f * opacityFactor),
                adjustAlpha(activeRingColor, 0.72f * opacityFactor),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.0f, 0.30f, 0.62f, 1.0f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, coreR * 1.45f, corePaint)

        // Inner bright aperture ring
        ringPaint.color = adjustAlpha(Color.WHITE, 0.88f * opacityFactor)
        ringPaint.strokeWidth = r * 0.042f
        canvas.drawCircle(cx, cy, r * 0.21f, ringPaint)

        // 6. Live microphone indicator dot (when wake-word or active listening)
        if (wakeWordActive || state == AssistantState.LISTENING) {
            val dx = cx + r * 0.56f
            val dy = cy - r * 0.52f
            canvas.drawCircle(dx, dy, r * 0.16f, dotBorderPaint)
            dotPaint.color = if (state == AssistantState.LISTENING) glowColor else micDotColor
            canvas.drawCircle(dx, dy, r * 0.105f, dotPaint)
        }

        // Smooth animation pacing: slower when idle to conserve battery, 60 FPS when active
        if (state == AssistantState.IDLE) {
            postInvalidateDelayed(33L) // ~30 FPS subtle breathing
        } else {
            postInvalidateOnAnimation()
        }
    }

    private fun adjustAlpha(color: Int, factor: Float): Int {
        val a = (Color.alpha(color) * factor.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }
}
