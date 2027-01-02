package com.swordfish.lemuroid.lib.savesync

/**
 * Pure plan calculation for optional .srm synchronization. Keeping it free of Android APIs makes
 * the scope, version and conflict rules unit-testable without an emulator or device.
 *
 * The sync is opt-in ([SrmSyncOptions.enabled] defaults to false). Only regular save RAM files are
 * considered: states, previews, backups, temp files, conflict copies and the private history
 * directories are never selected.
 */
data class SrmSave(
    val name: String,
    val localModified: Long = 0L,
    val remoteModified: Long = 0L,
    val localSize: Long = 0L,
    val lastSyncedLocalModified: Long = 0L,
    val lastSyncedRemoteModified: Long = 0L,
) {
    val localExists: Boolean get() = localSize > 0L || localModified > 0L
    val remoteExists: Boolean get() = remoteModified > 0L
}

enum class SrmAction {
    UPLOAD,
    PULL,
    CONFLICT,
    UNCHANGED,
    SKIP_DISABLED,
    SKIP_IGNORED,
    SKIP_PRIVATE,
    SKIP_BLANK,
}

data class SrmSyncPlan(
    val uploads: List<String> = emptyList(),
    val pulls: List<String> = emptyList(),
    val conflicts: List<String> = emptyList(),
    val skipped: Map<String, SrmAction> = emptyMap(),
) {
    val applied: List<String> get() = uploads + pulls
}

enum class SrmVersionCheck {
    UP_TO_DATE,
    LOCAL_NEWER,
    REMOTE_NEWER,
    CONFLICT,
    DISABLED,
}

data class SrmSyncOptions(
    val enabled: Boolean = false,
    val uploadOnExit: Boolean = true,
    val preserveConflicts: Boolean = true,
)

object SrmSyncEngine {
    const val EXTENSION = ".srm"

    private val IGNORED_SUFFIXES = listOf(".bak", ".new", ".tmp", ".old")
    private val CONFLICT_MARKER = ".sync-conflict-"
    private val PRIVATE_DIRS = listOf("saves-previous", "save-sync-trash", "sync-previous")

    /**
     * A file belongs to the app's save scope when it is a regular `.srm` at the save folder root
     * and is not a backup, temp file, conflict copy or private history file.
     */
    fun isManagedSave(name: String): Boolean {
        if (!name.endsWith(EXTENSION, ignoreCase = true)) return false
        if (name.contains(CONFLICT_MARKER)) return false
        if (IGNORED_SUFFIXES.any { name.endsWith(it, ignoreCase = true) }) return false
        return !isPrivatePath(name)
    }

    fun isPrivatePath(name: String): Boolean {
        val parts = name.split('/', '\\')
        return PRIVATE_DIRS.any { dir -> parts.any { it == dir } }
    }

    private fun isBlank(save: SrmSave): Boolean = !save.localExists && !save.remoteExists

    /**
     * Computes a two-way plan. A file changed on both sides since the last sync is a conflict:
     * both copies are kept, nothing is overwritten or deleted.
     */
    fun planSync(
        local: List<SrmSave>,
        remote: List<SrmSave>,
        options: SrmSyncOptions,
    ): SrmSyncPlan {
        if (!options.enabled) {
            val skipped =
                (local.map { it.name } + remote.map { it.name })
                    .associateWith { if (isManagedSave(it)) SrmAction.SKIP_DISABLED else SrmAction.SKIP_IGNORED }
            return SrmSyncPlan(skipped = skipped)
        }

        val byName =
            (local.map { it.name } + remote.map { it.name }).distinct().associateWith { name ->
                val l = local.firstOrNull { it.name == name }
                val r = remote.firstOrNull { it.name == name }
                SrmSave(
                    name = name,
                    localModified = l?.localModified ?: 0L,
                    remoteModified = r?.remoteModified ?: 0L,
                    localSize = l?.localSize ?: 0L,
                    lastSyncedLocalModified = l?.lastSyncedLocalModified ?: 0L,
                    lastSyncedRemoteModified = r?.lastSyncedRemoteModified ?: 0L,
                )
            }

        val uploads = mutableListOf<String>()
        val pulls = mutableListOf<String>()
        val conflicts = mutableListOf<String>()
        val skipped = mutableMapOf<String, SrmAction>()

        byName.values.forEach { save ->
            if (!isManagedSave(save.name)) {
                skipped[save.name] = if (isPrivatePath(save.name)) SrmAction.SKIP_PRIVATE else SrmAction.SKIP_IGNORED
                return@forEach
            }
            if (isBlank(save)) {
                skipped[save.name] = SrmAction.SKIP_BLANK
                return@forEach
            }
            val localBlank = save.localSize == 0L
            val localChanged = save.localModified > save.lastSyncedLocalModified
            val remoteChanged = save.remoteModified > save.lastSyncedRemoteModified

            when {
                !save.localExists -> pulls += save.name
                localBlank && save.remoteExists -> pulls += save.name
                !save.remoteExists -> {
                    if (save.localSize == 0L) {
                        skipped[save.name] = SrmAction.SKIP_BLANK
                    } else {
                        uploads += save.name
                    }
                }
                options.preserveConflicts && localChanged && remoteChanged -> {
                    conflicts += save.name
                    skipped[save.name] = SrmAction.CONFLICT
                }
                localChanged && remoteChanged -> {
                    // Conflicts preserved by default; when explicitly disabled the newer side wins.
                    if (save.localModified >= save.remoteModified) uploads += save.name else pulls += save.name
                }
                localChanged -> uploads += save.name
                remoteChanged -> pulls += save.name
                else -> skipped[save.name] = SrmAction.UNCHANGED
            }
        }

        return SrmSyncPlan(
            uploads = uploads.distinct(),
            pulls = pulls.distinct(),
            conflicts = conflicts.distinct(),
            skipped = skipped,
        )
    }

    /**
     * Exit sync is upload-only: local progress is never pulled over a newer remote save, and
     * conflicts are skipped so both copies survive.
     */
    fun planUploadOnExit(
        local: List<SrmSave>,
        remote: List<SrmSave>,
        options: SrmSyncOptions,
    ): SrmSyncPlan {
        if (!options.enabled || !options.uploadOnExit) {
            val skipped = local.associate { it.name to SrmAction.SKIP_DISABLED }
            return SrmSyncPlan(skipped = skipped)
        }

        val remoteByName = remote.associateBy { it.name }
        val uploads = mutableListOf<String>()
        val conflicts = mutableListOf<String>()
        val skipped = mutableMapOf<String, SrmAction>()

        local.forEach { save ->
            if (!isManagedSave(save.name)) {
                skipped[save.name] = if (isPrivatePath(save.name)) SrmAction.SKIP_PRIVATE else SrmAction.SKIP_IGNORED
                return@forEach
            }
            if (isBlank(save) || save.localSize == 0L) {
                skipped[save.name] = SrmAction.SKIP_BLANK
                return@forEach
            }
            val remoteSave = remoteByName[save.name]
            val localChanged = save.localModified > save.lastSyncedLocalModified
            val remoteChanged = remoteSave != null && save.remoteModified > save.lastSyncedRemoteModified
            when {
                remoteSave == null -> uploads += save.name
                localChanged && remoteChanged -> {
                    conflicts += save.name
                    skipped[save.name] = SrmAction.CONFLICT
                }
                localChanged -> uploads += save.name
                else -> skipped[save.name] = SrmAction.UNCHANGED
            }
        }

        return SrmSyncPlan(
            uploads = uploads.distinct(),
            pulls = emptyList(),
            conflicts = conflicts.distinct(),
            skipped = skipped,
        )
    }

    fun versionCheck(
        save: SrmSave,
        options: SrmSyncOptions,
    ): SrmVersionCheck {
        if (!options.enabled) return SrmVersionCheck.DISABLED
        val localChanged = save.localModified > save.lastSyncedLocalModified
        val remoteChanged = save.remoteModified > save.lastSyncedRemoteModified
        return when {
            localChanged && remoteChanged -> SrmVersionCheck.CONFLICT
            localChanged -> SrmVersionCheck.LOCAL_NEWER
            remoteChanged -> SrmVersionCheck.REMOTE_NEWER
            else -> SrmVersionCheck.UP_TO_DATE
        }
    }
}
