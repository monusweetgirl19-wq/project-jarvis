package com.jarvis.animations

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import com.jarvis.core.AccentPalette
import com.jarvis.core.AssistantState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Multi-layered holographic Iron Man / Gemini Live inspired central AI orb.
 * Adapts speed, geometry, waveform bars, and color palette to each AssistantState.
 */
@Composable
fun ArcReactorOrb(
    state: AssistantState,
    audioLevel: Float,
    palette: AccentPalette,
    intensity: Float = 0.85f,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "arc_orb")
    val slowSpin by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (state == AssistantState.PROCESSING) 2600 else 12000, easing = LinearEasing)
        ),
        label = "slow_spin"
    )
    val counterSpin by infinite.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (state == AssistantState.PROCESSING) 1800 else 8000, easing = LinearEasing)
        ),
        label = "counter_spin"
    )
    val breathe by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (state) {
                    AssistantState.ACTIVATING -> 650
                    AssistantState.LISTENING -> 900
                    AssistantState.SPEAKING -> 700
                    AssistantState.PROCESSING -> 1100
                    AssistantState.ERROR -> 850
                    AssistantState.IDLE -> 2600
                },
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathe"
    )

    val amp = audioLevel.coerceIn(0f, 1f) * intensity.coerceIn(0.3f, 1.2f)
    val mainColor = when (state) {
        AssistantState.ERROR -> palette.error
        AssistantState.ACTIVATING -> palette.glow
        else -> palette.primary
    }
    val subColor = when (state) {
        AssistantState.ERROR -> palette.warning
        else -> palette.secondary
    }

    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = size.minDimension / 2f

        // 1. Deep atmospheric halo bloom
        val haloScale = 0.88f + breathe * 0.08f + amp * 0.14f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    mainColor.copy(alpha = (0.34f + amp * 0.22f) * intensity.coerceAtMost(1f)),
                    subColor.copy(alpha = 0.14f),
                    Color.Transparent
                ),
                center = center,
                radius = radius * haloScale * 1.15f
            ),
            radius = radius * haloScale * 1.15f,
            center = center
        )

        // 2. Outer segmented holographic ring
        rotate(degrees = slowSpin, pivot = center) {
            val outerR = radius * 0.82f
            val arcSize = Size(outerR * 2f, outerR * 2f)
            val topLeft = Offset(center.x - outerR, center.y - outerR)
            val segments = if (state == AssistantState.PROCESSING) 6 else 4
            val sweep = 360f / segments * 0.62f
            repeat(segments) { idx ->
                drawArc(
                    color = mainColor.copy(alpha = if (state == AssistantState.PROCESSING) 0.9f else 0.55f),
                    startAngle = idx * (360f / segments),
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = radius * 0.028f, cap = StrokeCap.Round)
                )
            }
        }

        // 3. Precision tick marks around perimeter
        rotate(degrees = counterSpin * 0.5f, pivot = center) {
            val tickCount = 36
            val tickInner = radius * 0.72f
            val tickOuter = radius * 0.76f
            for (i in 0 until tickCount) {
                val angle = (i * (360f / tickCount)) * (PI / 180.0)
                val isMajor = i % 3 == 0
                val extra = if (isMajor) radius * 0.025f else 0f
                val start = Offset(
                    center.x + (tickInner * cos(angle)).toFloat(),
                    center.y + (tickInner * sin(angle)).toFloat()
                )
                val end = Offset(
                    center.x + ((tickOuter + extra) * cos(angle)).toFloat(),
                    center.y + ((tickOuter + extra) * sin(angle)).toFloat()
                )
                drawLine(
                    color = (if (isMajor) palette.glow else mainColor).copy(alpha = if (isMajor) 0.75f else 0.28f),
                    start = start,
                    end = end,
                    strokeWidth = if (isMajor) 2.5f else 1.2f,
                    cap = StrokeCap.Round
                )
            }
        }

        // 4. Radial audio-reactive waveform bars (SPEAKING & LISTENING)
        if (state == AssistantState.SPEAKING || state == AssistantState.LISTENING || state == AssistantState.ACTIVATING) {
            val barCount = 48
            val baseR = radius * 0.54f
            for (i in 0 until barCount) {
                val rad = (i * (360f / barCount) + slowSpin * 0.4f) * (PI / 180.0)
                val harmonic = (sin(i * 0.75 + slowSpin * 0.09) * 0.5 + 0.5).toFloat()
                val dynamicLen = radius * (0.04f + harmonic * (0.08f + amp * 0.22f))
                val start = Offset(
                    center.x + (baseR * cos(rad)).toFloat(),
                    center.y + (baseR * sin(rad)).toFloat()
                )
                val end = Offset(
                    center.x + ((baseR + dynamicLen) * cos(rad)).toFloat(),
                    center.y + ((baseR + dynamicLen) * sin(rad)).toFloat()
                )
                drawLine(
                    color = mainColor.copy(alpha = 0.45f + harmonic * 0.45f),
                    start = start,
                    end = end,
                    strokeWidth = radius * 0.018f,
                    cap = StrokeCap.Round
                )
            }
        }

        // 5. Counter-rotating inner concentric rings
        rotate(degrees = counterSpin, pivot = center) {
            val r2 = radius * 0.50f
            drawCircle(
                color = subColor.copy(alpha = 0.35f),
                radius = r2,
                center = center,
                style = Stroke(width = radius * 0.016f)
            )
            val arcSize = Size(r2 * 2f, r2 * 2f)
            val topLeft = Offset(center.x - r2, center.y - r2)
            repeat(3) { idx ->
                drawArc(
                    color = palette.glow.copy(alpha = 0.85f),
                    startAngle = idx * 120f,
                    sweepAngle = if (state == AssistantState.PROCESSING) 72f else 48f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = radius * 0.032f, cap = StrokeCap.Round)
                )
            }
        }

        // 6. Central pulsing Arc Reactor core
        val coreR = radius * (0.28f + breathe * 0.04f + amp * 0.09f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.96f),
                    palette.glow.copy(alpha = 0.92f),
                    mainColor.copy(alpha = 0.82f),
                    subColor.copy(alpha = 0.25f),
                    Color.Transparent
                ),
                center = center,
                radius = coreR * 1.38f
            ),
            radius = coreR * 1.38f,
            center = center
        )

        // Bright triangular reactor aperture hint
        drawCircle(
            color = Color.White.copy(alpha = 0.92f),
            radius = coreR * 0.42f,
            center = center,
            style = Stroke(width = radius * 0.018f)
        )
        drawCircle(
            color = palette.glow.copy(alpha = 0.65f + breathe * 0.3f),
            radius = coreR * 0.19f,
            center = center
        )
    }
}
