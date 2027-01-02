package com.swordfish.lemuroid.ext.feature.savesync

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Log
import com.swordfish.lemuroid.common.kotlin.writeBytesAtomic
import com.swordfish.lemuroid.ext.R
import com.swordfish.lemuroid.lib.library.CoreID
import com.swordfish.lemuroid.lib.preferences.SharedPreferencesHelper
import com.swordfish.lemuroid.lib.saves.AutoStateMover
import com.swordfish.lemuroid.lib.savesync.SaveSyncManager
import com.swordfish.lemuroid.lib.savesync.SrmSave
import com.swordfish.lemuroid.lib.savesync.SrmSyncEngine
import com.swordfish.lemuroid.lib.savesync.SrmSyncOptions
import com.swordfish.lemuroid.lib.savesync.SrmVersionCheck
import com.swordfish.lemuroid.lib.storage.DirectoriesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat

/** Adapted from sybenx/lemuroid-sync. A missing remote file never deletes the local copy. */
class SaveSyncManagerImpl(
    private val appContext: Context,
    private val directoriesManager: DirectoriesManager,
) : SaveSyncManager {
    private val sharedPreferences = SharedPreferencesHelper.getSharedPreferences(appContext)

    private var lastSyncTimestamp: Long
        get() = sharedPreferences.getLong("folder-sync-timestamp", 0L)
        set(value) {
            sharedPreferences.edit().putLong("folder-sync-timestamp", value).apply()
        }

    override fun getProvider(): String = appContext.getString(R.string.external_directory_provider)

    override fun getSettingsActivity(): Class<out Activity> = ActivateExternalDirectoryActivity::class.java

    override fun isSupported(): Boolean = true

    override fun isConfigured(): Boolean = getDirectoryUri() != null

    override fun getLastSyncInfo(): String {
        val dateString =
            if (lastSyncTimestamp > 0) {
                SimpleDateFormat.getDateTimeInstance().format(lastSyncTimestamp)
            } else {
                "-"
            }
        return appContext.getString(R.string.external_directory_last_sync_completed, dateString)
    }

    override fun getConfigInfo(): String {
        val name = getDirectoryUri()?.let { getDirectoryName(it) }
        return if (name != null) {
            appContext.getString(R.string.external_directory_connected_summary, name)
        } else {
            appContext.getString(R.string.external_directory_connected_none_summary)
        }
    }

    override fun sync(cores: Set<CoreID>) =
        flow {
            emit(0)
            val count = synchronized(SYNC_LOCK) { performSaveSyncForCores(cores) }
            emit(count)
        }.flowOn(Dispatchers.IO)

    override suspend fun isSaveFolderEmpty(): Boolean =
        withContext(Dispatchers.IO) {
            if (!sharedPreferences.contains(DIRECTORY_KEY)) return@withContext false
            val uri = getDirectoryUri() ?: throw SecurityException("Missing sync folder permission")
            val tree = RemoteTree(uri)
            val saves = tree.findDirectory(listOf(SAVES_DIRECTORY))
            if (saves != null && tree.containsSave(saves)) return@withContext false

            // Some providers return an empty child cursor for a deleted or disconnected tree.
            checkNotNull(getDirectoryName(uri)) { "Sync folder unavailable" }
            true
        }

    override fun isSrmSyncEnabled(): Boolean = sharedPreferences.getBoolean(SRM_ENABLED_KEY, false)

    override fun syncSrm(cores: Set<CoreID>) =
        flow {
            emit(0)
            val count = synchronized(SYNC_LOCK) { performSrmSync(uploadOnly = false) }
            emit(count)
        }.flowOn(Dispatchers.IO)

    override fun uploadSrmOnExit(cores: Set<CoreID>): Int =
        synchronized(SYNC_LOCK) { performSrmSync(uploadOnly = true) }

    override fun checkSrmBeforePlay(cores: Set<CoreID>): SrmVersionCheck {
        if (!isSrmSyncEnabled()) return SrmVersionCheck.DISABLED
        val uri = getDirectoryUri() ?: return SrmVersionCheck.DISABLED
        val tree = RemoteTree(uri)
        val remoteDir = tree.findDirectory(listOf(SAVES_DIRECTORY)) ?: return SrmVersionCheck.UP_TO_DATE
        val remoteEntries = tree.listSrm(remoteDir).associateBy { it.name }
        val localFiles =
            directoriesManager
                .getSavesDirectory()
                .listFiles()
                ?.filter { it.isFile && SrmSyncEngine.isManagedSave(it.name) }
                .orEmpty()

        var result = SrmVersionCheck.UP_TO_DATE
        localFiles.forEach { file ->
            val remote = remoteEntries[file.name]
            val save =
                SrmSave(
                    name = file.name,
                    localModified = file.lastModified(),
                    remoteModified = remote?.lastModified ?: 0L,
                    localSize = file.length(),
                    lastSyncedLocalModified = lastSyncedLocal(file.name),
                    lastSyncedRemoteModified = lastSyncedRemote(file.name),
                )
            when (SrmSyncEngine.versionCheck(save, srmOptions())) {
                SrmVersionCheck.CONFLICT -> return SrmVersionCheck.CONFLICT
                SrmVersionCheck.REMOTE_NEWER -> result = SrmVersionCheck.REMOTE_NEWER
                else -> Unit
            }
        }
        return result
    }

    private fun srmOptions() =
        SrmSyncOptions(
            enabled = isSrmSyncEnabled(),
            uploadOnExit = sharedPreferences.getBoolean(SRM_UPLOAD_ON_EXIT_KEY, true),
            preserveConflicts = true,
        )

    private fun performSrmSync(uploadOnly: Boolean): Int {
        if (!isSrmSyncEnabled()) return 0
        val uri = getDirectoryUri() ?: return 0
        val tree = RemoteTree(uri)
        val localDir = directoriesManager.getSavesDirectory()
        val remoteDir = tree.findDirectory(listOf(SAVES_DIRECTORY)) ?: return 0
        val localFiles =
            localDir
                .listFiles()
                ?.filter { it.isFile && SrmSyncEngine.isManagedSave(it.name) }
                .orEmpty()
        val remoteFiles = tree.listSrm(remoteDir)
        val localEntries =
            buildList {
                localFiles.forEach {
                    add(
                        SrmSave(
                            name = it.name,
                            localModified = it.lastModified(),
                            localSize = it.length(),
                            lastSyncedLocalModified = lastSyncedLocal(it.name),
                            lastSyncedRemoteModified = lastSyncedRemote(it.name),
                        ),
                    )
                }
            }
        val remoteEntries =
            buildList {
                remoteFiles.forEach {
                    add(
                        SrmSave(
                            name = it.name,
                            remoteModified = it.lastModified,
                            lastSyncedLocalModified = lastSyncedLocal(it.name),
                            lastSyncedRemoteModified = lastSyncedRemote(it.name),
                        ),
                    )
                }
            }
        val remoteByUri = remoteFiles.associateBy { it.name }

        val plan =
            if (uploadOnly) {
                SrmSyncEngine.planUploadOnExit(localEntries, remoteEntries, srmOptions())
            } else {
                SrmSyncEngine.planSync(localEntries, remoteEntries, srmOptions())
            }

        plan.uploads.forEach { name ->
            val local = File(localDir, name)
            val remote = remoteByUri[name]
            tree.pushFile(local, remoteDir, remote?.takeIf { !it.isDirectory })
        }
        if (!uploadOnly) {
            plan.pulls.forEach { name ->
                val remote = remoteByUri[name] ?: return@forEach
                tree.pullFile(remote, File(localDir, name))
            }
        }
        val remoteAfter = tree.listSrm(remoteDir).associateBy { it.name }
        plan.applied.forEach { name ->
            val local = File(localDir, name)
            val remote = remoteAfter[name]
            setLastSynced(
                name,
                if (local.exists()) local.lastModified() else 0L,
                remote?.lastModified ?: 0L,
            )
        }
        return plan.applied.size
    }

    private fun lastSyncedLocal(name: String): Long = sharedPreferences.getLong("$SRM_VERSION_PREFIX$name:local", 0L)

    private fun lastSyncedRemote(name: String): Long = sharedPreferences.getLong("$SRM_VERSION_PREFIX$name:remote", 0L)

    private fun setLastSynced(
        name: String,
        localModified: Long,
        remoteModified: Long,
    ) {
        sharedPreferences
            .edit()
            .putLong("$SRM_VERSION_PREFIX$name:local", localModified)
            .putLong("$SRM_VERSION_PREFIX$name:remote", remoteModified)
            .apply()
    }

    private fun performSaveSyncForCores(cores: Set<CoreID>): Int {
        val tree = RemoteTree(requireNotNull(getDirectoryUri()))

        val pulledSaves = tree.syncDirectory(directoriesManager.getSavesDirectory(), listOf(SAVES_DIRECTORY))
        moveAsideAutoStates(pulledSaves, cores)

        cores.forEach {
            tree.syncDirectory(
                File(directoriesManager.getStatesDirectory(), it.coreName),
                listOf(STATES_DIRECTORY, it.coreName),
            )
            tree.syncDirectory(
                File(directoriesManager.getStatesPreviewDirectory(), it.coreName),
                listOf(STATE_PREVIEWS_DIRECTORY, it.coreName),
            )
        }

        lastSyncTimestamp = System.currentTimeMillis()
        return tree.copied
    }

    /**
     * A pulled save keeps the modification time it had on the other device, so an older auto state here can
     * look newer than it and be resumed instead, and the game would then write that older progress back over
     * the pulled save. States of cores whose states are synced as well are left alone.
     */
    private fun moveAsideAutoStates(
        pulledSaves: List<File>,
        syncedStateCores: Set<CoreID>,
    ) {
        val moved =
            AutoStateMover.moveAside(
                statesDirectory = directoriesManager.getStatesDirectory(),
                pulledSaves = pulledSaves,
                syncedStateCoreNames = syncedStateCores.map { it.coreName }.toSet(),
                trashDirectory = File(appContext.getExternalFilesDir(null), TRASH_DIRECTORY),
            )
        moved.forEach { Log.i("SaveSync", "Moved auto state ${it.name} to the trash.") }
    }

    override fun computeSavesSpace() = getSizeHumanReadable(directoriesManager.getSavesDirectory())

    override fun computeStatesSpace(core: CoreID) =
        getSizeHumanReadable(File(directoriesManager.getStatesDirectory(), core.coreName))

    private fun getSizeHumanReadable(directory: File): String {
        val size =
            directory
                .walkBottomUp()
                .fold(0L) { acc, file -> acc + file.length() }
        return android.text.format.Formatter
            .formatShortFileSize(appContext, size)
    }

    /** The selected directory, as long as we still hold read and write access to it. */
    private fun getDirectoryUri(): Uri? {
        val uri =
            sharedPreferences
                .getString(DIRECTORY_KEY, null)
                ?.let { Uri.parse(it) }
                ?: return null

        val hasPermission =
            appContext.contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission && it.isWritePermission
            }

        return uri.takeIf { hasPermission }
    }

    private fun getDirectoryName(treeUri: Uri): String? =
        runCatching {
            val rootUri =
                DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
            appContext.contentResolver
                .query(rootUri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()

    private data class RemoteEntry(
        val uri: Uri,
        val name: String,
        val isDirectory: Boolean,
        val lastModified: Long,
    )

    /**
     * Talks to DocumentsContract directly, since DocumentFile issues a separate query for every attribute.
     * Directory listings are cached for the lifetime of a single sync.
     */
    private inner class RemoteTree(
        private val treeUri: Uri,
    ) {
        var copied = 0
        private val contentResolver = appContext.contentResolver
        private val childrenCache = mutableMapOf<Uri, List<RemoteEntry>>()

        private val rootUri: Uri =
            DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))

        private val pulledFiles = mutableListOf<File>()

        /**
         * Two-way sync of [localDir] with the remote directory at [segments], e.g. ["states", "snes9x"].
         * Returns the local files that were replaced by, or created from, remote ones.
         */
        fun syncDirectory(
            localDir: File,
            segments: List<String>,
        ): List<File> {
            val remoteDir = resolveDirectory(segments) ?: return emptyList()
            localDir.mkdirs()
            pulledFiles.clear()
            pullDirectory(remoteDir, localDir)
            pushDirectory(localDir, remoteDir)
            return pulledFiles.toList()
        }

        /**
         * Lists the managed `.srm` files of a remote directory. Unlike [resolveDirectory] this
         * never creates the folder, so an exit sync cannot leave an empty remote folder behind.
         */
        fun listSrm(remoteDir: Uri): List<RemoteEntry> =
            listChildren(remoteDir).filter { !it.isDirectory && SrmSyncEngine.isManagedSave(it.name) }

        fun findDirectory(segments: List<String>): Uri? =
            segments.fold(rootUri as Uri?) { current, segment ->
                current ?: return null
                listChildren(current).firstOrNull { it.name == segment && it.isDirectory }?.uri
            }

        fun containsSave(directory: Uri): Boolean {
            val pending = ArrayDeque<Uri>()
            val visited = mutableSetOf<Uri>()
            pending.add(directory)
            while (pending.isNotEmpty()) {
                val current = pending.removeLast()
                if (!visited.add(current)) continue
                for (child in listChildren(current)) {
                    if (!isSafeFileName(child.name) ||
                        isIgnoredFile(child.name) ||
                        child.name.endsWith(".tmp")
                    ) {
                        continue
                    }
                    if (!child.isDirectory) return true
                    pending.add(child.uri)
                }
            }
            return false
        }

        private fun listChildren(parent: Uri): List<RemoteEntry> {
            childrenCache[parent]?.let { return it }

            val childrenUri =
                DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, DocumentsContract.getDocumentId(parent))
            val projection =
                arrayOf(
                    Document.COLUMN_DOCUMENT_ID,
                    Document.COLUMN_DISPLAY_NAME,
                    Document.COLUMN_MIME_TYPE,
                    Document.COLUMN_LAST_MODIFIED,
                )
            val children: List<RemoteEntry> =
                contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    check(!cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
                    check(cursor.extras.getString(DocumentsContract.EXTRA_ERROR).isNullOrEmpty())
                    // Some providers do not return columns in projection order, so look them up by name.
                    val idIndex = cursor.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
                    val nameIndex = cursor.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
                    val mimeIndex = cursor.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)
                    val modifiedIndex = cursor.getColumnIndexOrThrow(Document.COLUMN_LAST_MODIFIED)
                    buildList<RemoteEntry> {
                        while (cursor.moveToNext()) {
                            val name = cursor.getString(nameIndex) ?: continue
                            val documentId = cursor.getString(idIndex)
                            val lastModified = if (cursor.isNull(modifiedIndex)) 0L else cursor.getLong(modifiedIndex)
                            val entry =
                                RemoteEntry(
                                    uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId),
                                    name = name,
                                    isDirectory = cursor.getString(mimeIndex) == Document.MIME_TYPE_DIR,
                                    lastModified = lastModified,
                                )
                            add(entry)
                        }
                    }
                } ?: error("Unable to list sync directory")

            childrenCache[parent] = children
            return children
        }

        private fun resolveDirectory(segments: List<String>): Uri? {
            return segments.fold(rootUri as Uri?) { current, segment ->
                current ?: return null
                listChildren(current).firstOrNull { it.name == segment && it.isDirectory }?.uri
                    ?: createDocument(current, Document.MIME_TYPE_DIR, segment)
            }
        }

        private fun pushDirectory(
            localDir: File,
            remoteDir: Uri,
        ) {
            val remoteChildren = listChildren(remoteDir).associateBy { it.name }
            localDir.listFiles()?.forEach { localChild ->
                if (isIgnoredFile(localChild.name)) return@forEach
                val remoteChild = remoteChildren[localChild.name]
                if (localChild.isDirectory) {
                    val remoteChildDir =
                        remoteChild?.takeIf { it.isDirectory }?.uri
                            ?: createDocument(remoteDir, Document.MIME_TYPE_DIR, localChild.name)
                            ?: return@forEach
                    pushDirectory(localChild, remoteChildDir)
                } else {
                    pushFile(localChild, remoteDir, remoteChild?.takeIf { !it.isDirectory })
                }
            }
        }

        private fun pullDirectory(
            remoteDir: Uri,
            localDir: File,
        ) {
            listChildren(remoteDir).forEach { remoteChild ->
                if (!isSafeFileName(remoteChild.name) || isIgnoredFile(remoteChild.name)) return@forEach
                val localChild = File(localDir, remoteChild.name)
                if (remoteChild.isDirectory) {
                    localChild.mkdirs()
                    pullDirectory(remoteChild.uri, localChild)
                } else {
                    pullFile(remoteChild, localChild)
                }
            }
        }

        private fun backup(
            file: File,
            input: java.io.InputStream,
            side: String,
        ) {
            val base = requireNotNull(appContext.getExternalFilesDir(null))
            val relative = file.relativeTo(base)
            val backup = File(base, "sync-previous/$side/$relative")
            backup.parentFile?.mkdirs()
            val tmp = File(backup.parentFile, backup.name + ".new")
            tmp.outputStream().use { input.copyTo(it) }
            check(tmp.renameTo(backup))
        }

        fun pushFile(
            localFile: File,
            remoteDir: Uri,
            existing: RemoteEntry?,
        ) {
            if (!localFile.isFile || localFile.name.endsWith(".tmp")) return
            if (existing != null && existing.lastModified >= localFile.lastModified()) return
            // A save the game never wrote to carries no progress. Copying it would make it the newest
            // version everywhere and replace a real save coming from another device.
            if (isBlankFile(localFile)) return

            val target = existing?.uri ?: createDocument(remoteDir, MIME_TYPE_BINARY, localFile.name) ?: return

            // "wt" is required, since plain "w" does not truncate on some providers. If the stream cannot be
            // opened, return before aligning timestamps so that the file is retried at the next sync.
            if (existing != null) {
                check(existing.lastModified > 0L && queryLastModified(target) == existing.lastModified)
                requireNotNull(contentResolver.openInputStream(target)).use { backup(localFile, it, "remote") }
            }
            val outputStream = requireNotNull(contentResolver.openOutputStream(target, "wt"))
            outputStream.use { localFile.inputStream().use { input -> input.copyTo(it) } }

            // Providers set their own modification time. Align the local one so the file is not copied back.
            copied++
            queryLastModified(target)?.let { localFile.setLastModified(it) }
        }

        fun pullFile(
            remote: RemoteEntry,
            localFile: File,
        ) {
            val localIsBlank = isBlankFile(localFile)
            if (localFile.exists() && remote.lastModified <= localFile.lastModified() && !localIsBlank) return

            val data =
                requireNotNull(contentResolver.openInputStream(remote.uri)).use { input ->
                    val buffer = java.io.ByteArrayOutputStream()
                    val bytes = ByteArray(32768)
                    while (true) {
                        val count = input.read(bytes)
                        if (count < 0) break
                        check(buffer.size() + count <= 64 * 1024 * 1024)
                        buffer.write(bytes, 0, count)
                    }
                    buffer.toByteArray()
                }
            // Never replace anything with a blank save, while a blank local save gives way to any real one.
            if (isBlank(data)) return
            localFile.parentFile?.mkdirs()
            if (localFile.isFile) localFile.inputStream().use { backup(localFile, it, "local") }
            localFile.writeBytesAtomic(data)
            copied++
            pulledFiles.add(localFile)

            if (remote.lastModified > 0) {
                localFile.setLastModified(remote.lastModified)
            }
        }

        private fun createDocument(
            parent: Uri,
            mimeType: String,
            name: String,
        ): Uri? {
            childrenCache.remove(parent)
            return DocumentsContract.createDocument(contentResolver, parent, mimeType, name)
        }

        fun queryLastModified(uri: Uri): Long? =
            contentResolver
                .query(uri, arrayOf(Document.COLUMN_LAST_MODIFIED), null, null, null)
                ?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }
                ?.takeIf { it > 0 }
    }

    private fun isBlank(data: ByteArray): Boolean = data.isEmpty() || data.all { it == data[0] }

    /** Only save RAM sized files are inspected. States are compressed and never uniform. */
    private fun isBlankFile(file: File): Boolean =
        file.isFile && file.length() <= BLANK_CHECK_MAX_BYTES && isBlank(file.readBytes())

    private fun isSafeFileName(name: String): Boolean =
        name.isNotEmpty() && name != "." && name != ".." && !name.contains('/')

    /**
     * Skips AtomicFile leftovers, hidden files (e.g. the metadata folders of sync applications) and
     * Syncthing conflict copies.
     */
    private fun isIgnoredFile(name: String): Boolean =
        name.endsWith(".new") ||
            name.endsWith(".bak") ||
            name.startsWith(".") ||
            name.contains(".sync-conflict-")

    companion object {
        private val SYNC_LOCK = Object()

        private const val SAVES_DIRECTORY = "saves"
        private const val STATES_DIRECTORY = "states"
        private const val STATE_PREVIEWS_DIRECTORY = "state-previews"
        private const val MIME_TYPE_BINARY = "application/octet-stream"

        private const val BLANK_CHECK_MAX_BYTES = 2L * 1024 * 1024

        private const val TRASH_DIRECTORY = "save-sync-trash"

        const val DIRECTORY_KEY = "folder-sync-directory"
        private const val SRM_ENABLED_KEY = "srm-sync-opt-in"
        private const val SRM_UPLOAD_ON_EXIT_KEY = "srm-upload-on-exit"
        private const val SRM_VERSION_PREFIX = "srm-last-synced-"
    }
}
