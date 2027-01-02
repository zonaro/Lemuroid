package com.swordfish.lemuroid.lib.saves

import com.swordfish.lemuroid.lib.library.SystemID
import java.io.File

/**
 * Where DS saves live. Other systems keep the single `<game>.srm` save at the root of the saves
 * folder, so switching this profile never changes their layout.
 *
 * [DEFAULT] keeps the historical Jolven/RetroArch layout, [FOLDER] is the per-console `nds/`
 * folder and [DSPERATE] is the Miyoo Flip / DSperate layout (`dsperate/<game>.sav`).
 */
enum class DsSaveLocation(
    val value: String,
) {
    DEFAULT("default"),
    FOLDER("folder"),
    DSPERATE("dsperate"),
    ;

    companion object {
        fun fromValue(value: String?): DsSaveLocation = entries.firstOrNull { it.value == value } ?: DEFAULT
    }
}

object DsSavePaths {
    const val NDS_DIRECTORY = "nds"
    const val DSPERATE_DIRECTORY = "dsperate"

    /**
     * Save candidates in read/write priority order. The first is the active file; the others are
     * only read so that switching profiles never loads a stale copy or hides an existing save.
     */
    fun candidates(
        savesDirectory: File,
        gameFileName: String,
        systemId: String,
        location: DsSaveLocation,
    ): List<File> {
        val baseName = gameFileName.substringBeforeLast(".")
        val defaultFile = File(savesDirectory, "$baseName.srm")
        if (systemId != SystemID.NDS.dbname) return listOf(defaultFile)

        val folderFile = File(savesDirectory, "$NDS_DIRECTORY/$baseName.srm")
        val dsperateFile = File(savesDirectory, "$DSPERATE_DIRECTORY/$baseName.sav")
        return when (location) {
            DsSaveLocation.FOLDER -> listOf(folderFile, defaultFile, dsperateFile)
            DsSaveLocation.DSPERATE -> listOf(dsperateFile, defaultFile, folderFile)
            DsSaveLocation.DEFAULT -> listOf(defaultFile, folderFile, dsperateFile)
        }
    }
}
