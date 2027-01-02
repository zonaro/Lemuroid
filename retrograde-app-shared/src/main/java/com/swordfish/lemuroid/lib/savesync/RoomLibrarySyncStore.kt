package com.swordfish.lemuroid.lib.savesync

import com.swordfish.lemuroid.lib.library.db.dao.GameDao
import com.swordfish.lemuroid.lib.library.db.entity.Game

/**
 * Room-backed [LibrarySyncStore]. Applies merged favorites/lastPlayedAt by matching the stable
 * system/file key and only ever raising lastPlayedAt or adding favorites, so local progress made
 * after the last sync is not downgraded.
 */
class RoomLibrarySyncStore(
    private val dao: GameDao,
) : LibrarySyncStore {
    override suspend fun snapshot(): SmbFavoritesSync.State =
        SmbFavoritesSync.State(dao.selectAll().map { it.toEntry() })

    override suspend fun setFavorite(
        key: String,
        isFavorite: Boolean,
    ) {
        val game = dao.selectAll().firstOrNull { it.key() == key } ?: return
        dao.update(game.copy(isFavorite = isFavorite))
    }

    override suspend fun setLastPlayedAt(
        key: String,
        timestamp: Long,
    ) {
        val game = dao.selectAll().firstOrNull { it.key() == key } ?: return
        dao.update(game.copy(lastPlayedAt = timestamp))
    }

    override suspend fun apply(state: SmbFavoritesSync.State): Int {
        val local = dao.selectAll().associateBy { it.key() }
        var changed = 0
        for (entry in state.entries) {
            val game = local[entry.key] ?: continue
            val favorite = game.isFavorite || entry.isFavorite
            val lastPlayedAt = maxOf(game.lastPlayedAt ?: 0L, entry.lastPlayedAt ?: 0L).takeIf { it > 0L }
            if (favorite == game.isFavorite && lastPlayedAt == game.lastPlayedAt) continue
            dao.update(game.copy(isFavorite = favorite, lastPlayedAt = lastPlayedAt))
            changed++
        }
        return changed
    }

    private fun Game.key() = "$systemId/$fileName"

    private fun Game.toEntry() =
        SmbFavoritesSync.Entry(
            key = "$systemId/$fileName",
            isFavorite = isFavorite,
            lastPlayedAt = lastPlayedAt,
        )
}
