package com.swordfish.lemuroid.lib.game

import android.content.Context
import android.net.Uri
import com.swordfish.lemuroid.lib.library.CoreID
import com.swordfish.lemuroid.lib.library.db.entity.Game
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

object LocalCable {
    @Volatile
    var sessionId: String? = null
        private set

    fun clearSession() {
        sessionId = null
    }

    private fun hash(data: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") {
            "%02x".format(it)
        }

    private fun key(game: Game) = hash((game.systemId + "|" + game.fileUri).toByteArray())

    private fun prefs(context: Context) = context.getSharedPreferences("local-cable", 0)

    private fun partner(
        context: Context,
        game: Game,
    ) = prefs(context).getString(key(game), null)?.takeIf { it.matches(Regex("[a-f0-9]{64}")) }

    fun label(
        context: Context,
        game: Game,
    ) = prefs(context).getString(key(game) + "-name", null)

    fun saveGame(
        context: Context,
        game: Game,
        core: CoreID,
    ): Game {
        if (core != CoreID.TGBDUAL) return game
        val other = partner(context, game) ?: "same"
        return game.copy(fileName = "Link-" + key(game) + "-" + other + ".gb")
    }

    fun validate(bytes: ByteArray) {
        require(bytes.size in 32768..8388608 && bytes.size % 16384 == 0) { "Selecione uma ROM GB ou GBC descompactada" }
        var check = 0
        for (i in 0x134..0x14c) check = check - bytes[i] - 1
        require(check.toByte() == bytes[0x14d]) { "Cabeçalho de Game Boy inválido" }
    }

    fun select(
        context: Context,
        game: Game,
        bytes: ByteArray?,
        sourceName: String? = null,
    ) {
        val id =
            bytes?.let {
                validate(it)
                val digest = hash(it)
                val file = android.util.AtomicFile(File(context.filesDir, "link-$digest.gb"))
                if (!file.baseFile.exists()) {
                    val stream = file.startWrite()
                    try {
                        stream.write(it)
                        file.finishWrite(stream)
                    } catch (error: Exception) {
                        file.failWrite(stream)
                        throw error
                    }
                }
                digest
            }
        val title =
            bytes
                ?.copyOfRange(0x134, 0x143)
                ?.toString(Charsets.US_ASCII)
                ?.substringBefore('\u0000')
                ?.trim()
        val editor = prefs(context).edit()
        if (id == null) {
            editor
                .remove(key(game))
                .remove(key(game) + "-name")
                .remove(key(game) + "-source")
        } else {
            editor
                .putString(key(game), id)
                .putString(key(game) + "-name", title)
                .putString(key(game) + "-source", sourceName)
        }
        check(editor.commit())
    }

    fun partnerHash(
        context: Context,
        game: Game,
    ): String? = partner(context, game)

    fun partnerBytes(
        context: Context,
        game: Game,
    ): ByteArray? =
        partner(context, game)?.let { digest ->
            File(context.filesDir, "link-$digest.gb")
                .takeIf { it.isFile }
                ?.readBytes()
        }

    fun partnerSource(
        context: Context,
        game: Game,
    ): String? = prefs(context).getString(key(game) + "-source", null)

    fun compare(
        context: Context,
        game: Game,
    ): CableComparison? {
        val current = readGame(context, game) ?: return null
        val partner = partnerBytes(context, game) ?: return null
        return compareRoms(current, game.fileName, partner, partnerSource(context, game))
    }

    private fun readGame(
        context: Context,
        game: Game,
    ): ByteArray? {
        val patch = PatchSession.resolve(context.cacheDir, game.fileUri, game.fileName)
        if (patch?.isFile == true) return patch.readBytes()
        return runCatching {
            val uri = Uri.parse(game.fileUri)
            val stream =
                when {
                    uri.scheme == "file" -> File(uri.path ?: return null).inputStream()
                    uri.scheme == null -> File(game.fileUri).inputStream()
                    else -> context.contentResolver.openInputStream(uri) ?: return null
                }
            stream.use { it.readBytes() }
        }.getOrNull()
    }

    fun pack(
        context: Context,
        game: Game,
        first: File,
    ): ByteArray {
        require(first.length() in 32768L..8388608L)
        val left = first.readBytes()
        val right = partner(context, game)?.let { File(context.filesDir, "link-$it.gb").readBytes() } ?: left
        return packRoms(left, right)
    }

    /**
     * Serializes two ROMs into the Link Cable payload without touching Android storage, so the
     * local cable path can be exercised independently of the friend service.
     */
    fun packRoms(
        left: ByteArray,
        right: ByteArray?,
    ): ByteArray {
        val partner = right ?: left
        validate(left)
        validate(partner)
        return ByteBuffer
            .allocate(8 + left.size + partner.size)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put("LGB2".toByteArray())
            .putInt(left.size)
            .put(left)
            .put(partner)
            .array()
            .also {
                sessionId =
                    "tgb2/" + hash(it)
            }
    }
}
