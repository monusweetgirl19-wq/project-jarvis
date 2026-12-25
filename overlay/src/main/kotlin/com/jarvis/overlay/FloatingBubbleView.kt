package com.jarvis.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import com.jarvis.core.AssistantState

/**
 * Minimal, zero-animation floating C.Y.R.U.S. orb for maximum stability and battery life.
 * Redraws ONLY when state, palette, or opacity actually changes (no animation loop).
 */
class FloatingBubbleView(context: Context) : View(context) {

    private var state: AssistantState = AssistantState.IDLE
    private var wakeWordActive: Boolean = false
    private var opacityFactor: Float = 0.94f
    private var primaryColor: Int = Color.parseColor("#00E5FF")
    private var errorColor: Int = Color.parseColor("#FF5252")
    private var listeningColor: Int = Color.parseColor("#00E676")
    private var thinkingColor: Int = Color.parseColor("#FFD740")
    private var bgColor: Int = Color.parseColor("#081426")

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val dotBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#040914")
        style = Paint.Style.FILL
    }

    fun updatePalette(primary: Int, @Suppress("UNUSED_PARAMETER") secondary: Int, @Suppress("UNUSED_PARAMETER") glow: Int) {
        if (primaryColor == primary) return
        primaryColor = primary
        invalidate()
    }

    fun updateVisualState(
        newState: AssistantState,
        wakeWord: Boolean,
        opacity: Float
    ) {
        val clampedOpacity = opacity.coerceIn(0.35f, 1f)
        if (state == newState && wakeWordActive == wakeWord && opacityFactor == clampedOpacity) return
        state = newState
        wakeWordActive = wakeWord
        opacityFactor = clampedOpacity
        invalidate()
    }

    fun updateAudioLevel(@Suppress("UNUSED_PARAMETER") level: Float) {
        // Static minimal mode: intentionally no per-frame audio redraws.
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w / 2f
        val cy = h / 2f
        val r = minOf(w, h) * 0.44f
        val alpha = (255f * opacityFactor).toInt().coerceIn(0, 255)

        val ringColor = when (state) {
            AssistantState.LISTENING -> listeningColor
            AssistantState.PROCESSING, AssistantState.ACTIVATING -> thinkingColor
            AssistantState.SPEAKING -> primaryColor
            AssistantState.ERROR -> errorColor
            AssistantState.IDLE -> primaryColor
        }

        // Solid dark background disc
        bgPaint.color = bgColor
        bgPaint.alpha = alpha
        canvas.drawCircle(cx, cy, r, bgPaint)

        // Crisp color-coded state border (thick when active so state is unmistakable)
        ringPaint.color = ringColor
        ringPaint.alpha = alpha
        ringPaint.strokeWidth = r * (if (state == AssistantState.IDLE) 0.12f else 0.18f)
        canvas.drawCircle(cx, cy, r - ringPaint.strokeWidth / 2f, ringPaint)

        // Clean centered status glyph ("C", "●", "…", "!")
        textPaint.color = if (state == AssistantState.IDLE) Color.WHITE else ringColor
        textPaint.alpha = alpha
        textPaint.textSize = r * 0.78f
        val glyph = when (state) {
            AssistantState.IDLE -> "C"
            AssistantState.LISTENING -> "●"
            AssistantState.PROCESSING, AssistantState.ACTIVATING -> "…"
            AssistantState.SPEAKING -> "◈"
            AssistantState.ERROR -> "!"
        }
        val textY = cy - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(glyph, cx, textY, textPaint)

        // Tiny mic indicator dot when wake-word or listening
        if (wakeWordActive || state == AssistantState.LISTENING) {
            val dx = cx + r * 0.72f
            val dy = cy - r * 0.68f
            canvas.drawCircle(dx, dy, r * 0.22f, dotBorderPaint)
            dotPaint.color = listeningColor
            canvas.drawCircle(dx, dy, r * 0.14f, dotPaint)
        }
    }
}
