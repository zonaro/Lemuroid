package com.swordfish.lemuroid.lib.library.covers

import android.content.Context
import android.net.Uri
import com.swordfish.lemuroid.lib.library.db.entity.Game
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * Capa vindura do próprio cartucho PICO-8: o `.p8.png` contém a etiqueta 128x128 no centro.
 * O cartucho `.p8` (texto) não tem arte, e um PNG inválido ou sem etiqueta não vira capa.
 *
 * A parte [find] com leitor/arquivo de saída injetados é pura e testável sem Android; o overload
 * com [Context] lê o conteúdo e grava no armazenamento privado do app.
 */
object Pico8ArtScanner {
    internal const val CACHE_DIR = "pico8-art"

    private val HEX = "0123456789abcdef".toCharArray()

    /** True quando [fileName] é um cartucho PICO-8 (`.p8` ou `.p8.png`). */
    fun isPico8Cart(fileName: String): Boolean {
        val lower = fileName.lowercase(Locale.ROOT)
        return lower.endsWith(".p8.png") || lower.endsWith(".p8")
    }

    /** Faz o scan do cartucho de [game] e devolve a capa recortada, quando houver etiqueta. */
    fun find(
        context: Context,
        game: Game,
    ): FolderArtworkScanner.FolderArt =
        find(
            game = game,
            readBytes = { readUriBytes(context, it) },
            outputDir = File(context.filesDir, CACHE_DIR),
            toUri = { Uri.fromFile(it).toString() },
        )

    /**
     * Scan testável sem Android: [readBytes] lê o cartucho, [outputDir] recebe o recorte e
     * [toUri] converte o arquivo em URI de capa.
     */
    fun find(
        game: Game,
        readBytes: (String) -> ByteArray?,
        outputDir: File,
        toUri: (File) -> String,
    ): FolderArtworkScanner.FolderArt {
        if (!game.fileName.endsWith(".p8.png", ignoreCase = true)) return FolderArtworkScanner.FolderArt()
        val bytes = runCatching { readBytes(game.fileUri) }.getOrNull() ?: return FolderArtworkScanner.FolderArt()
        if (bytes.isEmpty() || bytes.size > Pico8Label.MAX_BYTES) return FolderArtworkScanner.FolderArt()

        // All new games have id 0 until Room inserts the batch. The URI stays stable across that insert.
        val prefix = "label-${sha256(game.fileUri.toByteArray())}-"
        val safeName = "$prefix${sha256(bytes)}.png"
        val output = File(outputDir, safeName)
        if (output.isFile && output.length() > 0) return FolderArtworkScanner.FolderArt(cover = toUri(output))
        val extracted = Pico8Label.extractTo(bytes, output) ?: return FolderArtworkScanner.FolderArt()
        outputDir
            .listFiles()
            ?.filter { it.name.startsWith(prefix) && it.name.endsWith(".png") && it.name != safeName }
            ?.forEach { it.delete() }
        return FolderArtworkScanner.FolderArt(cover = toUri(extracted))
    }

    private fun readUriBytes(
        context: Context,
        uriString: String,
    ): ByteArray? {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        return runCatching {
            when (uri.scheme) {
                "file" -> {
                    val path = uri.path ?: return null
                    val file = File(path)
                    if (!file.isFile || file.length() > Pico8Label.MAX_BYTES) null else file.readBytes()
                }
                "content" -> context.contentResolver.openInputStream(uri)?.use { it.readAtMost(Pico8Label.MAX_BYTES) }
                else -> null
            }
        }.getOrNull()
    }

    private fun InputStream.readAtMost(limit: Long): ByteArray? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) return null
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    internal fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val builder = StringBuilder(digest.size * 2)
        for (byte in digest) {
            val value = byte.toInt() and 0xFF
            builder.append(HEX[value shr 4])
            builder.append(HEX[value and 0x0F])
        }
        return builder.toString()
    }
}
