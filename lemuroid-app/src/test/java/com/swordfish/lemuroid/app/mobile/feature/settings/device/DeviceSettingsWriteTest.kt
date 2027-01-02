package com.swordfish.lemuroid.app.mobile.feature.settings.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSettingsWriteTest {
    @Test
    fun writesOppositeValueAndVerifiesReadBack() {
        val state = mutableMapOf("hdmi_enable_status" to "0")
        val writes = mutableListOf<String>()
        val ok =
            writeSwitch(
                key = "hdmi_enable_status",
                expected = "0",
                allowed = { true },
                read = { state["hdmi_enable_status"] },
                write = { value ->
                    writes += value
                    state["hdmi_enable_status"] = value
                    true
                },
            )
        assertTrue(ok)
        assertEquals("1", state["hdmi_enable_status"])
        assertEquals(listOf("1"), writes)
    }

    @Test
    fun refusesWriteWithoutPermission() {
        val state = mutableMapOf("hdmi_enable_status" to "0")
        val writes = mutableListOf<String>()
        val ok =
            writeSwitch(
                key = "hdmi_enable_status",
                expected = "0",
                allowed = { false },
                read = { state["hdmi_enable_status"] },
                write = { value ->
                    writes += value
                    true
                },
            )
        assertFalse(ok)
        assertEquals("0", state["hdmi_enable_status"])
        assertEquals(emptyList<String>(), writes)
    }

    @Test
    fun failsWhenReadBackDiffers() {
        val state = mutableMapOf("hdmi_enable_status" to "0")
        val ok =
            writeSwitch(
                key = "hdmi_enable_status",
                expected = "0",
                allowed = { true },
                read = { state["hdmi_enable_status"] },
                write = {
                    state["hdmi_enable_status"] = "0"
                    true
                },
            )
        assertFalse(ok)
    }

    @Test
    fun ignoresKeysThatAreNotSwitches() {
        val writes = mutableListOf<String>()
        val ok =
            writeSwitch(
                key = "show_netspeed",
                expected = "0",
                allowed = { true },
                read = { "0" },
                write = { value ->
                    writes += value
                    true
                },
            )
        assertFalse(ok)
        assertEquals(emptyList<String>(), writes)
    }
}
