package com.swordfish.lemuroid.lib.saves

import com.swordfish.lemuroid.lib.library.db.entity.Game
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SavesManagerDsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun game(
        fileName: String,
        systemId: String,
    ) = Game(
        id = 0,
        fileName = fileName,
        fileUri = "",
        title = fileName,
        systemId = systemId,
        developer = null,
        coverFrontUrl = null,
        lastIndexedAt = 0L,
    )

    private fun savesManager(
        saves: File,
        location: DsSaveLocation,
    ) = SavesManager(
        savesDirectoryProvider = { saves },
        dsSaveLocation = { location },
        readSave = { file -> file.takeIf { it.isFile && it.length() > 0L }?.readBytes() },
        writeSave = { file, data -> file.writeBytes(data) },
    )

    private fun write(
        file: File,
        text: String,
    ) {
        file.parentFile?.mkdirs()
        file.writeBytes(text.toByteArray())
    }

    @Test
    fun `dsperate profile maps nds saves to dsperate game sav`() {
        val saves = temp.newFolder("saves")
        val manager = savesManager(saves, DsSaveLocation.DSPERATE)
        val data = "progress".toByteArray()

        runBlocking {
            manager.setSaveRAM(game("Game.nds", "nds"), data)
            assertTrue(File(saves, "dsperate/Game.sav").isFile)
            assertFalse(File(saves, "Game.srm").exists())
            assertArrayEquals(data, manager.getSaveRAM(game("Game.nds", "nds"))!!)
        }
    }

    @Test
    fun `default and folder profiles keep their ds layouts`() {
        val saves = temp.newFolder("saves")
        val data = "progress".toByteArray()

        runBlocking {
            savesManager(saves, DsSaveLocation.DEFAULT)
                .setSaveRAM(game("Game.nds", "nds"), data)
            assertTrue(File(saves, "Game.srm").isFile)
            assertFalse(File(saves, "dsperate/Game.sav").exists())

            savesManager(saves, DsSaveLocation.FOLDER)
                .setSaveRAM(game("Game.nds", "nds"), data)
            assertTrue(File(saves, "nds/Game.srm").isFile)
            assertFalse(File(saves, "dsperate/Game.sav").exists())
        }
    }

    @Test
    fun `ds profile leaves non ds saves at the root`() {
        val saves = temp.newFolder("saves")
        val manager = savesManager(saves, DsSaveLocation.DSPERATE)
        val data = "progress".toByteArray()

        runBlocking {
            manager.setSaveRAM(game("Game.gba", "gba"), data)
            assertTrue(File(saves, "Game.srm").isFile)
            assertFalse(File(saves, "dsperate/Game.sav").exists())
            assertFalse(File(saves, "nds/Game.srm").exists())
        }
    }

    @Test
    fun `newest non blank ds save wins across locations`() {
        val saves = temp.newFolder("saves")
        val manager = savesManager(saves, DsSaveLocation.DEFAULT)
        val game = game("Game.nds", "nds")

        runBlocking {
            val root = File(saves, "Game.srm")
            val folder = File(saves, "nds/Game.srm")
            write(root, "older")
            root.setLastModified(1000L)
            write(folder, "newer")
            folder.setLastModified(2000L)
            assertArrayEquals("newer".toByteArray(), manager.getSaveRAM(game))

            root.writeBytes(ByteArray(16) { 0 })
            root.setLastModified(3000L)
            assertArrayEquals("newer".toByteArray(), manager.getSaveRAM(game))
        }
    }

    @Test
    fun `ds profile reads a newer root save but keeps writing dsperate`() {
        val saves = temp.newFolder("saves")
        val manager = savesManager(saves, DsSaveLocation.DSPERATE)
        val game = game("Game.nds", "nds")

        runBlocking {
            val dsperate = File(saves, "dsperate/Game.sav")
            val root = File(saves, "Game.srm")
            write(dsperate, "older")
            dsperate.setLastModified(1000L)
            write(root, "newer")
            root.setLastModified(2000L)
            assertArrayEquals("newer".toByteArray(), manager.getSaveRAM(game))

            manager.setSaveRAM(game, "new write".toByteArray())
            assertEquals("new write", File(saves, "dsperate/Game.sav").readText())
            assertEquals("newer", File(saves, "Game.srm").readText())
        }
    }

    @Test
    fun `ds profile reads a legacy nds save and writes the new location`() {
        val saves = temp.newFolder("saves")
        val manager = savesManager(saves, DsSaveLocation.DSPERATE)
        val game = game("Game.nds", "nds")

        runBlocking {
            write(File(saves, "nds/Game.srm"), "legacy")
            assertArrayEquals("legacy".toByteArray(), manager.getSaveRAM(game))

            manager.setSaveRAM(game, "new".toByteArray())
            assertEquals("new", File(saves, "dsperate/Game.sav").readText())
            assertEquals("legacy", File(saves, "nds/Game.srm").readText())
        }
    }

    @Test
    fun `missing ds save is reported as absent`() {
        val saves = temp.newFolder("saves")
        val manager = savesManager(saves, DsSaveLocation.DSPERATE)
        val game = game("Game.nds", "nds")

        runBlocking {
            assertNull(manager.getSaveRAM(game))
            assertFalse(manager.getSaveRAMInfo(game).exists)
        }
    }

    @Test
    fun `ds profile candidate order prefers the active location then legacy ones`() {
        val saves = temp.newFolder("saves")

        assertEquals(
            listOf(
                File(saves, "dsperate/Game.sav"),
                File(saves, "Game.srm"),
                File(saves, "nds/Game.srm"),
            ),
            DsSavePaths.candidates(saves, "Game.nds", "nds", DsSaveLocation.DSPERATE),
        )
        assertEquals(
            listOf(
                File(saves, "nds/Game.srm"),
                File(saves, "Game.srm"),
                File(saves, "dsperate/Game.sav"),
            ),
            DsSavePaths.candidates(saves, "Game.nds", "nds", DsSaveLocation.FOLDER),
        )
        assertEquals(
            listOf(
                File(saves, "Game.srm"),
                File(saves, "nds/Game.srm"),
                File(saves, "dsperate/Game.sav"),
            ),
            DsSavePaths.candidates(saves, "Game.nds", "nds", DsSaveLocation.DEFAULT),
        )
        assertEquals(
            listOf(File(saves, "Game.srm")),
            DsSavePaths.candidates(saves, "Game.gba", "gba", DsSaveLocation.DSPERATE),
        )
    }

    @Test
    fun `round trip keeps a save newer than the automatic state`() {
        val saves = temp.newFolder("saves")
        val remote = temp.newFolder("remote")
        val states = temp.newFolder("states")
        val trash = temp.newFolder("save-sync-trash")
        val manager = savesManager(saves, DsSaveLocation.DSPERATE)
        val game = game("Game.nds", "nds")
        val localSave = File(saves, "dsperate/Game.sav")
        val remoteSave = File(remote, "dsperate/Game.sav")
        val autoState = File(states, "melonds/Game.auto.state")

        runBlocking {
            manager.setSaveRAM(game, "old".toByteArray())
        }
        assertTrue(localSave.isFile)

        // The other device has a newer save and the folder sync pulled it to the DS path.
        remoteSave.parentFile?.mkdirs()
        remoteSave.writeBytes("newer".toByteArray())
        localSave.writeBytes(remoteSave.readBytes())

        // An older auto state would be resumed and overwrite the save that was just pulled.
        autoState.parentFile?.mkdirs()
        autoState.writeBytes("old state".toByteArray())

        val moved = AutoStateMover.moveAside(states, listOf(localSave), emptySet(), trash)
        assertEquals(listOf(autoState), moved)
        assertFalse(autoState.exists())
        val trashed =
            trash
                .walkTopDown()
                .single { it.isFile && it.name == "Game.auto.state" }
        assertEquals("old state", trashed.readText())

        // Pushing the pulled save back keeps the newer content on both sides.
        remoteSave.writeBytes(localSave.readBytes())
        assertArrayEquals("newer".toByteArray(), remoteSave.readBytes())
        assertArrayEquals("newer".toByteArray(), localSave.readBytes())
        assertArrayEquals("newer".toByteArray(), runBlocking { manager.getSaveRAM(game) })
    }

    @Test
    fun `auto state mover leaves synced cores and unrelated games alone`() {
        val saves = temp.newFolder("saves")
        val states = temp.newFolder("states")
        val trash = temp.newFolder("save-sync-trash")
        val syncedState = File(states, "melonds/Game.auto.state")
        val unrelatedState = File(states, "melonds/Other.auto.state")
        syncedState.parentFile?.mkdirs()
        syncedState.writeBytes("synced".toByteArray())
        unrelatedState.parentFile?.mkdirs()
        unrelatedState.writeBytes("other".toByteArray())

        val moved =
            AutoStateMover.moveAside(
                statesDirectory = states,
                pulledSaves = listOf(File(saves, "dsperate/Game.sav")),
                syncedStateCoreNames = setOf("melonds"),
                trashDirectory = trash,
            )

        assertTrue(moved.isEmpty())
        assertTrue(syncedState.isFile)
        assertTrue(unrelatedState.isFile)
    }
}
