package com.swordfish.lemuroid.lib.saves

import java.io.File

/**
 * Moves auto states of games that received a newer save out of the way, so the game does not resume
 * an older state and overwrite the save that was just pulled from another device.
 *
 * Cores whose states are synced as well are left alone: their states arrive with the same sync and
 * are not based on the local save being replaced.
 */
object AutoStateMover {
    const val AUTO_STATE_SUFFIX = ".state"
    private const val STATES_DIRECTORY = "states"

    fun moveAside(
        statesDirectory: File,
        pulledSaves: List<File>,
        syncedStateCoreNames: Set<String>,
        trashDirectory: File,
    ): List<File> {
        if (pulledSaves.isEmpty()) return emptyList()
        val gameNames = pulledSaves.map { it.nameWithoutExtension }.toSet()
        val moved = mutableListOf<File>()
        statesDirectory
            .listFiles()
            ?.filter { it.isDirectory && syncedStateCoreNames.none { core -> core == it.name } }
            ?.forEach { coreDir ->
                coreDir
                    .listFiles()
                    ?.filter {
                        it.isFile &&
                            it.name.endsWith(AUTO_STATE_SUFFIX) &&
                            it.name.removeSuffix(AUTO_STATE_SUFFIX).substringBeforeLast(".") in gameNames
                    }?.forEach { state ->
                        val relativePath = "$STATES_DIRECTORY/${coreDir.name}/${state.name}"
                        val target = File(trashDirectory, "${System.currentTimeMillis()}/$relativePath")
                        target.parentFile?.mkdirs()
                        if (state.renameTo(target)) {
                            moved += state
                        } else {
                            android.util.Log.w("AutoStateMover", "Unable to move $relativePath to the trash.")
                        }
                    }
            }
        return moved
    }
}
