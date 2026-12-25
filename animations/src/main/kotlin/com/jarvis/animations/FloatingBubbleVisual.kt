package com.jarvis.animations

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import com.jarvis.core.AccentPalette
import com.jarvis.core.AssistantState

/**
 * Minimal, zero-animation floating bubble preview for stability mode.
 */
@Composable
fun FloatingBubbleVisual(
    state: AssistantState,
    @Suppress("UNUSED_PARAMETER") audioLevel: Float,
    wakeWordActive: Boolean,
    palette: AccentPalette,
    opacity: Float = 0.95f,
    modifier: Modifier = Modifier
) {
    val ringColor = when (state) {
        AssistantState.ERROR -> palette.error
        AssistantState.LISTENING -> Color(0xFF00E676)
        AssistantState.PROCESSING, AssistantState.ACTIVATING -> Color(0xFFFFD740)
        else -> palette.primary
    }

    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension / 2f
        val alpha = opacity.coerceIn(0.3f, 1f)

        drawCircle(
            color = palette.surface.copy(alpha = alpha),
            radius = r * 0.86f,
            center = center
        )
        drawCircle(
            color = ringColor.copy(alpha = alpha),
            radius = r * 0.86f,
            center = center,
            style = Stroke(width = r * 0.10f)
        )
        drawCircle(
            color = ringColor.copy(alpha = 0.85f * alpha),
            radius = r * 0.28f,
            center = center
        )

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
