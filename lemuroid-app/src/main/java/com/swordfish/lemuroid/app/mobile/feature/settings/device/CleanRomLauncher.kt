package com.swordfish.lemuroid.app.mobile.feature.settings.device

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.widget.Toast
import com.swordfish.lemuroid.R

internal fun cleanRomIntents(): List<Intent> =
    listOf(
        Intent("com.android.settings.cleanrom.CleanROMSettings")
            .setPackage("com.android.settings")
            .addCategory(Intent.CATEGORY_DEFAULT),
        Intent().setClassName("com.android.settings", "com.android.settings.Settings\$CleanROMSettingsActivity"),
    )

internal fun Context.cleanRomAvailable(): Boolean =
    cleanRomIntents().any { intent ->
        runCatching {
            val info = packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
            info != null &&
                info.enabled &&
                info.exported &&
                (info.permission == null || checkSelfPermission(info.permission) == PackageManager.PERMISSION_GRANTED)
        }.getOrDefault(false)
    }

internal fun Context.openCleanRom(launch: (Intent) -> Unit) {
    if (!DeviceSettingsDetector().isGpdXdPlusCleanRom()) return
    for (intent in cleanRomIntents()) {
        if (runCatching { launch(intent) }.isSuccess) return
    }
    Toast.makeText(this, R.string.device_settings_error_open_cleanrom, Toast.LENGTH_LONG).show()
    runCatching { launch(Intent(Settings.ACTION_SETTINGS)) }
}
