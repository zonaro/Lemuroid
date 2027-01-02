package com.swordfish.lemuroid.app.shared.game

import android.app.Activity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.mobile.feature.java.JavaGameActivity
import com.swordfish.lemuroid.app.mobile.feature.settings.SettingsManager
import com.swordfish.lemuroid.app.shared.main.GameLaunchTaskHandler
import com.swordfish.lemuroid.app.shared.savesync.SaveFolderLaunch
import com.swordfish.lemuroid.app.shared.savesync.checkSaveFolderBeforePlay
import com.swordfish.lemuroid.app.shared.savesync.showSaveFolderWarning
import com.swordfish.lemuroid.app.shared.savesync.waitForSaveFolder
import com.swordfish.lemuroid.common.displayToast
import com.swordfish.lemuroid.lib.core.CoresSelection
import com.swordfish.lemuroid.lib.library.GameSystem
import com.swordfish.lemuroid.lib.library.SystemID
import com.swordfish.lemuroid.lib.library.db.RetrogradeDatabase
import com.swordfish.lemuroid.lib.library.db.entity.Game
import com.swordfish.lemuroid.lib.savesync.SaveSyncManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GameLauncher(
    private val coresSelection: CoresSelection,
    private val gameLaunchTaskHandler: GameLaunchTaskHandler,
    private val retrogradeDb: RetrogradeDatabase,
    private val saveSyncManager: SaveSyncManager,
    private val settingsManager: SettingsManager,
) {
    private var pendingLaunch: Job? = null

    fun launchGameAsync(
        activity: Activity,
        game: Game,
        loadSave: Boolean,
        leanback: Boolean,
        onLaunch: () -> Unit = {},
    ): Boolean {
        if (activity !is LifecycleOwner || pendingLaunch?.isActive == true) return false
        if (GameProcessLock.isHeldByAnotherProcess(activity.applicationContext)) {
            activity.displayToast(R.string.game_process_another_game_running)
            return false
        }

        val selectedSlot =
            activity
                .getSharedPreferences("save-slots", 0)
                .getString(game.systemId + "|" + game.fileName, "")
                .orEmpty()
        val sessionGame = game.copy().apply { saveSlot = selectedSlot }
        pendingLaunch =
            activity.lifecycleScope.launch(Dispatchers.Default) {
                val system = GameSystem.findById(game.systemId)
                val folderLaunch =
                    if (system.id != SystemID.J2ME &&
                        (saveSyncManager.isSrmSyncEnabled() || settingsManager.syncSaves())
                    ) {
                        withContext(Dispatchers.Main) {
                            checkSaveFolderBeforePlay(
                                isEmpty = saveSyncManager::isSaveFolderEmpty,
                                choose = activity::showSaveFolderWarning,
                                waitForRetry = activity::waitForSaveFolder,
                            )
                        }
                    } else {
                        SaveFolderLaunch.NORMAL
                    }
                if (folderLaunch == SaveFolderLaunch.CANCEL) {
                    if (activity is ExternalGameLauncherActivity) withContext(Dispatchers.Main) { activity.finish() }
                    return@launch
                }
                activity.lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
                if (activity.isFinishing) return@launch
                val overrideName =
                    activity
                        .getSharedPreferences("core-per-game", 0)
                        .getString(game.systemId + "|" + game.fileUri, null)
                val coreConfig =
                    system.systemCoreConfigs.firstOrNull { it.coreID.coreName == overrideName }
                        ?: coresSelection.getCoreConfigForSystem(system)
                // Cartridge (spec 0014): o jogo Java não devolve resultado, então não há handleGameFinish para
                // reagendar as tarefas de fundo; não as cancela.
                if (system.id != SystemID.J2ME) gameLaunchTaskHandler.handleGameStart(activity.applicationContext)
                withContext(Dispatchers.Main) {
                    // Cartridge (spec 0014): os Jogos Java abrem no motor do J2ME Loader, não no LibretroDroid.
                    if (system.id == SystemID.J2ME) {
                        JavaGameActivity.launch(activity, game)
                    } else {
                        BaseGameActivity.launchGame(
                            activity,
                            coreConfig,
                            sessionGame,
                            loadSave,
                            leanback,
                            folderLaunch == SaveFolderLaunch.LOCAL_ONLY,
                        )
                    }
                }
                delay(1000)
                retrogradeDb.gameDao().updateLastPlayedAt(game.id, System.currentTimeMillis())
                withContext(Dispatchers.Main) { onLaunch() }
            }

        return true
    }
}
