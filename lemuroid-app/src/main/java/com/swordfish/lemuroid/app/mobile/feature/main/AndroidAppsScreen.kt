package com.swordfish.lemuroid.app.mobile.feature.main

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigation.NavHostController
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.mobile.shared.compose.ui.LemuroidScaffold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator

private data class AndroidEntry(
    val component: ComponentName,
    val category: String,
    val label: String,
    val game: Boolean,
)

@Suppress("DEPRECATION")
private fun Context.readApps(): List<AndroidEntry> {
    val prefs = getSharedPreferences("android-games", Context.MODE_PRIVATE)
    val collator = Collator.getInstance()
    return listOf(Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER)
        .flatMap { category ->
            packageManager
                .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
                .mapNotNull { info ->
                    val activity = info.activityInfo
                    if (!activity.exported || activity.packageName == packageName) return@mapNotNull null
                    val app = activity.applicationInfo
                    val game =
                        (Build.VERSION.SDK_INT >= 26 && app.category == ApplicationInfo.CATEGORY_GAME) ||
                            (app.flags and ApplicationInfo.FLAG_IS_GAME) != 0
                    AndroidEntry(
                        ComponentName(activity.packageName, activity.name),
                        category,
                        info.loadLabel(packageManager).toString(),
                        prefs.getBoolean(activity.packageName, game),
                    )
                }
        }.distinctBy { it.component }
        .sortedWith { a, b -> collator.compare(a.label, b.label) }
}

private fun Context.openSafely(intent: Intent) {
    runCatching { startActivity(intent) }.onFailure {
        Toast.makeText(this, R.string.launch_failed, Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun AndroidAppsScreen(
    navController: NavHostController,
    activity: MainActivity,
    gamesOnly: Boolean,
) {
    var revision by remember { mutableStateOf(0) }
    var apps by remember { mutableStateOf<List<AndroidEntry>?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<AndroidEntry?>(null) }
    var failed by remember { mutableStateOf(false) }
    DisposableEffect(activity) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) revision++
            }
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context,
                    intent: Intent,
                ) {
                    revision++
                }
            }
        val filter =
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            }
        activity.lifecycle.addObserver(observer)
        activity.registerReceiver(receiver, filter)
        onDispose {
            activity.unregisterReceiver(receiver)
            activity.lifecycle.removeObserver(observer)
        }
    }
    LaunchedEffect(revision) {
        val result = withContext(Dispatchers.IO) { runCatching { activity.readApps() } }
        failed = result.isFailure
        apps = result.getOrDefault(emptyList())
    }
    val visible =
        apps.orEmpty().filter {
            (!gamesOnly || it.game) &&
                (it.label.contains(query, true) || it.component.packageName.contains(query, true))
        }
    LemuroidScaffold(
        navController = navController,
        title = { Text(stringResource(if (gamesOnly) R.string.android_games else R.string.app_drawer)) },
        actions = {
            if (gamesOnly) {
                TextButton(onClick = { navController.navigateToTab(MainRoute.APPS) }) {
                    Text(stringResource(R.string.app_drawer))
                }
            } else {
                TextButton(onClick = { activity.openSafely(Intent(Settings.ACTION_HOME_SETTINGS)) }) {
                    Text(stringResource(R.string.home_picker))
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.title_search)) },
                )
                TextButton(onClick = { editing = !editing }) {
                    Text(stringResource(if (editing) R.string.launcher_done else R.string.manage_games))
                }
            }
            when {
                apps == null -> CircularProgressIndicator(Modifier.padding(16.dp))
                failed -> TextButton(onClick = { revision++ }) { Text(stringResource(R.string.apps_retry)) }
                visible.isEmpty() -> Text(stringResource(R.string.no_android_apps), Modifier.padding(16.dp))
                else ->
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(108.dp),
                        contentPadding = PaddingValues(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(visible, key = { it.component.flattenToString() }) { app ->
                            val icon by produceState<ImageBitmap?>(null, app.component, revision) {
                                value =
                                    withContext(Dispatchers.IO) {
                                        runCatching {
                                            activity.packageManager
                                                .getActivityIcon(app.component)
                                                .toBitmap(144, 144)
                                                .asImageBitmap()
                                        }.getOrNull()
                                    }
                            }
                            Card(onClick = {
                                if (editing) {
                                    selected = app
                                } else {
                                    activity.openSafely(
                                        Intent(Intent.ACTION_MAIN)
                                            .addCategory(app.category)
                                            .setComponent(app.component)
                                            .addFlags(
                                                Intent.FLAG_ACTIVITY_NEW_TASK or
                                                    Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED,
                                            ),
                                    )
                                }
                            }) {
                                Column(
                                    Modifier.fillMaxWidth().padding(10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    val bitmap = icon
                                    if (bitmap != null) {
                                        Image(bitmap, null, Modifier.size(54.dp))
                                    } else {
                                        androidx.compose.foundation.layout
                                            .Spacer(Modifier.size(54.dp))
                                    }
                                    Text(
                                        app.label,
                                        textAlign = TextAlign.Center,
                                        minLines = 2,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
            }
        }
    }
    selected?.let { app ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(app.label) },
            text = { Text(app.component.packageName) },
            confirmButton = {
                TextButton(onClick = {
                    activity
                        .getSharedPreferences("android-games", Context.MODE_PRIVATE)
                        .edit()
                        .putBoolean(app.component.packageName, !app.game)
                        .apply()
                    selected = null
                    revision++
                }) {
                    Text(stringResource(if (app.game) R.string.remove_android_game else R.string.add_android_game))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    selected = null
                    activity.openSafely(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", app.component.packageName, null),
                        ),
                    )
                }) { Text(stringResource(R.string.launcher_app_info)) }
            },
        )
    }
}
