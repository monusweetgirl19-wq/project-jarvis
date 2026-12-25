package com.jarvis.animations

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.jarvis.core.AccentPalette
import com.jarvis.core.AssistantState

/**
 * Minimal static state indicator bar (replaces continuous infinite-transition waveform).
 */
@Composable
fun AudioWaveformBar(
    state: AssistantState,
    @Suppress("UNUSED_PARAMETER") audioLevel: Float,
    palette: AccentPalette,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") barCount: Int = 28
) {
    val barColor = when (state) {
        AssistantState.LISTENING -> Color(0xFF00E676)
        AssistantState.PROCESSING, AssistantState.ACTIVATING -> Color(0xFFFFD740)
        AssistantState.SPEAKING -> palette.primary
        AssistantState.ERROR -> palette.error
        AssistantState.IDLE -> palette.primary.copy(alpha = 0.25f)
    }

    Box(
        modifier = modifier
            .height(4.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(barColor)
    )
}
