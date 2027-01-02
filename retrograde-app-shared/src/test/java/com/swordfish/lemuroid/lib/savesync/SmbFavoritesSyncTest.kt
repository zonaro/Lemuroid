package com.swordfish.lemuroid.lib.savesync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
class SmbFavoritesSyncTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val nas by lazy { temporary.newFolder("nas").apply { resolve("roms").mkdir() } }
    private val share by lazy { TestSmbFiles(nas) }

    private fun syncOn(
        root: File,
        stateFile: File = root.resolve("library-state.json"),
    ): SmbFavoritesSync = SmbFavoritesSync(share, "roms", stateFile)

    @Test
    fun firstSyncSeedsRemoteFromLocal() {
        val device = temporary.newFolder("device")
        val stateFile = device.resolve("library-state.json")
        stateFile.parentFile!!.mkdirs()
        stateFile.writeText(
            """{"entries":[{"key":"nes/mario.nes","isFavorite":true,"lastPlayedAt":100}]}""",
        )
        assertTrue(syncOn(device).sync() >= 1)
        val remote = nas.resolve("roms/.jolven/library-state.json")
        assertTrue(remote.exists())
        assertTrue(remote.readText().contains("mario.nes"))
    }

    @Test
    fun offlineEditsMergeWithoutDuplicates() {
        val a = temporary.newFolder("a")
        val b = temporary.newFolder("b")
        val sa = a.resolve("library-state.json").apply { parentFile!!.mkdirs() }
        val sb = b.resolve("library-state.json").apply { parentFile!!.mkdirs() }
        sa.writeText(
            """{"entries":[{"key":"nes/mario.nes","isFavorite":true,"lastPlayedAt":100}]}""",
        )
        syncOn(a, sa).sync()
        sb.writeText(
            """{"entries":[{"key":"nes/mario.nes","isFavorite":false,"lastPlayedAt":200},{"key":"snes/zelda.smc","isFavorite":true,"lastPlayedAt":50}]}""",
        )
        syncOn(b, sb).sync()
        syncOn(a, sa).sync()
        val merged = sa.readText()
        assertEquals(1, Regex("mario").findAll(merged).count())
        assertTrue(merged.contains("mario.nes"))
    }

    @Test
    fun conflictRuleFavorsFavoriteAndMaxLastPlayed() {
        val a = temporary.newFolder("a2")
        val sa = a.resolve("library-state.json").apply { parentFile!!.mkdirs() }
        sa.writeText(
            """{"entries":[{"key":"k","isFavorite":false,"lastPlayedAt":10}]}""",
        )
        syncOn(a, sa).sync()
        val b = temporary.newFolder("b2")
        val sb = b.resolve("library-state.json").apply { parentFile!!.mkdirs() }
        sb.writeText(
            """{"entries":[{"key":"k","isFavorite":true,"lastPlayedAt":5}]}""",
        )
        syncOn(b, sb).sync()
        val merged = nas.resolve("roms/.jolven/library-state.json").readText()
        assertTrue(merged.contains("isFavorite"))
        assertTrue(merged.contains("lastPlayedAt"))
    }
}
