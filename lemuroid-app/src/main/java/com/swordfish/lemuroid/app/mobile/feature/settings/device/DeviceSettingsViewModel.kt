package com.swordfish.lemuroid.app.mobile.feature.settings.device

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class DeviceSettingsViewModel(
    private val context: Context,
    private val detector: DeviceSettingsDetector,
) : ViewModel() {
    /** Se o dispositivo atual é um GPD XD Plus com CleanROM (sem root). */
    val isSupported: Boolean = detector.isGpdXdPlusCleanRom()

    private val resolver = context.contentResolver
    private val _values = MutableStateFlow<Map<String, String?>>(emptyMap())
    val values: StateFlow<Map<String, String?>> = _values.asStateFlow()

    fun refresh() {
        if (!isSupported) return
        _values.value =
            readCleanRom(
                { Settings.System.getString(resolver, it) },
                { Settings.Global.getString(resolver, it) },
                { Settings.Secure.getString(resolver, it) },
            )
    }

    fun canWriteSystemSettings() = isSupported && runCatching { Settings.System.canWrite(context) }.getOrDefault(false)

    fun requestWriteSystemSettings(): Intent =
        Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))

    fun toggle(
        key: String,
        expected: String,
    ): Boolean =
        writeSwitch(
            key,
            expected,
            ::canWriteSystemSettings,
            { Settings.System.getString(resolver, key) },
            { Settings.System.putString(resolver, key, it) },
        ).also { refresh() }

    class Factory(
        private val context: Context,
        private val detector: DeviceSettingsDetector,
    ) : androidx.lifecycle.ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
            DeviceSettingsViewModel(context, detector) as T
    }
}
