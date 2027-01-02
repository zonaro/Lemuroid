package com.swordfish.lemuroid.lib.savesync

/**
 * Coordinates SMB library sync and the local Room data.
 *
 * On sync it merges the local JSON with the remote JSON using the shared rule, writes the merged
 * document back to both, then applies it locally. Local mutations are exported into the local
 * document before the next merge so the other device receives them.
 */
class LibrarySyncRepository(
    private val sync: SmbFavoritesSync,
    private val store: LibrarySyncStore,
) {
    suspend fun sync(): Int {
        val merged = sync.mergeStates(sync.loadLocalState(), sync.loadRemoteState())
        sync.saveLocalState(merged)
        sync.writeRemoteState(merged)
        return store.apply(merged)
    }

    suspend fun exportLocal() {
        sync.saveLocalState(store.snapshot())
    }

    suspend fun toggleFavorite(
        key: String,
        isFavorite: Boolean,
    ) {
        store.setFavorite(key, isFavorite)
        upsertLocal(key, isFavorite)
        sync()
    }

    suspend fun markPlayed(
        key: String,
        timestamp: Long,
    ) {
        store.setLastPlayedAt(key, timestamp)
        val favorite =
            store
                .snapshot()
                .entries
                .firstOrNull { it.key == key }
                ?.isFavorite ?: false
        upsertLocal(key, favorite, timestamp)
        sync()
    }

    private suspend fun upsertLocal(
        key: String,
        isFavorite: Boolean,
        lastPlayedAt: Long? = null,
    ) {
        val state = sync.loadLocalState()
        val existing = state.entries.firstOrNull { it.key == key }
        val entry =
            SmbFavoritesSync.Entry(
                key = key,
                isFavorite = isFavorite,
                lastPlayedAt = lastPlayedAt ?: existing?.lastPlayedAt,
                updatedAt = System.currentTimeMillis(),
            )
        sync.saveLocalState(
            SmbFavoritesSync.State(state.entries.filterNot { it.key == key } + entry),
        )
    }
}
