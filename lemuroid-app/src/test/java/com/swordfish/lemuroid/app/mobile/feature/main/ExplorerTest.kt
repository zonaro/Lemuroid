package com.swordfish.lemuroid.app.mobile.feature.main

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.GZIPOutputStream

class ExplorerTest {
    @Test
    fun davStaysInFolderAndOrigin() {
        val root = "https://example.org/files/".toHttpUrl()
        assertEquals("demo 1.gb", davChild(root, "demo%201.gb")?.pathSegments?.last())
        for (path in listOf(
            "../secret",
            "//other.example/files/game",
            "http://example.org/files/game",
            "/files/a%2Fb",
            "/files/",
            "/files/sub/game",
            "/files/a?token=x",
        )) {
            assertNull(davChild(root, path))
        }
    }

    private fun readTarName(
        name: String,
        type: Byte,
    ): String? {
        val bytes = java.io.ByteArrayOutputStream()
        TarArchiveOutputStream(GZIPOutputStream(bytes)).use { out ->
            out.putArchiveEntry(
                TarArchiveEntry(name, type),
            )
            out.closeArchiveEntry()
        }
        val decoded = decodeStream(bytes.toByteArray().inputStream(), "tgz")
        return TarArchiveInputStream(decoded).use {
            tarPath(requireNotNull(it.nextTarEntry))
        }
    }

    @Test
    fun compressedTarPaths() {
        assertEquals("games/demo.gba", readTarName("./games/demo.gba", '0'.code.toByte()))
        assertTrue(runCatching { readTarName("../escape", '0'.code.toByte()) }.isFailure)
        assertTrue(runCatching { readTarName("link", '2'.code.toByte()) }.isFailure)
    }

    @Test
    fun conflictKeepsBoth() {
        assertEquals("Mario (2).gba", availableName("Mario.gba", setOf("mario.gba", "mario (1).gba")))
        assertEquals(".data (1)", availableName(".data", setOf(".data")))
    }

    @Test
    fun traversalIsRejected() {
        for (name in listOf("../escape", "/root", "C:/a", "a/../../b", "a\\..\\b")) {
            assertNull(ArchiveEntryPathPolicy.normalizeEntryName(name))
            assertFalse(validLeaf(name))
        }
        assertEquals("a/game.gba", ArchiveEntryPathPolicy.normalizeEntryName("a/game.gba"))
    }

    @Test(expected = ArchiveExtractionException::class)
    fun extractionCannotExceedDeclaredSize() {
        ArchiveExtractionBudget().consume("test", 4L, 3L, 4)
    }

    @Test
    fun renameChecksCollisionsBeforeWriting() {
        val files = listOf("a.gba", "b.gba").map { FileItem("/games/$it", it, false, 0L) }
        assertFalse(BatchRenameEngine.preview(files, BatchRenameOptions("same{ext}")).isValid)
        val plan = BatchRenameEngine.preview(files, BatchRenameOptions("{counter}-{name}{ext}"))
        assertEquals(listOf("01-a.gba", "02-b.gba"), plan.changedItems.map { it.newName })
    }
}
