package com.swordfish.lemuroid.app.mobile.shared.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OverlayPackTest {
    private fun zip(vararg names: String): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            for (name in names) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(1)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    @Test
    fun pathsAreScoped() {
        for (path in listOf("../bad.png", "x/../../image.png", "/file.cfg", "C:/test.cfg", "a\\b.png")) {
            assertTrue(runCatching { OverlayZip.read(zip(path).inputStream()) }.isFailure)
        }
        assertEquals(2, OverlayZip.read(zip("demo/test.cfg", "demo/pad.png").inputStream()).size)
    }

    private fun pages(button: String) =
        OverlayZip.pages(
            mapOf(
                "demo/pad.cfg" to
                    """overlays = 1
overlay0_overlay = "art.png"
overlay0_descs = 2
overlay0_desc0 = "$button"
overlay0_desc1_normalized = true
overlay0_desc1 = "l2|r2,0.75,0.4,rect,0.1,0.1"
""".toByteArray(),
                "demo/art.png" to byteArrayOf(),
            ),
        ) { 200 to 100 }

    @Test
    fun supportsPixelsAndNormalizedHitboxes() {
        val hits = pages("a,100,50,radial,20,10").single().hits
        assertTrue(hits.first().contains(0.5f, 0.5f))
        assertFalse(hits.first().contains(0.59f, 0.59f))
        assertTrue(hits.last().contains(0.84f, 0.49f))
        assertTrue(runCatching { pages("a,NaN,0,rect,1,2") }.isFailure)
        assertTrue(runCatching { pages("a,0,0,rect,-1,2") }.isFailure)
    }
}
