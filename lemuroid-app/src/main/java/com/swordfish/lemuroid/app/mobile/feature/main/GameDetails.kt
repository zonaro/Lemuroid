package com.swordfish.lemuroid.app.mobile.feature.main

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.swordfish.lemuroid.lib.game.CableComparison
import com.swordfish.lemuroid.lib.game.CableCompatibility
import com.swordfish.lemuroid.lib.game.LocalCable
import com.swordfish.lemuroid.lib.library.LemuroidLibrary
import com.swordfish.lemuroid.lib.library.db.entity.Game
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

@Composable
internal fun ProviderSettings(close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vault = remember { CatalogKeys(context) }
    var password by remember { mutableStateOf("") }
    var fields by remember { mutableStateOf(keyNames.map { "" }) }
    var message by remember { mutableStateOf("") }
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val result = withContext(Dispatchers.IO) { runCatching { vault.read() } }
        result
            .onSuccess {
                fields = it
            }.onFailure { message = "Não foi possível abrir as chaves. Digite-as novamente." }
        ready = true
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Fontes de jogos") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Use suas próprias credenciais. O IGDB usa um aplicativo Twitch. Deixe em branco para desativar uma fonte.",
                )
                keyNames.forEachIndexed { i, name ->
                    OutlinedTextField(
                        fields[i],
                        { value -> fields = fields.toMutableList().also { it[i] = value.trim() } },
                        singleLine = true,
                        enabled = ready,
                        label = { Text(name) },
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
                Text(
                    "O login em partida usa um token próprio. A senha é enviada diretamente ao RetroAchievements e não é salva.",
                )
                OutlinedTextField(
                    password,
                    { password = it },
                    singleLine = true,
                    enabled = ready,
                    label = { Text("Senha do RetroAchievements") },
                    visualTransformation = PasswordVisualTransformation(),
                )
                TextButton(
                    enabled =
                        ready &&
                            fields
                                .getOrNull(
                                    4,
                                ).orEmpty()
                                .isNotBlank() &&
                            password.isNotEmpty(),
                    onClick = {
                        val secret = password
                        password = ""
                        ready = false
                        scope.launch {
                            val result = withContext(Dispatchers.IO) { runCatching { loginAwards(fields[4], secret) } }
                            result
                                .onSuccess { token ->
                                    fields = fields.toMutableList().also { it[6] = token }
                                    message = "Login confirmado. Toque em Salvar para guardar o token."
                                }.onFailure { message = "Falha de login. Verifique o usuário e a senha." }
                            ready = true
                        }
                    },
                ) { Text("Obter token de login") }
                Text("SteamDB abre no navegador e dispensa chave. SteamGridDB fornece capas pela API.")
                if (message.isNotBlank()) Text(message)
            }
        },
        confirmButton = {
            TextButton(enabled = ready, onClick = {
                ready = false
                scope.launch {
                    val result = withContext(Dispatchers.IO) { runCatching { vault.write(fields) } }
                    ready = true
                    result.onSuccess { close() }.onFailure { message = "Falha ao salvar as chaves." }
                }
            }) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancelar") } },
    )
}

@Composable
private fun ImageBrowser(
    initial: String,
    close: () -> Unit,
    pick: (String) -> Unit,
) {
    var address by remember { mutableStateOf(initial) }
    var browser by remember { mutableStateOf<WebView?>(null) }
    var pending by remember { mutableStateOf<String?>(null) }
    val back = {
        val web = browser
        if (web != null && web.canGoBack()) web.goBack() else close()
    }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth()) {
                    TextButton(onClick = close) { Text("Fechar") }
                    OutlinedTextField(address, { address = it }, Modifier.weight(1f), singleLine = true)
                    TextButton(onClick = {
                        val value = address.trim()
                        browser?.loadUrl(
                            when {
                                value.startsWith("https://") -> value
                                '.' in value && ' ' !in value && ':' !in value -> "https://$value"
                                else -> "https://www.google.com/search?tbm=isch&q=" + Uri.encode(value)
                            },
                        )
                    }) { Text("Ir") }
                }
                Text("Toque e segure uma imagem para usá-la como capa.", Modifier.padding(8.dp))
                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { context ->
                        WebView(context).apply {
                            browser = this
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            webViewClient =
                                object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView,
                                        request: android.webkit.WebResourceRequest,
                                    ) = request.url.scheme != "https"

                                    override fun onPageFinished(
                                        view: WebView,
                                        url: String,
                                    ) {
                                        address = url
                                    }
                                }
                            // Adapted from zonaro/Mopivo native/Browser.kt, including linked images.
                            setOnLongClickListener {
                                val hit = hitTestResult
                                when (hit.type) {
                                    WebView.HitTestResult.IMAGE_TYPE -> {
                                        pending = hit.extra
                                        true
                                    }
                                    WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                                        val handler =
                                            android.os.Handler(android.os.Looper.getMainLooper()) { msg ->
                                                pending = msg.data.getString("src") ?: hit.extra
                                                true
                                            }
                                        requestFocusNodeHref(handler.obtainMessage())
                                        true
                                    }
                                    else -> false
                                }
                            }
                            loadUrl(initial)
                        }
                    },
                    onRelease = {
                        it.stopLoading()
                        it.destroy()
                    },
                )
            }
        }
        pending?.let { image ->
            val supported = image.startsWith("https://") || image.startsWith("data:image/")
            AlertDialog(
                onDismissRequest = { pending = null },
                title = { Text(if (supported) "Usar esta imagem?" else "Imagem sem URL acessível") },
                text = { if (supported) AsyncImage(image, "Capa", Modifier.fillMaxWidth().height(220.dp)) },
                confirmButton = {
                    TextButton(enabled = supported, onClick = {
                        pending = null
                        pick(image)
                    }) { Text("Selecionar capa") }
                },
                dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancelar") } },
            )
        }
    }
}

private fun unpack(data: String): Map<String, String> {
    val json = JSONObject(data)
    return json.keys().asSequence().associateWith { json.optString(it) }
}

internal fun cleanRomName(name: String) =
    name
        .substringBeforeLast('.')
        .replace(Regex("""\([^)]*\)|\[[^]]*]"""), " ")
        .replace('_', ' ')
        .replace(Regex("""\s+"""), " ")
        .trim()

private fun displayName(
    context: Context,
    uri: Uri,
): String? =
    runCatching {
        context.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment

@Composable
internal fun GameDetails(
    game: Game,
    library: LemuroidLibrary,
    close: () -> Unit,
    play: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("game-catalog", 0) }
    val storeKey = game.systemId + "|" + game.fileUri
    val initial =
        remember(game) {
            val stored = runCatching { unpack(prefs.getString(storeKey, "{}") ?: "{}") }.getOrDefault(emptyMap())
            mapOf("description" to "", "screenshots" to "", "covers" to "") + stored +
                mapOf("title" to game.title, "developer" to game.developer.orEmpty())
        }
    var json by rememberSaveable(game.id) { mutableStateOf(JSONObject(initial).toString()) }
    val fields = remember(json) { unpack(json) }

    fun merge(values: Map<String, String>) {
        json = JSONObject(unpack(json) + values).toString()
    }
    val raKey = "ra-id|" + storeKey
    var raId by rememberSaveable(storeKey) { mutableStateOf(prefs.getString(raKey, "").orEmpty()) }
    var raSearch by rememberSaveable(storeKey) { mutableStateOf(cleanRomName(game.fileName)) }
    var raGames by remember(storeKey) { mutableStateOf(emptyList<Pair<Int, String>>()) }
    var progress by remember(storeKey) { mutableStateOf<AwardList?>(null) }
    var lockedOnly by remember { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf("details") }
    var query by rememberSaveable { mutableStateOf(game.titleWithoutTags.ifBlank { cleanRomName(game.fileName) }) }
    var selected by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf(emptyList<Match>()) }
    var preview by remember { mutableStateOf<Match?>(null) }
    var web by remember { mutableStateOf<String?>(null) }
    var settings by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var zoom by remember { mutableStateOf<String?>(null) }
    var discard by remember { mutableStateOf(false) }
    val dirty = fields != initial || selected != null

    fun leave() {
        if (busy) return
        if (page != "details") {
            page = "details"
        } else if (dirty) {
            discard = true
        } else {
            close()
        }
    }

    fun runTask(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        status = ""
        scope.launch {
            try {
                action()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                status =
                    (e as? CatalogError)?.message
                        ?: "Falha na operação. Verifique a conexão, a imagem e as credenciais."
            } finally {
                busy = false
            }
        }
    }
    var partner by remember(game.id) { mutableStateOf(LocalCable.label(context, game)) }
    val partnerHash = LocalCable.partnerHash(context, game)
    var comparison by remember(game.id, partnerHash) { mutableStateOf<CableComparison?>(null) }
    LaunchedEffect(game.id, partnerHash) {
        comparison =
            withContext(Dispatchers.IO) {
                runCatching { LocalCable.compare(context, game) }.getOrNull()
            }
    }

    fun selectPartner(uri: Uri?) =
        runTask {
            withContext(Dispatchers.IO) {
                val bytes =
                    uri?.let {
                        val out = java.io.ByteArrayOutputStream()
                        requireNotNull(context.contentResolver.openInputStream(it)).use { stream ->
                            stream.copyLimited(out, 8388608L)
                        }
                        out.toByteArray()
                    }
                val source = uri?.let { displayName(context, it) }
                LocalCable.select(context, game, bytes, source)
            }
            partner = LocalCable.label(context, game)
        }
    val pickPartner =
        androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts
                .OpenDocument(),
        ) { uri -> if (uri != null) selectPartner(uri) }

    fun loadAwards(id: Int) =
        runTask {
            progress = null
            progress = withContext(Dispatchers.IO) { AwardClient(context).progress(id) }
            raGames = emptyList()
            raId = id.toString()
            prefs.edit().putString(raKey, raId).apply()
        }

    fun findAwards() =
        runTask {
            val system =
                achievementSystems[game.systemId] ?: throw CatalogError("Informe o ID do jogo no RetroAchievements.")
            progress = null
            raGames = withContext(Dispatchers.IO) { AwardClient(context).games(system) }
        }

    fun search() {
        if (query.isBlank()) return
        preview = null
        results = emptyList()
        val term = query.trim()
        runTask {
            val catalog = withContext(Dispatchers.IO) { Catalog(CatalogKeys(context).read()) }
            val sources = providers.filter { catalog.enabled(it) }
            if (sources.isEmpty()) {
                settings = true
                status = "Configure uma fonte e toque em Buscar."
                return@runTask
            }
            val found =
                withContext(Dispatchers.IO) {
                    sources
                        .map { source ->
                            async { source to runCatching { catalog.search(source, term) } }
                        }.awaitAll()
                }
            results = found.flatMap { it.second.getOrDefault(emptyList()) }
            status =
                found.joinToString("   ") { (source, result) ->
                    source + " · " +
                        (
                            result.getOrNull()?.size?.toString() ?: (result.exceptionOrNull() as? CatalogError)?.message
                                ?: "falhou"
                        )
                }
        }
    }

    fun save() =
        runTask {
            val title = fields.getValue("title").trim()
            require(title.isNotBlank())
            val image = selected
            val draft = game.copy(title = title, developer = fields["developer"])
            withContext(Dispatchers.IO) {
                val temp = image?.let { fetchCover(context, it) }
                try {
                    library.updateGamePresentation(game, draft, temp?.let { Uri.fromFile(it) })
                    check(prefs.edit().putString(storeKey, json).commit())
                } finally {
                    temp?.delete()
                }
            }
            close()
        }
    Dialog(onDismissRequest = { leave() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(onClick = { leave() }, enabled = !busy) {
                        Text(
                            if (page ==
                                "details"
                            ) {
                                "Fechar"
                            } else {
                                "Voltar"
                            },
                        )
                    }
                    TextButton(onClick = { GameSharing(context, scope).menu(game) }, enabled = !busy) {
                        Text("Compartilhar")
                    }
                    TextButton(onClick = { GameSharing(context, scope).slots(game, false) }, enabled = !busy) {
                        Text("Partidas salvas")
                    }
                    TextButton(onClick = { page = "edit" }, enabled = !busy) { Text("Editar") }
                    TextButton(onClick = {
                        page = "search"
                        search()
                    }, enabled = !busy) { Text("Buscar dados") }
                    TextButton(onClick = {
                        web =
                            "https://www.google.com/search?tbm=isch&q=" + Uri.encode(query + " box art")
                    }) { Text("Capa na web") }
                    TextButton(onClick = { settings = true }) { Text("Fontes") }
                    TextButton(enabled = !busy, onClick = {
                        page = "awards"
                        raId.toIntOrNull()?.takeIf { it > 0 }?.let { loadAwards(it) } ?: findAwards()
                    }) { Text("Conquistas") }
                    ExportIpsCopy(game)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        fields["title"].orEmpty(),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                    )
                    if (dirty) {
                        Button(
                            onClick = { save() },
                            enabled = !busy && !fields["title"].isNullOrBlank(),
                        ) { Text("Salvar") }
                    } else {
                        TextButton(onClick = {
                            close()
                            play()
                        }, enabled = !busy) { Text("Jogar") }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
                key(page) {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(vertical = 12.dp),
                    ) {
                        if (page == "awards") {
                            item {
                                Text(
                                    "RetroAchievements · progresso da conta",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    "Progresso registrado no site. Para desbloquear durante a partida, configure o token de login e ative o motor Alpha nos detalhes.",
                                )
                                OutlinedTextField(
                                    raSearch,
                                    { raSearch = it },
                                    label = { Text("Filtrar por nome") },
                                    singleLine = true,
                                )
                                TextButton(
                                    enabled = !busy,
                                    onClick = { findAwards() },
                                ) { Text("Listar jogos da plataforma") }
                                OutlinedTextField(
                                    raId,
                                    { raId = it.filter(Char::isDigit).take(9) },
                                    label = { Text("ID do jogo") },
                                    singleLine = true,
                                )
                                TextButton(
                                    enabled = !busy && (raId.toIntOrNull() ?: 0) > 0,
                                    onClick = { loadAwards(raId.toInt()) },
                                ) { Text("Consultar e vincular") }
                            }
                            val matches = raGames.filter { it.second.contains(raSearch.trim(), true) }
                            if (raGames.isNotEmpty() &&
                                matches.isEmpty()
                            ) {
                                item { Text("Nenhum resultado. Tente encurtar o nome.") }
                            }
                            items(matches) { match ->
                                OutlinedButton(
                                    enabled = !busy,
                                    onClick = { loadAwards(match.first) },
                                ) { Text(match.second) }
                            }
                            progress?.let { result ->
                                val earned = result.awards.filter { it.date.isNotBlank() }
                                item {
                                    Text(result.title, style = MaterialTheme.typography.titleLarge)
                                    Text(
                                        "${earned.size}/${result.awards.size} · ${earned.sumOf {
                                            it.points
                                        }} pontos · ${earned.count { it.hardcore }} hardcore",
                                    )
                                    FilterChip(
                                        selected = lockedOnly,
                                        onClick = { lockedOnly = !lockedOnly },
                                        label = { Text("Só pendentes") },
                                    )
                                }
                                items(result.awards.filter { !lockedOnly || it.date.isBlank() }) { award ->
                                    Text(
                                        award.title + " · " + award.points + " pts",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(award.description)
                                    Text(award.date.ifBlank { "Pendente" } + if (award.hardcore) " · Hardcore" else "")
                                }
                            }
                        } else if (page == "search") {
                            item {
                                OutlinedTextField(
                                    query,
                                    { query = it },
                                    Modifier.fillMaxWidth(),
                                    label = { Text("Jogo ou ROM") },
                                    singleLine = true,
                                )
                                Row(Modifier.horizontalScroll(rememberScrollState())) {
                                    Button(onClick = { search() }, enabled = !busy) { Text("Buscar") }
                                    TextButton(onClick = {
                                        query = cleanRomName(game.fileName)
                                        search()
                                    }, enabled = !busy) { Text("Nome da ROM") }
                                    TextButton(onClick = {
                                        web =
                                            "https://steamdb.info/search/?a=app&q=" + Uri.encode(query)
                                    }) { Text("SteamDB") }
                                }
                            }
                            preview?.let { match ->
                                item {
                                    Text(
                                        match.source + " · " + match.title,
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(match.fields["description"].orEmpty(), maxLines = 5)
                                    Button(onClick = {
                                        val raw = match.fields.mapKeys { match.source + " · " + it.key }
                                        val common = mutableMapOf<String, String>()
                                        if (match.source != "SteamGridDB") common["title"] = match.title
                                        for (k in listOf("description", "developer")) {
                                            match.fields[k]?.takeIf { it.isNotBlank() && it != "null" }?.let {
                                                common[k] =
                                                    it
                                            }
                                        }
                                        common["screenshots"] =
                                            (fields["screenshots"].orEmpty().lines() + match.shots)
                                                .filter {
                                                    it
                                                        .isNotBlank()
                                                }.distinct()
                                                .joinToString(
                                                    "\n",
                                                )
                                        common["covers"] =
                                            (fields["covers"].orEmpty().lines() + match.covers)
                                                .filter {
                                                    it.isNotBlank()
                                                }.distinct()
                                                .joinToString(
                                                    "\n",
                                                )
                                        merge(raw + common)
                                        if (selected == null &&
                                            game.coverFrontUrl == null
                                        ) {
                                            selected = match.covers.firstOrNull()
                                        }
                                        page = "details"
                                        status = "Confira as alterações e toque em Salvar."
                                    }) { Text("Usar informações e galeria") }
                                    Gallery("Capas", match.covers) {
                                        selected = it
                                        status =
                                            "Capa selecionada. Toque em Salvar para aplicar."
                                    }
                                    Gallery("Capturas", match.shots) { zoom = it }
                                }
                            }
                            items(results) { match ->
                                OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !busy, onClick = {
                                    runTask {
                                        preview =
                                            withContext(Dispatchers.IO) {
                                                runCatching {
                                                    Catalog(
                                                        CatalogKeys(context).read(),
                                                    ).enrich(match)
                                                }.getOrNull()
                                            }
                                        if (preview == null) {
                                            preview = match
                                            status = "Dados disponíveis, mas a galeria não carregou."
                                        }
                                    }
                                }) { Text(match.source + " · " + match.title + "\n" + match.hint) }
                            }
                        } else if (page == "edit") {
                            items(
                                fields.keys.sortedBy {
                                    when (it) {
                                        "title" -> 0
                                        "description" -> 1
                                        "developer" -> 2
                                        else -> 3
                                    }
                                },
                                key = { it },
                            ) { key ->
                                val label =
                                    when (key) {
                                        "title" -> "Nome"
                                        "developer" -> "Desenvolvedor"
                                        "description" -> "Descrição"
                                        "screenshots" -> "Capturas · uma URL HTTPS por linha"
                                        "covers" -> "Capas · uma URL HTTPS por linha"
                                        else -> key
                                    }
                                OutlinedTextField(
                                    fields[key].orEmpty(),
                                    { merge(mapOf(key to it)) },
                                    Modifier.fillMaxWidth(),
                                    label = { Text(label) },
                                    maxLines = 10,
                                    enabled = !busy,
                                )
                            }
                        } else {
                            item {
                                Text(game.systemId + " · " + game.fileName)
                                val engines = remember { context.getSharedPreferences("alternate-engine", 0) }
                                var vk by remember(
                                    storeKey,
                                ) { mutableStateOf(engines.getBoolean("vk:$storeKey", false)) }
                                var awards by remember(
                                    storeKey,
                                ) { mutableStateOf(engines.getBoolean("awards:$storeKey", false)) }
                                if (game.systemId in listOf("psp", "dc", "gcn", "wii", "n64")) {
                                    FilterChip(selected = vk, onClick = {
                                        vk = !vk
                                        engines.edit().putBoolean("vk:$storeKey", vk).apply()
                                    }, label = { Text("Vulkan · Alpha experimental") })
                                }
                                if (game.systemId in achievementSystems) {
                                    FilterChip(selected = awards, onClick = {
                                        awards = !awards
                                        engines.edit().putBoolean("awards:$storeKey", awards).apply()
                                    }, label = { Text("RetroAchievements em partida · Alpha") })
                                }
                                if (vk ||
                                    awards
                                ) {
                                    Text(
                                        "Motor Alpha · toque ou controle físico. Salva a memória do cartucho, sem estados rápidos, netplay ou Link Cable. Desative as duas opções para voltar ao motor padrão.",
                                    )
                                }
                                val cores =
                                    com.swordfish.lemuroid.lib.library.GameSystem
                                        .findById(
                                            game.systemId,
                                        ).systemCoreConfigs
                                if (cores.size > 1) {
                                    val corePrefs = remember { context.getSharedPreferences("core-per-game", 0) }
                                    var core by remember(
                                        storeKey,
                                    ) { mutableStateOf(corePrefs.getString(storeKey, null)) }
                                    val labels =
                                        listOf("Padrão da plataforma") + cores.map { it.coreID.coreDisplayName }
                                    val index = cores.indexOfFirst { it.coreID.coreName == core } + 1
                                    TextButton(onClick = {
                                        android.app.AlertDialog
                                            .Builder(context)
                                            .setTitle("Núcleo deste jogo • estados podem ser incompatíveis")
                                            .setItems(labels.toTypedArray()) { _, selectedIndex ->
                                                core = cores.getOrNull(selectedIndex - 1)?.coreID?.coreName
                                                corePrefs.edit().putString(storeKey, core).apply()
                                            }.show()
                                    }) { Text("Núcleo • " + labels[index]) }
                                    if (core == "tgbdual") {
                                        Text(
                                            "Link Cable local · use dois controles ou alterne P1/P2 na tela. A dupla tem um save próprio, separado das partidas individuais. Para conectar dois dispositivos, abra a mesma dupla na mesma ordem e escolha Link Cable · Rede no menu de pausa.",
                                        )
                                        Text("Jogador 2 · " + (partner ?: "Mesma ROM"))
                                        if (partner != null) {
                                            CableCompatibilityCard(comparison)
                                            val manualHint =
                                                comparison?.manualHint
                                                    ?: "Não foi possível comparar os cartuchos. Escolha manualmente."
                                            Text(manualHint, style = MaterialTheme.typography.bodySmall)
                                        }
                                        TextButton(
                                            enabled = !busy,
                                            onClick = { pickPartner.launch(arrayOf("*/*")) },
                                        ) {
                                            Text(
                                                if (partner != null &&
                                                    comparison?.result !=
                                                    CableCompatibility.COMPATIBLE
                                                ) {
                                                    "Escolher ROM manualmente"
                                                } else {
                                                    "Escolher ROM GB/GBC"
                                                },
                                            )
                                        }
                                        if (partner !=
                                            null
                                        ) {
                                            TextButton(
                                                enabled = !busy,
                                                onClick = { selectPartner(null) },
                                            ) { Text("Usar a mesma ROM") }
                                        }
                                    }
                                }
                                Box(Modifier.fillMaxWidth().height(230.dp)) {
                                    val bg = backgroundUrl(game)
                                    if (bg != null) {
                                        AsyncImage(
                                            bg,
                                            "Plano de fundo",
                                            Modifier.fillMaxSize(),
                                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                            alpha = 0.58f,
                                        )
                                    }
                                    AsyncImage(selected ?: game.coverFrontUrl, "Capa", Modifier.fillMaxSize())
                                }
                                if (selected !=
                                    null
                                ) {
                                    TextButton(onClick = { selected = null }) { Text("Desfazer troca de capa") }
                                }
                                Text(fields["developer"].orEmpty(), style = MaterialTheme.typography.titleMedium)
                                Text(fields["description"].orEmpty().ifBlank { "Busque dados ou edite a descrição." })
                                Gallery("Capturas de tela", fields["screenshots"].orEmpty().lines()) { zoom = it }
                                Gallery("Capas disponíveis", fields["covers"].orEmpty().lines()) { selected = it }
                            }
                            items(
                                fields.keys.filter { it !in initialKeys && !fields[it].isNullOrBlank() }.sorted(),
                            ) { key ->
                                Text(
                                    key,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(fields[key].orEmpty())
                            }
                        }
                    }
                }
            }
        }
        if (settings) ProviderSettings { settings = false }
        web?.let { address ->
            ImageBrowser(address, { web = null }) {
                web = null
                selected = it
                page = "details"
                status = "Confira a imagem e salve para aplicar a capa."
            }
        }
        zoom?.let { image ->
            Dialog(onDismissRequest = { zoom = null }) {
                AsyncImage(image, "Captura ampliada", Modifier.fillMaxWidth().clickable { zoom = null })
            }
        }
        if (discard) {
            AlertDialog(
                onDismissRequest = { discard = false },
                title = { Text("Descartar as alterações?") },
                confirmButton = { TextButton(onClick = close) { Text("Descartar") } },
                dismissButton = { TextButton(onClick = { discard = false }) { Text("Continuar editando") } },
            )
        }
    }
}

private val initialKeys = setOf("title", "description", "developer", "screenshots", "covers")

@Composable
private fun Gallery(
    label: String,
    urls: List<String>,
    choose: (String) -> Unit,
) {
    val images = urls.filter { it.startsWith("https://") }.distinct()
    if (images.isEmpty()) return
    Text(label, style = MaterialTheme.typography.titleMedium)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(
            images,
        ) { url ->
            AsyncImage(
                url,
                label,
                Modifier.height(160.dp).widthIn(min = 110.dp, max = 270.dp).clickable {
                    choose(url)
                },
            )
        }
    }
}

@Composable
internal fun backgroundUrl(game: Game): String? {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("game-backgrounds", 0) }
    val key = game.systemId + "|" + game.fileUri
    var file by remember(key) { mutableStateOf(preferences.getString(key, null)) }
    DisposableEffect(key, preferences) {
        val listener =
            android.content.SharedPreferences.OnSharedPreferenceChangeListener { store, changed ->
                if (changed == key) file = store.getString(key, null)
            }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return file?.let { Uri.fromFile(java.io.File(context.filesDir, "game-backgrounds/" + it)).toString() }
}

@Composable
private fun CableCompatibilityCard(comparison: CableComparison?) {
    val result = comparison?.result
    val container =
        when (result) {
            CableCompatibility.COMPATIBLE -> MaterialTheme.colorScheme.primaryContainer
            CableCompatibility.DIVERGENT -> MaterialTheme.colorScheme.errorContainer
            else -> MaterialTheme.colorScheme.surfaceVariant
        }
    val label =
        when (result) {
            CableCompatibility.COMPATIBLE -> "Compatíveis"
            CableCompatibility.DIVERGENT -> "Divergentes"
            CableCompatibility.UNKNOWN -> "Desconhecido"
            null -> "Comparação indisponível"
        }
    Surface(color = container, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text("ROM 1 · ${comparison?.first?.title ?: "—"}")
            Text("ROM 2 · ${comparison?.second?.title ?: "—"}")
            Text("Edição: ${comparison?.first?.revision ?: "—"} / ${comparison?.second?.revision ?: "—"}")
            Text("Região: ${comparison?.first?.region?.label ?: "—"} / ${comparison?.second?.region?.label ?: "—"}")
            val detail =
                when (result) {
                    CableCompatibility.DIVERGENT ->
                        comparison?.differences?.joinToString(", ")?.let { "Diferenças: $it" }
                    CableCompatibility.UNKNOWN -> {
                        val missing = comparison?.missing.orEmpty()
                        if (missing.isEmpty()) {
                            "Faltam dados para comparar."
                        } else {
                            "Não informado: ${missing.joinToString(", ")}"
                        }
                    }
                    else -> null
                }
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
