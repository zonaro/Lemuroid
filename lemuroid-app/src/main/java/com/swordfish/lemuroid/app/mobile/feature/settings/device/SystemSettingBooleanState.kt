package com.swordfish.lemuroid.app.mobile.feature.settings.device

internal const val DRIVING_MODE = "gearhead:driving_mode_settings_enabled"

internal fun isSwitch(
    key: String,
    value: String?,
): Boolean = (key == "hdmi_enable_status" || key == DRIVING_MODE) && value in setOf("0", "1")

internal fun readSetting(read: () -> String?): String? =
    try {
        read()?.takeIf { it.isNotBlank() }
    } catch (_: RuntimeException) {
        null
    }

internal fun writeSwitch(
    key: String,
    expected: String,
    allowed: () -> Boolean,
    read: () -> String?,
    write: (String) -> Boolean,
): Boolean {
    if (!isSwitch(key, expected)) return false
    val target = if (expected == "0") "1" else "0"
    return try {
        allowed() && read() == expected && write(target) && read() == target
    } catch (_: RuntimeException) {
        false
    }
}

internal fun readCleanRom(
    system: (String) -> String?,
    global: (String) -> String?,
    secure: (String) -> String?,
): Map<String, String?> =
    buildMap {
        // Firmware may deny listing the table while permitting individual keys.
        listOf(
            "hdmi_enable_status",
            "hdmi_cable_plugged",
            "hdmi_video_resolution",
            "hdmi_video_scale",
            "hdmi_color_space",
            "hdmi_deep_color",
            DRIVING_MODE,
        ).forEach { key -> put(key, readSetting { system(key) }) }
        listOf("show_netspeed", "show_percentage").forEach { key ->
            put(key, readSetting { global(key) })
        }
        listOf("display_density_forced", "ui_night_mode", "double_tap_to_wake", "wake_gesture_enabled").forEach { key ->
            put(key, readSetting { secure(key) })
        }
    }
