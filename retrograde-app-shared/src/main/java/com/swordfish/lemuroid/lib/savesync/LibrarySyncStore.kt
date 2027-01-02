package com.swordfish.lemuroid.lib.savesync

/**
 * Local data source for favorites and Continue Playing. Implemented by the Room-backed store; the
 * sync core only sees this interface so it stays unit-testable.
 */
interface LibrarySyncStore {
    suspend fun snapshot(): SmbFavoritesSync.State

    /**
     * Applies a merged state to local data. Returns the number of games changed. Implementations
     * must never lower a newer local lastPlayedAt and must not add entries that are not local.
     */
    suspend fun apply(state: SmbFavoritesSync.State): Int

    suspend fun setFavorite(
        key: String,
        isFavorite: Boolean,
    )

    suspend fun setLastPlayedAt(
        key: String,
        timestamp: Long,
    )
}
