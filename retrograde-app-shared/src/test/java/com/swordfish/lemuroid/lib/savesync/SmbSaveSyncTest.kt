package com.swordfish.lemuroid.lib.savesync

import com.swordfish.lemuroid.lib.library.CoreID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FilterInputStream
import java.io.IOException

class SmbSaveSyncTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val nas by lazy { temporary.newFolder("nas").apply { resolve("roms").mkdir() } }
    private val share by lazy { TestSmbFiles(nas) }
    private val device by lazy { temporary.newFolder("device") }
    private val versions = mutableMapOf<String, String>()
    private val pending = mutableSetOf<String>()
    private val local get() = device.resolve("saves/quest.srm")
    private val remote get() = nas.resolve("roms/.jolven/saves/quest.srm")

    private fun sync(
        cores: Set<CoreID> = emptySet(),
        root: File = device,
        history: MutableMap<String, String> = versions,
    ) = SmbSaveSync(
        share,
        "roms",
        root.resolve("saves"),
        root.resolve("states"),
        root.resolve("state-previews"),
        history,
        pending,
    ).sync(cores)

    private fun File.put(text: String) {
        parentFile!!.mkdirs()
        writeText(text)
    }

    private fun assertNoParts() {
        assertFalse(temporary.root.walk().any { it.name.endsWith(".part") })
    }

    @Test
    fun syncsGameMemoryAcrossTwoDevicesWithoutMixingTitlesOrClocks() {
        local.put("level 1")
        device.resolve("saves/other.srm").put("other game")
        device.resolve("saves/nds/quest.srm").put("DS profile")
        device.resolve("saves/dsperate/quest.sav").put("DSperate profile")
        assertEquals(4, sync())
        val other = temporary.newFolder("second")
        val history = mutableMapOf<String, String>()
        assertEquals(4, sync(root = other, history = history))
        val second = other.resolve("saves/quest.srm")
        assertEquals("level 1", second.readText())
        assertEquals("DS profile", other.resolve("saves/nds/quest.srm").readText())
        assertEquals("DSperate profile", other.resolve("saves/dsperate/quest.sav").readText())
        second.put("level 2")
        second.setLastModified(1)
        assertEquals(1, sync(root = other, history = history))
        assertEquals(1, sync())
        assertEquals("level 2", local.readText())
        assertEquals("other game", device.resolve("saves/other.srm").readText())
        assertEquals(0, sync())
        assertNoParts()
    }

    @Test
    fun statesRequireASelectedCoreAndKeepSlotsMetadataAndPreviewsSeparate() {
        val state = "states/mgba/quest.gba.slot1"
        val auto = "states/mgba/quest.gba.state"
        val preview = "state-previews/mgba/quest.gba.slot1.jpg"
        device.resolve(state).put("slot data")
        device.resolve("$state.metadata").put("""{"diskIndex":1}""")
        device.resolve(auto).put("auto data")
        device.resolve(preview).put("preview data")
        device.resolve("states/gambatte/quest.gba.slot1").put("different core")
        assertEquals(0, sync())
        assertFalse(nas.resolve("roms/.jolven/states").exists())
        assertEquals(4, sync(setOf(CoreID.MGBA)))
        assertFalse(nas.resolve("roms/.jolven/states/gambatte").exists())
        val second = temporary.newFolder("second")
        assertEquals(0, sync(root = second))
        assertFalse(second.resolve(state).exists())
        assertEquals(4, sync(setOf(CoreID.MGBA), second, mutableMapOf()))
        for (path in listOf(state, "$state.metadata", auto, preview)) {
            assertEquals(device.resolve(path).readText(), second.resolve(path).readText())
        }
        assertFalse(second.resolve("states/gambatte").exists())
    }

    @Test
    fun divergingEditsKeepALocalConflictCopyAndConvergeOnNasContent() {
        local.put("baseline")
        sync()
        local.put("branch A")
        remote.put("branch B")
        remote.setLastModified(local.lastModified())
        assertEquals(1, sync())
        assertEquals("branch B", local.readText())
        assertEquals("branch B", remote.readText())
        assertEquals(0, sync())
        val backups =
            device
                .resolve("sync-previous")
                .walk()
                .filter { it.isFile }
                .toList()
        assertEquals("branch A", backups.single().readText())
        assertNoParts()
    }

    @Test
    fun firstConflictBacksUpLocalProgressAndAMissingCopyIsRestored() {
        local.put("device progress")
        remote.put("saved on NAS")
        assertEquals(1, sync())
        assertEquals("saved on NAS", local.readText())
        val backup = device.resolve("sync-previous").walk().single { it.isFile }
        assertEquals("device progress", backup.readText())
        assertTrue(local.delete())
        assertEquals(1, sync())
        assertEquals("saved on NAS", local.readText())
        remote.put("\u0000".repeat(256))
        assertEquals(1, sync())
        assertEquals("saved on NAS", remote.readText())
        assertNoParts()
    }

    @Test
    fun incompleteServerWriteIsDetectedEvenWhenTheStreamReportsSuccess() {
        local.put("original")
        sync()
        local.put("longer save")
        share.beforeUploadClose = {
            nas.walk().single { it.name.endsWith(".part") }.writeText("cut")
        }
        assertThrows(IOException::class.java) { sync() }
        assertEquals("original", remote.readText())
        assertNoParts()
        share.beforeUploadClose = {}
        assertEquals(1, sync())
        assertEquals("longer save", remote.readText())
    }

    @Test
    fun abortingAStateDownloadKeepsThePreviousSlotAndSkipsUnselectedCores() {
        val slot = "states/mgba/quest.gba.slot2"
        val deviceSlot = device.resolve(slot)
        val nasSlot = nas.resolve("roms/.jolven/$slot")
        deviceSlot.put("state before")
        sync(setOf(CoreID.MGBA))
        nasSlot.put("new remote state")
        share.transformRead = { source ->
            source.close()
            throw IOException("NAS offline")
        }
        assertEquals(0, sync(setOf(CoreID.GAMBATTE)))
        assertThrows(IOException::class.java) { sync(setOf(CoreID.MGBA)) }
        assertEquals("state before", deviceSlot.readText())
        assertNoParts()
        share.transformRead = { it }
        assertEquals(1, sync(setOf(CoreID.MGBA)))
        assertEquals("new remote state", deviceSlot.readText())
    }

    @Test
    fun offlineShareDoesNotAdvanceHistoryOrTreatMissingListingAsEmpty() {
        local.put("before")
        sync()
        local.put("next level")
        val before = versions.toMap()
        share.offline = true
        assertThrows(IOException::class.java) { sync() }
        assertEquals(before, versions)
        assertEquals("next level", local.readText())
        assertEquals("before", remote.readText())
        share.offline = false
        assertEquals(1, sync())
        assertEquals("next level", remote.readText())
        assertNoParts()
    }

    @Test
    fun interruptedUploadAndFailedFlushOrRenameNeverReplaceTheCommittedSave() {
        local.put("before")
        sync()
        val before = versions.toMap()
        local.put("new save".repeat(24000))
        listOf(share::interruptUpload, share::failClose, share::failRename).forEach { failure ->
            failure.set(true)
            assertThrows(IOException::class.java) { sync() }
            failure.set(false)
            assertEquals(before, versions)
            assertEquals("before", remote.readText())
            assertNoParts()
        }
        assertEquals(1, sync())
        assertEquals(local.readText(), remote.readText())
        assertNoParts()
    }

    @Test
    fun reconnectCleansOnlyTheInterruptedUploadOwnedByThisDevice() {
        local.put("before")
        sync()
        val other = remote.parentFile!!.resolve(".jolven-420aadd5-181e-4be7-b2a4-7d1a8606b193.part")
        other.put("still uploading")
        local.put("new save")
        share.beforeUploadClose = { share.offline = true }
        assertThrows(IOException::class.java) { sync() }
        assertEquals("before", remote.readText())
        val leftover = nas.resolve(pending.single().replace('\\', '/'))
        assertTrue(leftover.exists())
        share.offline = false
        share.beforeUploadClose = {}
        assertEquals(1, sync())
        assertEquals("new save", remote.readText())
        assertFalse(leftover.exists())
        assertTrue(pending.isEmpty())
        assertEquals("still uploading", other.readText())
    }

    @Test
    fun interruptedAndTruncatedDownloadsLeaveLocalBytesIntactUntilRetry() {
        local.put("original")
        sync()
        val before = versions.toMap()
        remote.put("large remote save".repeat(12000))
        for (silentEof in listOf(false, true)) {
            share.transformRead = { source ->
                object : FilterInputStream(source) {
                    var first = true

                    override fun read(
                        bytes: ByteArray,
                        offset: Int,
                        length: Int,
                    ): Int {
                        if (!first) {
                            if (silentEof) return -1
                            throw IOException("NAS disconnected")
                        }
                        first = false
                        return super.read(bytes, offset, minOf(35, length))
                    }
                }
            }
            assertThrows(IOException::class.java) { sync() }
            assertEquals(before, versions)
            assertEquals("original", local.readText())
            assertNoParts()
        }
        share.transformRead = { it }
        assertEquals(1, sync())
        assertEquals(remote.readText(), local.readText())
        assertNoParts()
    }

    @Test
    fun concurrentWriterWinsOverAnInFlightUpload() {
        local.put("before")
        sync()
        local.put("our edits")
        share.beforeUploadClose = { remote.put("another player") }
        assertThrows(IOException::class.java) { sync() }
        assertEquals("another player", remote.readText())
        assertEquals("our edits", local.readText())
        assertNoParts()
    }

    @Test
    fun concurrentEditWithSameLengthAndTimestampIsPreserved() {
        local.put("level 1")
        sync()
        val stamp = remote.lastModified()
        local.put("level 2")
        share.beforeUploadClose = {
            remote.put("level 3")
            assertTrue(remote.setLastModified(stamp))
        }
        assertThrows(IOException::class.java) { sync() }
        assertEquals("level 3", remote.readText())
        assertEquals("level 2", local.readText())
        assertNoParts()
    }

    @Test
    fun identicalStatesDoNotNeedALocalTemporaryFile() {
        val path = "states/mgba/quest.gba.slot2"
        val state = device.resolve(path)
        state.put("state".repeat(30000))
        sync(setOf(CoreID.MGBA))
        var compared = false
        share.transformRead = {
            compared = true
            assertNoParts()
            it
        }
        assertEquals(0, sync(setOf(CoreID.MGBA)))
        assertTrue(compared)
    }

    @Test
    fun localWriteDuringFlushAbortsTheRenameAndRetriesWithFreshBytes() {
        local.put("before")
        sync()
        val before = versions.toMap()
        local.put("candidate")
        share.beforeUploadClose = { local.put("newest progress") }
        assertThrows(IOException::class.java) { sync() }
        assertEquals(before, versions)
        assertEquals("before", remote.readText())
        assertNoParts()
        share.beforeUploadClose = {}
        assertEquals(1, sync())
        assertEquals("newest progress", remote.readText())
    }

    @Test
    fun pendingAtomicFileWriteCannotReplaceTheLastCommittedMemory() {
        local.put("interrupted write")
        File("$local.bak").put("committed")
        remote.put("NAS version")
        assertEquals(0, sync())
        assertEquals("committed", File("$local.bak").readText())
        assertEquals("NAS version", remote.readText())
        assertTrue(versions.isEmpty())
    }

    @Test
    fun skipsUnrelatedFilesPartialCopiesAndBlankMemory() {
        val saves = device.resolve("saves")
        for (name in listOf(".hidden.srm", "game.srm.new", "game.srm.part", "old.sync-conflict-1.srm", "rom.zip")) {
            saves.resolve(name).put("unmanaged")
        }
        saves.resolve("zero.srm").put("\u0000".repeat(1024))
        saves.resolve("saves-previous/old.srm").put("private file")
        remote.parentFile!!.resolve("..\\escape.srm").put("unsafe name")
        remote.parentFile!!.resolve(".other.part").put("incomplete")
        assertEquals(0, sync())
        assertTrue(remote.parentFile!!.listFiles()!!.none { it.name == "zero.srm" })
        assertFalse(saves.resolve("..\\escape.srm").exists())
        assertFalse(device.resolve("escape.srm").exists())
        assertTrue(versions.isEmpty())
    }
}
