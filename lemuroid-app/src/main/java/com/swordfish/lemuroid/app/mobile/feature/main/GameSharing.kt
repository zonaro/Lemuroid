package com.swordfish.lemuroid.app.mobile.feature.main

import android.app.AlertDialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.EditText
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import com.swordfish.lemuroid.lib.game.PatchSession
import com.swordfish.lemuroid.lib.library.db.entity.Game
import com.swordfish.lemuroid.lib.storage.DirectoriesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

internal class GameSharing(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private val prefs = context.getSharedPreferences("save-slots", 0)
    private val links = context.getSharedPreferences("patch-links", 0)

    private fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    fun menu(
        game: Game,
        source: Uri? = null,
    ) {
        val choices = mutableListOf("ROM", "Save…", "Capa", "Somente o patch")
        val hash = links.getString(game.fileName, null)
        AlertDialog
            .Builder(context)
            .setTitle("Compartilhar • " + game.title)
            .setItems(choices.toTypedArray()) { _, index ->
                when (index) {
                    0 ->
                        send("*/*") {
                            val uri = StorageAccess.sharedUri(context, source ?: Uri.parse(game.fileUri))
                            require(uri.scheme == "content")
                            uri
                        }
                    1 -> slots(game, true)
                    2 ->
                        if (game.coverFrontUrl.isNullOrBlank()) {
                            toast("Este jogo não tem capa salva")
                        } else {
                            send("image/png") {
                                val request =
                                    ImageRequest
                                        .Builder(context)
                                        .data(game.coverFrontUrl)
                                        .size(2048, 2048)
                                        .allowHardware(false)
                                        .build()
                                val image = requireNotNull(context.imageLoader.execute(request).drawable).toBitmap()
                                stage("capa.png") { target ->
                                    target.outputStream().use {
                                        check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                                    }
                                }
                            }
                        }
                    3 ->
                        if (hash == null || !hash.matches(Regex("[a-f0-9]{64}"))) {
                            toast("O patch original não está associado a esta ROM")
                        } else {
                            send("application/octet-stream") {
                                val file = File(context.filesDir, "saved-patches/$hash")
                                check(file.isFile && PatchSession.hash(file.readBytes()) == hash)
                                stage(links.getString("label.$hash", null) ?: "patch.bin") { file.copyTo(it) }
                            }
                        }
                }
            }.setNegativeButton("Cancelar", null)
            .show()
    }

    fun slots(
        game: Game,
        sharing: Boolean,
    ) {
        val key = game.systemId + "|" + game.fileName
        val active = prefs.getString(key, "").orEmpty()
        val ids = listOf("") + prefs.getStringSet("list.$key", emptySet()).orEmpty().sorted()
        val labels =
            ids.map { id ->
                val label = if (id.isEmpty()) "Principal" else prefs.getString("title.$id", "Partida").orEmpty()
                (if (active == id) "✓ " else "") + label
            }

        fun activate(id: String) {
            prefs.edit().putString(key, id).apply()
            toast("Partida selecionada para a próxima abertura")
        }
        val dialog =
            AlertDialog
                .Builder(context)
                .setTitle(if (sharing) "Escolha o save para enviar" else "Partida para abrir")
                .setItems(labels.toTypedArray()) { _, index ->
                    val selected = ids[index]
                    if (!sharing) {
                        activate(selected)
                    } else {
                        val name =
                            game
                                .copy()
                                .apply { saveSlot = selected }
                                .saveName
                                .substringBeforeLast('.') + ".srm"
                        val file = File(DirectoriesManager(context).getSavesDirectory(), name)
                        if (name != File(name).name || !file.isFile || file.length() == 0L) {
                            toast("Sem save interno nesta partida. Salve dentro do jogo e saia primeiro.")
                        } else {
                            send("application/octet-stream") { stage(name) { file.copyTo(it) } }
                        }
                    }
                }.setNegativeButton("Cancelar", null)
        if (!sharing) {
            dialog.setPositiveButton("Nova partida") { _, _ ->
                val input =
                    EditText(context).apply {
                        hint = "Nome da partida"
                        setSingleLine()
                    }
                AlertDialog
                    .Builder(context)
                    .setTitle("Começar do zero")
                    .setView(input)
                    .setPositiveButton("Criar") { _, _ ->
                        val label =
                            input.text
                                .toString()
                                .trim()
                                .take(48)
                        if (label.isBlank() || labels.any { it.removePrefix("✓ ").equals(label, true) }) {
                            toast("Escolha um nome diferente")
                        } else {
                            val id =
                                UUID
                                    .randomUUID()
                                    .toString()
                                    .replace("-", "")
                                    .take(16)
                            prefs
                                .edit()
                                .putStringSet("list.$key", ids.drop(1).toSet() + id)
                                .putString("title.$id", label)
                                .apply()
                            activate(id)
                        }
                    }.setNegativeButton("Cancelar", null)
                    .show()
            }
        }
        dialog.show()
    }

    private fun stage(
        name: String,
        write: (File) -> Unit,
    ): Uri {
        val root = File(context.cacheDir, "shared-game")
        root
            .listFiles()
            ?.filter { System.currentTimeMillis() - it.lastModified() > 86400000L }
            ?.forEach { it.deleteRecursively() }
        val folder = File(root, UUID.randomUUID().toString())
        check(folder.mkdirs())
        val file = File(folder, safeName(name))
        write(file)
        return FileProvider.getUriForFile(context, context.packageName + ".explorer", file)
    }

    private fun send(
        mime: String,
        getUri: suspend () -> Uri,
    ) {
        scope.launch {
            try {
                val uri = withContext(Dispatchers.IO) { getUri() }
                val intent =
                    Intent(Intent.ACTION_SEND).apply {
                        type = mime
                        putExtra(Intent.EXTRA_STREAM, uri)
                        clipData = ClipData.newRawUri("Jolven", uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                context.startActivity(Intent.createChooser(intent, "Compartilhar"))
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                toast("Arquivo indisponível. Confira a origem ou salve uma cópia local.")
            }
        }
    }
}
