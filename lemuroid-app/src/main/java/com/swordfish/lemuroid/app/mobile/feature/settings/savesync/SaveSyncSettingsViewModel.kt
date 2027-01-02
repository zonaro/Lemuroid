package com.swordfish.lemuroid.app.mobile.feature.settings.savesync

import android.app.Activity
import android.app.Application
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.swordfish.lemuroid.app.shared.library.PendingOperationsMonitor
import com.swordfish.lemuroid.lib.library.CoreID
import com.swordfish.lemuroid.lib.savesync.SaveSyncManager
import com.swordfish.lemuroid.lib.storage.smb.SmbConfigStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SaveSyncSettingsViewModel(
    private val application: Application,
    private val saveSyncManager: SaveSyncManager,
) : ViewModel() {
    class Factory(
        private val application: Application,
        private val saveSyncManager: SaveSyncManager,
    ) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            SaveSyncSettingsViewModel(application, saveSyncManager) as T
    }

    val saveSyncInProgress =
        PendingOperationsMonitor(getContext())
            .anySaveOperationInProgress()
            .onEach { refresh() }

    data class State(
        val isConfigured: Boolean = false,
        val configInfo: String = "",
        val savesSpace: String = "",
        val lastSyncInfo: String = "",
        val coreNames: List<String> = emptyList(),
        val coreVisibleNames: List<String> = emptyList(),
        val provider: String = "",
        val settingsActivity: Class<out Activity>? = null,
        val smbLabel: String? = null,
        val smbEnabled: Boolean = false,
    )

    val smb = SmbConfigStore(getContext())
    val uiState = MutableStateFlow(State())
    private var refreshJob: Job? = null

    fun refresh() {
        refreshJob?.cancel()
        refreshJob =
            viewModelScope.launch {
                uiState.value = withContext(Dispatchers.IO) { buildState() }
            }
    }

    private fun buildState(): State =
        State(
            saveSyncManager.isConfigured(),
            saveSyncManager.getConfigInfo(),
            saveSyncManager.computeSavesSpace(),
            saveSyncManager.getLastSyncInfo(),
            computeCoreNames(),
            computeCoreVisibleNames(),
            saveSyncManager.getProvider(),
            saveSyncManager.getSettingsActivity(),
            smb.saveSyncLabel,
            smb.saveSyncEnabled,
        )

    private fun computeCoreNames(): List<String> = CoreID.values().map { it.coreName }

    private fun computeCoreVisibleNames(): List<String> {
        val context = getContext()
        return CoreID.values().map { saveSyncManager.getDisplayNameForCore(context, it) }
    }

    private fun getContext(): Context = application.applicationContext
}
