package com.swordfish.lemuroid.lib.savesync

import com.swordfish.lemuroid.lib.storage.smb.SmbFiles
import com.swordfish.lemuroid.lib.storage.smb.SmbShare
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Files on disk exercise the same staged replacement as SMB, including failures at close and rename. */
internal class TestSmbFiles(
    private val root: File,
) : SmbFiles() {
    var offline = false
    var interruptUpload = false
    var failClose = false
    var failRename = false
    var transformRead: (InputStream) -> InputStream = { it }
    var beforeUploadClose: () -> Unit = {}

    private fun file(path: String): File {
        if (offline) throw IOException("NAS offline")
        return File(root, path.replace('\\', '/'))
    }

    override fun list(directory: String) =
        file(directory).listFiles().orEmpty().mapNotNull { info(SmbShare.join(directory, it.name)) }

    override fun folderExists(path: String) = file(path).isDirectory

    override fun makeDirectories(path: String) {
        file(path).mkdirs()
    }

    override fun info(path: String): SmbShare.Entry? {
        val file = file(path)
        if (!file.exists()) return null
        return SmbShare.Entry(file.name, path, file.length(), file.lastModified(), file.isDirectory)
    }

    override fun openRead(path: String): InputStream = transformRead(file(path).inputStream())

    override fun create(path: String): OutputStream {
        val target = file(path)
        check(target.createNewFile())
        return object : FilterOutputStream(target.outputStream()) {
            override fun write(
                bytes: ByteArray,
                offset: Int,
                length: Int,
            ) {
                if (interruptUpload) {
                    out.write(bytes, offset, length / 2)
                    throw IOException("connection lost during write")
                }
                out.write(bytes, offset, length)
            }

            override fun close() {
                super.close()
                beforeUploadClose()
                if (failClose) throw IOException("flush failed")
            }
        }
    }

    override fun rename(
        source: String,
        target: String,
        replace: Boolean,
    ) {
        if (failRename || !replace && file(target).exists() || !file(source).renameTo(file(target))) {
            throw IOException("rename failed")
        }
    }

    override fun remove(path: String) {
        file(path).delete()
    }

    override fun close() = Unit
}
