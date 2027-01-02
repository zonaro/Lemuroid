package com.swordfish.lemuroid.lib.library.covers

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Cartucho de PICO-8: a etiqueta fica em uma região 128x128 do PNG de 160x205,
 * começando em (16, 24). Os 2 bits baixos de cada canal guardam o dado do cartucho, então a
 * validação olha apenas os bits altos (a imagem visível da etiqueta).
 *
 * O código é puro (sem Android) para poder ser testado na JVM: decodifica o PNG, recorta a
 * etiqueta e grava um PNG 128x128 que o app usa como capa.
 */
object Pico8Label {
    const val CART_WIDTH = 160
    const val CART_HEIGHT = 205
    const val LABEL_X = 16
    const val LABEL_Y = 24
    const val LABEL_SIZE = 128
    const val MAX_BYTES = 8_000_000L

    private val PNG_SIGNATURE =
        byteArrayOf(
            0x89.toByte(),
            0x50,
            0x4E,
            0x47,
            0x0D,
            0x0A,
            0x1A,
            0x0A,
        )

    data class PngImage(
        val width: Int,
        val height: Int,
        val pixels: IntArray, // ARGB, row-major
    )

    /**
     * Decodifica um PNG não interlaced de 8 bits (escala, RGB, paleta, GA ou RGBA).
     * Retorna null para PNG corrompido, interlaced, de outra profundidade ou sem IDAT.
     */
    fun decode(png: ByteArray): PngImage? {
        if (png.size > MAX_BYTES ||
            png.size < PNG_SIGNATURE.size + 12 ||
            !png.copyOfRange(0, PNG_SIGNATURE.size).contentEquals(PNG_SIGNATURE)
        ) {
            return null
        }

        var offset = PNG_SIGNATURE.size
        var width = 0
        var height = 0
        var bitDepth = 0
        var colorType = 0
        var interlace = 0
        var palette: IntArray? = null
        var transparent: ByteArray? = null
        val idat = ByteArrayOutputStream()
        var sawIhdr = false
        var sawIdat = false
        var sawIend = false

        while (offset + 8 <= png.size) {
            val length = readUInt32(png, offset)
            val type = String(png, offset + 4, 4, Charsets.US_ASCII)
            val dataStart = offset + 8
            if (length > png.size - dataStart - 4L) return null
            if (!sawIhdr && type != "IHDR") return null
            val dataEnd = dataStart + length.toInt()

            val data = png.copyOfRange(dataStart, dataEnd)
            val expectedCrc = readUInt32(png, dataEnd)
            val crc = CRC32()
            crc.update(type.toByteArray(Charsets.US_ASCII))
            crc.update(data)
            if (crc.value != expectedCrc) return null

            when (type) {
                "IHDR" -> {
                    if (sawIhdr || length.toInt() != 13) return null
                    val widthLong = readUInt32(data, 0)
                    val heightLong = readUInt32(data, 4)
                    if (widthLong !in 1L..CART_WIDTH.toLong() || heightLong !in 1L..CART_HEIGHT.toLong()) return null
                    if (data[10].toInt() != 0 || data[11].toInt() != 0) return null
                    width = widthLong.toInt()
                    height = heightLong.toInt()
                    bitDepth = data[8].toInt()
                    colorType = data[9].toInt()
                    interlace = data[12].toInt()
                    sawIhdr = true
                }
                "PLTE" -> {
                    if (sawIdat || palette != null || length !in 3L..768L || length % 3 != 0L) return null
                    val entries = IntArray((length / 3).toInt())
                    for (i in entries.indices) {
                        val r = data[i * 3].toInt() and 0xFF
                        val g = data[i * 3 + 1].toInt() and 0xFF
                        val b = data[i * 3 + 2].toInt() and 0xFF
                        entries[i] = 0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
                    }
                    palette = entries
                }
                "tRNS" -> {
                    if (transparent != null) return null
                    transparent = data
                }
                "IDAT" -> {
                    idat.write(data)
                    sawIdat = true
                }
                "IEND" -> {
                    if (length != 0L || dataEnd + 4 != png.size) return null
                    sawIend = true
                    break
                }
                else -> if (type[0].isUpperCase()) return null
            }

            offset = dataEnd + 4
        }

        if (!sawIhdr || !sawIdat || !sawIend) return null
        if (bitDepth != 8 || interlace != 0) return null
        if (colorType !in setOf(0, 2, 3, 4, 6)) return null
        if (colorType == 3 && palette == null) return null

        val channels =
            when (colorType) {
                0 -> 1
                2 -> 3
                3 -> 1
                4 -> 2
                else -> 4
            }
        val expected = height * (1 + width * channels)
        val raw = inflate(idat.toByteArray(), expected) ?: return null

        val pixels = IntArray(width * height)
        var previousRaw = ByteArray(channels * width)
        var rowOffset = 0
        for (y in 0 until height) {
            val filter = raw[rowOffset++].toInt()
            if (filter < 0 || filter > 4) return null
            // Average and Paeth predict from unsigned, already reconstructed samples.
            val currentRaw = ByteArray(channels * width)
            for (i in currentRaw.indices) {
                val a = if (i >= channels) currentRaw[i - channels].toInt() and 0xFF else 0
                val b = previousRaw[i].toInt() and 0xFF
                val c = if (i >= channels) previousRaw[i - channels].toInt() and 0xFF else 0
                val rawValue = raw[rowOffset + i].toInt() and 0xFF
                currentRaw[i] =
                    (
                        when (filter) {
                            0 -> rawValue
                            1 -> rawValue + a
                            2 -> rawValue + b
                            3 -> rawValue + (a + b) / 2
                            else -> rawValue + paeth(a, b, c)
                        } and 0xFF
                    ).toByte()
            }
            rowOffset += channels * width
            previousRaw = currentRaw

            when (colorType) {
                0 -> for (x in 0 until width) {
                    val gray = currentRaw[x].toInt() and 0xFF
                    pixels[y * width + x] = 0xFF000000.toInt() or (gray shl 16) or (gray shl 8) or gray
                }
                2 -> for (x in 0 until width) {
                    val i = x * 3
                    val r = currentRaw[i].toInt() and 0xFF
                    val g = currentRaw[i + 1].toInt() and 0xFF
                    val b = currentRaw[i + 2].toInt() and 0xFF
                    pixels[y * width + x] = 0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
                }
                3 -> for (x in 0 until width) {
                    val index = currentRaw[x].toInt() and 0xFF
                    if (index >= (palette?.size ?: 0)) return null
                    val alpha = transparent?.getOrNull(index)?.toInt()?.and(0xFF) ?: 0xFF
                    pixels[y * width + x] = (alpha shl 24) or (palette!![index] and 0x00FFFFFF)
                }
                4 -> for (x in 0 until width) {
                    val i = x * 2
                    val gray = currentRaw[i].toInt() and 0xFF
                    val alpha = currentRaw[i + 1].toInt() and 0xFF
                    pixels[y * width + x] = (alpha shl 24) or (gray shl 16) or (gray shl 8) or gray
                }
                else -> for (x in 0 until width) {
                    val i = x * 4
                    val a = currentRaw[i + 3].toInt() and 0xFF
                    val r = currentRaw[i].toInt() and 0xFF
                    val g = currentRaw[i + 1].toInt() and 0xFF
                    val b = currentRaw[i + 2].toInt() and 0xFF
                    pixels[y * width + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }

        return PngImage(width, height, pixels)
    }

    /**
     * Valida e recorta a etiqueta do cartucho, gravando um PNG 128x128 em [output].
     * Retorna o arquivo escrito ou null quando o PNG não é um cartucho válido, tem dimensões
     * erradas ou a etiqueta é uma cor só.
     */
    fun extractTo(
        png: ByteArray,
        output: File,
    ): File? {
        if (png.size > MAX_BYTES) return null
        val image = decode(png) ?: return null
        if (image.width != CART_WIDTH || image.height != CART_HEIGHT) return null
        val label = IntArray(LABEL_SIZE * LABEL_SIZE)
        for (y in 0 until LABEL_SIZE) {
            System.arraycopy(
                image.pixels,
                (LABEL_Y + y) * CART_WIDTH + LABEL_X,
                label,
                y * LABEL_SIZE,
                LABEL_SIZE,
            )
        }
        if (isBlank(label)) return null

        output.parentFile?.mkdirs()
        val temp = File(output.parentFile, "${output.name}.tmp")
        val written =
            runCatching {
                temp.outputStream().use { writePng(label, LABEL_SIZE, LABEL_SIZE, it) }
            }.isSuccess &&
                temp.isFile &&
                temp.length() > 0
        if (!written) {
            temp.delete()
            return null
        }
        if (output.exists() && !output.delete()) return null
        if (!temp.renameTo(output)) {
            temp.delete()
            return null
        }
        return output
    }

    /** Etiqueta de uma cor só: os 2 bits baixos de cada canal guardam o cartucho e não contam. */
    fun isBlank(pixels: IntArray): Boolean {
        var first: Int? = null
        for (pixel in pixels) {
            val value = if ((pixel ushr 24) < 4) -1 else pixel and 0xFCFCFC
            if (first == null) {
                first = value
            } else if (value != first) {
                return false
            }
        }
        return true
    }

    private fun writePng(
        pixels: IntArray,
        width: Int,
        height: Int,
        output: OutputStream,
    ) {
        val raw = ByteArray(height * (1 + width * 4))
        for (y in 0 until height) {
            val rowStart = y * (1 + width * 4)
            raw[rowStart] = 0 // filtro None
            for (x in 0 until width) {
                val pixel = pixels[y * width + x]
                val i = rowStart + 1 + x * 4
                raw[i] = ((pixel shr 16) and 0xFF).toByte()
                raw[i + 1] = ((pixel shr 8) and 0xFF).toByte()
                raw[i + 2] = (pixel and 0xFF).toByte()
                raw[i + 3] = ((pixel shr 24) and 0xFF).toByte()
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

        output.write(PNG_SIGNATURE)
        output.write(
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
        )
        output.write(chunk("IDAT", compressed.toByteArray()))
        output.write(chunk("IEND", ByteArray(0)))
        output.flush()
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

    private fun inflate(
        data: ByteArray,
        expected: Int,
    ): ByteArray? {
        val inflater = Inflater()
        return try {
            inflater.setInput(data)
            val output = ByteArray(expected)
            var offset = 0
            while (!inflater.finished()) {
                val count = inflater.inflate(output, offset, expected - offset)
                if (count == 0) break
                offset += count
            }
            if (inflater.finished() && offset == expected && inflater.remaining == 0) output else null
        } catch (_: DataFormatException) {
            null
        } finally {
            inflater.end()
        }
    }

    private fun paeth(
        a: Int,
        b: Int,
        c: Int,
    ): Int {
        val p = a + b - c
        val pa = Math.abs(p - a)
        val pb = Math.abs(p - b)
        val pc = Math.abs(p - c)
        return when {
            pa <= pb && pa <= pc -> a
            pb <= pc -> b
            else -> c
        }
    }

    private fun readUInt32(
        data: ByteArray,
        offset: Int,
    ): Long =
        ((data[offset].toLong() and 0xFF) shl 24) or
            ((data[offset + 1].toLong() and 0xFF) shl 16) or
            ((data[offset + 2].toLong() and 0xFF) shl 8) or
            (data[offset + 3].toLong() and 0xFF)
}
