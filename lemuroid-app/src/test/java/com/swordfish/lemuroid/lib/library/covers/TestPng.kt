package com.swordfish.lemuroid.lib.library.covers

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/** Helpers de teste para PNGs RGBA e cartuchos PICO-8 sintéticos. */
internal object TestPng {
    const val CART_WIDTH = 160
    const val CART_HEIGHT = 205
    const val LABEL_X = 16
    const val LABEL_Y = 24
    const val LABEL_SIZE = 128

    private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    fun rgba(
        width: Int,
        height: Int,
        rowFilter: (Int) -> Int = { 0 },
        pixel: (Int, Int) -> Int,
    ): ByteArray {
        val raw = ByteArray(height * (1 + width * 4))
        for (y in 0 until height) {
            raw[y * (1 + width * 4)] = rowFilter(y).toByte()
            for (x in 0 until width) {
                val argb = pixel(x, y)
                val o = y * (1 + width * 4) + 1 + x * 4
                raw[o] = ((argb shr 16) and 0xFF).toByte()
                raw[o + 1] = ((argb shr 8) and 0xFF).toByte()
                raw[o + 2] = (argb and 0xFF).toByte()
                raw[o + 3] = (argb ushr 24).toByte()
            }
        }

        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION)
        deflater.setInput(raw)
        deflater.finish()
        val compressed = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (!deflater.finished()) {
            val count = deflater.deflate(buffer)
            if (count == 0) break
            compressed.write(buffer, 0, count)
        }
        deflater.end()

        return concat(
            SIGNATURE,
            chunk(
                "IHDR",
                byteArrayOf(
                    (width ushr 24).toByte(),
                    (width ushr 16).toByte(),
                    (width ushr 8).toByte(),
                    width.toByte(),
                    (height ushr 24).toByte(),
                    (height ushr 16).toByte(),
                    (height ushr 8).toByte(),
                    height.toByte(),
                    8,
                    6,
                    0,
                    0,
                    0,
                ),
            ),
            chunk("IDAT", compressed.toByteArray()),
            chunk("IEND", ByteArray(0)),
        )
    }

    fun pico8Cart(
        label: (Int, Int) -> Int = defaultLabel,
        outside: (Int, Int) -> Int = { _, _ -> 0xFF1D2B53.toInt() },
    ): ByteArray =
        rgba(CART_WIDTH, CART_HEIGHT) { x, y ->
            if (x in LABEL_X until LABEL_X + LABEL_SIZE && y in LABEL_Y until LABEL_Y + LABEL_SIZE) {
                label(x, y)
            } else {
                outside(x, y)
            }
        }

    private val defaultLabel: (Int, Int) -> Int = { x, y ->
        if (((x / 8) + (y / 8)) % 2 == 0) 0xFF008761.toInt() else 0xFF7E2553.toInt()
    }

    private fun chunk(
        type: String,
        data: ByteArray,
    ): ByteArray {
        val crc = CRC32()
        crc.update(type.toByteArray(Charsets.US_ASCII))
        crc.update(data)
        val result = ByteArray(8 + data.size + 4)
        result[0] = (data.size ushr 24).toByte()
        result[1] = (data.size ushr 16).toByte()
        result[2] = (data.size ushr 8).toByte()
        result[3] = data.size.toByte()
        System.arraycopy(type.toByteArray(Charsets.US_ASCII), 0, result, 4, 4)
        System.arraycopy(data, 0, result, 8, data.size)
        val value = crc.value
        result[result.size - 4] = (value ushr 24).toByte()
        result[result.size - 3] = (value ushr 16).toByte()
        result[result.size - 2] = (value ushr 8).toByte()
        result[result.size - 1] = value.toByte()
        return result
    }

    private fun concat(vararg chunks: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        chunks.forEach { output.write(it) }
        return output.toByteArray()
    }
}
