package com.swordfish.lemuroid.lib.savesync

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
class LibrarySyncRepositoryTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val nas by lazy { temporary.newFolder("nas").apply { resolve("roms").mkdir() } }
    private val share by lazy { TestSmbFiles(nas) }

    private data class FakeGame(
        val key: String,
        var isFavorite: Boolean,
        var lastPlayedAt: Long?,
    )

    private class FakeStore(
        var games: MutableMap<String, FakeGame>,
    ) : LibrarySyncStore {
        override suspend fun snapshot(): SmbFavoritesSync.State =
            SmbFavoritesSync.State(
                games.values.map { SmbFavoritesSync.Entry(it.key, it.isFavorite, it.lastPlayedAt) },
            )

        override suspend fun apply(state: SmbFavoritesSync.State): Int {
            var changed = 0
            for (entry in state.entries) {
                val game = games[entry.key] ?: continue
                val favorite = game.isFavorite || entry.isFavorite
                val last = maxOf(game.lastPlayedAt ?: 0L, entry.lastPlayedAt ?: 0L).takeIf { it > 0L }
                if (favorite == game.isFavorite && last == game.lastPlayedAt) continue
                game.isFavorite = favorite
                game.lastPlayedAt = last
                changed++
            }
            return changed
        }

        override suspend fun setFavorite(
            key: String,
            isFavorite: Boolean,
        ) {
            games[key] = games.getValue(key).copy(isFavorite = isFavorite)
        }

        override suspend fun setLastPlayedAt(
            key: String,
            timestamp: Long,
        ) {
            games[key] = games.getValue(key).copy(lastPlayedAt = timestamp)
        }
    }

    private fun syncFor(root: File) = SmbFavoritesSync(share, "roms", root.resolve("library-state.json"))

    @Test
    fun applyMergeRaisesFavoriteAndLastPlayedWithoutAddingRemoteGames() {
        runBlocking {
            val store =
                FakeStore(
                    mutableMapOf(
                        "local" to FakeGame("local", false, 100L),
                        "keep" to FakeGame("keep", true, 300L),
                    ),
                )
            val merged =
                SmbFavoritesSync.State(
                    listOf(
                        SmbFavoritesSync.Entry("local", true, 200L),
                        SmbFavoritesSync.Entry("keep", false, 50L),
                        SmbFavoritesSync.Entry("remote-only", true, 999L),
                    ),
                )
            assertEquals(1, store.apply(merged))
            assertEquals(true, store.games.getValue("local").isFavorite)
            assertEquals(200L, store.games.getValue("local").lastPlayedAt)
            assertEquals(true, store.games.getValue("keep").isFavorite)
            assertEquals(300L, store.games.getValue("keep").lastPlayedAt)
            assertFalse(store.games.containsKey("remote-only"))
        }
    }

    @Test
    fun mutationsExportAndSyncApplyToStore() =
        runBlocking {
            val device = temporary.newFolder("device")
            val sync = syncFor(device)
            val store =
                FakeStore(
                    mutableMapOf(
                        "nes/mario.nes" to FakeGame("nes/mario.nes", false, 50L),
                    ),
                )
            val repository = LibrarySyncRepository(sync, store)

            repository.toggleFavorite("nes/mario.nes", true)
            assertTrue(store.games.getValue("nes/mario.nes").isFavorite)

            repository.markPlayed("nes/mario.nes", 1000L)
            assertEquals(1000L, store.games.getValue("nes/mario.nes").lastPlayedAt)

            repository.toggleFavorite("nes/mario.nes", false)
            assertFalse(store.games.getValue("nes/mario.nes").isFavorite)
        }

    @Test
    fun removalWinsOverStaleFavoriteAndDoesNotResurrectOnReconnect() {
        val a = temporary.newFolder("a")
        val b = temporary.newFolder("b")
        val syncA = syncFor(a)
        val syncB = syncFor(b)

        syncB.saveLocalState(
            SmbFavoritesSync.State(listOf(SmbFavoritesSync.Entry("k", true, 50L, 100L))),
        )
        syncB.sync()

        syncA.saveLocalState(
            SmbFavoritesSync.State(listOf(SmbFavoritesSync.Entry("k", false, 80L, 200L))),
        )
        syncA.sync()
        assertFalse(
            syncA
                .loadLocalState()
                .entries
                .first { it.key == "k" }
                .isFavorite,
        )

        syncB.sync()
        assertFalse(
            syncB
                .loadLocalState()
                .entries
                .first { it.key == "k" }
                .isFavorite,
        )
    }

    @Test
    fun localExportWritesStoreStateAndReconnectKeepsOneEntryPerGame() {
        runBlocking {
            val device = temporary.newFolder("device")
            val sync = syncFor(device)
            val store = FakeStore(mutableMapOf("nes/mario.nes" to FakeGame("nes/mario.nes", true, 100L)))
            val repository = LibrarySyncRepository(sync, store)

            repository.exportLocal()
            val exported = device.resolve("library-state.json").readText()
            assertTrue(exported.contains("mario.nes"))
            assertTrue(exported.contains("\"isFavorite\": true") || exported.contains("\"isFavorite\":true"))

            // Remote already has the same game from another device; reconnecting must not duplicate it.
            val remote = nas.resolve("roms/.jolven/library-state.json")
            remote.parentFile!!.mkdirs()
            remote.writeText(
                """{"entries":[{"key":"nes/mario.nes","isFavorite":false,"lastPlayedAt":50},{"key":"snes/zelda.smc","isFavorite":true,"lastPlayedAt":10}]}""",
            )
            val changed = repository.sync()
            assertEquals(0, changed)
            val merged = device.resolve("library-state.json").readText()
            assertEquals(1, Regex("mario").findAll(merged).count())
            assertTrue(merged.contains("zelda.smc"))
            assertTrue(merged.contains("lastPlayedAt"))
        }
    }
}
