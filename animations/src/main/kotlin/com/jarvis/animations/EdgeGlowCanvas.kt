package com.jarvis.animations

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.os.SystemClock
import android.view.View
import com.jarvis.core.AssistantState
import kotlin.math.cos
import kotlin.math.sin

/**
 * High-performance, touch-transparent, Gemini-style full-screen glowing edge border
 * rendered directly with Android Canvas + SweepGradient.
 *
 * Automatically stops invalidating when IDLE so background GPU/battery usage is zero.
 */
class EdgeGlowView(context: Context) : View(context) {

    private var currentState: AssistantState = AssistantState.IDLE
    private var audioLevel: Float = 0f
    private var smoothedLevel: Float = 0f
    private var intensity: Float = 0.85f
    private var enabledFlag: Boolean = true
    private var primaryColor: Int = Color.parseColor("#00E5FF")
    private var secondaryColor: Int = Color.parseColor("#0091EA")
    private var glowColor: Int = Color.parseColor("#64FFDA")
    private var errorColor: Int = Color.parseColor("#FF5252")
    private var warnColor: Int = Color.parseColor("#FFAB40")

    private var wakeBurstStartMs: Long = -1L
    private var transitionAlpha: Float = 0f
    private var lastFrameMs: Long = 0L

    private val rect = RectF()
    private val shaderMatrix = Matrix()
    private var gradient: SweepGradient? = null
    private var lastGradientKey: Int = 0
    private var outerBlurFilter: BlurMaskFilter? = null
    private var lastOuterBlurKey: Int = -1
    private var midBlurFilter: BlurMaskFilter? = null
    private var lastMidBlurKey: Int = -1
    private var shockBlurFilter: BlurMaskFilter? = null
    private var lastShockBlurKey: Int = -1

    private val outerBloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val midGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val coreLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val shockwavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null) // Required for crisp BlurMaskFilter glow across API 26-35
        isClickable = false
        isFocusable = false
    }

    fun updatePalette(primary: Int, secondary: Int, glow: Int) {
        if (primaryColor == primary && secondaryColor == secondary && glowColor == glow) return
        primaryColor = primary
        secondaryColor = secondary
        glowColor = glow
        lastGradientKey = 0
        if (currentState != AssistantState.IDLE) invalidate()
    }

    fun updateState(state: AssistantState, animEnabled: Boolean, animIntensity: Float) {
        enabledFlag = animEnabled
        intensity = animIntensity.coerceIn(0.25f, 1.2f)
        val changed = currentState != state
        currentState = state
        if (state == AssistantState.ACTIVATING) {
            wakeBurstStartMs = SystemClock.uptimeMillis()
        }
        if (changed) {
            lastFrameMs = SystemClock.uptimeMillis()
            invalidate()
        }
    }

    fun updateAudioLevel(level: Float) {
        audioLevel = level.coerceIn(0f, 1f)
    }

    fun triggerWakeBurst() {
        wakeBurstStartMs = SystemClock.uptimeMillis()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrameMs).coerceIn(8L, 50L)) / 1000f
        lastFrameMs = now

        val targetAlpha = if (!enabledFlag || currentState == AssistantState.IDLE) 0f else 1f
        transitionAlpha += (targetAlpha - transitionAlpha) * (dt * 7f).coerceAtMost(1f)
        smoothedLevel += (audioLevel - smoothedLevel) * (dt * 12f).coerceAtMost(1f)

        val burstElapsed = if (wakeBurstStartMs > 0) now - wakeBurstStartMs else Long.MAX_VALUE
        val burstActive = burstElapsed < WAKE_BURST_MS

        if (transitionAlpha < 0.01f && !burstActive) {
            transitionAlpha = 0f
            wakeBurstStartMs = -1L
            return // Zero idle redraws!
        }

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Build/refresh perimeter SweepGradient when dimensions or state color change
        val isError = currentState == AssistantState.ERROR
        val key = (width * 31 + height) xor (if (isError) 0x55AA else 0) xor primaryColor
        if (gradient == null || lastGradientKey != key) {
            val c1 = if (isError) errorColor else primaryColor
            val c2 = if (isError) warnColor else secondaryColor
            val c3 = if (isError) errorColor else glowColor
            gradient = SweepGradient(
                w / 2f,
                h / 2f,
                intArrayOf(c1, c3, c2, c1, Color.TRANSPARENT, c3, c1),
                floatArrayOf(0f, 0.16f, 0.34f, 0.52f, 0.68f, 0.84f, 1f)
            )
            lastGradientKey = key
        }

        val speedDegPerSec = when (currentState) {
            AssistantState.PROCESSING -> 170f
            AssistantState.ACTIVATING -> 210f
            AssistantState.SPEAKING -> 115f
            AssistantState.LISTENING -> 85f + smoothedLevel * 90f
            AssistantState.ERROR -> 120f
            AssistantState.IDLE -> 30f
        }
        val angle = (now * speedDegPerSec / 1000f) % 360f
        shaderMatrix.setRotate(angle, w / 2f, h / 2f)
        gradient?.setLocalMatrix(shaderMatrix)

        val density = resources.displayMetrics.density
        val pulse = (sin(now / 260.0) * 0.5 + 0.5).toFloat()
        val energy = (0.35f + pulse * 0.30f + smoothedLevel * 0.65f) * intensity
        val alphaFactor = transitionAlpha.coerceIn(0f, 1f)

        val cornerRadius = 32f * density
        val inset = 2f * density
        rect.set(inset, inset, w - inset, h - inset)

        // Outer wide soft bloom (cached BlurMaskFilter avoids per-frame native allocations)
        val outerBlurPx = (14f + energy * 10f) * density
        val outerBlurKey = (outerBlurPx * 2f).toInt()
        if (outerBlurKey != lastOuterBlurKey || outerBlurFilter == null) {
            outerBlurFilter = BlurMaskFilter(outerBlurPx.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            lastOuterBlurKey = outerBlurKey
        }
        outerBloomPaint.shader = gradient
        outerBloomPaint.strokeWidth = (18f + energy * 16f) * density
        outerBloomPaint.alpha = (95f * alphaFactor * energy.coerceAtMost(1.2f)).toInt().coerceIn(0, 255)
        outerBloomPaint.maskFilter = outerBlurFilter
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, outerBloomPaint)

        // Mid vibrant ribbon
        val midBlurPx = (6f + energy * 4f) * density
        val midBlurKey = (midBlurPx * 2f).toInt()
        if (midBlurKey != lastMidBlurKey || midBlurFilter == null) {
            midBlurFilter = BlurMaskFilter(midBlurPx.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            lastMidBlurKey = midBlurKey
        }
        midGlowPaint.shader = gradient
        midGlowPaint.strokeWidth = (7f + energy * 6f) * density
        midGlowPaint.alpha = (180f * alphaFactor).toInt().coerceIn(0, 255)
        midGlowPaint.maskFilter = midBlurFilter
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, midGlowPaint)

        // Crisp luminous inner edge
        coreLinePaint.shader = gradient
        coreLinePaint.strokeWidth = (2.4f + smoothedLevel * 2.2f) * density
        coreLinePaint.alpha = (235f * alphaFactor).toInt().coerceIn(0, 255)
        coreLinePaint.maskFilter = null
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, coreLinePaint)

        // Traveling energy sparkles along edges
        drawEdgeParticles(canvas, w, h, now, density, alphaFactor, isError)

        // Expanding wake-up shockwave + outward particle burst
        if (burstActive) {
            val progress = (burstElapsed.toFloat() / WAKE_BURST_MS.toFloat()).coerceIn(0f, 1f)
            drawWakeBurst(canvas, w, h, progress, density)
        }

        postInvalidateOnAnimation()
    }

    private fun drawEdgeParticles(
        canvas: Canvas,
        w: Float,
        h: Float,
        now: Long,
        density: Float,
        alphaFactor: Float,
        isError: Boolean
    ) {
        val perimeter = 2f * (w + h)
        val count = 12
        val baseColor = if (isError) warnColor else glowColor
        for (i in 0 until count) {
            val speed = 0.08f + (i % 3) * 0.03f
            val pos = (((now / 1000f) * speed + i.toFloat() / count) % 1f) * perimeter
            val (px, py) = perimeterPoint(pos, w, h)
            val drift = (sin(now / 220.0 + i * 1.7) * 5f * density).toFloat()
            val radius = (1.6f + (i % 3) * 0.9f + smoothedLevel * 2f) * density
            particlePaint.color = baseColor
            particlePaint.alpha = ((120 + (sin(now / 180.0 + i) * 90).toInt()) * alphaFactor).toInt().coerceIn(0, 255)
            canvas.drawCircle(
                (px + drift * 0.3f).coerceIn(0f, w),
                (py + drift * 0.3f).coerceIn(0f, h),
                radius,
                particlePaint
            )
        }
    }

    private fun perimeterPoint(distance: Float, w: Float, h: Float): Pair<Float, Float> {
        return when {
            distance < w -> distance to 4f
            distance < w + h -> (w - 4f) to (distance - w)
            distance < 2f * w + h -> (w - (distance - w - h)) to (h - 4f)
            else -> 4f to (h - (distance - 2f * w - h))
        }
    }

    private fun drawWakeBurst(canvas: Canvas, w: Float, h: Float, progress: Float, density: Float) {
        val cx = w / 2f
        val cy = h / 2f
        val maxR = kotlin.math.hypot(cx.toDouble(), cy.toDouble()).toFloat()
        val easeOut = 1f - (1f - progress) * (1f - progress)
        val waveR = maxR * easeOut
        val waveAlpha = ((1f - progress) * 200f).toInt().coerceIn(0, 255)

        val shockBlurPx = 8f * density
        val shockBlurKey = (shockBlurPx * 2f).toInt()
        if (shockBlurKey != lastShockBlurKey || shockBlurFilter == null) {
            shockBlurFilter = BlurMaskFilter(shockBlurPx.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            lastShockBlurKey = shockBlurKey
        }
        shockwavePaint.color = glowColor
        shockwavePaint.strokeWidth = (12f * (1f - progress) + 2f) * density
        shockwavePaint.alpha = waveAlpha
        shockwavePaint.maskFilter = shockBlurFilter
        canvas.drawCircle(cx, cy, waveR, shockwavePaint)

        // Outward glowing particles
        val particleCount = 24
        for (i in 0 until particleCount) {
            val ang = (i * 360.0 / particleCount) * Math.PI / 180.0
            val dist = waveR * (0.65f + (i % 4) * 0.10f)
            val px = cx + (cos(ang) * dist).toFloat()
            val py = cy + (sin(ang) * dist).toFloat()
            particlePaint.color = if (i % 2 == 0) glowColor else primaryColor
            particlePaint.alpha = ((1f - progress) * 230f).toInt().coerceIn(0, 255)
            canvas.drawCircle(px, py, (3.2f * (1f - progress * 0.6f)) * density, particlePaint)
        }
    }

    companion object {
        private const val WAKE_BURST_MS = 780L
    }
}
