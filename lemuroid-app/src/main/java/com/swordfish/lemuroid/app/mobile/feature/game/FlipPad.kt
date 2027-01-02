package com.swordfish.lemuroid.app.mobile.feature.game

import android.view.InputDevice
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

internal object FlipPad {
    private val model = Regex("""\b(?:8bitdo[\s_-]*)?flip[\s_-]*pad\b""", RegexOption.IGNORE_CASE)

    fun matches(
        name: String,
        sources: Int,
    ): Boolean = sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD && model.containsMatchIn(name)

    fun viewport(
        screen: Rect,
        game: Rect,
        density: Density,
        connected: Boolean,
    ): Rect {
        if (!connected || screen.height <= screen.width) return game

        // The pad clips to the bottom edge, so a top cutout must not shift the 350 dp clearance.
        val clearance = minOf(with(density) { 350.dp.toPx() }, screen.height / 2f)
        val bottom = screen.bottom - clearance
        return if (bottom > game.top && bottom < game.bottom) game.copy(bottom = bottom) else game
    }
}
