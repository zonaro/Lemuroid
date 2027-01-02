package com.swordfish.lemuroid.lib.library.covers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FolderArtworkScannerTest {
    private fun entries(vararg names: String) = names.map { it to "file:///roms/$it" }

    @Test
    fun singleGameFolderDetectsPngJpgAndWebp() {
        val result =
            FolderArtworkScanner.resolve(
                entries("Chrono Trigger.sfc", "cover.png", "screen.WEBP"),
                "Chrono Trigger",
                "sfc",
            )
        assertEquals("file:///roms/cover.png", result.cover)
        assertEquals("file:///roms/screen.WEBP", result.screen)
    }

    @Test
    fun m3uFolderWithDiscsIsNotAmbiguous() {
        val result =
            FolderArtworkScanner.resolve(
                entries("Final Fantasy VII.m3u", "disc1.chd", "disc2.chd", "cover.jpg", "screen.jpeg"),
                "Final Fantasy VII",
                "m3u",
            )
        assertEquals("file:///roms/cover.jpg", result.cover)
        assertEquals("file:///roms/screen.jpeg", result.screen)
    }

    @Test
    fun ambiguousFolderIgnoresGenericNames() {
        val result =
            FolderArtworkScanner.resolve(
                entries("Game A.nes", "Game B.nes", "cover.png", "screen.png"),
                "Game A",
                "nes",
            )
        assertNull(result.cover)
        assertNull(result.screen)
    }

    @Test
    fun ambiguousFolderAcceptsGameQualifiedNames() {
        val result =
            FolderArtworkScanner.resolve(
                entries(
                    "Game A.nes",
                    "Game B.nes",
                    "cover.png",
                    "Game A-cover.webp",
                    "Game A_screen.jpg",
                    "Game B-cover.png",
                ),
                "Game A",
                "nes",
            )
        assertEquals("file:///roms/Game A-cover.webp", result.cover)
        assertEquals("file:///roms/Game A_screen.jpg", result.screen)
    }

    @Test
    fun gameNamedImageIsCoverInAmbiguousFolder() {
        val result =
            FolderArtworkScanner.resolve(
                entries("Game A.nes", "Game B.nes", "cover.png", "Game A.png"),
                "Game A",
                "nes",
            )
        assertEquals("file:///roms/Game A.png", result.cover)
        assertNull(result.screen)
    }

    @Test
    fun unsupportedExtensionsAreIgnored() {
        val result =
            FolderArtworkScanner.resolve(
                entries("Game.nes", "cover.bmp", "screen.gif"),
                "Game",
                "nes",
            )
        assertNull(result.cover)
        assertNull(result.screen)
    }

    @Test
    fun coverAndScreenNeverPointToSameFile() {
        val result =
            FolderArtworkScanner.resolve(
                entries("Game.nes", "cover.png"),
                "Game",
                "nes",
            )
        assertEquals("file:///roms/cover.png", result.cover)
        assertNull(result.screen)
    }

    @Test
    fun uppercaseExtensionsAndNamesMatchCaseInsensitively() {
        val result =
            FolderArtworkScanner.resolve(
                entries("Game.NES", "COVER.PNG", "Screen.JPG"),
                "Game",
                "nes",
            )
        assertEquals("file:///roms/COVER.PNG", result.cover)
        assertEquals("file:///roms/Screen.JPG", result.screen)
    }

    @Test
    fun pico8FolderWithMultipleCartsIsAmbiguous() {
        val result =
            FolderArtworkScanner.resolve(
                entries("game.p8.png", "other.p8.png", "cover.png"),
                "game",
                "p8.png",
            )
        assertNull(result.cover)
        assertNull(result.screen)
    }

    @Test
    fun singlePico8CartFolderAcceptsGenericCover() {
        val result =
            FolderArtworkScanner.resolve(
                entries("game.p8.png", "cover.png"),
                "game",
                "p8.png",
            )
        assertEquals("file:///roms/cover.png", result.cover)
    }

    @Test
    fun cartIsNeverUsedAsAnOrdinaryImageAndTextCartsAlsoCountAsGames() {
        val result =
            FolderArtworkScanner.resolve(
                entries("Game.P8.PNG", "Other.p8", "cover.png", "screen.jpg", "Game-cover.webp"),
                "game",
                "p8.png",
            )
        assertEquals("file:///roms/Game-cover.webp", result.cover)
        assertNull(result.screen)
        assertNull(FolderArtworkScanner.resolve(entries("Game.p8.png"), "Game.p8", "nes").cover)
    }
}
