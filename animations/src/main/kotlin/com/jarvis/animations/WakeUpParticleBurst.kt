package com.jarvis.animations

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.jarvis.core.AccentPalette

/**
 * Disabled in minimal stability mode (no flashy particle bursts).
 */
@Composable
fun WakeUpParticleBurst(
    @Suppress("UNUSED_PARAMETER") triggerKey: Long,
    @Suppress("UNUSED_PARAMETER") palette: AccentPalette,
    @Suppress("UNUSED_PARAMETER") modifier: Modifier = Modifier
) {
    // Intentionally empty in stability mode.
}
