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

/**
 * Miniature Arc Reactor floating bubble visual (not a generic chat circle).
 */
@Composable
fun FloatingBubbleVisual(
    state: AssistantState,
    audioLevel: Float,
    wakeWordActive: Boolean,
    palette: AccentPalette,
    opacity: Float = 0.95f,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "bubble_anim")
    val spin by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (state == AssistantState.PROCESSING) 1800 else 6800, easing = LinearEasing)
        ),
        label = "bubble_spin"
    )
    val breathe by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (state == AssistantState.IDLE) 2400 else 800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "bubble_breathe"
    )

    val ringColor = when (state) {
        AssistantState.ERROR -> palette.error
        AssistantState.ACTIVATING -> palette.glow
        AssistantState.SPEAKING -> palette.glow
        else -> palette.primary
    }

    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension / 2f
        val alpha = opacity.coerceIn(0.3f, 1f)
        val amp = audioLevel.coerceIn(0f, 1f)

        // Ambient glow halo
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    ringColor.copy(alpha = (0.45f + amp * 0.25f) * alpha),
                    palette.secondary.copy(alpha = 0.18f * alpha),
                    Color.Transparent
                ),
                center = center,
                radius = r * (0.98f + breathe * 0.06f)
            ),
            radius = r,
            center = center
        )

        // Dark titanium housing shell
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color(0xFF0B1C36).copy(alpha = alpha),
                    Color(0xFF030812).copy(alpha = alpha)
                ),
                center = center,
                radius = r * 0.78f
            ),
            radius = r * 0.78f,
            center = center
        )

        // Rotating reactor ring segments
        rotate(degrees = spin, pivot = center) {
            val ringR = r * 0.68f
            val topLeft = Offset(center.x - ringR, center.y - ringR)
            val arcSize = Size(ringR * 2f, ringR * 2f)
            repeat(4) { i ->
                drawArc(
                    color = ringColor.copy(alpha = 0.88f * alpha),
                    startAngle = i * 90f,
                    sweepAngle = 54f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = r * 0.09f, cap = StrokeCap.Round)
                )
            }
        }

        // Inner glowing energy core
        val coreR = r * (0.34f + breathe * 0.05f + amp * 0.10f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.96f * alpha),
                    palette.glow.copy(alpha = 0.88f * alpha),
                    ringColor.copy(alpha = 0.72f * alpha),
                    Color.Transparent
                ),
                center = center,
                radius = coreR * 1.35f
            ),
            radius = coreR * 1.35f,
            center = center
        )

        drawCircle(
            color = Color.White.copy(alpha = 0.85f * alpha),
            radius = r * 0.24f,
            center = center,
            style = Stroke(width = r * 0.045f)
        )

        // Subtle live microphone indicator dot (top-right edge of housing)
        if (wakeWordActive || state == AssistantState.LISTENING) {
            val dotCenter = Offset(center.x + r * 0.56f, center.y - r * 0.52f)
            drawCircle(
                color = Color(0xFF030812),
                radius = r * 0.16f,
                center = dotCenter
            )
            drawCircle(
                color = if (state == AssistantState.LISTENING) palette.glow else palette.success,
                radius = r * 0.10f,
                center = dotCenter
            )
        }
    }
}
