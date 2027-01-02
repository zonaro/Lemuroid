package com.swordfish.lemuroid.app.shared.input

import android.view.KeyEvent
import android.view.MotionEvent
import com.swordfish.lemuroid.app.shared.input.inputclass.InputClassGamePad
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TriggerStateTest {
    @Test
    fun aliasesAndPlayersAreIndependent() {
        val state = TriggerState()
        val axes = InputClassGamePad.getAxesMap()

        fun sample(
            id: Int,
            left: Float,
            brake: Float,
        ) = state.changes(id, axes) {
            when (it) {
                MotionEvent.AXIS_LTRIGGER -> left
                MotionEvent.AXIS_BRAKE -> brake
                else -> 0f
            }
        }
        val down = listOf(KeyEvent.KEYCODE_BUTTON_L2 to true)
        assertEquals(down, sample(1, 1f, 1f))
        assertTrue(sample(1, 0f, 1f).isEmpty())
        assertEquals(down, sample(2, 0f, 1f))
        assertTrue(sample(1, 0.45f, 0f).isEmpty())
        assertEquals(listOf(KeyEvent.KEYCODE_BUTTON_L2 to false), sample(1, 0f, 0f))
        assertTrue(sample(2, 1f, 0f).isEmpty())
        assertEquals(
            listOf(KeyEvent.KEYCODE_BUTTON_R2 to true),
            state.changes(3, axes) {
                if (it == MotionEvent.AXIS_GAS) 1f else 0f
            },
        )
    }
}
