package com.swordfish.lemuroid.app.mobile.feature.main

import android.app.AlertDialog
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import com.swordfish.lemuroid.app.shared.library.LibraryIndexScheduler
import com.swordfish.lemuroid.lib.storage.smb.SmbConfig
import com.swordfish.lemuroid.lib.storage.smb.SmbConfigStore
import com.swordfish.lemuroid.lib.storage.smb.SmbShare
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal fun ExplorerActivity.networkMenu() {
    val store = SmbConfigStore(this)
    work {
        val config = withContext(Dispatchers.IO) { store.load() }
        if (config == null) {
            editConnection(store, null)
        } else {
            val enabled = store.librarySource == SmbConfigStore.LibrarySource.SMB
            choose(
                config.label,
                listOf(
                    "Explorar NAS",
                    if (enabled) "Desativar indexação" else "Adicionar à biblioteca de jogos",
                    "Editar conexão",
                    "Esquecer conexão",
                ),
            ) { index ->
                when (index) {
                    0 -> browseShare(config, config.folder)
                    1 -> {
                        store.librarySource =
                            if (enabled) SmbConfigStore.LibrarySource.LOCAL else SmbConfigStore.LibrarySource.SMB
                        LibraryIndexScheduler.scheduleLibrarySync(applicationContext)
                        toast("Biblioteca agendada para atualização")
                    }
                    2 -> editConnection(store, config)
                    3 ->
                        AlertDialog
                            .Builder(this)
                            .setTitle("Esquecer este NAS?")
                            .setMessage("Os arquivos no servidor serão mantidos.")
                            .setPositiveButton(
                                "Esquecer",
                            ) { _, _ -> store.forget() }
                            .setNegativeButton("Cancelar", null)
                            .show()
                }
            }
        }
    }
}

private fun ExplorerActivity.editConnection(
    store: SmbConfigStore,
    previous: SmbConfig?,
) {
    val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    fun field(
        label: String,
        value: String?,
    ) = EditText(this).apply {
        hint = label
        setSingleLine()
        setText(value.orEmpty())
        form.addView(this)
    }
    val server = field("Servidor ou endereço IP", previous?.server)
    val folder = field("Compartilhamento/pasta", previous?.path)
    val user = field("Usuário • vazio para convidado", previous?.user)
    val password = field("Senha", null)
    password.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    AlertDialog
        .Builder(this)
        .setTitle("SMB • rede de confiança")
        .setView(form)
        .setNegativeButton("Cancelar", null)
        .setPositiveButton("Testar e salvar") { _, _ ->
            val config =
                SmbConfig(
                    "",
                    server.text.toString().trim(),
                    "/" +
                        folder.text
                            .toString()
                            .trim()
                            .trimStart('/'),
                    user.text.isNotBlank(),
                    user.text.toString().trim(),
                    password.text.toString(),
                )
            work {
                require(
                    config.isValid() &&
                        config.path.split('/', '\\').none {
                            it == ".." || it == "."
                        },
                ) { "Informe servidor e compartilhamento" }
                withContext(Dispatchers.IO) {
                    SmbShare.open(config).use { check(it.folderExists(config.folder)) { "Pasta não encontrada" } }
                    store.librarySource = SmbConfigStore.LibrarySource.LOCAL
                    store.save(config)
                }
                networkMenu()
            }
        }.show()
}

private fun ExplorerActivity.browseShare(
    config: SmbConfig,
    folder: String,
) {
    work {
        val entries =
            withContext(Dispatchers.IO) {
                SmbShare.open(config).use { share ->
                    share
                        .list(folder)
                        .filter { validLeaf(it.name) }
                        .sortedWith(
                            compareByDescending<SmbShare.Entry> { it.isDirectory }.thenBy { it.name.lowercase() },
                        )
                }
            }
        val up = folder != config.folder
        val names = entries.map { (if (it.isDirectory) "📁 " else "") + it.name }
        choose(config.shareName + "/" + folder, listOf(if (up) "↑ Voltar" else "Opções do NAS") + names) { i ->
            if (i == 0) {
                if (up) browseShare(config, folder.substringBeforeLast('\\', "")) else networkMenu()
            } else {
                val entry = entries[i - 1]
                if (entry.isDirectory) {
                    browseShare(config, entry.path)
                } else {
                    choose(entry.name, listOf("Salvar cópia…", "Analisar ROM ou patch")) { action ->
                        work {
                            require(
                                entry.size in 0..(512L * 1024 * 1024),
                            ) { "Para arquivos grandes use a biblioteca SMB" }
                            val file =
                                withContext(Dispatchers.IO) {
                                    val tmp = File.createTempFile("import-", ".part", cacheDir)
                                    SmbShare.open(config).use { share ->
                                        share.openRead(entry.path).use { input ->
                                            tmp.outputStream().use { output ->
                                                check(
                                                    input.copyLimited(output, entry.size) == entry.size,
                                                )
                                            }
                                        }
                                    }
                                    tmp
                                }
                            if (action == 0) export(file, entry.name) else GameImports(this).offer(file, entry.name)
                        }
                    }
                }
            }
        }
    }
}
