package com.jarvis.animations

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import com.jarvis.core.AccentPalette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Expanding holographic ring and particle burst triggered whenever JARVIS wakes up.
 */
@Composable
fun WakeUpParticleBurst(
    triggerKey: Long,
    palette: AccentPalette,
    modifier: Modifier = Modifier
) {
    val progress = remember { Animatable(1f) }

    LaunchedEffect(triggerKey) {
        if (triggerKey > 0L) {
            progress.snapTo(0f)
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 820, easing = FastOutSlowInEasing)
            )
        }
    }

    val p = progress.value
    if (p >= 0.99f) return

    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val maxR = size.minDimension * 0.68f
        val ringR = maxR * (0.15f + p * 0.85f)
        val alpha = (1f - p).coerceIn(0f, 1f)

        drawCircle(
            color = palette.glow.copy(alpha = alpha * 0.85f),
            radius = ringR,
            center = center,
            style = Stroke(width = 8f * alpha + 2f)
        )
        drawCircle(
            color = palette.primary.copy(alpha = alpha * 0.55f),
            radius = ringR * 0.72f,
            center = center,
            style = Stroke(width = 4f * alpha + 1f)
        )

        val count = 28
        for (i in 0 until count) {
            val angle = (i * (360f / count) + p * 28f) * (PI / 180.0)
            val dist = ringR * (0.65f + (i % 5) * 0.12f)
            val pt = Offset(
                center.x + (cos(angle) * dist).toFloat(),
                center.y + (sin(angle) * dist).toFloat()
            )
            drawCircle(
                color = (if (i % 2 == 0) palette.glow else palette.primary).copy(alpha = alpha * 0.9f),
                radius = 5f * alpha + 1.5f,
                center = pt
            )
        }
    }
}
