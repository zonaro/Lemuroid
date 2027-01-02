package com.swordfish.lemuroid.lib.library.covers

import com.swordfish.lemuroid.lib.library.db.entity.Game
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.URI

class Pico8ArtScannerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun extractsLabelAsCoverForPico8Png() {
        val dir = tempFolder.newFolder("art")
        val cart =
            TestPng.pico8Cart(label = { x, y ->
                if (((x / 16) + (y / 16)) % 2 == 0) 0xFFFF004D.toInt() else 0xFF29ADFF.toInt()
            })

        val result = scan("game.p8.png", cart, dir)

        val cover = result.cover
        assertNotNull(cover)
        val decoded = Pico8Label.decode(File(URI.create(cover)).readBytes())
        assertNotNull(decoded)
        assertEquals(TestPng.LABEL_SIZE, decoded!!.width)
        assertEquals(TestPng.LABEL_SIZE, decoded.height)
        assertEquals(0xFFFF004D.toInt(), decoded.pixels[0])
    }

    @Test
    fun ignoresTextP8Cart() {
        val dir = tempFolder.newFolder("art")
        val cart = "--lua\nprint(\"not a png\")\n".toByteArray()

        val result = scan("game.p8", cart, dir)

        assertTrue(result.isEmpty)
        assertNull(result.cover)
    }

    @Test
    fun keepsLabelsOfDifferentCartsBeforeTheDatabaseAssignsIds() {
        val dir = tempFolder.newFolder("new-carts")
        val first = scan("one.p8.png", TestPng.pico8Cart(), dir)
        val otherCart = TestPng.pico8Cart(label = { x, y -> 0xFF000000.toInt() or (y shl 16) or x })
        val second = scan("two.P8.PNG", otherCart, dir)

        assertTrue(File(URI.create(first.cover!!)).isFile)
        assertTrue(File(URI.create(second.cover!!)).isFile)
        assertEquals(2, dir.listFiles()?.size)
    }

    @Test
    fun reindexSkipsLabelLookupForManualCoverAndNonCart() {
        val manual = game("game.p8.png").copy(coverFrontUrl = "file:///app/custom-covers/cover_7.abc.png")
        val untouched = pico8CoverForUpdate(manual, { true }) { error("Manual cover must bypass label extraction") }
        assertNull(untouched)
        assertNull(pico8CoverForUpdate(game("game.nes"), { error("Not a cartridge") }) { error("Not a cartridge") })
    }

    @Test
    fun reindexAddsAStoredLabelAndPreservesMetadataWhenArtIsMissing() {
        val existing = game("game.p8.png").copy(id = 7, coverFrontUrl = "https://example.test/cover.png")
        val label = scan(existing.fileName, TestPng.pico8Cart(), tempFolder.newFolder("art")).cover!!

        val refreshed = pico8CoverForUpdate(existing, { false }) { label }
        assertEquals(existing.copy(coverFrontUrl = label), refreshed)
        assertNull(pico8CoverForUpdate(existing, { false }) { null })
        assertNull(pico8CoverForUpdate(refreshed!!, { false }) { label })
    }

    @Test
    fun reindexDropsOnlyObsoleteGeneratedOrWholeCartCovers() {
        val existing = game("game.p8.png")
        val obsolete = listOf(existing.fileUri, "file:///app/pico8-art/label-a.png", "file:/app/zip-art/b/label.png")
        for (cover in obsolete) {
            val updated = pico8CoverForUpdate(existing.copy(coverFrontUrl = cover), { false }) { null }
            assertEquals(existing, updated)
        }
        val explicit = existing.copy(coverFrontUrl = "file:///roms/cover.png")
        assertNull(pico8CoverForUpdate(explicit, { false }) { null })
    }

    @Test
    fun ignoresCartWithBlankLabel() {
        val dir = tempFolder.newFolder("art")
        val cart =
            TestPng.rgba(TestPng.CART_WIDTH, TestPng.CART_HEIGHT) { x, y ->
                if (x in TestPng.LABEL_X until TestPng.LABEL_X + TestPng.LABEL_SIZE &&
                    y in TestPng.LABEL_Y until TestPng.LABEL_Y + TestPng.LABEL_SIZE
                ) {
                    val low = x % 4
                    0xFF1D2B53.toInt() or low or (low shl 8) or (low shl 16)
                } else {
                    0xFF1D2B53.toInt()
                }
            }

        val result = scan("game.p8.png", cart, dir)

        assertTrue(result.isEmpty)
        assertNull(result.cover)
    }

    @Test
    fun ignoresInvalidPng() {
        val dir = tempFolder.newFolder("art")

        val result = scan("game.p8.png", "not a png".toByteArray(), dir)

        assertTrue(result.isEmpty)
        assertNull(result.cover)
    }

    @Test
    fun ignoresNonPico8File() {
        val dir = tempFolder.newFolder("art")
        val cart = TestPng.pico8Cart()

        val result = scan("game.gba", cart, dir)

        assertTrue(result.isEmpty)
        assertNull(result.cover)
    }

    @Test
    fun replacesPreviousLabelForSameGame() {
        val dir = tempFolder.newFolder("art")
        val first =
            TestPng.pico8Cart(label = { x, y ->
                if ((x + y) % 2 ==
                    0
                ) {
                    0xFFFF004D.toInt()
                } else {
                    0xFF29ADFF.toInt()
                }
            })
        val second =
            TestPng.pico8Cart(label = { x, y ->
                if ((x - y) % 2 ==
                    0
                ) {
                    0xFF008761.toInt()
                } else {
                    0xFF7E2553.toInt()
                }
            })

        val firstResult = scan("game.p8.png", first, dir)
        val secondResult = scan("game.p8.png", second, dir)

        assertNotNull(firstResult.cover)
        assertNotNull(secondResult.cover)
        assertEquals(1, dir.listFiles()?.count { it.name.startsWith("label-") })
        assertTrue(secondResult.cover!!.endsWith(".png"))
        val decoded = Pico8Label.decode(File(URI.create(secondResult.cover)).readBytes())
        assertNotNull(decoded)
        assertEquals(0xFF008761.toInt(), decoded!!.pixels[0])
    }

    private fun scan(
        fileName: String,
        bytes: ByteArray,
        outputDir: File,
    ): FolderArtworkScanner.FolderArt {
        val game = game(fileName)
        return Pico8ArtScanner.find(
            game = game,
            readBytes = { readUri -> if (readUri == game.fileUri) bytes else null },
            outputDir = outputDir,
            toUri = { it.toURI().toString() },
        )
    }

    private fun game(fileName: String) =
        Game(
            fileName = fileName,
            fileUri = "file:///roms/$fileName",
            title = fileName,
            systemId = "pico8",
            developer = null,
            coverFrontUrl = null,
            lastIndexedAt = 0L,
        )
}
