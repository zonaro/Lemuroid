package com.swordfish.lemuroid.lib.library.covers

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class Pico8LabelTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val labelX = 16
    private val labelY = 24
    private val labelSize = 128

    private fun labelPixel(
        x: Int,
        y: Int,
    ): Int {
        val parity = ((x / 8) + (y / 8)) % 2
        return if (parity == 0) 0xFF008761.toInt() else 0xFF7E2553.toInt()
    }

    private fun pico8Cart(label: (Int, Int) -> Int = ::labelPixel): ByteArray = TestPng.pico8Cart(label)

    private fun expectedLabel(): IntArray =
        IntArray(labelSize * labelSize) { index ->
            labelPixel(labelX + index % labelSize, labelY + index / labelSize)
        }

    @Test
    fun extractsCenteredLabelFromValidCart() {
        val cart = pico8Cart()
        val output = tempFolder.newFile("label.png")

        val extracted = Pico8Label.extractTo(cart, output)!!
        val decoded = requireNotNull(Pico8Label.decode(extracted.readBytes())) { "PNG inválido" }
        assertEquals(labelSize, decoded.width)
        assertEquals(labelSize, decoded.height)
        assertArrayEquals(expectedLabel(), decoded.pixels)
    }

    @Test
    fun averageAndPaethPredictorsUseUnsignedReconstructedBytes() {
        // Each residual is repeated across RGBA. The rows use None, Average and Paeth, respectively.
        val residuals = intArrayOf(200, 180, 0, 0, 100, 0)
        val filters = intArrayOf(0, 3, 4)
        val png = TestPng.rgba(2, 3, rowFilter = { filters[it] }) { x, y -> residuals[y * 2 + x] * 0x01010101 }
        val pixels = requireNotNull(Pico8Label.decode(png)).pixels

        assertEquals(listOf(200, 180, 100, 140, 200, 200), pixels.map { it and 0xFF })
    }

    @Test
    fun rejectsInvisibleLabelWithVaryingRgbAndPayloadBits() {
        val cart = pico8Cart { x, y -> ((x % 4) shl 24) or (x shl 8) or y }
        assertNull(Pico8Label.extractTo(cart, tempFolder.newFile("invisible.png")))
    }

    @Test
    fun rejectsCartWithBlankLabel() {
        // Os 2 bits baixos variam (dado do cartucho), mas a imagem visível é uma cor só.
        val cart =
            TestPng.rgba(Pico8Label.CART_WIDTH, Pico8Label.CART_HEIGHT) { x, y ->
                if (x in labelX until labelX + labelSize && y in labelY until labelY + labelSize) {
                    val low = x % 4
                    0xFF1D2B53.toInt() or low or (low shl 8) or (low shl 16)
                } else {
                    0xFF1D2B53.toInt()
                }
            }

        assertNull(Pico8Label.extractTo(cart, tempFolder.newFile("blank.png")))
    }

    @Test
    fun rejectsInvalidPng() {
        assertNull(Pico8Label.extractTo("not a png".toByteArray(), tempFolder.newFile("broken.png")))
    }

    @Test
    fun rejectsTruncatedPng() {
        val cart = pico8Cart()
        val truncated = cart.copyOfRange(0, cart.size - 20)

        assertNull(Pico8Label.extractTo(truncated, tempFolder.newFile("truncated.png")))
    }

    @Test
    fun rejectsMissingEndChunkAndOverflowingChunkLength() {
        val cart = pico8Cart()
        val missingEnd = cart.copyOf(cart.size - 12)
        val badLength = cart.clone()
        byteArrayOf(0x7F, -1, -1, -16).copyInto(badLength, destinationOffset = 33)

        assertNull(Pico8Label.decode(missingEnd))
        assertNull(Pico8Label.decode(badLength))
    }

    @Test
    fun rejectsWrongDimensions() {
        val cart =
            TestPng.rgba(128, 128) { x, y ->
                if (x < 64 && y < 64) 0xFFFF004D.toInt() else 0xFF29ADFF.toInt()
            }

        assertNull(Pico8Label.extractTo(cart, tempFolder.newFile("wrong.png")))
    }

    @Test
    fun acceptsTwoLabelColorsButRejectsOne() {
        val twoColors =
            IntArray(labelSize * labelSize) { index ->
                if (index % 2 == 0) 0xFFFF004D.toInt() else 0xFF29ADFF.toInt()
            }
        val oneColor = IntArray(labelSize * labelSize) { 0xFFFF004D.toInt() }

        assertFalse(Pico8Label.isBlank(twoColors))
        assertTrue(Pico8Label.isBlank(oneColor))
        assertTrue(Pico8Label.isBlank(IntArray(labelSize * labelSize) { 0xFF1D2B53.toInt() or (it % 4) }))
    }
}
