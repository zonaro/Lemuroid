// From soujoaomoraes/Cartridge (GPL-3.0), see CARTRIDGE.md
package com.swordfish.lemuroid.app.mobile.feature.launcher

import com.swordfish.lemuroid.lib.library.covers.FolderArtworkScanner
import com.swordfish.lemuroid.lib.library.covers.ZipArtworkScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private const val BOX =
    "https://thumbnails.libretro.com/Nintendo%20-%20Super%20Nintendo%20Entertainment%20System/" +
        "Named_Boxarts/Chrono%20Trigger%20(USA).png"

class LauncherArtTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun titleSwapsFolder() = assertEquals(BOX.replace("/Named_Boxarts/", "/Named_Titles/"), LauncherArt.title(BOX))

    @Test
    fun snapSwapsFolder() = assertEquals(BOX.replace("/Named_Boxarts/", "/Named_Snaps/"), LauncherArt.snap(BOX))

    @Test
    fun coverIsUnchanged() = assertEquals(BOX, LauncherArt.cover(BOX))

    @Test
    fun customCoverIsKept() {
        val f = "file:///storage/emulated/0/capa.png"
        assertEquals(f, LauncherArt.title(f))
        assertEquals(f, LauncherArt.snap(f))
    }

    @Test
    fun contentUriIsKept() = assertEquals("content://x/y", LauncherArt.title("content://x/y"))

    @Test
    fun nullStaysNull() {
        assertNull(LauncherArt.title(null))
        assertNull(LauncherArt.snap(null))
        assertNull(LauncherArt.cover(null))
    }

    @Test
    fun blankIsNull() = assertNull(LauncherArt.title("  "))

    @Test
    fun bigArtFallsBackToCover() = assertEquals(listOf(LauncherArt.title(BOX), BOX), LauncherArt.bigArt(BOX))

    @Test
    fun tileArtFallsBackToCover() = assertEquals(listOf(LauncherArt.snap(BOX), BOX), LauncherArt.tileArt(BOX))

    @Test
    fun customCoverHasSingleCandidate() =
        assertEquals(listOf("file:///capa.png"), LauncherArt.bigArt("file:///capa.png"))

    @Test
    fun nullCoverHasNoCandidates() = assertEquals(emptyList<String>(), LauncherArt.tileArt(null))

    @Test
    fun javaIconIsNotStretchedAsBigArt() {
        // O ícone de um jogo Java (32 px) ampliado ficava todo quadriculado: no lugar, o wallpaper do console.
        val icon = "file:///data/user/0/app/files/cartridge-java-icones/abc.png"
        assertEquals(emptyList<String>(), LauncherArt.bigArt(icon))
        assertEquals(listOf(icon), LauncherArt.tileArt(icon))
        assertEquals(icon, LauncherArt.cover(icon))
    }

    @Test
    fun localCoverAndScreenTakePrecedenceOverDerivedUrls() {
        val local =
            FolderArtworkScanner.FolderArt(
                cover = "file:///roms/cover.png",
                screen = "file:///roms/screen.webp",
            )
        val expected = listOf(local.screen, local.cover)
        assertEquals(expected, LauncherArt.bigArtCandidates(BOX, local))
        assertEquals(expected, LauncherArt.tileArtCandidates(BOX, local))
    }

    @Test
    fun localScreenFallsBackToRemoteCover() {
        val local = FolderArtworkScanner.FolderArt(screen = "file:///roms/screen.jpg")
        assertEquals(listOf(local.screen, LauncherArt.title(BOX), BOX), LauncherArt.bigArtCandidates(BOX, local))
        assertEquals(listOf(local.screen, LauncherArt.snap(BOX), BOX), LauncherArt.tileArtCandidates(BOX, local))
    }

    @Test
    fun manualCoverHasPriorityOverLocalArt() {
        val manual = "file:///data/user/0/app/files/custom-covers/cover_1.abc.png"
        val local = FolderArtworkScanner.FolderArt(cover = "file:///roms/cover.png", screen = "file:///roms/screen.jpg")
        assertEquals(listOf(manual), LauncherArt.bigArtCandidates(BOX, local, manual))
        assertEquals(listOf(manual), LauncherArt.tileArtCandidates(BOX, local, manual))
    }

    @Test
    fun manualCoverBeatsPico8Label() {
        val manual = "file:///data/user/0/app/files/custom-covers/cover_1.abc.png"
        val local = FolderArtworkScanner.FolderArt(cover = "file:///roms/game-label.png")
        assertEquals(listOf(manual), LauncherArt.bigArtCandidates(BOX, local, manual))
        assertEquals(listOf(manual), LauncherArt.tileArtCandidates(BOX, local, manual))
    }

    @Test
    fun javaIconHasNoBigArtEvenWithFolderScreen() {
        val icon = "file:///data/user/0/app/files/cartridge-java-icones/abc.png"
        val local = FolderArtworkScanner.FolderArt(screen = "file:///roms/screen.png")
        assertEquals(emptyList<String>(), LauncherArt.bigArtCandidates(icon, local))
        assertEquals(listOf(local.screen, icon), LauncherArt.tileArtCandidates(icon, local))
    }

    @Test
    fun zipArtworkIsUsedByLauncherAndManualCoverWins() {
        val zip = tempFolder.newFile("Chrono Trigger.zip")
        ZipOutputStream(FileOutputStream(zip)).use { output ->
            listOf(
                "Chrono Trigger.sfc" to "rom",
                "cover.png" to "cover-bytes",
                "screen.webp" to "screen-bytes",
            ).forEach { (name, content) ->
                output.putNextEntry(ZipEntry(name))
                output.write(content.toByteArray())
                output.closeEntry()
            }
        }
        val zipArt =
            ZipArtworkScanner.scanZip(zip, "Chrono Trigger.sfc", "sfc", tempFolder.newFolder("art"))
        val expected = listOf(zipArt.screen, zipArt.cover)
        assertEquals(expected, LauncherArt.bigArtCandidates(BOX, zipArt))
        assertEquals(expected, LauncherArt.tileArtCandidates(BOX, zipArt))

        val manual = "file:///data/user/0/app/files/custom-covers/cover_1.abc.png"
        assertEquals(listOf(manual), LauncherArt.bigArtCandidates(BOX, zipArt, manual))
        assertEquals(listOf(manual), LauncherArt.tileArtCandidates(BOX, zipArt, manual))
    }

    @Test
    fun invalidZipFallsBackToDerivedArt() {
        val corrupt = tempFolder.newFile("broken.zip")
        corrupt.writeText("not a zip")
        val zipArt =
            ZipArtworkScanner.scanZip(corrupt, "Game.nes", "nes", tempFolder.newFolder("art"))
        assertEquals(LauncherArt.bigArt(BOX), LauncherArt.bigArtCandidates(BOX, zipArt))
        assertEquals(LauncherArt.tileArt(BOX), LauncherArt.tileArtCandidates(BOX, zipArt))
    }
}
