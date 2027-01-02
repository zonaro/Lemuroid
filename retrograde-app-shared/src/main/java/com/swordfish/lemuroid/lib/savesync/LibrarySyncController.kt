package com.swordfish.lemuroid.lib.savesync

/** App-facing entry point that persists a local change and synchronizes it over SMB. */
interface LibrarySyncController {
    suspend fun toggleFavorite(
        key: String,
        isFavorite: Boolean,
    )

    suspend fun markPlayed(
        key: String,
        timestamp: Long,
    )

    suspend fun sync()
}
