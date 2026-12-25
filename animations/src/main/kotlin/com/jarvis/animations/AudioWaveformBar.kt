package com.jarvis.animations

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.jarvis.core.AccentPalette
import com.jarvis.core.AssistantState
import kotlin.math.abs
import kotlin.math.sin

@Composable
fun AudioWaveformBar(
    state: AssistantState,
    audioLevel: Float,
    palette: AccentPalette,
    modifier: Modifier = Modifier,
    barCount: Int = 28
) {
    val infinite = rememberInfiniteTransition(label = "waveform")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2).toFloat(),
        animationSpec = infiniteRepeatable(animation = tween(1400, easing = LinearEasing)),
        label = "wave_phase"
    )

    val activeColor = when (state) {
        AssistantState.ERROR -> palette.error
        AssistantState.SPEAKING -> palette.glow
        AssistantState.LISTENING -> palette.primary
        AssistantState.PROCESSING -> palette.secondary
        else -> palette.primary.copy(alpha = 0.45f)
    }

    Canvas(modifier = modifier) {
        val spacing = size.width / barCount
        val barWidth = spacing * 0.56f
        val midY = size.height / 2f
        val amp = when (state) {
            AssistantState.LISTENING, AssistantState.SPEAKING -> 0.25f + audioLevel.coerceIn(0f, 1f) * 0.75f
            AssistantState.PROCESSING -> 0.42f
            AssistantState.ACTIVATING -> 0.65f
            AssistantState.ERROR -> 0.30f
            AssistantState.IDLE -> 0.12f
        }

        for (i in 0 until barCount) {
            val centerFactor = 1f - abs((i - (barCount - 1) / 2f) / (barCount / 2f))
            val wave = (sin(phase + i * 0.55f) * 0.5f + 0.5f)
            val barHeight = (size.height * (0.12f + wave * amp * (0.4f + centerFactor * 0.6f)))
                .coerceIn(4f, size.height)
            val left = i * spacing + (spacing - barWidth) / 2f
            drawRoundRect(
                color = activeColor.copy(alpha = (0.38f + centerFactor * 0.6f).coerceIn(0f, 1f)),
                topLeft = Offset(left, midY - barHeight / 2f),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}
