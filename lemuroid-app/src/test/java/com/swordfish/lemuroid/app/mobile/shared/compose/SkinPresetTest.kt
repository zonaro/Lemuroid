package com.swordfish.lemuroid.app.mobile.shared.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SkinPresetTest {
    private val sample = SkinPreset(1, "#134675", "#BBFF33", 0.4f, 0.8f, true)

    @Test
    fun roundTrip() {
        val loaded = SkinPreset.read(sample.encode().byteInputStream())
        assertEquals(sample, loaded)
        assertEquals(sample, SkinPreset.from(loaded.appearance()))
    }

    @Test
    fun rejectInvalidPresets() {
        val json = sample.encode()
        for (invalid in listOf(
            json.replace("#134675", "#BBFF33"),
            json.replace("#134675", "#broken"),
            json.replace("0.4", "1.5"),
            json.replace("0.8", "-1"),
            json.replace("\"version\":1", "\"version\":2"),
            json + " ".repeat(16384),
            "{}",
        )) {
            assertTrue(runCatching { SkinPreset.read(invalid.byteInputStream()) }.isFailure)
        }
    }
}
