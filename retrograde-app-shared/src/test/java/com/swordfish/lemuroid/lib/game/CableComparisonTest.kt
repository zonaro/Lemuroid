package com.swordfish.lemuroid.lib.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CableComparisonTest {
    private fun rom(
        title: String,
        revision: Int = 0,
        size: Int = 32 * 1024,
    ): ByteArray {
        val bytes = ByteArray(size)
        val titleBytes = title.toByteArray(Charsets.US_ASCII)
        titleBytes.copyInto(bytes, 0x134, endIndex = titleBytes.size.coerceAtMost(0x0F))
        bytes[0x143] = 0x00
        bytes[0x147] = 0x00
        bytes[0x148] = 0x00
        bytes[0x149] = 0x00
        bytes[0x14A] = 0x00
        bytes[0x14B] = 0x00
        bytes[0x14C] = revision.toByte()
        var check = 0
        for (i in 0x134..0x14C) check = check - bytes[i] - 1
        bytes[0x14D] = check.toByte()
        return bytes
    }

    private fun compare(
        first: ByteArray,
        second: ByteArray,
        firstSource: String? = null,
        secondSource: String? = null,
    ) = compareRoms(first, firstSource, second, secondSource)

    private val europe = "Game (U, Europe).gb"
    private val japan = "Game (J, Japan).gb"

    @Test
    fun `known compatible when title revision and region match`() {
        val comparison =
            compare(
                rom("GAME", revision = 1),
                rom("GAME", revision = 1),
                europe,
                europe,
            )
        assertEquals(CableCompatibility.COMPATIBLE, comparison.result)
        assertTrue(comparison.differences.isEmpty())
        assertTrue(comparison.missing.isEmpty())
        assertFalse(comparison.allowManualSelection)
        assertEquals("Escolher ROM GB/GBC", comparison.manualButtonLabel)
        assertEquals(null, comparison.manualHint)
    }

    @Test
    fun `divergent when title differs`() {
        val comparison =
            compare(
                rom("GAME", revision = 1),
                rom("OTHER", revision = 1),
                europe,
                europe,
            )
        assertEquals(CableCompatibility.DIVERGENT, comparison.result)
        assertEquals(listOf(CableField.TITLE), comparison.differences)
    }

    @Test
    fun `divergent when region differs`() {
        val comparison =
            compare(
                rom("GAME", revision = 1),
                rom("GAME", revision = 1),
                europe,
                japan,
            )
        assertEquals(CableCompatibility.DIVERGENT, comparison.result)
        assertEquals(listOf(CableField.REGION), comparison.differences)
        assertTrue(comparison.allowManualSelection)
        assertEquals("Escolher ROM manualmente", comparison.manualButtonLabel)
        assertNotNull(comparison.manualHint)
    }

    @Test
    fun `distinct versions are divergent`() {
        val comparison =
            compare(
                rom("GAME", revision = 1),
                rom("GAME", revision = 2),
                europe,
                europe,
            )
        assertEquals(CableCompatibility.DIVERGENT, comparison.result)
        assertEquals(listOf(CableField.REVISION), comparison.differences)
    }

    @Test
    fun `unknown when region is missing`() {
        val comparison =
            compare(
                rom("GAME", revision = 1),
                rom("GAME", revision = 1),
                null,
                europe,
            )
        assertEquals(CableCompatibility.UNKNOWN, comparison.result)
        assertEquals(listOf(CableField.REGION), comparison.missing)
        assertTrue(comparison.allowManualSelection)
        assertEquals("Escolher ROM manualmente", comparison.manualButtonLabel)
        assertNotNull(comparison.manualHint)
    }

    @Test
    fun `unknown when revision is missing`() {
        val comparison =
            compare(
                rom("GAME", revision = 0),
                rom("GAME", revision = 0),
                europe,
                europe,
            )
        assertEquals(CableCompatibility.UNKNOWN, comparison.result)
        assertEquals(listOf(CableField.REVISION), comparison.missing)
        assertTrue(comparison.allowManualSelection)
        assertEquals("Escolher ROM manualmente", comparison.manualButtonLabel)
        assertNotNull(comparison.manualHint)
    }

    @Test
    fun `invalid rom is unknown and keeps manual selection`() {
        val short = ByteArray(0x14F)
        val comparison = compare(short, rom("GAME", revision = 1), null, europe)
        assertEquals(CableCompatibility.UNKNOWN, comparison.result)
        assertEquals(listOf(CableField.TITLE), comparison.missing)
        assertTrue(comparison.allowManualSelection)
        assertEquals("Escolher ROM manualmente", comparison.manualButtonLabel)
        assertNotNull(comparison.manualHint)
    }

    @Test
    fun `parse reads title revision and region`() {
        val identity = RomIdentity.parse(rom("GAME (Rev. B)"), europe)
        assertNotNull(identity)
        assertEquals("GAME (Rev. B)", identity!!.title)
        assertEquals("B", identity.revision)
        assertEquals(RomRegion.WESTERN, identity.region)
    }

    @Test
    fun `parse falls back to mask rom version`() {
        val identity = RomIdentity.parse(rom("GAME", revision = 5))
        assertNotNull(identity)
        assertEquals("0x05", identity!!.revision)
    }

    @Test
    fun `parse uses filename region when header has none`() {
        val identity = RomIdentity.parse(rom("GAME", revision = 1), europe)
        assertNotNull(identity)
        assertEquals(RomRegion.WESTERN, identity!!.region)
    }

    @Test
    fun `parse maps brazil and asia regions`() {
        assertEquals(RomRegion.BRAZIL, RomIdentity.parse(rom("GAME"), "Game (BRA).gb")!!.region)
        assertEquals(RomRegion.ASIA, RomIdentity.parse(rom("GAME"), "Game (Asia).gb")!!.region)
    }

    @Test
    fun `title comparison ignores case and parenthetical tags`() {
        val comparison =
            compare(
                rom("Pokemon Red", revision = 1),
                rom("POKEMON RED", revision = 1),
                europe,
                europe,
            )
        assertEquals(CableCompatibility.COMPATIBLE, comparison.result)
    }
}
