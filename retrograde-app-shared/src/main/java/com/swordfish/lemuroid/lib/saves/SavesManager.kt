package com.swordfish.lemuroid.lib.saves

import com.swordfish.lemuroid.common.kotlin.readCommittedSave
import com.swordfish.lemuroid.common.kotlin.runCatchingWithRetry
import com.swordfish.lemuroid.common.kotlin.writeBytesAtomic
import com.swordfish.lemuroid.lib.library.db.entity.Game
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class SavesManager(
    private val savesDirectoryProvider: () -> File,
    private val dsSaveLocation: suspend () -> DsSaveLocation = { DsSaveLocation.DEFAULT },
    private val readSave: (File) -> ByteArray? = { it.readCommittedSave() },
    private val writeSave: (File, ByteArray) -> Unit = { file, data -> file.writeBytesAtomic(data) },
) {
    suspend fun getSaveRAM(game: Game): ByteArray? =
        withContext(Dispatchers.IO) {
            val result =
                runCatchingWithRetry(FILE_ACCESS_RETRIES) {
                    val saveFile = getLoadedSaveRAMFile(game)
                    synchronized(saveLock) { readSave(saveFile) }
                }
            result.getOrNull()
        }

    suspend fun setSaveRAM(
        game: Game,
        data: ByteArray,
    ) {
        withContext(Dispatchers.IO) {
            val result =
                runCatchingWithRetry(FILE_ACCESS_RETRIES) {
                    if (data.isEmpty()) {
                        return@runCatchingWithRetry
                    }

                    val saveFile = getSaveRAMCandidates(game).first()
                    val savesDirectory = savesDirectoryProvider()
                    synchronized(saveLock) {
                        val committed = readSave(saveFile)
                        if (committed != null) {
                            if (data.contentEquals(committed)) return@synchronized
                            try {
                                val previous = File(savesDirectory.parentFile ?: savesDirectory, "saves-previous")
                                previous.mkdirs()
                                writeSave(File(previous, saveFile.name), committed)
                            } catch (error: java.io.IOException) {
                                android.util.Log.w("SavesManager", "Could not preserve previous save", error)
                            }
                        }
                        saveFile.parentFile?.mkdirs()
                        writeSave(saveFile, data)
                    }
                }
            result.getOrThrow()
        }
    }

    suspend fun getSaveRAMInfo(game: Game): SaveInfo =
        withContext(Dispatchers.IO) {
            val saveFile = getLoadedSaveRAMFile(game)
            val (exists, modified) = synchronized(saveLock) { saveInfo(saveFile) }
            SaveInfo(exists, modified)
        }

    private fun saveInfo(file: File): Pair<Boolean, Long> {
        val exists = file.isFile && file.length() > 0L
        return exists to file.lastModified()
    }

    private suspend fun getSaveRAMCandidates(game: Game): List<File> =
        DsSavePaths.candidates(
            savesDirectory = savesDirectoryProvider(),
            gameFileName = game.saveName,
            systemId = game.systemId,
            location = dsSaveLocation(),
        )

    /**
     * The file save RAM is read from. DS games may have saves in any of the DS save locations, so
     * the newest non-blank one wins and switching the setting never loads a stale copy.
     */
    private suspend fun getLoadedSaveRAMFile(game: Game): File {
        val candidates = getSaveRAMCandidates(game)
        return candidates
            .filter { it.isFile && it.length() > 0 }
            .sortedWith(compareBy<File> { isBlankSave(it) }.thenByDescending { it.lastModified() })
            .firstOrNull()
            ?: candidates.first()
    }

    private fun isBlankSave(file: File): Boolean {
        val data = file.readBytes()
        return data.all { it == data[0] }
    }

    companion object {
        private val saveLock = Any()
        private const val FILE_ACCESS_RETRIES = 3
    }
}
