package com.swordfish.lemuroid.lib.storage.smb

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/** The file operations needed for sync, including its commit boundary. */
abstract class SmbFiles : Closeable {
    abstract fun list(directory: String): List<SmbShare.Entry>

    abstract fun folderExists(path: String): Boolean

    abstract fun makeDirectories(path: String)

    abstract fun info(path: String): SmbShare.Entry?

    abstract fun openRead(path: String): InputStream

    protected abstract fun create(path: String): OutputStream

    protected abstract fun rename(
        source: String,
        target: String,
        replace: Boolean,
    )

    protected abstract fun remove(path: String)

    /** Retry only this profile's failed deletes. A different device may be uploading in the same directory. */
    fun retryCleanup(
        directory: String,
        pending: MutableSet<String>,
    ) {
        pending.removeAll { path ->
            if (path.substringBeforeLast('\\') != directory || !PART.matches(path.substringAfterLast('\\'))) {
                return@removeAll false
            }
            runCatching { if (info(path) != null) remove(path) }.isSuccess
        }
    }

    /** Each writer owns its temporary file. A failed close must never promote a buffered prefix. */
    fun replaceFile(
        path: String,
        size: Long,
        previous: SmbShare.Entry?,
        pending: MutableSet<String>,
        beforeCommit: () -> Unit,
        write: (OutputStream) -> Unit,
    ) {
        val parent = path.substringBeforeLast(SmbConfig.SMB_SEPARATOR, "")
        val part = SmbShare.join(parent, ".jolven-${UUID.randomUUID()}.part")
        val stream = create(part)
        try {
            stream.use(write)
            if (info(part)?.size != size) throw IOException("Incomplete SMB upload")
            beforeCommit()
            if (info(path) != previous) throw IOException("SMB destination changed during sync")
            rename(part, path, replace = previous != null)
        } catch (failure: Throwable) {
            runCatching { remove(part) }.onFailure { pending.add(part) }
            throw failure
        }
    }

    private companion object {
        val PART = Regex("""\.jolven-[a-f0-9-]{36}\.part""")
    }
}
