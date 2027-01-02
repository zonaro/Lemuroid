package com.swordfish.lemuroid.app.shared.savesync

import android.app.Activity
import android.app.AlertDialog
import com.swordfish.lemuroid.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

private const val RETRY_DELAY_MS = 5_000L

internal suspend fun Activity.showSaveFolderWarning(warning: SaveFolderWarning): SaveFolderChoice {
    val empty = warning == SaveFolderWarning.EMPTY
    val choice = CompletableDeferred<SaveFolderChoice>()
    val dialog =
        AlertDialog
            .Builder(this)
            .setTitle(if (empty) R.string.save_sync_empty_title else R.string.save_sync_unavailable_title)
            .setMessage(if (empty) R.string.save_sync_empty_message else R.string.save_sync_unavailable_message)
            .setNeutralButton(R.string.save_sync_wait) { _, _ -> choice.complete(SaveFolderChoice.WAIT) }
            .setNegativeButton(R.string.save_sync_retry) { _, _ -> choice.complete(SaveFolderChoice.RETRY) }
            .setPositiveButton(R.string.save_sync_play) { _, _ -> choice.complete(SaveFolderChoice.PLAY) }
            .setOnCancelListener { choice.complete(SaveFolderChoice.CANCEL) }
            .show()
    return try {
        choice.await()
    } finally {
        dialog.dismiss()
    }
}

internal suspend fun Activity.waitForSaveFolder(): Boolean {
    val cancelled = CompletableDeferred<Boolean>()
    val dialog =
        AlertDialog
            .Builder(this)
            .setMessage(getString(R.string.save_sync_waiting, RETRY_DELAY_MS / 1000))
            .setNegativeButton(android.R.string.cancel) { _, _ -> cancelled.complete(false) }
            .setOnCancelListener { cancelled.complete(false) }
            .show()
    return try {
        withTimeoutOrNull(RETRY_DELAY_MS) { cancelled.await() } ?: true
    } finally {
        dialog.dismiss()
    }
}
