package com.swordfish.lemuroid.app.mobile.feature.launcher

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.documentfile.provider.DocumentFile
import com.swordfish.lemuroid.app.mobile.feature.launcher.artflix.ArtflixTheme
import com.swordfish.lemuroid.app.mobile.feature.launcher.ps3.Ps3Theme
import com.swordfish.lemuroid.app.mobile.feature.launcher.ps5.Ps5Theme
import com.swordfish.lemuroid.lib.library.db.RetrogradeDatabase
import com.swordfish.lemuroid.lib.library.db.entity.Game
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.view.KeyEvent as K

val ConsoleFont = FontFamily.SansSerif

data class ArtRef(
    val uri: String,
    val cacheKey: String = uri,
) {
    fun forScreen(portrait: Boolean) = this
}

data class LauncherState(
    val blocks: List<LauncherBlock>,
    val selected: Int,
    val openBlock: LauncherBlock?,
    val selectedGame: Int,
    val palette: LauncherPalette,
    val tick: Int,
    val gamepad: Boolean,
    val scanning: Boolean,
    val backgrounds: Map<String, ArtRef>,
) {
    val loaded = true
    val isEmpty get() = blocks.isEmpty()
    val selectedBlock get() = blocks.getOrNull(selected)

    fun wallpaperOf(block: LauncherBlock?) = backgrounds[block?.key]

    fun artOf(block: LauncherBlock?) = backgrounds["art." + block?.key]
}

private fun Context.frontend() = getSharedPreferences("frontend", Context.MODE_PRIVATE)

private val choices = listOf("Artflix", "PS5", "PS3")

private const val PREF_SYSTEMS_LAYOUT = "layoutSystems"
private const val PREF_GAMES_LAYOUT = "layoutGames"

@Composable
fun FrontendSelector() {
    val prefs = LocalContext.current.frontend()
    var keep by remember { mutableStateOf(prefs.getBoolean("keepPatches", false)) }
    var choice by remember { mutableStateOf(prefs.getInt("theme", 0)) }
    var palette by remember { mutableStateOf(LauncherPalette.parse(prefs.getString("palette", "jolven"))) }
    val accents = listOf("Violeta", "Azul", "Esmeralda", "Rosa", "Sistema")
    var accent by remember { mutableStateOf(prefs.getInt("accent", 0).coerceIn(accents.indices)) }
    var systemsLayout by remember { mutableStateOf(LauncherLayout.parse(prefs.getString(PREF_SYSTEMS_LAYOUT, null))) }
    var gamesLayout by remember { mutableStateOf(LauncherLayout.parse(prefs.getString(PREF_GAMES_LAYOUT, null))) }
    Column {
        TextButton(onClick = {
            keep = !keep
            prefs.edit().putBoolean("keepPatches", keep).apply()
        }) { Text("Manter ROMs com patch na coleção • " + if (keep) "Sim" else "Não") }
        TextButton(onClick = {
            accent = (accent + 1) % accents.size
            prefs.edit().putInt("accent", accent).apply()
        }) { Text("Cor do Jolven • " + accents[accent]) }
        TextButton(onClick = {
            choice = (choice + 1) % choices.size
            prefs.edit().putInt("theme", choice).apply()
        }) { Text("Interface • " + choices[choice]) }
        TextButton(onClick = {
            systemsLayout = nextLayout(systemsLayout)
            prefs.edit().putString(PREF_SYSTEMS_LAYOUT, systemsLayout.key).apply()
        }) { Text("Plataformas • " + systemsLayout.label) }
        TextButton(onClick = {
            gamesLayout = nextLayout(gamesLayout)
            prefs.edit().putString(PREF_GAMES_LAYOUT, gamesLayout.key).apply()
        }) { Text("Jogos • " + gamesLayout.label) }
        TextButton(onClick = {
            palette = LauncherPalette.entries[(palette.ordinal + 1) % LauncherPalette.entries.size]
            prefs.edit().putString("palette", palette.key).apply()
        }) { Text("Paleta • " + palette.key) }
    }
}

private fun nextLayout(layout: LauncherLayout): LauncherLayout =
    LauncherLayout.entries[(layout.ordinal + 1) % LauncherLayout.entries.size]

private val LauncherLayout.label: String
    get() = when (this) {
        LauncherLayout.THEME -> "Tema"
        LauncherLayout.GRID -> "Grade"
        LauncherLayout.LIST -> "Lista"
        LauncherLayout.CAROUSEL_H -> "Carrossel horizontal"
        LauncherLayout.CAROUSEL_V -> "Carrossel vertical"
    }

@Composable
fun Frontend(
    db: RetrogradeDatabase,
    scanning: Boolean,
    play: (Game) -> Unit,
    details: (Game) -> Unit,
    favorite: (Game, Boolean) -> Unit,
    settings: () -> Unit,
    search: () -> Unit,
    androidGames: () -> Unit,
    apps: () -> Unit,
    original: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val prefs = context.frontend()
    val systemsLayout = LauncherLayout.parse(prefs.getString(PREF_SYSTEMS_LAYOUT, null))
    val gamesLayout = LauncherLayout.parse(prefs.getString(PREF_GAMES_LAYOUT, null))
    val theme: LauncherTheme =
        when (prefs.getInt("theme", 0)) {
            0 -> ArtflixTheme
            1 -> Ps5Theme
            2 -> Ps3Theme
            else -> ArtflixTheme
        }
    val stream =
        remember(db, context) {
            db
                .gameDao()
                .observeCarousel()
                .map { games ->
                    buildBlocks(games) { context.getString(it.titleResId) }
                }.flowOn(Dispatchers.Default)
        }
    val blocks = stream.collectAsState(initial = null).value ?: return
    var key by rememberSaveable { mutableStateOf<String?>(null) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var index by rememberSaveable { mutableIntStateOf(0) }
    var tick by remember { mutableIntStateOf(0) }
    var gamepad by remember { mutableStateOf(false) }
    val selected = reselect(key, 0, blocks)
    val block = blocks.getOrNull(selected)
    val open = block?.takeIf { it.key == opened }
    val position = index.coerceIn(0, open?.games?.lastIndex ?: 0)
    val game = open?.games?.getOrNull(position)
    var revision by remember { mutableIntStateOf(0) }
    var target by rememberSaveable { mutableStateOf("") }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    prefs.edit().putString(target, uri.toString()).apply()
                    revision++
                }.onFailure {
                    android.widget.Toast
                        .makeText(context, "Não foi possível salvar o fundo", 0)
                        .show()
                }
            }
        }
    val scope = rememberCoroutineScope()
    val portrait = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
    val genericLayout = systemsLayout != LauncherLayout.THEME || gamesLayout != LauncherLayout.THEME
    val verticalGames =
        if (genericLayout) {
            gamesLayout == LauncherLayout.CAROUSEL_V
        } else {
            theme.verticalGames
        }
    val packPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                scope.launch {
                    val keys = blocks.map { it.key }
                    val message =
                        try {
                            val matches =
                                withContext(Dispatchers.IO) {
                                    val folder = requireNotNull(DocumentFile.fromTreeUri(context, uri))
                                    val files =
                                        folder.listFiles().filter { it.isFile }.mapNotNull { entry ->
                                            entry.name?.let { it to entry.uri.toString() }
                                        }
                                    matchPack(keys, files)
                                }
                            if (matches.isEmpty()) {
                                "Nenhuma arte encontrada. Exemplo: bg.${keys.firstOrNull()}.png"
                            } else {
                                context.contentResolver.takePersistableUriPermission(
                                    uri,
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                                )
                                val edit = prefs.edit()
                                prefs.all.keys
                                    .filter { it.startsWith("pack.") }
                                    .forEach { edit.remove(it) }
                                matches.forEach { (key, value) -> edit.putString("pack.$key", value) }
                                edit.apply()
                                revision++
                                "${matches.size} imagens no pacote. As escolhas manuais têm prioridade."
                            }
                        } catch (cancel: kotlinx.coroutines.CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            "Não foi possível ler a pasta de artes"
                        }
                    android.widget.Toast
                        .makeText(context, message, android.widget.Toast.LENGTH_LONG)
                        .show()
                }
            }
        }
    val backgrounds =
        remember(blocks, revision, portrait) {
            fun imageFor(name: String): String? {
                val orientation = if (portrait) "portrait" else "landscape"
                return prefs.getString(name, null)
                    ?: prefs.getString("pack.$name.$orientation", null)
                    ?: prefs.getString("pack.$name", null)
            }
            buildMap {
                for (b in blocks) {
                    imageFor("bg." + b.key)?.let { put(b.key, ArtRef(it)) }
                    imageFor("art." + b.key)?.let { put("art." + b.key, ArtRef(it)) }
                }
            }
        }
    val state =
        LauncherState(
            blocks,
            selected,
            open,
            position,
            LauncherPalette.parse(prefs.getString("palette", "jolven")),
            tick,
            gamepad,
            scanning,
            backgrounds,
        )

    fun close() {
        opened = null
    }

    fun select(i: Int) {
        key = blocks.getOrNull(i)?.key
        close()
        index = 0
    }

    fun enter() {
        key = block?.key
        opened = key
        index = 0
    }
    val actions =
        LauncherActions(
            onSelectSystem = ::select,
            onOpen = ::enter,
            onSelectGame = { index = it },
            onPlay = play,
            onBack = ::close,
            onClose = ::close,
            onFavorite = { favorite(it, !it.isFavorite) },
            onSurprise = { block?.games?.randomOrNull()?.let(play) },
            onPickFolder = settings,
            onSettings = settings,
            onSearch = search,
        )
    BackHandler(open != null) { close() }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        focus.requestFocus()
        while (true) {
            delay(6000)
            tick++
        }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            if (block != null) {
                TextButton(onClick = { packPicker.launch(null) }) {
                    Text("Pacote de artes · " + block.key)
                }
            }
            if (remember(revision) { prefs.all.keys.any { it.startsWith("pack.") } }) {
                TextButton(onClick = {
                    val edit = prefs.edit()
                    prefs.all.keys
                        .filter { it.startsWith("pack.") }
                        .forEach { edit.remove(it) }
                    edit.apply()
                    revision++
                }) { Text("Remover pacote") }
            }
            if (game != null) TextButton(onClick = { details(game) }) { Text("Detalhes") }
            if (block != null) {
                TextButton(onClick = {
                    target = "bg." + block.key
                    picker.launch(arrayOf("image/*"))
                }) { Text("Fundo") }
            }
            if (block != null && theme == ArtflixTheme) {
                TextButton(onClick = {
                    target = "art." + block.key
                    picker.launch(arrayOf("image/*"))
                }) { Text("Arte do console") }
            }
            if (block != null && prefs.contains("art." + block.key)) {
                TextButton(onClick = {
                    prefs.edit().remove("art." + block.key).apply()
                    revision++
                }) { Text("Remover arte") }
            }
            if (block != null && prefs.contains("bg." + block.key)) {
                TextButton(onClick = {
                    prefs.edit().remove("bg." + block.key).apply()
                    revision++
                }) { Text("Restaurar fundo") }
            }
        }
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .focusRequester(focus)
                .onPreviewKeyEvent { event ->
                    val e = event.nativeKeyEvent
                    if (e.action != K.ACTION_DOWN) return@onPreviewKeyEvent false
                    gamepad = true
                    val nav =
                        when (e.keyCode) {
                            K.KEYCODE_DPAD_LEFT, K.KEYCODE_BUTTON_L1 -> LauncherNav.LEFT
                            K.KEYCODE_DPAD_RIGHT, K.KEYCODE_BUTTON_R1 -> LauncherNav.RIGHT
                            K.KEYCODE_DPAD_DOWN -> LauncherNav.DOWN
                            K.KEYCODE_DPAD_UP -> LauncherNav.UP
                            else -> null
                        }
                    if (nav != null) {
                        when (val move = LauncherNavigation.move(nav, open != null, theme.verticalGames, position)) {
                            is LauncherMove.System -> select(wrap(selected + move.delta, blocks.size))
                            is LauncherMove.CloseAndSystem -> select(wrap(selected + move.delta, blocks.size))
                            is LauncherMove.Game -> index = wrap(position + move.delta, open?.games?.size ?: 0)
                            LauncherMove.Open -> enter()
                            LauncherMove.Close -> close()
                            LauncherMove.None -> return@onPreviewKeyEvent false
                        }
                    } else if (e.repeatCount == 0) {
                        when (e.keyCode) {
                            K.KEYCODE_BUTTON_A, K.KEYCODE_DPAD_CENTER, K.KEYCODE_ENTER ->
                                if (game !=
                                    null
                                ) {
                                    play(game)
                                } else {
                                    enter()
                                }
                            K.KEYCODE_BUTTON_B, K.KEYCODE_ESCAPE -> close()
                            K.KEYCODE_BUTTON_X -> game?.let(actions.onFavorite)
                            K.KEYCODE_BUTTON_Y -> actions.onSurprise()
                            K.KEYCODE_BUTTON_START -> settings()
                            K.KEYCODE_BUTTON_SELECT -> if (game != null) details(game) else search()
                            else -> return@onPreviewKeyEvent false
                        }
                    }
                    true
                }.focusable(),
        ) {
            if (genericLayout) {
                LauncherLayoutView(
                    state = state,
                    actions = actions,
                    systemsLayout = systemsLayout,
                    gamesLayout = gamesLayout,
                )
            } else {
                if (open == null) theme.Systems(state, actions) else theme.Games(state, actions)
            }
        }
    }
}

// Adapted from Cartridge ConsoleFont.kt for the wider system sans-serif font.
internal fun consoleNameSize(
    title: String,
    width: Float,
    max: Float,
): Float = (maxOf(width, 0f) / (maxOf(title.length, 1) * 0.56f)).coerceIn(MIN_CONSOLE_NAME_SIZE.coerceAtMost(max), max)

private const val MIN_CONSOLE_NAME_SIZE = 18f
