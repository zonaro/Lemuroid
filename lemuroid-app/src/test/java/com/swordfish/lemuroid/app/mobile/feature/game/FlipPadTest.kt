package com.swordfish.lemuroid.app.mobile.feature.game

import android.view.InputDevice
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlipPadTest {
    private val portrait = Rect(0f, 0f, 1080f, 2400f)
    private val landscape = Rect(0f, 0f, 2400f, 1080f)
    private val density = Density(3f)

    @Test
    fun identifiesTheModelOnlyOnGamepadInputs() {
        for (name in listOf("8BitDo FlipPad", "8bitdo flip pad", "FlipPad", "8BitDo Flip-Pad USB", "8BitDoFlipPad")) {
            assertTrue(name, FlipPad.matches(name, InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_KEYBOARD))
        }
        for (name in listOf("8BitDo Pro 2", "Xbox Wireless Controller", "FlipPaddle", "NotFlipPad", "")) {
            assertFalse(name, FlipPad.matches(name, InputDevice.SOURCE_GAMEPAD))
        }
        assertFalse(FlipPad.matches("8BitDo FlipPad", InputDevice.SOURCE_KEYBOARD))
    }

    @Test
    fun attachingRotatingAndRemovingWithAnotherPadRestoresTheOriginalViewport() {
        val other = "8BitDo Pro 2"
        val flipPad = "8BitDo FlipPad"

        fun viewport(
            screen: Rect,
            vararg devices: String,
        ): Rect {
            val connected = devices.any { FlipPad.matches(it, InputDevice.SOURCE_GAMEPAD) }
            return FlipPad.viewport(screen, screen, density, connected)
        }

        val reserved = portrait.copy(bottom = 1350f)
        assertEquals(portrait, viewport(portrait, other))
        assertEquals(reserved, viewport(portrait, other, flipPad))
        assertEquals(landscape, viewport(landscape, other, flipPad))
        assertEquals(reserved, viewport(portrait, flipPad, other))
        assertEquals(portrait, viewport(portrait, other))
        assertEquals(portrait, viewport(portrait))
    }

    @Test
    fun measuresFromTheScreenEdgeWithoutAddingExistingInsetsTwice() {
        val screen = portrait.translate(20f, 40f)
        val game = Rect(30f, 120f, 1090f, 2300f)
        val reserved = game.copy(bottom = 1390f)
        assertEquals(reserved, FlipPad.viewport(screen, game, density, true))
        assertEquals(reserved, FlipPad.viewport(screen, reserved, density, true))
        val smaller = game.copy(bottom = 1100f)
        assertEquals(smaller, FlipPad.viewport(screen, smaller, density, true))
        assertEquals(game, FlipPad.viewport(screen, game, density, false))
    }

    @Test
    fun aTallDisplayCutoutDoesNotMoveThePhysicalController() {
        val screen = Rect(0f, 0f, 1080f, 1920f)
        val game = screen.copy(top = 126f)
        val reserved = game.copy(bottom = 1001.25f)
        assertEquals(reserved, FlipPad.viewport(screen, game, Density(2.625f), true))
    }

    @Test
    fun keepsSpaceForVideoInShortWindowsAndLeavesSquareScreensAlone() {
        val window = Rect(0f, 0f, 600f, 900f)
        val game = window.copy(top = 60f)
        assertEquals(game.copy(bottom = 450f), FlipPad.viewport(window, game, density, true))
        val square = window.copy(bottom = 600f)
        assertEquals(square, FlipPad.viewport(square, square, density, true))
    }
}
