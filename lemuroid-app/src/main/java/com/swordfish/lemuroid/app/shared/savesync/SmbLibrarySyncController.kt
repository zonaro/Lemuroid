package com.swordfish.lemuroid.app.shared.savesync

import android.content.Context
import com.swordfish.lemuroid.lib.library.db.dao.GameDao
import com.swordfish.lemuroid.lib.savesync.LibrarySyncController
import com.swordfish.lemuroid.lib.savesync.LibrarySyncRepository
import com.swordfish.lemuroid.lib.savesync.RoomLibrarySyncStore
import com.swordfish.lemuroid.lib.savesync.SmbFavoritesSync
import com.swordfish.lemuroid.lib.storage.smb.SmbConfigStore
import com.swordfish.lemuroid.lib.storage.smb.SmbShare
import java.io.File
import java.io.IOException

/** Opens the configured SMB share per operation and applies the merged result to Room. */
class SmbLibrarySyncController(
    context: Context,
    private val dao: GameDao,
) : LibrarySyncController {
    private val configStore = SmbConfigStore(context)
    private val stateFile = File(context.filesDir, "library-state.json")

    private suspend fun <T> withSync(block: suspend (SmbFavoritesSync) -> T): T {
        val config = configStore.load()?.takeIf { it.isValid() } ?: throw IOException("SMB folder unavailable")
        return SmbShare.open(config).use { share ->
            block(SmbFavoritesSync(share, config.folder, stateFile))
        }
    }

    override suspend fun toggleFavorite(
        key: String,
        isFavorite: Boolean,
    ) {
        withSync { sync ->
            LibrarySyncRepository(sync, RoomLibrarySyncStore(dao)).toggleFavorite(key, isFavorite)
        }
    }

    override suspend fun markPlayed(
        key: String,
        timestamp: Long,
    ) {
        withSync { sync ->
            LibrarySyncRepository(sync, RoomLibrarySyncStore(dao)).markPlayed(key, timestamp)
        }
    }

    override suspend fun sync() {
        withSync { sync ->
            LibrarySyncRepository(sync, RoomLibrarySyncStore(dao)).sync()
        }
    }
}
