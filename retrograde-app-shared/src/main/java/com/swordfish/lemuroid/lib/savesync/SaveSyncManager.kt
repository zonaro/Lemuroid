package com.swordfish.lemuroid.lib.savesync

import android.app.Activity
import android.content.Context
import com.swordfish.lemuroid.lib.library.CoreID
import com.swordfish.lemuroid.lib.library.GameSystem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

interface SaveSyncManager {
    data class RemoteSave(
        val id: String,
        val name: String,
        val bytes: Long,
    )

    val canBrowseCloud: Boolean get() = false

    fun listCloudSaves(): List<RemoteSave> = emptyList()

    fun exportCloudSave(
        save: RemoteSave,
        output: java.io.OutputStream,
    ): Unit = error("Sem integração de nuvem")

    fun getProvider(): String

    fun getSettingsActivity(): Class<out Activity>?

    fun isSupported(): Boolean

    fun isConfigured(): Boolean

    fun getLastSyncInfo(): String

    fun getConfigInfo(): String

    fun sync(cores: Set<CoreID>): Flow<Int>

    fun computeSavesSpace(): String

    fun computeStatesSpace(core: CoreID): String

    /** Only an accessible, selected folder can be empty. Propagate read failures to the launcher. */
    suspend fun isSaveFolderEmpty(): Boolean = false

    fun isSrmSyncEnabled(): Boolean = false

    fun syncSrm(cores: Set<CoreID>): Flow<Int> = emptyFlow()

    fun uploadSrmOnExit(cores: Set<CoreID>): Int = 0

    fun checkSrmBeforePlay(cores: Set<CoreID>): SrmVersionCheck = SrmVersionCheck.UP_TO_DATE

    fun getDisplayNameForCore(
        context: Context,
        coreID: CoreID,
    ): String {
        val systems = GameSystem.findSystemForCore(coreID)
        val systemHasMultipleCores = systems.any { it.systemCoreConfigs.size > 1 }

        val chunks =
            mutableListOf<String>().apply {
                add(systems.joinToString(", ") { context.getString(it.shortTitleResId) })

                if (systemHasMultipleCores) {
                    add(coreID.coreDisplayName)
                }

                add(computeStatesSpace(coreID))
            }

        return chunks.joinToString(" - ")
    }
}
