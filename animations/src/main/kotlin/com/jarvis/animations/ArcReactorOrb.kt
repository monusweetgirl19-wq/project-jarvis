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
 * Minimal, zero-animation status orb for maximum stability and responsiveness.
 * Flashy animations can be re-introduced once core features are verified on-device.
 */
@Composable
fun ArcReactorOrb(
    state: AssistantState,
    @Suppress("UNUSED_PARAMETER") audioLevel: Float,
    palette: AccentPalette,
    @Suppress("UNUSED_PARAMETER") intensity: Float = 0.85f,
    modifier: Modifier = Modifier
) {
    val ringColor = when (state) {
        AssistantState.LISTENING -> Color(0xFF00E676)
        AssistantState.PROCESSING, AssistantState.ACTIVATING -> Color(0xFFFFD740)
        AssistantState.SPEAKING -> palette.primary
        AssistantState.ERROR -> palette.error
        AssistantState.IDLE -> palette.primary.copy(alpha = 0.72f)
    }

    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = size.minDimension / 2f

        // Calm dark shell
        drawCircle(
            color = palette.surface,
            radius = radius * 0.84f,
            center = center
        )
        // Outer state border
        drawCircle(
            color = ringColor,
            radius = radius * 0.84f,
            center = center,
            style = Stroke(width = radius * 0.08f)
        )
        // Inner accent ring
        drawCircle(
            color = ringColor.copy(alpha = 0.45f),
            radius = radius * 0.56f,
            center = center,
            style = Stroke(width = radius * 0.03f)
        )
        // Solid center dot
        drawCircle(
            color = if (state == AssistantState.IDLE) palette.primary else ringColor,
            radius = radius * 0.24f,
            center = center
        )
    }
}
