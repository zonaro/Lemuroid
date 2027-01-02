package com.swordfish.lemuroid.lib.savesync

import com.swordfish.lemuroid.common.kotlin.calculateSha256
import com.swordfish.lemuroid.lib.library.CoreID
import com.swordfish.lemuroid.lib.saves.AutoStateMover
import com.swordfish.lemuroid.lib.saves.DsSavePaths
import com.swordfish.lemuroid.lib.saves.StatesManager
import com.swordfish.lemuroid.lib.storage.smb.SmbFiles
import com.swordfish.lemuroid.lib.storage.smb.SmbShare
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Memory is shared by game, as in SavesManager. Only states and previews belong to a specific core.
 * A digest per relative path records the last common version without comparing clocks on two devices.
 */
class SmbSaveSync(
    private val share: SmbFiles,
    private val folder: String,
    private val saves: File,
    private val states: File,
    private val previews: File,
    private val versions: MutableMap<String, String>,
    private val pending: MutableSet<String> = mutableSetOf(),
    private val checkActive: () -> Unit = {},
) {
    private val remoteRoot = SmbShare.join(folder, ".jolven")

    fun sync(cores: Set<CoreID>): Int {
        checkActive()
        if (!share.folderExists(folder)) throw IOException("SMB folder unavailable")
        val selected = cores.map { it.coreName }.toSet()
        val pulled = mutableListOf<File>()
        var count = 0
        try {
            count += syncDirectory(saves, "saves", pulled, SrmSyncEngine::isManagedSave)
            val nds = DsSavePaths.NDS_DIRECTORY
            count += syncDirectory(File(saves, nds), "saves/$nds", pulled, SrmSyncEngine::isManagedSave)
            val dsperate = DsSavePaths.DSPERATE_DIRECTORY
            count +=
                syncDirectory(File(saves, dsperate), "saves/$dsperate", pulled) {
                    it.endsWith(".sav", ignoreCase = true)
                }
        } finally {
            AutoStateMover.moveAside(states, pulled, selected, File(saves.parentFile, "save-sync-trash"))
        }
        for (core in selected) {
            count += syncDirectory(File(states, core), "states/$core", null, STATE::matches)
            count += syncDirectory(File(previews, core), "state-previews/$core", null, PREVIEW::matches)
        }
        return count
    }

    private fun syncDirectory(
        directory: File,
        relative: String,
        pulledMemory: MutableList<File>?,
        managed: (String) -> Boolean,
    ): Int {
        checkActive()
        val remoteDir = SmbShare.join(remoteRoot, relative.replace('/', '\\'))
        share.retryCleanup(remoteDir, pending)
        val remote =
            if (share.folderExists(remoteDir)) {
                share.list(remoteDir).filterNot { it.isDirectory }.associateBy { it.name }
            } else {
                emptyMap()
            }
        val local =
            directory.listFiles()
                ?: if (!directory.exists()) emptyArray() else throw IOException("Cannot list saves")
        val names = local.filter { it.isFile }.map { it.name }.toSet() + remote.keys
        var count = 0
        for (name in names) {
            if (!isSafeName(name) || !managed(name)) continue
            val file = File(directory, name)
            if (file.isDirectory || file.hasPendingWrite()) continue
            checkActive()
            when (syncFile(file, "$relative/$name", remote[name], pulledMemory != null)) {
                Transfer.UNCHANGED -> continue
                Transfer.DOWNLOAD -> pulledMemory?.add(file)
                Transfer.UPLOAD -> Unit
            }
            count++
        }
        return count
    }

    private enum class Transfer { UNCHANGED, DOWNLOAD, UPLOAD }

    private fun syncFile(
        file: File,
        key: String,
        entry: SmbShare.Entry?,
        memory: Boolean,
    ): Transfer {
        val path = SmbShare.join(remoteRoot, key.replace('/', '\\'))
        val localHash = file.digest(memory)
        // Compare unchanged states without rewriting and flushing the entire library on every sync.
        if (localHash != null && entry?.size == file.length() && sameBytes(file, path)) {
            versions[key] = localHash
            return Transfer.UNCHANGED
        }
        val part = entry?.takeIf { it.size > 0 }?.let { download(file, path, it) }
        try {
            val remoteHash = part?.digest(memory)
            val previous = versions[key]
            if (localHash == remoteHash) {
                if (localHash != null) versions[key] = localHash
                return Transfer.UNCHANGED
            }
            if (localHash != null && (remoteHash == null || previous == remoteHash)) {
                share.makeDirectories(path.substringBeforeLast('\\'))
                val size = file.length()
                share.replaceFile(
                    path,
                    size,
                    entry,
                    pending,
                    beforeCommit = {
                        if (part != null && !sameBytes(part, path)) throw IOException("SMB save changed during upload")
                        checkLocal(file, memory, localHash)
                    },
                ) { output -> file.inputStream().use { copy(it, output, size) } }
                versions[key] = localHash
                return Transfer.UPLOAD
            }
            // Both changed (including different first copies): keep the local branch and use the NAS.
            if (localHash != null && localHash != previous) {
                val backup = File(saves.parentFile, "sync-previous/local/$localHash/$key")
                stage(backup) { output -> file.inputStream().use { copy(it, output, file.length()) } }
                    .commit(backup)
            }
            checkLocal(file, memory, localHash)
            checkNotNull(part).commit(file)
            versions[key] = checkNotNull(remoteHash)
            return Transfer.DOWNLOAD
        } finally {
            part?.delete()
        }
    }

    private fun sameBytes(
        file: File,
        path: String,
    ): Boolean {
        val local = ByteArray(BUFFER_SIZE)
        val remote = ByteArray(BUFFER_SIZE)
        DataInputStream(share.openRead(path)).use { source ->
            file.inputStream().use { input ->
                while (true) {
                    checkActive()
                    val count = input.read(local)
                    if (count < 0) return source.read() == -1
                    source.readFully(remote, 0, count)
                    if (!remote.contentEquals(local)) return false
                }
            }
        }
    }

    private fun File.hasPendingWrite() = File("$this.bak").exists() || File("$this.new").exists()

    private fun checkLocal(
        file: File,
        memory: Boolean,
        expected: String?,
    ) {
        checkActive()
        if (file.hasPendingWrite() || file.digest(memory) != expected) {
            throw IOException("Local save changed during sync")
        }
        checkActive()
    }

    private fun download(
        target: File,
        path: String,
        entry: SmbShare.Entry,
    ): File =
        stage(target) { output ->
            share.openRead(path).use { copy(it, output, entry.size) }
            if (share.info(path) != entry) throw IOException("SMB source changed during download")
        }

    private fun stage(
        target: File,
        write: (OutputStream) -> Unit,
    ): File {
        target.parentFile!!.mkdirs()
        val part = File.createTempFile(".jolven-", ".part", target.parentFile)
        try {
            part.outputStream().use {
                write(it)
                it.fd.sync()
            }
            return part
        } catch (failure: Throwable) {
            part.delete()
            throw failure
        }
    }

    private fun File.commit(target: File) {
        if (!renameTo(target)) {
            delete()
            throw IOException("Cannot commit synced save")
        }
    }

    private fun copy(
        input: InputStream,
        output: OutputStream,
        size: Long,
    ) {
        val buffer = ByteArray(BUFFER_SIZE)
        var copied = 0L
        while (true) {
            checkActive()
            val read = input.read(buffer)
            if (read < 0) break
            copied += read
            if (copied > size) throw IOException("Save grew during sync")
            output.write(buffer, 0, read)
        }
        if (copied != size) throw IOException("Incomplete save transfer")
    }

    private fun File.digest(memory: Boolean): String? {
        if (!isFile || length() == 0L) return null
        if (memory && length() <= 2L * 1024 * 1024) {
            val bytes = readBytes()
            if (bytes.all { it == bytes[0] }) return null
        }
        return calculateSha256()
    }

    private fun isSafeName(name: String): Boolean =
        name.isNotBlank() &&
            !name.startsWith('.') &&
            !name.contains(".sync-conflict-") &&
            name.none { it == '/' || it == '\\' || it == ':' || it.code < 32 }

    private companion object {
        const val BUFFER_SIZE = 64 * 1024
        const val SLOT = "slot[1-${StatesManager.MAX_STATES}]"
        val STATE = Regex(""".+\.(state|$SLOT)(\.metadata)?""")
        val PREVIEW = Regex(""".+\.$SLOT\.jpg""")
    }
}
