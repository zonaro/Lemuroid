package com.swordfish.lemuroid.app.shared.savesync

import kotlinx.coroutines.CancellationException

internal enum class SaveFolderWarning { EMPTY, UNAVAILABLE }

internal enum class SaveFolderChoice { WAIT, RETRY, PLAY, CANCEL }

internal enum class SaveFolderLaunch { NORMAL, LOCAL_ONLY, CANCEL }

internal suspend fun checkSaveFolderBeforePlay(
    isEmpty: suspend () -> Boolean,
    choose: suspend (SaveFolderWarning) -> SaveFolderChoice,
    waitForRetry: suspend () -> Boolean,
): SaveFolderLaunch {
    while (true) {
        val warning =
            try {
                if (!isEmpty()) return SaveFolderLaunch.NORMAL
                SaveFolderWarning.EMPTY
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                SaveFolderWarning.UNAVAILABLE
            }
        when (choose(warning)) {
            SaveFolderChoice.WAIT -> if (!waitForRetry()) return SaveFolderLaunch.CANCEL
            SaveFolderChoice.RETRY -> continue
            SaveFolderChoice.PLAY -> return SaveFolderLaunch.LOCAL_ONLY
            SaveFolderChoice.CANCEL -> return SaveFolderLaunch.CANCEL
        }
    }
}
