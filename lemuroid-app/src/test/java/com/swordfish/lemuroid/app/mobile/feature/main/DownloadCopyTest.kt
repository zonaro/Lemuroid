package com.swordfish.lemuroid.app.mobile.feature.main

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.concurrent.CancellationException

class DownloadCopyTest {
    @Test
    fun reportsBytesAfterWriting() {
        val bytes = ByteArray(70000) { it.toByte() }
        val output = ByteArrayOutputStream()
        val reports = mutableListOf<Long>()
        bytes.inputStream().copyLimited(output, bytes.size.toLong()) { reports.add(it) }
        assertEquals(listOf(32768L, 65536L, 70000L), reports)
        assertArrayEquals(bytes, output.toByteArray())
    }

    @Test
    fun stopsOnCancellationOrSizeLimit() {
        val bytes = ByteArray(70000)
        val output = ByteArrayOutputStream()
        assertThrows(CancellationException::class.java) {
            bytes.inputStream().copyLimited(output, 70000L) { throw CancellationException() }
        }
        assertEquals(32768, output.size())
        output.reset()
        assertThrows(IllegalArgumentException::class.java) {
            bytes.inputStream().copyLimited(output, 1L)
        }
        assertEquals(0, output.size())
    }
}
