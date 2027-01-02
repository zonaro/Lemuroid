package com.swordfish.lemuroid.app.mobile.feature.main

import android.app.AlertDialog
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.text.format.Formatter
import android.widget.EditText
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.lifecycleScope
import coil.compose.AsyncImage
import com.swordfish.lemuroid.lib.savesync.SaveSyncManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Date
import javax.inject.Inject
import kotlin.coroutines.coroutineContext

class ExplorerActivity : ImportActivity() {
    @Inject lateinit var sync: SaveSyncManager
    private val fs by lazy { ExplorerFiles(contentResolver) }
    private val prefs by lazy { getSharedPreferences("explorer", MODE_PRIVATE) }

    private class Pane {
        val stack = mutableStateListOf<ExplorerEntry>()
        var entries by mutableStateOf<List<ExplorerEntry>>(emptyList())
        var search by mutableStateOf("")
        var grid by mutableStateOf(false)
        var order by mutableIntStateOf(0)
        var listing: Job? = null
        var loading by mutableStateOf(false)
        val here get() = stack.lastOrNull()
    }

    private val panes = listOf(Pane(), Pane())
    private var active by mutableIntStateOf(0)
    private var split by mutableStateOf(false)
    private val pane get() = panes[active]
    private val selection = mutableStateListOf<ExplorerEntry>()
    private var clipboard by mutableStateOf<List<ExplorerEntry>>(emptyList())
    private var moving by mutableStateOf(false)
    private var busy by mutableStateOf(false)
    private var operation: Job? = null
    private var unrestricted by mutableStateOf(false)
    private var awaitingStorage = false
    private val legacyRequest =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            refreshAccess()
            if (!unrestricted) StorageAccess.settings(this)
        }

    private fun refreshAccess() {
        unrestricted = StorageAccess.enabled(this)
        if (!unrestricted) {
            for (panel in panes) {
                if (panel.here?.uri?.scheme == "file") {
                    panel.listing?.cancel()
                    panel.stack.clear()
                    panel.entries = emptyList()
                    panel.loading = false
                }
            }
            selection.removeAll { it.uri.scheme == "file" }
            clipboard = clipboard.filter { it.uri.scheme != "file" }
        } else if (awaitingStorage) {
            awaitingStorage = false
            browseDevice()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshAccess()
    }

    private fun browseDevice() {
        if (!StorageAccess.enabled(this)) {
            confirm(
                "Acesso a todos os arquivos",
                "Permitir ao explorador ler, copiar, editar e excluir arquivos do armazenamento " +
                    "compartilhado? Você também pode usar apenas pastas escolhidas.",
            ) {
                awaitingStorage = true
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    StorageAccess.settings(this)
                } else {
                    legacyRequest.launch(StorageAccess.legacy)
                }
            }
            return
        }
        val volumes = StorageAccess.volumes(this)
        val panel = pane

        fun open(file: File) {
            panel.stack.clear()
            enter(panel, fs.entry(DocumentFile.fromFile(file)))
        }
        if (volumes.size == 1) {
            open(volumes.first())
        } else {
            choose("Armazenamento", volumes.map { it.path }) { open(volumes[it]) }
        }
    }

    private var showHidden by mutableStateOf(false)

    private val openTree =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                work {
                    val grant = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    runCatching { contentResolver.takePersistableUriPermission(uri, grant) }.onFailure {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    openRoot(uri)
                }
            }
        }
    private val openFiles =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) {
                work {
                    clipboard =
                        withContext(Dispatchers.IO) {
                            uris.map { fs.entry(requireNotNull(DocumentFile.fromSingleUri(this@ExplorerActivity, it))) }
                        }
                    moving = false
                    toast("Escolha uma pasta e toque em Colar")
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showHidden = prefs.getBoolean("hidden", false)
        split = prefs.getBoolean("split", false)
        panes.forEachIndexed { index, panel ->
            panel.grid = prefs.getBoolean("grid$index", false)
            prefs.getString("last$index", null)?.let { restore(panel, it) }
        }
        setContent {
            MaterialTheme(
                colorScheme =
                    if (androidx.compose.foundation.isSystemInDarkTheme()) {
                        darkColorScheme()
                    } else {
                        lightColorScheme()
                    },
            ) {
                Surface(Modifier.fillMaxSize()) { FilesScreen() }
            }
        }
    }

    private fun openRoot(uri: Uri) {
        val panel = pane
        work {
            val root =
                withContext(Dispatchers.IO) {
                    fs.entry(requireNotNull(DocumentFile.fromTreeUri(this@ExplorerActivity, uri)))
                }
            panel.stack.clear()
            enter(panel, root)
        }
    }

    private fun restore(
        panel: Pane,
        saved: String,
    ) {
        work {
            val trail =
                withContext(Dispatchers.IO) {
                    val parts = saved.split('\n')
                    val uri = Uri.parse(parts.first())
                    if (uri.scheme == "file") {
                        val root =
                            StorageAccess.volumes(this@ExplorerActivity).firstOrNull { Uri.fromFile(it) == uri }
                                ?: return@withContext emptyList<ExplorerEntry>()
                        val entries = mutableListOf(fs.entry(DocumentFile.fromFile(root)))
                        var previous = root
                        for (part in parts.drop(1)) {
                            val next = File(requireNotNull(Uri.parse(part).path)).canonicalFile
                            if (next.parentFile != previous || !next.isDirectory || !next.canRead()) break
                            entries += fs.entry(DocumentFile.fromFile(next))
                            previous = next
                        }
                        return@withContext entries
                    }
                    val tree =
                        DocumentsContract.buildTreeDocumentUri(
                            requireNotNull(uri.authority),
                            DocumentsContract.getTreeDocumentId(uri),
                        )
                    var doc = requireNotNull(DocumentFile.fromTreeUri(this@ExplorerActivity, tree))
                    require(doc.canRead()) { "Autorize a pasta novamente" }
                    val result = mutableListOf(fs.entry(doc))
                    for (part in parts.drop(1)) {
                        doc = doc.listFiles().firstOrNull { it.uri.toString() == part } ?: break
                        result += fs.entry(doc)
                    }
                    result
                }
            if (trail.isEmpty()) return@work
            panel.stack.clear()
            panel.stack.addAll(trail)
            reload(panel)
        }
    }

    private fun enter(
        panel: Pane,
        entry: ExplorerEntry,
    ) {
        panel.stack.add(entry)
        reload(panel)
    }

    private fun trail(panel: Pane) = panel.stack.joinToString("\n") { it.uri.toString() }

    private fun reload(panel: Pane) {
        panel.listing?.cancel()
        panel.entries = emptyList()
        panel.search = ""
        selection.clear()
        val target = panel.here ?: return
        prefs.edit().putString("last" + panes.indexOf(panel), trail(panel)).apply()
        panel.listing =
            lifecycleScope.launch {
                panel.loading = true
                try {
                    panel.entries =
                        withContext(Dispatchers.IO) {
                            require(target.doc.canRead()) { "Sem acesso à pasta" }
                            target.doc.listFiles().map {
                                ensureActive()
                                fs.entry(it)
                            }
                        }
                } catch (e: Exception) {
                    if (e !is CancellationException) toast(e.message ?: "Erro de leitura")
                } finally {
                    if (isActive) panel.loading = false
                }
            }
    }

    private fun back() {
        when {
            selection.isNotEmpty() -> selection.clear()
            pane.search.isNotEmpty() -> pane.search = ""
            pane.stack.size > 1 -> {
                pane.stack.removeAt(pane.stack.lastIndex)
                reload(pane)
            }
            busy -> toast("Conclua ou cancele a transferência antes de sair")
            else -> finish()
        }
    }

    private fun runFiles(task: suspend () -> Unit) {
        if (busy) return toast("Operação em andamento")
        busy = true
        operation =
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) { task() }
                    toast("Operação concluída")
                } catch (e: Exception) {
                    toast(
                        if (e is CancellationException) {
                            "Cancelada. Itens já concluídos foram mantidos."
                        } else {
                            e.message
                                ?: "Falha na operação"
                        },
                    )
                } finally {
                    busy = false
                    panes.forEach(::reload)
                }
            }
    }

    private fun prompt(
        title: String,
        initial: String,
        multiline: Boolean = false,
        done: (String) -> Unit,
    ) {
        val input =
            EditText(this).apply {
                setText(initial)
                if (!multiline) {
                    setSingleLine()
                } else {
                    minLines = 8
                    maxLines = 16
                }
            }
        AlertDialog
            .Builder(this)
            .setTitle(title)
            .setView(input)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Continuar") { _, _ -> done(input.text.toString()) }
            .show()
    }

    private fun confirm(
        title: String,
        body: String,
        done: () -> Unit,
    ) {
        AlertDialog
            .Builder(this)
            .setTitle(title)
            .setMessage(body)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Confirmar") { _, _ -> done() }
            .show()
    }

    private fun info(
        title: String,
        body: String,
    ) {
        AlertDialog
            .Builder(this)
            .setTitle(title)
            .setMessage(body)
            .setPositiveButton("Fechar", null)
            .show()
    }

    private fun locations() {
        val grants =
            contentResolver.persistedUriPermissions.filter {
                it.isReadPermission &&
                    DocumentsContract.isTreeUri(it.uri)
            }
        val bookmarks = prefs.getStringSet("pins", emptySet()).orEmpty().toList()
        choose(
            "Locais",
            listOf("Abrir pasta ou USB…", "Importar do Drive ou de outro provedor…", "Saves sincronizados") +
                grants.map { DocumentsContract.getTreeDocumentId(it.uri) } +
                bookmarks.map { "★ " + it.substringBefore('\n') },
        ) { index ->
            when {
                index == 0 -> openTree.launch(null)
                index == 1 -> openFiles.launch(arrayOf("*/*"))
                index == 2 -> cloud()
                index - 3 < grants.size -> openRoot(grants[index - 3].uri)
                else -> {
                    val pin = bookmarks[index - 3 - grants.size]
                    choose(pin.substringBefore('\n'), listOf("Abrir", "Remover favorito")) {
                        if (it == 0) {
                            restore(pane, pin.substringAfter('\n'))
                        } else {
                            prefs.edit().putStringSet("pins", (bookmarks - pin).toSet()).apply()
                        }
                    }
                }
            }
        }
    }

    private fun cloud() {
        if (!sync.canBrowseCloud || !sync.isConfigured()) {
            val activity = sync.getSettingsActivity()
            if (activity == null) return openFiles.launch(arrayOf("*/*"))
            return choose(sync.getProvider(), listOf("Configurar sincronização", "Abrir arquivos do Drive…")) {
                if (it == 0) startActivity(Intent(this, activity)) else openFiles.launch(arrayOf("*/*"))
            }
        }
        work {
            val files = withContext(Dispatchers.IO) { sync.listCloudSaves() }
            choose("Google Drive • exportar cópia", files.map { it.name + " · " + size(it.bytes) }) { index ->
                val save = files[index]
                work {
                    val temp =
                        withContext(Dispatchers.IO) {
                            File.createTempFile("import-", ".part", cacheDir).also { file ->
                                file.outputStream().use { sync.exportCloudSave(save, it) }
                            }
                        }
                    export(temp, save.name)
                }
            }
        }
    }

    private fun size(n: Long) = Formatter.formatShortFileSize(this, n)

    private fun menu() {
        val panel = pane
        val parent = panel.here?.doc
        choose(
            "Arquivos",
            listOf(
                "Criar pasta",
                "Novo texto",
                "Favoritar pasta",
                "Buscar em subpastas",
                "Uso de espaço",
                "Duplicados por SHA-256",
                "Mostrar ou ocultar arquivos ocultos",
                "Atualizar",
                "Selecionar todos os visíveis",
            ),
        ) { i ->
            if (parent == null) return@choose locations()
            when (i) {
                0 -> prompt("Nome da pasta", "") { runFiles { fs.create(parent, it, true) } }
                1 -> writeText(parent, "nota.txt", "")
                2 -> {
                    val pin = panel.here!!.name.replace("\n", " ") + "\n" + trail(panel)
                    prefs.edit().putStringSet("pins", prefs.getStringSet("pins", emptySet()).orEmpty() + pin).apply()
                    toast("Pasta favoritada")
                }
                3 ->
                    prompt("Nome ou extensão", panel.search) { term ->
                        work {
                            val found =
                                withContext(Dispatchers.IO) {
                                    fs.walk(panel.entries).filter {
                                        !it.second.folder &&
                                            it.second.name.contains(term, true)
                                    }
                                }
                            choose("Resultados", found.map { it.first }) { fileMenu(found[it].second) }
                        }
                    }
                4, 5 ->
                    work {
                        val result =
                            withContext(Dispatchers.IO) {
                                val all = fs.walk(panel.entries).filterNot { it.second.folder }
                                if (i == 4) {
                                    val groups =
                                        all.groupBy { it.second.ext }.mapValues {
                                            it.value.sumOf { pair ->
                                                pair.second.size
                                            }
                                        }
                                    "${all.size} arquivos · ${size(all.sumOf { it.second.size })}\n\n" +
                                        groups.entries.sortedByDescending { it.value }.take(50).joinToString("\n") {
                                            it.key +
                                                " · " +
                                                size(it.value)
                                        }
                                } else {
                                    val hashes = mutableMapOf<String, MutableList<String>>()
                                    for (group in all.groupBy { it.second.size }.values.filter { it.size > 1 }) {
                                        for ((name, item) in group) {
                                            hashes
                                                .getOrPut(
                                                    fs.digest(item.doc),
                                                ) { mutableListOf() }
                                                .add(name)
                                        }
                                    }
                                    hashes.values
                                        .filter {
                                            it.size > 1
                                        }.joinToString("\n\n") { it.joinToString("\n") }
                                        .take(30000)
                                        .ifBlank { "Nenhum duplicado" }
                                }
                            }
                        info(if (i == 4) "Uso de espaço" else "Arquivos idênticos", result)
                    }
                6 -> {
                    showHidden = !showHidden
                    prefs.edit().putBoolean("hidden", showHidden).apply()
                }
                7 -> reload(panel)
                8 -> {
                    selection.clear()
                    selection.addAll(visible(panel))
                }
            }
        }
    }

    private fun writeText(
        parent: DocumentFile,
        suggested: String,
        text: String,
    ) {
        prompt("Editar texto • salvar cópia", text, true) { value ->
            prompt("Nome da cópia", suggested) { name ->
                runFiles {
                    val file = fs.create(parent, name, false, "text/plain")
                    try {
                        fs.output(file).use { it.write(value.toByteArray()) }
                    } catch (e: Exception) {
                        file.delete()
                        throw e
                    }
                }
            }
        }
    }

    private fun shareSelection(item: ExplorerEntry) {
        work {
            val games = db.gameDao().observeCarousel().first()
            val match =
                games.firstOrNull { it.fileUri == item.uri.toString() }
                    ?: games.singleOrNull { it.fileName == item.name }
            if (match == null) {
                share(listOf(item))
            } else {
                GameSharing(this@ExplorerActivity, lifecycleScope).menu(match, item.uri)
            }
        }
    }

    private fun share(items: List<ExplorerEntry>) {
        val uris =
            runCatching { items.map { StorageAccess.sharedUri(this, it.uri) } }
                .getOrElse { return toast("Não foi possível compartilhar esses arquivos") }
        val send =
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                clipData =
                    ClipData.newUri(contentResolver, items.first().name, uris.first()).apply {
                        uris.drop(1).forEach { addItem(ClipData.Item(it)) }
                    }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        startActivity(Intent.createChooser(send, "Compartilhar"))
    }

    private fun fileMenu(item: ExplorerEntry) {
        val parent = pane.here?.doc ?: return
        val actions = mutableListOf("Abrir", "Selecionar", "Propriedades", "Renomear", "Copiar")
        if (!item.folder) {
            actions +=
                listOf(
                    "Mover",
                    "Compartilhar",
                    "Salvar como…",
                    "Importar ROM ou patch",
                    "Texto",
                    "Hexadecimal",
                    "SHA-256",
                )
            if (item.ext == "zip") actions += "Extrair ZIP"
            if (item.ext in listOf("tar", "tgz", "txz", "tbz2") ||
                item.name.substringBeforeLast('.').endsWith(".tar", true) &&
                item.ext in listOf("gz", "gzip", "xz", "bz2")
            ) {
                actions += "Extrair TAR"
            }
            if (item.ext in listOf("gz", "gzip", "tgz", "xz", "txz", "bz2", "tbz2")) actions += "Descompactar"
        }
        actions += listOf("Compactar ZIP", "Excluir")
        choose(item.name, actions) { index ->
            when (actions[index]) {
                "Abrir" ->
                    if (item.folder) {
                        enter(pane, item)
                    } else {
                        val shared =
                            runCatching { StorageAccess.sharedUri(this, item.uri) }
                                .getOrElse { return@choose toast("Arquivo indisponível") }
                        val intent =
                            Intent(Intent.ACTION_VIEW)
                                .setDataAndType(shared, item.mime)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        runCatching {
                            startActivity(Intent.createChooser(intent, "Abrir com"))
                        }.onFailure { toast("Sem aplicativo compatível") }
                    }
                "Selecionar" -> toggle(item)
                "Propriedades" ->
                    info(
                        item.name,
                        item.mime + "\n" + size(item.size) + "\n" + Date(item.modified) + "\n" + item.uri,
                    )
                "Renomear" ->
                    prompt("Renomear", item.name) { name ->
                        runFiles {
                            require(validLeaf(name))
                            val folder = requireNotNull(item.doc.parentFile)
                            check(folder.findFile(name) == null) { "Nome em uso" }
                            check(item.doc.renameTo(name))
                        }
                    }
                "Copiar", "Mover" -> copy(listOf(item), actions[index] == "Mover")
                "Compartilhar" -> shareSelection(item)
                "Salvar como…", "Importar ROM ou patch" ->
                    work {
                        val file =
                            withContext(Dispatchers.IO) {
                                File.createTempFile("import-", ".part", cacheDir).also { tmp ->
                                    fs.input(item.doc).use { input ->
                                        tmp.outputStream().use { input.copyLimited(it, 512L * 1024 * 1024) }
                                    }
                                }
                            }
                        if (actions[index] == "Salvar como…") {
                            export(file, item.name)
                        } else {
                            GameImports(this).offer(file, item.name)
                        }
                    }
                "Texto" ->
                    work {
                        val text =
                            withContext(Dispatchers.IO) {
                                val buffer = ByteArrayOutputStream()
                                fs.input(item.doc).use { it.copyLimited(buffer, 512L * 1024) }
                                buffer.toString("UTF-8")
                            }
                        writeText(parent, "copia-" + item.name, text)
                    }
                "Hexadecimal" ->
                    work {
                        val bytes =
                            withContext(Dispatchers.IO) {
                                val bytes = ByteArray(1024)
                                val n = fs.input(item.doc).use { it.read(bytes) }
                                bytes.copyOf(maxOf(n, 0))
                            }
                        info(
                            "Início de " + item.name,
                            bytes
                                .toList()
                                .chunked(8)
                                .mapIndexed { n, row ->
                                    "%04x  ".format(n * 8) + row.joinToString(" ") { "%02x".format(it) }
                                }.joinToString("\n"),
                        )
                    }
                "SHA-256" -> work { info("SHA-256", withContext(Dispatchers.IO) { fs.digest(item.doc) }) }
                "Descompactar" -> {
                    val suffix = if (item.ext in listOf("tgz", "txz", "tbz2")) ".tar" else ""
                    prompt("Salvar arquivo descompactado", item.name.substringBeforeLast('.') + suffix) { name ->
                        runFiles { fs.decompress(item, parent, name) }
                    }
                }
                "Extrair ZIP", "Extrair TAR" ->
                    prompt("Extrair em nova pasta", item.name.substringBeforeLast('.').removeSuffix(".tar")) {
                        runFiles { fs.unzip(item, parent, it) }
                    }
                "Compactar ZIP" -> archive(listOf(item))
                "Excluir" -> remove(listOf(item))
            }
        }
    }

    private fun toggle(item: ExplorerEntry) {
        if (!selection.remove(item)) selection.add(item)
    }

    private fun remove(items: List<ExplorerEntry>) {
        val warning = if (items.any { it.folder }) "Inclui todas as subpastas e seus arquivos.\n" else ""
        confirm(
            "Excluir definitivamente ${items.size} itens?",
            warning + items.take(20).joinToString("\n") { it.name },
        ) {
            runFiles {
                for (item in items) {
                    coroutineContext.ensureActive()
                    check(item.doc.delete()) { "Falha ao excluir " + item.name }
                }
            }
        }
    }

    private fun archive(items: List<ExplorerEntry>) {
        val parent = pane.here?.doc ?: return
        prompt("Nome do ZIP", "arquivos.zip") { name ->
            runFiles { fs.zip(items, parent, if (name.endsWith(".zip", true)) name else "$name.zip") }
        }
    }

    private fun copy(
        items: List<ExplorerEntry>,
        move: Boolean,
    ) {
        if (move && items.any { it.folder }) return toast("Para pastas use Copiar")
        clipboard = items
        moving = move
        selection.clear()
        toast("Selecione o destino e toque em Colar")
    }

    private fun paste() {
        val target = pane.here ?: return locations()
        val items = clipboard
        val move = moving
        val action = if (move) "Mover" else "Copiar"
        confirm(
            "$action ${items.size} itens para ${target.name}?",
            "Nomes em conflito receberão um número. " +
                if (move) {
                    "Os originais serão removidos após a conferência de cada cópia."
                } else {
                    "Os originais serão mantidos."
                },
        ) {
            clipboard = emptyList()
            runFiles { fs.transfer(items, target.doc, move) }
        }
    }

    private fun rename(items: List<ExplorerEntry>) {
        val parent = pane.here ?: return
        prompt("Modelo • {name} {counter} {date} {ext}", "{counter} - {name}{ext}") { pattern ->
            val snapshot = items.map { FileItem(parent.name + "/" + it.name, it.name, it.folder, it.modified) }
            val preview = BatchRenameEngine.preview(snapshot, BatchRenameOptions(pattern))
            if (!preview.isValid) {
                toast(preview.errors.firstOrNull() ?: "Sem mudanças")
            } else {
                confirm(
                    "Renomear ${preview.changedItems.size} itens?",
                    preview.changedItems.take(40).joinToString("\n") {
                        it.item.name + " → " + it.newName
                    },
                ) {
                    runFiles {
                        val taken =
                            parent.doc
                                .listFiles()
                                .mapNotNull { it.name?.lowercase() }
                                .toSet()
                        require(
                            preview.changedItems.none {
                                !validLeaf(it.newName) || it.newName.lowercase() in taken
                            },
                        ) { "Nome inválido ou em uso" }
                        for (edit in preview.changedItems) {
                            coroutineContext.ensureActive()
                            val source = items.single { it.name == edit.item.name }
                            check(source.doc.renameTo(edit.newName)) { "Falha em " + source.name }
                        }
                    }
                }
            }
        }
    }

    private fun visible(panel: Pane): List<ExplorerEntry> {
        val comparator: Comparator<ExplorerEntry> =
            when (panel.order) {
                1 -> compareByDescending<ExplorerEntry> { it.modified }
                2 -> compareByDescending { it.size }
                3 -> compareBy { it.ext }
                else -> compareBy { it.name.lowercase() }
            }
        return panel.entries
            .filter { (showHidden || !it.name.startsWith('.')) && it.name.contains(panel.search, true) }
            .sortedWith(compareByDescending<ExplorerEntry> { it.folder }.then(comparator))
    }

    @Composable
    private fun Action(
        label: String,
        click: () -> Unit,
    ) {
        TextButton(onClick = click, enabled = !busy) { Text(label) }
    }

    @Composable
    private fun FilesScreen() {
        BackHandler { back() }
        Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 8.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Action("‹ Voltar") { back() }
                Action(if (unrestricted) "Dispositivo" else "Acesso total") { browseDevice() }
                Action("Locais") { locations() }
                Action("Pasta +") { openTree.launch(null) }
                Action("Drive") { cloud() }
                Action("SMB") { networkMenu() }
                Action("WebDAV") { openDav(pane.here?.doc) }
                Action(if (split) "Uma aba" else "Dois painéis") {
                    split = !split
                    prefs.edit().putBoolean("split", split).apply()
                }
                Action("Aba " + if (active == 0) "B" else "A") {
                    active = 1 - active
                    selection.clear()
                }
                Action("Mais") { menu() }
                Action("Manual") { this@ExplorerActivity.showManual("arquivos") }
            }
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                TextButton(onClick = { operation?.cancel() }) { Text("Cancelar operação") }
            } else if (selection.isNotEmpty()) {
                val items = selection.toList()
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    Action("Limpar (${items.size})") { selection.clear() }
                    Action("Copiar") { copy(items, false) }
                    Action("Mover") { copy(items, true) }
                    Action("Renomear") { rename(items) }
                    Action("ZIP") { archive(items) }
                    if (items.none { it.folder }) {
                        Action("Compartilhar") {
                            if (items.size ==
                                1
                            ) {
                                shareSelection(items.single())
                            } else {
                                share(items)
                            }
                        }
                    }
                    Action("Excluir") { remove(items) }
                }
            } else if (clipboard.isNotEmpty()) {
                Row {
                    Action("Colar ${clipboard.size} itens") { paste() }
                    Action("Cancelar") { clipboard = emptyList() }
                }
            }
            Row(Modifier.fillMaxSize()) {
                for (index in panes.indices) {
                    if (split || active == index) {
                        key(index) {
                            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) { Panel(index) }
                        }
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun Panel(index: Int) {
        val panel = panes[index]

        fun focus() {
            if (active != index) {
                active = index
                selection.clear()
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            Action((if (index == 0) "A" else "B") + if (active == index) " ●" else "") { focus() }
            for ((position, dir) in panel.stack.withIndex()) {
                Action("› " + dir.name) {
                    focus()
                    while (panel.stack.lastIndex > position) panel.stack.removeAt(panel.stack.lastIndex)
                    reload(panel)
                }
            }
        }
        if (panel.here == null) {
            Action(if (unrestricted) "Abrir armazenamento" else "Permitir acesso a todos os arquivos") {
                focus()
                browseDevice()
            }
            Text("Escolha uma pasta local, cartão SD ou dispositivo USB.")
            Action("Escolher pasta") {
                focus()
                openTree.launch(null)
            }
            Action("Locais e favoritos") {
                focus()
                locations()
            }
            return
        }
        OutlinedTextField(
            value = panel.search,
            onValueChange = {
                focus()
                panel.search = it
                selection.clear()
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Filtrar") },
        )
        val entries = remember(panel.entries, panel.search, panel.order, showHidden) { visible(panel) }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            Action(if (panel.grid) "Lista" else "Grade") {
                focus()
                panel.grid = !panel.grid
                prefs.edit().putBoolean("grid$index", panel.grid).apply()
            }
            Action("Ordenar") {
                focus()
                choose("Ordenar por", listOf("Nome", "Mais recente", "Maior tamanho", "Extensão")) { panel.order = it }
            }
            Action("${entries.size} itens") {
                focus()
                menu()
            }
        }
        if (panel.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyVerticalGrid(if (panel.grid) GridCells.Adaptive(125.dp) else GridCells.Fixed(1)) {
            items(entries, key = { it.uri.toString() }) { item ->
                val selected = item in selection
                Surface(
                    color =
                        if (selected) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                    modifier =
                        Modifier.fillMaxWidth().combinedClickable(
                            onClick = {
                                focus()
                                when {
                                    selection.isNotEmpty() -> toggle(item)
                                    item.folder -> {
                                        if (item.doc.canRead()) {
                                            enter(
                                                panel,
                                                item,
                                            )
                                        } else {
                                            toast("Pasta protegida pelo Android")
                                        }
                                    }
                                    else -> fileMenu(item)
                                }
                            },
                            onLongClick = {
                                focus()
                                toggle(item)
                            },
                        ),
                ) {
                    Column(Modifier.padding(8.dp)) {
                        if (panel.grid && item.mime.startsWith("image/")) {
                            AsyncImage(item.uri, item.name, Modifier.fillMaxWidth().height(92.dp))
                        }
                        Text(
                            (
                                if (selected) {
                                    "✓ "
                                } else if (item.folder) {
                                    "📁 "
                                } else {
                                    ""
                                }
                            ) + item.name,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            if (item.folder) "Pasta" else size(item.size) + " · " + item.ext.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
    }
}
