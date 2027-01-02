package com.swordfish.lemuroid.lib.library.covers

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.swordfish.lemuroid.common.files.CompoundExtensions
import com.swordfish.lemuroid.lib.library.db.entity.Game
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/** Finds cover and screen artwork packed inside the ZIP archive that contains a game ROM. */
object ZipArtworkScanner {
    const val MAX_ARCHIVE_BYTES = 2_000_000_000L
    const val MAX_ENTRIES = 2_000
    const val MAX_IMAGE_BYTES = 8_000_000
    const val MAX_EXTRACTED_ENTRIES = 16
    const val MAX_STREAM_BYTES = 64_000_000L

    internal const val CACHE_DIR = "zip-art"
    private const val READ_BUFFER_SIZE = 8_192

    /** Returns artwork stored inside [gameUri] when it points to a ZIP archive. */
    fun find(
        context: Context,
        game: Game,
        gameUri: Uri,
    ): FolderArtworkScanner.FolderArt {
        val outputDir = File(context.filesDir, CACHE_DIR)
        return when (gameUri.scheme) {
            "file" -> {
                val zipFile = gameUri.path?.let(::File) ?: return FolderArtworkScanner.FolderArt()
                scanZip(zipFile, game.fileName, gameExtension(game), outputDir)
            }
            "content" -> scanContentUri(context, gameUri, game, outputDir)
            else -> FolderArtworkScanner.FolderArt()
        }
    }

    /** Reads artwork from a ZIP file without decompressing ROM entries. Testable without Android. */
    fun scanZip(
        zipFile: File,
        gameName: String,
        gameExtension: String,
        outputDir: File,
    ): FolderArtworkScanner.FolderArt {
        if (!zipFile.isFile || zipFile.length() > MAX_ARCHIVE_BYTES) {
            return FolderArtworkScanner.FolderArt()
        }
        return try {
            ZipFile(zipFile).use { zip ->
                val sourceKey = "${zipFile.absolutePath}:${zipFile.length()}:${zipFile.lastModified()}"
                scanOpenZip(zip, sourceKey, gameName, gameExtension, outputDir)
            }
        } catch (exception: Exception) {
            Timber.w(exception, "Unable to read artwork from zip: ${zipFile.name}")
            FolderArtworkScanner.FolderArt()
        }
    }

    /**
     * Bounded fallback for non-seekable streams (some SAF providers). Stops after [MAX_STREAM_BYTES]
     * or [MAX_ENTRIES] entries so a large ROM is never fully read. Testable without Android.
     */
    fun scanStream(
        input: InputStream,
        gameName: String,
        gameExtension: String,
        outputDir: File,
        sourceKey: String,
    ): FolderArtworkScanner.FolderArt =
        try {
            val bounded = BoundedInputStream(input, MAX_STREAM_BYTES)
            val entries = ArrayList<ZipEntry>()
            val images = LinkedHashMap<String, ByteArray>()
            ZipInputStream(bounded).use { zip ->
                while (entries.size < MAX_ENTRIES && bounded.remaining > 0) {
                    val entry = zip.nextEntry ?: break
                    entries.add(entry)
                    if (isEligibleImage(entry, gameName)) {
                        val bytes = zip.readAtMost(MAX_IMAGE_BYTES + 1)
                        if (bytes.isNotEmpty() && bytes.size <= MAX_IMAGE_BYTES) {
                            images[entry.name] = bytes
                        }
                        if (images.size >= MAX_EXTRACTED_ENTRIES) {
                            zip.closeEntry()
                            break
                        }
                    }
                    zip.closeEntry()
                }
            }
            resolveArt(entries.map { it.name }, images, outputDir, sourceKey, gameName, gameExtension)
        } catch (exception: Exception) {
            Timber.w(exception, "Unable to stream artwork from zip")
            FolderArtworkScanner.FolderArt()
        }

    private fun scanOpenZip(
        zip: ZipFile,
        sourceKey: String,
        gameName: String,
        gameExtension: String,
        outputDir: File,
    ): FolderArtworkScanner.FolderArt {
        val enumeration = zip.entries()
        val entries = ArrayList<ZipEntry>()
        while (entries.size < MAX_ENTRIES && enumeration.hasMoreElements()) {
            entries.add(enumeration.nextElement())
        }
        val images = LinkedHashMap<String, ByteArray>()
        for (entry in entries) {
            if (!isEligibleImage(entry, gameName)) continue
            val bytes = zip.getInputStream(entry).use { it.readAtMost(MAX_IMAGE_BYTES + 1) }
            if (bytes.isNotEmpty() && bytes.size <= MAX_IMAGE_BYTES) {
                images[entry.name] = bytes
            }
            if (images.size >= MAX_EXTRACTED_ENTRIES) break
        }
        return resolveArt(entries.map { it.name }, images, outputDir, sourceKey, gameName, gameExtension)
    }

    private fun scanContentUri(
        context: Context,
        gameUri: Uri,
        game: Game,
        outputDir: File,
    ): FolderArtworkScanner.FolderArt {
        val descriptor =
            runCatching { context.contentResolver.openFileDescriptor(gameUri, "r") }.getOrNull()
                ?: return FolderArtworkScanner.FolderArt()
        return descriptor.use { pfd ->
            val size = pfd.statSize
            if (size > MAX_ARCHIVE_BYTES) return@use FolderArtworkScanner.FolderArt()
            val sourceKey = "$gameUri:$size"
            val fdResult =
                runCatching {
                    ZipFile(File("/proc/self/fd/${pfd.fd}")).use { zip ->
                        scanOpenZip(zip, sourceKey, game.fileName, gameExtension(game), outputDir)
                    }
                }
            if (fdResult.isSuccess) {
                fdResult.getOrThrow()
            } else {
                Timber.w(fdResult.exceptionOrNull(), "Unable to read artwork from content zip")
                val stream =
                    runCatching { context.contentResolver.openInputStream(gameUri) }.getOrNull()
                        ?: return@use FolderArtworkScanner.FolderArt()
                stream.use {
                    scanStream(it, game.fileName, gameExtension(game), outputDir, sourceKey)
                }
            }
        }
    }

    internal fun isZipUri(
        context: Context,
        uri: Uri,
    ): Boolean {
        val name =
            when (uri.scheme) {
                "file" -> uri.path?.let(::File)?.name
                "content" -> DocumentFile.fromSingleUri(context, uri)?.name ?: uri.lastPathSegment
                else -> null
            }
        return name?.endsWith(".zip", ignoreCase = true) == true
    }

    private fun gameExtension(game: Game): String = CompoundExtensions.extension(game.fileName.substringAfterLast('/'))

    private fun isEligibleImage(
        entry: ZipEntry,
        gameName: String,
    ): Boolean =
        !entry.isDirectory &&
            !entry.name.contains("..") &&
            !entry.name.startsWith("/") &&
            (entry.size < 0 || entry.size <= MAX_IMAGE_BYTES) &&
            (FolderArtworkScanner.isImageName(entry.name) || isCartEntry(entry.name, gameName))

    private fun isCartEntry(
        name: String,
        gameName: String,
    ): Boolean {
        if (!name.endsWith(".p8.png", ignoreCase = true)) return false
        val candidate = if ('/' in gameName) name else name.substringAfterLast('/')
        return candidate.equals(gameName, ignoreCase = true)
    }

    private fun resolveArt(
        entryNames: List<String>,
        images: Map<String, ByteArray>,
        outputDir: File,
        sourceKey: String,
        gameName: String,
        gameExtension: String,
    ): FolderArtworkScanner.FolderArt {
        val pairs =
            entryNames.map { name ->
                val bytes = images[name]?.takeIf { FolderArtworkScanner.isImageName(name) }
                name.substringAfterLast('/') to bytes?.let { writeArtwork(outputDir, sourceKey, name, it) }
            }
        val fileName = gameName.substringAfterLast('/')
        val baseName = CompoundExtensions.discard(fileName)
        val isCart = fileName.endsWith(".p8.png", ignoreCase = true)
        val art = FolderArtworkScanner.resolve(pairs, baseName, if (isCart) "p8.png" else gameExtension)
        if (!isCart || art.cover != null) return art
        val entry =
            if (gameName in images) {
                gameName
            } else {
                images.keys.singleOrNull { isCartEntry(it, gameName) } ?: return art
            }
        return art.copy(cover = writeLabelArtwork(outputDir, images.getValue(entry)))
    }

    private fun writeLabelArtwork(
        outputDir: File,
        bytes: ByteArray,
    ): String? {
        val file = File(File(outputDir, Pico8ArtScanner.sha256(bytes)), "label.png")
        if (file.isFile && file.length() > 0) return file.toURI().toString()
        return Pico8Label.extractTo(bytes, file)?.toURI()?.toString()
    }

    private fun writeArtwork(
        outputDir: File,
        sourceKey: String,
        entryName: String,
        bytes: ByteArray,
    ): String {
        val extension = entryName.substringAfterLast('.', "").lowercase()
        val key = "$sourceKey:$entryName".hashCode().toUInt().toString(16)
        val file = File(File(outputDir, key), "art.$extension")
        return runCatching {
            if (file.isFile && file.length().toInt() == bytes.size) {
                return@runCatching file.toURI().toString()
            }
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
            file.toURI().toString()
        }.getOrDefault("")
    }

    private fun InputStream.readAtMost(limit: Int): ByteArray {
        val output = ByteArrayOutputStream(minOf(limit, READ_BUFFER_SIZE))
        val buffer = ByteArray(READ_BUFFER_SIZE)
        var total = 0
        while (total < limit) {
            val read = read(buffer, 0, minOf(buffer.size, limit - total))
            if (read < 0) break
            output.write(buffer, 0, read)
            total += read
        }
        return output.toByteArray()
    }

    private class BoundedInputStream(
        private val source: InputStream,
        var remaining: Long,
    ) : InputStream() {
        override fun read(): Int {
            if (remaining <= 0) return -1
            val value = source.read()
            if (value >= 0) remaining--
            return value
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (remaining <= 0) return -1
            val result = source.read(buffer, offset, minOf(length.toLong(), remaining).toInt())
            if (result > 0) remaining -= result
            return result
        }
    }
}
