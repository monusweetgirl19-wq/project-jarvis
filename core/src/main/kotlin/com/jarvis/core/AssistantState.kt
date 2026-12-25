package com.jarvis.core

import androidx.compose.ui.graphics.Color
import kotlinx.serialization.Serializable

enum class AssistantState(val displayLabel: String) {
    IDLE("STANDBY"),
    ACTIVATING("ONLINE"),
    LISTENING("LISTENING"),
    PROCESSING("THINKING"),
    SPEAKING("SPEAKING"),
    ERROR("ALERT")
}

enum class ConnectionStatus(val displayLabel: String) {
    ONLINE("Online"),
    OFFLINE("Offline"),
    LOCAL_MODE("Local Mode"),
    NO_API_KEY("Key Required")
}

@Serializable
enum class AccentTheme(val displayName: String, val primaryHex: Long, val secondaryHex: Long, val glowHex: Long) {
    CYAN("Arc Cyan", 0xFF00E5FF, 0xFF0091EA, 0xFF64FFDA),
    BLUE("Stark Blue", 0xFF2979FF, 0xFF00B0FF, 0xFF82B1FF),
    PURPLE("Quantum Violet", 0xFFAA00FF, 0xFF651FFF, 0xFFEA80FC),
    CUSTOM("Custom", 0xFF00E5FF, 0xFF00B0FF, 0xFF84FFFF)
}

data class AccentPalette(
    val primary: Color,
    val secondary: Color,
    val glow: Color,
    val deep: Color = Color(0xFF040914),
    val surface: Color = Color(0xFF0A1426),
    val surfaceElevated: Color = Color(0xFF101F3A),
    val error: Color = Color(0xFFFF5252),
    val warning: Color = Color(0xFFFFAB40),
    val success: Color = Color(0xFF00E676),
    val textPrimary: Color = Color(0xFFEAF6FF),
    val textSecondary: Color = Color(0xFF8FB4D9)
) {
    companion object {
        fun from(theme: AccentTheme, customArgb: Long): AccentPalette {
            return if (theme == AccentTheme.CUSTOM) {
                val base = Color(customArgb)
                val secondary = Color(
                    red = (base.red * 0.72f + 0.08f).coerceIn(0f, 1f),
                    green = (base.green * 0.65f + 0.18f).coerceIn(0f, 1f),
                    blue = (base.blue * 0.85f + 0.15f).coerceIn(0f, 1f),
                    alpha = 1f
                )
                val glow = Color(
                    red = (base.red * 0.65f + 0.35f).coerceIn(0f, 1f),
                    green = (base.green * 0.65f + 0.35f).coerceIn(0f, 1f),
                    blue = (base.blue * 0.65f + 0.35f).coerceIn(0f, 1f),
                    alpha = 1f
                )
                AccentPalette(primary = base, secondary = secondary, glow = glow)
            } else {
                AccentPalette(
                    primary = Color(theme.primaryHex),
                    secondary = Color(theme.secondaryHex),
                    glow = Color(theme.glowHex)
                )
            }
        }
    }
}
