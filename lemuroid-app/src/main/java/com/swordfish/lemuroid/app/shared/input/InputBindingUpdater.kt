package com.swordfish.lemuroid.app.shared.input

import android.content.Context
import android.content.Intent
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.swordfish.lemuroid.R
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import timber.log.Timber

@OptIn(DelicateCoroutinesApi::class)
class InputBindingUpdater(
    private val inputDeviceManager: InputDeviceManager,
    intent: Intent,
) {
    val extras = parseExtras(intent)

    fun getTitle(context: Context): String {
        val keyName = InputKey(extras.retroKey).displayName()
        return context.getString(R.string.gamepad_binding_update_title, keyName)
    }

    fun getMessage(context: Context): String =
        context.getString(R.string.gamepad_binding_update_description, extras.device.name)

    fun handleKeyEvent(event: KeyEvent): Boolean {
        Timber.d("Received input binding event: $event ${event.device}")
        return when (event.action) {
            KeyEvent.ACTION_DOWN -> onKeyDown(event)
            KeyEvent.ACTION_UP -> onKeyUp(event)
            else -> false
        }
    }

    private fun onKeyDown(event: KeyEvent): Boolean = isTargetedDevice(event.device)

    private fun onKeyUp(event: KeyEvent): Boolean {
        if (!isTargetedDevice(event.device)) return false

        return save(event.device, event.keyCode)
    }

    private val triggers = TriggerState()
    private var saved = false

    fun handleMotionEvent(event: MotionEvent): Boolean {
        if (event.action != MotionEvent.ACTION_MOVE || !isTargetedDevice(event.device)) return false
        val released = triggers.changes(event).firstOrNull { !it.second } ?: return false
        return save(event.device, released.first)
    }

    private fun save(
        device: InputDevice,
        code: Int,
    ): Boolean {
        if (!saved) {
            saved = true
            GlobalScope.launch {
                inputDeviceManager.updateBinding(device, RetroKey(extras.retroKey), InputKey(code))
            }
        }
        return true
    }

    private fun isTargetedDevice(device: InputDevice?): Boolean = device?.id == extras.device.id

    private fun parseExtras(intent: Intent): IntentExtras {
        val device =
            intent.extras?.getParcelable<InputDevice>(REQUEST_DEVICE)
                ?: throw IllegalArgumentException("REQUEST_DEVICE has not been passed")

        val retroKey =
            intent.extras?.getInt(REQUEST_RETRO_KEY)
                ?: throw IllegalArgumentException("REQUEST_RETRO_KEY has not been passed")

        return IntentExtras(device, retroKey)
    }

    data class IntentExtras(
        val device: InputDevice,
        val retroKey: Int,
    )

    companion object {
        const val REQUEST_DEVICE = "REQUEST_DEVICE"
        const val REQUEST_RETRO_KEY = "REQUEST_RETRO_KEY"
    }
}
