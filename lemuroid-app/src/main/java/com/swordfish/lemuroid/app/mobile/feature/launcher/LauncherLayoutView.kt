package com.swordfish.lemuroid.app.mobile.feature.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.swordfish.lemuroid.app.mobile.feature.launcher.artflix.ArtflixColors
import com.swordfish.lemuroid.app.mobile.feature.launcher.artflix.colorsFor
import com.swordfish.lemuroid.lib.library.db.entity.Game
import kotlin.math.roundToInt

/**
 * Layout das duas listas do launcher (plataformas e jogos), escolhido independentemente.
 * [THEME] mantém a arte do tema selecionado; os demais usam uma renderização genérica que
 * respeita a orientação e mostra dois painéis em paisagem.
 */
enum class LauncherLayout(val key: String) {
    THEME("tema"),
    GRID("grade"),
    LIST("lista"),
    CAROUSEL_H("carrossel-horizontal"),
    CAROUSEL_V("carrossel-vertical"),
    ;

    companion object {
        fun parse(key: String?): LauncherLayout = entries.firstOrNull { it.key == key } ?: THEME
    }
}

/**
 * Colunas de [LauncherLayout.GRID] conforme a orientação e a largura disponível (dp).
 * Em pé, colunas menores; em paisagem, mais colunas porque a tela é mais larga.
 */
internal fun gridColumns(width: Int, height: Int): Int {
    if (width <= 0) return 1
    val portrait = height > width
    return if (portrait) {
        if (width >= 700) 4 else if (width >= 420) 3 else 2
    } else {
        when {
            width >= 1100 -> 6
            width >= 800 -> 5
            width >= 560 -> 4
            else -> 3
        }
    }
}

/** Em paisagem as duas listas (plataformas e jogos) ficam lado a lado; em pé só a ativa. */
internal fun showTwoPanels(landscape: Boolean, layout: LauncherLayout): Boolean =
    landscape && layout != LauncherLayout.THEME

/** Layouts que andam em coluna (▲ ▼ entre itens) em vez de fileira. */
internal fun isVerticalLayout(layout: LauncherLayout): Boolean = layout == LauncherLayout.CAROUSEL_V

@Composable
fun LauncherLayoutView(
    state: LauncherState,
    actions: LauncherActions,
    systemsLayout: LauncherLayout,
    gamesLayout: LauncherLayout,
    modifier: Modifier = Modifier,
) {
    val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val block = state.openBlock
    val showGames = block != null
    val twoPanels = showTwoPanels(landscape, if (showGames) gamesLayout else systemsLayout)
    val systemsWeight = if (twoPanels) 1f else if (showGames) 0f else 1f
    val gamesWeight = if (twoPanels) 1f else 0f

    Row(modifier = modifier.fillMaxSize()) {
        LauncherPanel(
            layout = systemsLayout,
            items = state.blocks,
            selected = state.selected,
            onSelected = actions.onSelectSystem,
            onOpen = actions.onOpen,
            weight = systemsWeight,
            visible = twoPanels || !showGames,
            modifier = Modifier.weight(systemsWeight),
        )
        LauncherPanel(
            layout = gamesLayout,
            items = block?.games.orEmpty(),
            selected = state.selectedGame,
            onSelected = actions.onSelectGame,
            onOpen = {
                val game = block?.games?.getOrNull(state.selectedGame)
                if (game != null) actions.onPlay(game) else actions.onOpen()
            },
            weight = gamesWeight,
            visible = twoPanels && showGames,
            modifier = Modifier.weight(gamesWeight),
        )
    }
}

@Composable
private fun LauncherPanel(
    layout: LauncherLayout,
    items: List<Any>,
    selected: Int,
    onSelected: (Int) -> Unit,
    onOpen: () -> Unit,
    weight: Float,
    visible: Boolean,
    modifier: Modifier,
) {
    if (!visible) return
    val list = items.filterNotNull()
    if (list.isEmpty()) {
        Box(modifier = modifier.fillMaxSize())
        return
    }
    when (layout) {
        LauncherLayout.THEME -> Unit // o chamador usa o tema quando o layout é THEME
        LauncherLayout.GRID -> GridList(list, selected, onSelected, onOpen, modifier)
        LauncherLayout.LIST -> ListList(list, selected, onSelected, onOpen, modifier)
        LauncherLayout.CAROUSEL_H -> Carousel(list, selected, onSelected, onOpen, modifier, vertical = false)
        LauncherLayout.CAROUSEL_V -> Carousel(list, selected, onSelected, onOpen, modifier, vertical = true)
    }
}

@Composable
private fun GridList(
    items: List<Any>,
    selected: Int,
    onSelected: (Int) -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier,
) {
    val configuration = LocalConfiguration.current
    val landscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val columns = gridColumns(maxWidth.value.toInt(), if (landscape) maxWidth.value.toInt() else maxHeight.value.toInt())
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns.coerceAtLeast(1)),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(count = items.size, key = { index -> items[index].identityKey() }) { index ->
                val item = items[index]
                LauncherTile(item = item, selected = index == selected, onClick = { onSelected(index) }, onOpen = onOpen)
            }
        }
    }
}

@Composable
private fun ListList(
    items: List<Any>,
    selected: Int,
    onSelected: (Int) -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier,
) {
    LazyColumn(modifier = modifier.fillMaxSize()) {
        items(count = items.size, key = { index -> items[index].identityKey() }) { index ->
            val item = items[index]
            LauncherRow(item = item, selected = index == selected, onClick = { onSelected(index) }, onOpen = onOpen)
        }
    }
}

@Composable
private fun Carousel(
    items: List<Any>,
    selected: Int,
    onSelected: (Int) -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier,
    vertical: Boolean,
) {
    val itemContent: @Composable LazyItemScope.(Int) -> Unit = { index ->
        val item = items[index]
        if (vertical) {
            LauncherRow(item = item, selected = index == selected, onClick = { onSelected(index) }, onOpen = onOpen)
        } else {
            LauncherTile(item = item, selected = index == selected, onClick = { onSelected(index) }, onOpen = onOpen)
        }
    }
    if (vertical) {
        LazyColumn(modifier = modifier.fillMaxSize()) {
            items(count = items.size, key = { index -> items[index].identityKey() }, itemContent = itemContent)
        }
    } else {
        LazyRow(
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(count = items.size, key = { index -> items[index].identityKey() }, itemContent = itemContent)
        }
    }
}

private fun Any.identityKey(): String = this.toString() + System.identityHashCode(this)

@Composable
private fun LauncherTile(item: Any, selected: Boolean, onClick: () -> Unit, onOpen: () -> Unit) {
    val colors = launcherColors(item)
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(112.dp)
                .background(if (selected) colors.accent else colors.panel)
                .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(text = launcherTitle(item), color = colors.ink)
    }
}

@Composable
private fun LauncherRow(item: Any, selected: Boolean, onClick: () -> Unit, onOpen: () -> Unit) {
    val colors = launcherColors(item)
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .background(if (selected) colors.accent else colors.panel)
                .clickable { onClick() },
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text = launcherTitle(item), color = colors.ink, modifier = Modifier.padding(start = 16.dp))
    }
}

private fun launcherColors(item: Any): ArtflixColors {
    val meta = (item as? Game)?.let { metaOf(it) }
    val console = meta?.let { Color(LauncherSystems.info(it)?.color ?: LauncherSystems.UNKNOWN_COLOR) }
        ?: Color(LauncherSystems.FAVORITES_COLOR)
    return LauncherPalette.JOLVEN.colorsFor(console)
}

private fun launcherTitle(item: Any): String = when (item) {
    is Game -> item.title
    is LauncherBlock.System -> item.title
    is LauncherBlock.Favorites -> "★"
    else -> item.toString()
}