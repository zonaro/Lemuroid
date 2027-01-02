package com.swordfish.lemuroid.app.shared.savesync

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.lib.library.CoreID
import com.swordfish.lemuroid.lib.savesync.SaveSyncManager
import com.swordfish.lemuroid.lib.savesync.SmbSaveSync
import com.swordfish.lemuroid.lib.storage.DirectoriesManager
import com.swordfish.lemuroid.lib.storage.smb.SmbConfigStore
import com.swordfish.lemuroid.lib.storage.smb.SmbShare
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.DateFormat
import java.util.Date

/** Routes manual and periodic jobs to one provider. A failed NAS sync never falls back to another destination. */
internal class SmbSaveSyncManager(
    private val context: Context,
    private val directories: DirectoriesManager,
    private val provider: SaveSyncManager,
) : SaveSyncManager by provider {
    private val store = SmbConfigStore(context)
    private val lock = Mutex()

    override fun isConfigured() = store.saveSyncEnabled || provider.isConfigured()

    override val canBrowseCloud: Boolean get() = provider.canBrowseCloud && provider.isConfigured()

    override fun isSrmSyncEnabled() = !store.saveSyncEnabled && provider.isSrmSyncEnabled()

    override suspend fun isSaveFolderEmpty() = !store.saveSyncEnabled && provider.isSaveFolderEmpty()

    override fun getLastSyncInfo(): String {
        val preferences = store.saveSyncPreferences
        if (!store.saveSyncEnabled) return provider.getLastSyncInfo()
        if (preferences.getBoolean(FAILED, false)) return context.getString(R.string.save_sync_smb_failed)
        val time = preferences.getLong(LAST_SYNC, 0L)
        val label = if (time == 0L) "-" else DateFormat.getDateTimeInstance().format(Date(time))
        return context.getString(R.string.save_sync_smb_last, label)
    }

    override fun sync(cores: Set<CoreID>): Flow<Int> {
        val preferences = store.saveSyncPreferences
        if (!store.saveSyncEnabled) return provider.sync(cores)
        return flow {
            emit(0)
            emit(lock.withLock { syncShare(cores, preferences) })
        }.flowOn(Dispatchers.IO)
    }

    private suspend fun syncShare(
        cores: Set<CoreID>,
        preferences: SharedPreferences,
    ): Int {
        val job = currentCoroutineContext()

        fun checkActive() {
            job.ensureActive()
            if (!store.isSaveSyncEnabledFor(preferences)) {
                throw CancellationException("SMB sync disabled or share changed")
            }
        }

        checkActive()
        val pending = preferences.getStringSet(PENDING_CLEANUP, null).orEmpty().toMutableSet()
        val versions =
            preferences.all
                .mapNotNull { (key, value) -> (value as? String)?.let { key to it } }
                .toMap(mutableMapOf())
        var completed = false
        try {
            val config = checkNotNull(store.load()?.takeIf { it.isValid() })
            checkActive()
            val copied =
                SmbShare.open(config).use { share ->
                    SmbSaveSync(
                        share,
                        config.folder,
                        directories.getSavesDirectory(),
                        directories.getStatesDirectory(),
                        directories.getStatesPreviewDirectory(),
                        versions,
                        pending,
                        ::checkActive,
                    ).sync(cores)
                }
            completed = true
            return copied
        } finally {
            // A later failure must not lose the common versions of files already committed.
            if (store.isSaveSyncEnabledFor(preferences)) {
                preferences.edit {
                    versions.forEach { (path, digest) -> putString(path, digest) }
                    putStringSet(PENDING_CLEANUP, pending)
                    putBoolean(FAILED, !completed)
                    if (completed) putLong(LAST_SYNC, System.currentTimeMillis())
                }
            }
        }
    }

    private companion object {
        const val PENDING_CLEANUP = "pending_cleanup"
        const val LAST_SYNC = "last_sync"
        const val FAILED = "failed"
    }
}
