package com.jarvis.animations

import android.content.Context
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
 * Ultra-lightweight, GPU hardware-accelerated, touch-transparent Gemini-style edge glow.
 *
 * Uses layered translucent RoundRect strokes + a single cached SweepGradient instead of
 * software-rendered BlurMaskFilter bitmaps — eliminating full-screen CPU lag, memory spikes,
 * and OOM crashes on Android phones and tablets.
 *
 * Automatically hides itself (`View.GONE`) and stops redrawing when IDLE for zero overhead.
 */
class EdgeGlowView(context: Context) : View(context) {

    private var currentState: AssistantState = AssistantState.IDLE
    @Volatile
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

    // Layered hardware-accelerated stroke paints (no software BlurMaskFilter!)
    private val wideHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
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
        // Hardware-accelerated (never force LAYER_TYPE_SOFTWARE on a full-screen overlay!)
        isClickable = false
        isFocusable = false
        visibility = GONE
    }

    fun updatePalette(primary: Int, secondary: Int, glow: Int) {
        if (primaryColor == primary && secondaryColor == secondary && glowColor == glow) return
        primaryColor = primary
        secondaryColor = secondary
        glowColor = glow
        lastGradientKey = 0
        if (visibility == VISIBLE) invalidate()
    }

    fun updateState(state: AssistantState, animEnabled: Boolean, animIntensity: Float) {
        enabledFlag = animEnabled
        intensity = animIntensity.coerceIn(0.25f, 1.2f)
        val changed = currentState != state
        currentState = state
        if (state == AssistantState.ACTIVATING) {
            wakeBurstStartMs = SystemClock.uptimeMillis()
        }
        val shouldShow = animEnabled && (state != AssistantState.IDLE || isBurstActive())
        if (shouldShow && visibility != VISIBLE) {
            visibility = VISIBLE
            lastFrameMs = SystemClock.uptimeMillis()
            invalidate()
        } else if (changed && visibility == VISIBLE) {
            lastFrameMs = SystemClock.uptimeMillis()
            invalidate()
        }
    }

    fun updateAudioLevel(level: Float) {
        audioLevel = level.coerceIn(0f, 1f)
    }

    fun triggerWakeBurst() {
        if (!enabledFlag) return
        wakeBurstStartMs = SystemClock.uptimeMillis()
        if (visibility != VISIBLE) {
            visibility = VISIBLE
        }
        lastFrameMs = SystemClock.uptimeMillis()
        invalidate()
    }

    private fun isBurstActive(now: Long = SystemClock.uptimeMillis()): Boolean =
        wakeBurstStartMs > 0L && (now - wakeBurstStartMs) < WAKE_BURST_MS

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrameMs).coerceIn(8L, 50L)) / 1000f
        lastFrameMs = now

        val targetAlpha = when {
            !enabledFlag || currentState == AssistantState.IDLE -> 0f
            currentState == AssistantState.PROCESSING -> 0.58f // Calmer edge shimmer while orb runs thinking animation
            else -> 1f
        }
        transitionAlpha += (targetAlpha - transitionAlpha) * (dt * 7.5f).coerceAtMost(1f)
        smoothedLevel += (audioLevel - smoothedLevel) * (dt * 10f).coerceAtMost(1f)

        val burstActive = isBurstActive(now)
        if (transitionAlpha < 0.015f && !burstActive) {
            transitionAlpha = 0f
            wakeBurstStartMs = -1L
            visibility = GONE // Stop WindowManager composition completely when idle
            return
        }

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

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
            AssistantState.PROCESSING -> 145f
            AssistantState.ACTIVATING -> 185f
            AssistantState.SPEAKING -> 105f
            AssistantState.LISTENING -> 78f + smoothedLevel * 65f
            AssistantState.ERROR -> 110f
            AssistantState.IDLE -> 30f
        }
        val angle = (now * speedDegPerSec / 1000f) % 360f
        shaderMatrix.setRotate(angle, w / 2f, h / 2f)
        gradient?.setLocalMatrix(shaderMatrix)

        val density = resources.displayMetrics.density
        val pulse = (sin(now / 320.0) * 0.5 + 0.5).toFloat()
        val energy = (0.35f + pulse * 0.28f + smoothedLevel * 0.55f) * intensity
        val alphaFactor = transitionAlpha.coerceIn(0f, 1f)

        val cornerRadius = 30f * density
        val inset = 1.5f * density
        rect.set(inset, inset, w - inset, h - inset)

        // 4 GPU-accelerated layered translucent strokes replicate soft neon bloom cleanly at 60 FPS
        wideHaloPaint.shader = gradient
        wideHaloPaint.strokeWidth = (28f + energy * 18f) * density
        wideHaloPaint.alpha = (28f * alphaFactor * energy.coerceAtMost(1.2f)).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, wideHaloPaint)

        outerBloomPaint.shader = gradient
        outerBloomPaint.strokeWidth = (15f + energy * 10f) * density
        outerBloomPaint.alpha = (62f * alphaFactor * energy.coerceAtMost(1.2f)).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, outerBloomPaint)

        midGlowPaint.shader = gradient
        midGlowPaint.strokeWidth = (6.5f + energy * 4.5f) * density
        midGlowPaint.alpha = (145f * alphaFactor).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, midGlowPaint)

        coreLinePaint.shader = gradient
        coreLinePaint.strokeWidth = (2.4f + smoothedLevel * 1.8f) * density
        coreLinePaint.alpha = (235f * alphaFactor).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, coreLinePaint)

        // Subtle traveling edge sparkles (8 lightweight circles)
        if (alphaFactor > 0.2f) {
            drawEdgeParticles(canvas, w, h, now, density, alphaFactor, isError)
        }

        // Crisp expanding wake-up ring + outward sparkles
        if (burstActive) {
            val burstElapsed = now - wakeBurstStartMs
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
        val count = 8
        val baseColor = if (isError) warnColor else glowColor
        for (i in 0 until count) {
            val speed = 0.08f + (i % 3) * 0.025f
            val pos = (((now / 1000f) * speed + i.toFloat() / count) % 1f) * perimeter
            val (px, py) = perimeterPoint(pos, w, h)
            val radius = (1.8f + (i % 2) * 1.0f + smoothedLevel * 1.4f) * density
            particlePaint.color = baseColor
            particlePaint.alpha = ((110 + (sin(now / 220.0 + i) * 70).toInt()) * alphaFactor).toInt().coerceIn(0, 255)
            canvas.drawCircle(px.coerceIn(0f, w), py.coerceIn(0f, h), radius, particlePaint)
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
        val maxR = kotlin.math.hypot(cx.toDouble(), cy.toDouble()).toFloat() * 0.85f
        val easeOut = 1f - (1f - progress) * (1f - progress)
        val waveR = maxR * easeOut
        val waveAlpha = ((1f - progress) * 150f).toInt().coerceIn(0, 255)

        shockwavePaint.color = glowColor
        shockwavePaint.strokeWidth = (8f * (1f - progress) + 2f) * density
        shockwavePaint.alpha = waveAlpha
        canvas.drawCircle(cx, cy, waveR, shockwavePaint)

        val particleCount = 14
        for (i in 0 until particleCount) {
            val ang = (i * 360.0 / particleCount) * Math.PI / 180.0
            val dist = waveR * (0.68f + (i % 3) * 0.12f)
            val px = cx + (cos(ang) * dist).toFloat()
            val py = cy + (sin(ang) * dist).toFloat()
            particlePaint.color = if (i % 2 == 0) glowColor else primaryColor
            particlePaint.alpha = ((1f - progress) * 200f).toInt().coerceIn(0, 255)
            canvas.drawCircle(px, py, (2.8f * (1f - progress * 0.55f)) * density, particlePaint)
        }
    }

    companion object {
        private const val WAKE_BURST_MS = 560L
    }
}
