package com.jarvis.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import com.jarvis.core.AssistantState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lightweight GPU hardware-accelerated Arc Reactor floating orb for WindowManager.
 *
 * Zero per-frame shader/filter allocations and no software layer bitmap.
 * Features a distinct THINKING (PROCESSING) animation with counter-rotating arcs
 * and orbiting energy nodes so JARVIS stays responsive without opening the full app.
 */
class FloatingBubbleView(context: Context) : View(context) {

    private var state: AssistantState = AssistantState.IDLE
    @Volatile
    private var audioLevel: Float = 0f
    private var smoothedLevel: Float = 0f
    private var wakeWordActive: Boolean = false
    private var opacityFactor: Float = 0.94f
    private var primaryColor: Int = Color.parseColor("#00E5FF")
    private var secondaryColor: Int = Color.parseColor("#0091EA")
    private var glowColor: Int = Color.parseColor("#64FFDA")
    private var errorColor: Int = Color.parseColor("#FF5252")
    private var micDotColor: Int = Color.parseColor("#00E676")
    private var activatingStartMs: Long = -1L

    // Cached shaders rebuilt only on size/color/state change (never inside the animation loop!)
    private var cachedKey: Int = 0
    private var housingShader: RadialGradient? = null
    private var haloShader: RadialGradient? = null
    private var coreShader: RadialGradient? = null

    private val rect = RectF()
    private val innerRect = RectF()
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val housingPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val orbitDotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#040914")
    }

    fun updatePalette(primary: Int, secondary: Int, glow: Int) {
        if (primaryColor == primary && secondaryColor == secondary && glowColor == glow) return
        primaryColor = primary
        secondaryColor = secondary
        glowColor = glow
        cachedKey = 0
        invalidate()
    }

    fun updateVisualState(
        newState: AssistantState,
        wakeWord: Boolean,
        opacity: Float
    ) {
        val changed = state != newState || wakeWordActive != wakeWord || opacityFactor != opacity.coerceIn(0.35f, 1f)
        if (newState == AssistantState.ACTIVATING && state != AssistantState.ACTIVATING) {
            activatingStartMs = SystemClock.uptimeMillis()
        }
        state = newState
        wakeWordActive = wakeWord
        opacityFactor = opacity.coerceIn(0.35f, 1f)
        if (changed) {
            cachedKey = 0
            invalidate()
        }
    }

    fun updateAudioLevel(level: Float) {
        audioLevel = level.coerceIn(0f, 1f)
    }

    private fun ensureShaders(cx: Float, cy: Float, baseR: Float, activeRingColor: Int) {
        val key = (width * 31 + height) xor activeRingColor xor state.ordinal
        if (cachedKey == key && housingShader != null && haloShader != null && coreShader != null) return
        cachedKey = key

        haloShader = RadialGradient(
            cx, cy, baseR * 0.96f,
            intArrayOf(
                adjustAlpha(activeRingColor, 0.52f),
                adjustAlpha(secondaryColor, 0.22f),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.25f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )
        housingShader = RadialGradient(
            cx, cy, baseR * 0.72f,
            intArrayOf(Color.parseColor("#0E2342"), Color.parseColor("#040A16")),
            null,
            Shader.TileMode.CLAMP
        )
        coreShader = RadialGradient(
            cx, cy, baseR * 0.44f,
            intArrayOf(
                Color.WHITE,
                glowColor,
                adjustAlpha(activeRingColor, 0.75f),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.0f, 0.30f, 0.62f, 1.0f),
            Shader.TileMode.CLAMP
        )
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

        smoothedLevel += (audioLevel - smoothedLevel) * 0.22f

        val breathePeriod = when (state) {
            AssistantState.IDLE -> 900.0
            AssistantState.PROCESSING -> 420.0
            else -> 320.0
        }
        val breathe = (sin(now / breathePeriod) * 0.5 + 0.5).toFloat()

        val activeRingColor = when (state) {
            AssistantState.ERROR -> errorColor
            AssistantState.ACTIVATING, AssistantState.SPEAKING -> glowColor
            else -> primaryColor
        }
        ensureShaders(cx, cy, baseR, activeRingColor)

        val activeScale = if (activatingStartMs > 0L && now - activatingStartMs < 480L) {
            val t = (now - activatingStartMs) / 480f
            1f + sin(t * Math.PI).toFloat() * 0.16f
        } else {
            activatingStartMs = -1L
            1f
        }

        val r = baseR * 0.92f
        val alphaInt = (255f * opacityFactor).toInt().coerceIn(0, 255)

        canvas.save()
        canvas.scale(activeScale, activeScale, cx, cy)

        // 1. Atmospheric glow halo
        haloPaint.shader = haloShader
        haloPaint.alpha = (alphaInt * (0.65f + breathe * 0.25f + smoothedLevel * 0.35f)).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, r, haloPaint)

        // 2. Dark metallic Arc Reactor housing
        housingPaint.shader = housingShader
        housingPaint.alpha = alphaInt
        canvas.drawCircle(cx, cy, r * 0.74f, housingPaint)

        // 3. Outer subtle border rim
        ringPaint.color = adjustAlpha(activeRingColor, 0.40f * opacityFactor)
        ringPaint.strokeWidth = r * 0.036f
        canvas.drawCircle(cx, cy, r * 0.74f, ringPaint)

        // 4. Outer rotating segmented reactor arcs
        val spinSpeed = when (state) {
            AssistantState.PROCESSING -> 240f
            AssistantState.ACTIVATING -> 260f
            AssistantState.SPEAKING -> 130f
            AssistantState.LISTENING -> 110f + smoothedLevel * 50f
            AssistantState.ERROR -> 140f
            AssistantState.IDLE -> 34f
        }
        val spin = (now * spinSpeed / 1000f) % 360f
        canvas.save()
        canvas.rotate(spin, cx, cy)
        val arcR = r * 0.61f
        rect.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
        val segCount = if (state == AssistantState.PROCESSING) 3 else 4
        val segStep = 360f / segCount
        val segSweep = if (state == AssistantState.PROCESSING) 74f else 52f

        // Soft outer glow pass (hardware-accelerated, no BlurMaskFilter)
        glowArcPaint.color = adjustAlpha(activeRingColor, 0.36f * opacityFactor)
        glowArcPaint.strokeWidth = r * 0.145f
        for (i in 0 until segCount) {
            canvas.drawArc(rect, i * segStep, segSweep, false, glowArcPaint)
        }
        // Crisp inner arc pass
        ringPaint.color = adjustAlpha(activeRingColor, 0.96f * opacityFactor)
        ringPaint.strokeWidth = r * 0.072f
        for (i in 0 until segCount) {
            canvas.drawArc(rect, i * segStep + 2f, segSweep - 4f, false, ringPaint)
        }
        canvas.restore()

        // 5. Distinct THINKING (PROCESSING) counter-rotating inner ring + orbiting spark dots
        if (state == AssistantState.PROCESSING) {
            val counterSpin = -((now * 310f / 1000f) % 360f)
            val innerArcR = r * 0.44f
            innerRect.set(cx - innerArcR, cy - innerArcR, cx + innerArcR, cy + innerArcR)
            canvas.save()
            canvas.rotate(counterSpin, cx, cy)
            ringPaint.color = adjustAlpha(glowColor, 0.92f * opacityFactor)
            ringPaint.strokeWidth = r * 0.048f
            for (i in 0 until 2) {
                canvas.drawArc(innerRect, i * 180f, 88f, false, ringPaint)
            }
            canvas.restore()

            // 3 orbiting thinking dots
            for (i in 0 until 3) {
                val theta = ((now / 360.0) + i * (2.0 * PI / 3.0))
                val dx = cx + (cos(theta) * (r * 0.50f)).toFloat()
                val dy = cy + (sin(theta) * (r * 0.50f)).toFloat()
                orbitDotPaint.color = adjustAlpha(Color.WHITE, (0.65f + 0.35f * sin(now / 140.0 + i).toFloat()) * opacityFactor)
                canvas.drawCircle(dx, dy, r * 0.045f, orbitDotPaint)
            }
        }

        // 6. Glowing Arc core (pulse scales with voice / thinking)
        val coreScale = 0.72f + breathe * 0.14f + smoothedLevel * 0.24f
        canvas.save()
        canvas.scale(coreScale, coreScale, cx, cy)
        corePaint.shader = coreShader
        corePaint.alpha = alphaInt
        canvas.drawCircle(cx, cy, baseR * 0.44f, corePaint)
        canvas.restore()

        // Inner bright aperture ring
        ringPaint.color = adjustAlpha(Color.WHITE, 0.88f * opacityFactor)
        ringPaint.strokeWidth = r * 0.036f
        canvas.drawCircle(cx, cy, r * (0.19f + smoothedLevel * 0.03f), ringPaint)

        canvas.restore()

        // 7. Live microphone indicator dot (top-right edge)
        if (wakeWordActive || state == AssistantState.LISTENING || state == AssistantState.PROCESSING) {
            val dx = cx + r * 0.54f
            val dy = cy - r * 0.50f
            canvas.drawCircle(dx, dy, r * 0.16f, dotBorderPaint)
            dotPaint.color = when (state) {
                AssistantState.LISTENING -> glowColor
                AssistantState.PROCESSING -> Color.parseColor("#FFD740")
                else -> micDotColor
            }
            canvas.drawCircle(dx, dy, r * 0.105f, dotPaint)
        }

        // Battery-friendly pacing: ~16 FPS calm breathing in IDLE, smooth 60 FPS when active
        if (state == AssistantState.IDLE) {
            postInvalidateDelayed(60L)
        } else {
            postInvalidateOnAnimation()
        }
    }

    private fun adjustAlpha(color: Int, factor: Float): Int {
        val a = (Color.alpha(color) * factor.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }
}
