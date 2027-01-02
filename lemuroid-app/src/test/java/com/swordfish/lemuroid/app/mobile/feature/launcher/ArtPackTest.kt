package com.swordfish.lemuroid.app.mobile.feature.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class ArtPackTest {
    @Test
    fun filtersByConsoleOrientationAndExtension() {
        val files =
            listOf(
                "BG.nes.PNG" to "default",
                "bg.nes.portrait.jpg" to "vertical",
                "art.NES.landscape.webp" to "wide",
                "art.other.png" to "unknown",
                "bg.nes.png.exe" to "invalid",
                "bg.nes.extra.jpg" to "invalid",
            )
        val expected =
            mapOf(
                "bg.NES" to "default",
                "bg.NES.portrait" to "vertical",
                "art.NES.landscape" to "wide",
            )
        assertEquals(expected, matchPack(listOf("NES"), files))
    }
}
