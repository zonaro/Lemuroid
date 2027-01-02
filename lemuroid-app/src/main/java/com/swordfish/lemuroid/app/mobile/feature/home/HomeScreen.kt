package com.swordfish.lemuroid.app.mobile.feature.home

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavController
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.mobile.feature.library.LibraryPageKeys
import com.swordfish.lemuroid.app.mobile.shared.compose.layout.LazyWeightedVerticalGrid
import com.swordfish.lemuroid.app.mobile.shared.compose.ui.LemuroidGameCard
import com.swordfish.lemuroid.app.mobile.shared.compose.ui.LemuroidScaffold
import com.swordfish.lemuroid.app.mobile.shared.compose.utils.games
import com.swordfish.lemuroid.app.shared.home.HomeDynamicRows
import com.swordfish.lemuroid.app.utils.android.ComposableLifecycle
import com.swordfish.lemuroid.common.displayDetailsSettingsScreen
import com.swordfish.lemuroid.lib.library.db.entity.Game
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(
    modifier: Modifier = Modifier,
    navController: NavController,
    commonActions: @Composable RowScope.() -> Unit,
    viewModel: HomeViewModel,
    onGameClick: (Game) -> Unit,
    onGameLongClick: (Game) -> Unit,
    onOpenCoreSelection: () -> Unit,
) {
    val context = LocalContext.current
    val applicationContext = context.applicationContext
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    DisposableEffect(gridState) {
        val turn: (Int) -> Unit = { direction ->
            val count = gridState.layoutInfo.totalItemsCount
            val step =
                gridState.layoutInfo.visibleItemsInfo.size
                    .coerceAtLeast(1)
            if (count > 0) {
                val target = (gridState.firstVisibleItemIndex + direction * step).coerceIn(0, count - 1)
                scope.launch { gridState.scrollToItem(target) }
            }
        }
        LibraryPageKeys.attach(turn)
        onDispose { LibraryPageKeys.detach(turn) }
    }

    LaunchedEffect(viewModel, gridState) {
        viewModel.gameLaunches.collect { gridState.scrollToItem(0) }
    }

    ComposableLifecycle { _, event ->
        when (event) {
            Lifecycle.Event.ON_RESUME -> {
                viewModel.updateMicrophonePermission(applicationContext)
            }
            else -> { }
        }
    }

    val permissionsLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { isGranted: Boolean ->
            if (!isGranted) {
                context.displayDetailsSettingsScreen()
            }
        }

    val state = viewModel.getViewStates().collectAsState(HomeViewModel.UIState())

    LemuroidScaffold(
        modifier = modifier,
        navController = navController,
        title = { Text(stringResource(R.string.title_home)) },
        actions = commonActions,
        content = { paddingValues ->
            HomeScreenContent(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                state = state.value,
                discovery = viewModel.discovery.collectAsState(emptyList()).value,
                suggestions = viewModel.suggestions.collectAsState(emptyList()).value,
                gridState = gridState,
                games = viewModel.games.collectAsLazyPagingItems(),
                onGameClicked = onGameClick,
                onGameLongClick = onGameLongClick,
                onOpenCoreSelection = onOpenCoreSelection,
                onEnableMicrophoneClicked = { permissionsLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                onSetDirectoryClicked = { viewModel.changeLocalStorageFolder(context) },
            )
        },
    )
}

@Composable
private fun HomeScreenContent(
    modifier: Modifier,
    state: HomeViewModel.UIState,
    gridState: LazyGridState,
    discovery: List<Game>,
    suggestions: List<HomeDynamicRows.Row>,
    games: LazyPagingItems<Game>,
    onGameClicked: (Game) -> Unit,
    onGameLongClick: (Game) -> Unit,
    onOpenCoreSelection: () -> Unit,
    onEnableMicrophoneClicked: () -> Unit,
    onSetDirectoryClicked: () -> Unit,
) {
    if (state.showNoGamesCard) {
        HomeEmptyView(
            modifier = modifier,
            enabled = !state.indexInProgress,
            onSetDirectoryClicked = onSetDirectoryClicked,
        )
        return
    }

    LazyWeightedVerticalGrid(
        modifier = modifier,
        state = gridState,
        contentPadding = PaddingValues(16.dp),
        spacing = 16.dp,
    ) {
        if (state.showNoMicrophonePermissionCard) {
            item(
                key = "notice-microphone-permission",
                contentType = "notice",
                span = { GridItemSpan(maxLineSpan) },
            ) {
                HomeNotification(
                    titleId = R.string.home_microphone_title,
                    messageId = R.string.home_microphone_message,
                    actionId = R.string.home_microphone_action,
                    onAction = onEnableMicrophoneClicked,
                )
            }
        }
        if (state.showDesmumeDeprecatedCard) {
            item(
                key = "notice-desmume-deprecated",
                contentType = "notice",
                span = { GridItemSpan(maxLineSpan) },
            ) {
                HomeNotification(
                    titleId = R.string.home_notification_desmume_deprecated_title,
                    messageId = R.string.home_notification_desmume_deprecated_message,
                    actionId = R.string.home_notification_change_core_action,
                    onAction = onOpenCoreSelection,
                )
            }
        }
        if (state.showCitraDeprecatedCard) {
            item(
                key = "notice-citra-deprecated",
                contentType = "notice",
                span = { GridItemSpan(maxLineSpan) },
            ) {
                HomeNotification(
                    titleId = R.string.home_notification_citra_deprecated_title,
                    messageId = R.string.home_notification_citra_deprecated_message,
                    actionId = R.string.home_notification_change_core_action,
                    onAction = onOpenCoreSelection,
                )
            }
        }
        if (discovery.isNotEmpty()) {
            item(key = "discovery", span = { GridItemSpan(maxLineSpan) }) {
                SuggestionRow("Descobrir", discovery, onGameClicked, onGameLongClick)
            }
        }
        for (row in suggestions) {
            item(key = row.key, span = { GridItemSpan(maxLineSpan) }) {
                SuggestionRow(row.title.resolve(LocalContext.current), row.games, onGameClicked, onGameLongClick)
            }
        }
        games(games) { game ->
            if (game == null) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f),
                )
            } else {
                LemuroidGameCard(
                    modifier = Modifier.animateItem(),
                    game = game,
                    onClick = { onGameClicked(game) },
                    onLongClick = { onGameLongClick(game) },
                )
            }
        }
    }
}

@Composable
private fun HomeEmptyView(
    modifier: Modifier,
    enabled: Boolean,
    onSetDirectoryClicked: () -> Unit,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.home_empty_title),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.home_empty_message),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Button(onClick = onSetDirectoryClicked, enabled = enabled) {
                Text(stringResource(R.string.home_empty_action))
            }
        }
    }
}

@Composable
private fun HomeNotification(
    titleId: Int,
    messageId: Int,
    actionId: Int,
    onAction: () -> Unit = { },
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(titleId),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(messageId),
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedButton(
                modifier = Modifier.align(Alignment.End),
                onClick = onAction,
            ) {
                Text(stringResource(id = actionId))
            }
        }
    }
}

@Composable
private fun SuggestionRow(
    title: String,
    games: List<Game>,
    play: (Game) -> Unit,
    details: (Game) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(games, key = { it.id }) { game ->
                LemuroidGameCard(
                    modifier = Modifier.width(124.dp),
                    game = game,
                    onClick = { play(game) },
                    onLongClick = { details(game) },
                )
            }
        }
    }
}
