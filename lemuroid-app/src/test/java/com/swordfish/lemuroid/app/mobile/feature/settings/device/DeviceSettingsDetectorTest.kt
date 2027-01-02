package com.swordfish.lemuroid.app.mobile.feature.settings.device

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSettingsDetectorTest {
    private fun detector(
        manufacturer: String = "GPD",
        model: String = "XD Plus",
        display: String = "XD Plus-CleanROM-V2.1.1.0-GPD-userdebug",
    ): DeviceSettingsDetector =
        DeviceSettingsDetector(
            object : BuildInfo {
                override val manufacturer: String = manufacturer
                override val model: String = model
                override val display: String = display
            },
        )

    @Test
    fun `returns true for GPD XD Plus with CleanROM`() {
        assertTrue(detector().isGpdXdPlusCleanRom())
    }

    @Test
    fun `returns false when manufacturer is not GPD`() {
        assertFalse(detector(manufacturer = "Samsung").isGpdXdPlusCleanRom())
    }

    @Test
    fun `returns false when model is not XD Plus`() {
        assertFalse(detector(model = "GPD Win 3").isGpdXdPlusCleanRom())
    }

    @Test
    fun `returns false when build does not contain CleanROM`() {
        assertFalse(detector(display = "GPD-userdebug 7.0 NRD90M").isGpdXdPlusCleanRom())
    }

    @Test
    fun `returns false when all conditions are negative`() {
        assertFalse(
            detector(
                manufacturer = "Samsung",
                model = "Galaxy S8",
                display = "Samsung-userdebug 7.0",
            ).isGpdXdPlusCleanRom(),
        )
    }

    @Test
    fun `is case insensitive`() {
        assertTrue(
            detector(
                manufacturer = "gpd",
                model = "xd plus",
                display = "xd plus-cleanrom-v2.1.1.0-gpd-userdebug",
            ).isGpdXdPlusCleanRom(),
        )
    }

    @Test
    fun unavailableAndRestrictedValues() {
        assertNull(readSetting { throw SecurityException() })
        assertNull(readSetting { "" })
        assertFalse(isSwitch("hdmi_video_resolution", "1"))
        assertFalse(isSwitch("show_percentage", "0"))
        assertFalse(isSwitch(DRIVING_MODE, null))
    }

    @Test
    fun toggleRequiresPermissionAndConfirmedValue() {
        var value = "0"
        assertFalse(writeSwitch(DRIVING_MODE, "0", { false }, { value }) { error("denied") })
        assertFalse(writeSwitch(DRIVING_MODE, "0", { true }, { value }) { throw SecurityException() })
        assertFalse(writeSwitch(DRIVING_MODE, "0", { true }, { value }) { true })
        assertTrue(
            writeSwitch(DRIVING_MODE, "0", { true }, { value }) {
                value = it
                true
            },
        )
        assertFalse(writeSwitch(DRIVING_MODE, "0", { true }, { value }) { error("stale") })
    }

    @Test
    fun readsOnlyKnownKeysAndSurvivesIndividualReadFailures() {
        val values =
            readCleanRom(
                system = { if (it == "hdmi_deep_color") throw SecurityException() else "system" },
                global = { "global" },
                secure = { if (it == "ui_night_mode") null else "secure" },
            )
        assertTrue(values.size == 13)
        assertTrue(values.keys.count { it.startsWith("hdmi_") } == 6)
        assertNull(values["hdmi_deep_color"])
        assertTrue(values[DRIVING_MODE] == "system")
        assertTrue(values["show_netspeed"] == "global")
        assertTrue(values["wake_gesture_enabled"] == "secure")
        assertNull(values["ui_night_mode"])
        values.keys.filterNot { it == DRIVING_MODE || it == "hdmi_enable_status" }.forEach {
            assertFalse(isSwitch(it, "1"))
        }
    }
}
