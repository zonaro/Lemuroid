package com.swordfish.touchinput.radial

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.DefaultShadowColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class PadSkin(
    val id: String,
    val label: String,
    val base: Color,
    val accent: Color,
) {
    Classic("default", "Clássico", Color.White, Color.Black),
    Arcade("arcade", "Arcade", Color(0xFF19142E), Color(0xFFFF5284)),
    Jade("jade", "Jade", Color(0xFF103C39), Color(0xFF88FFD2)),
    Pocket("pocket", "Pocket", Color(0xFFE7E2CE), Color(0xFF712351)),
    Night("night", "Noite", Color(0xFF11151D), Color(0xFFA7CEFF)),
}

class LemuroidPadTheme(
    private val transparentBackground: Boolean = false,
    skin: String = "default",
) {
    private val palette = PadSkin.values().firstOrNull { it.id == skin } ?: PadSkin.Classic
    private val custom = skin.takeIf { it.matches(Regex("rgb:[0-9a-fA-F]{6}:[0-9a-fA-F]{6}")) }

    private fun color(hex: String) = Color(0xFF000000L or hex.toLong(16))

    private val base = custom?.let { color(it.substring(4, 10)) } ?: palette.base
    private val accent = custom?.let { color(it.substring(11)) } ?: palette.accent
    private val classic = custom == null && palette == PadSkin.Classic

    private fun surface(
        pressed: Boolean,
        opacity: Float,
    ): Color {
        val color = if (pressed) accent else base
        return color.copy(
            alpha =
                if (classic ||
                    transparentBackground
                ) {
                    opacity
                } else {
                    (opacity * 2.5f).coerceAtMost(0.94f)
                },
        )
    }

    private fun gray(
        luminosity: Float,
        opacity: Float,
    ): Color = Color(luminosity, luminosity, luminosity, opacity)

    val foregroundPadding: Dp = 8.dp
    val padding: Dp = 4.dp

    private val icons = if (!classic) accent else gray(if (transparentBackground) 1.0f else 0.0f, 0.50f)
    private val iconsPressed = if (!classic) base else gray(1.0f, 0.50f)

    private val level3Fill = surface(false, if (transparentBackground) 0.20f else 0.50f)
    private val level3FillPressed = surface(true, if (transparentBackground) 0.20f else 0.50f)
    val level3Shadow = DefaultShadowColor.copy(0.05f)
    val level3ShadowWidth = 4.dp

    private val level2Fill = surface(false, 0.125f)
    private val level2FillPressed = surface(true, 0.125f)
    val level2Shadow = DefaultShadowColor.copy(0.05f)
    val level2ShadowWidth = 4.dp

    val level1Fill = surface(false, 0.10f)
    val level1Shadow = DefaultShadowColor.copy(0.10f)
    val level1ShadowWidth = 4.dp

    val level0CornerRadius = 0.dp
    val level0Fill = surface(false, 0.05f)
    val level0Shadow = DefaultShadowColor.copy(0.10f)
    val level0ShadowWidth = 2.dp

    fun compositeFill(pressed: Boolean): Color =
        if (pressed) {
            level2FillPressed
        } else {
            level2Fill
        }

    fun foregroundFill(pressed: Boolean): Color =
        if (pressed) {
            level3FillPressed
        } else {
            level3Fill
        }

    fun icons(pressed: Boolean): Color =
        if (pressed) {
            iconsPressed
        } else {
            icons
        }
}

val LocalLemuroidPadTheme =
    compositionLocalOf<LemuroidPadTheme> {
        error("LemuroidPadTheme is missing")
    }
