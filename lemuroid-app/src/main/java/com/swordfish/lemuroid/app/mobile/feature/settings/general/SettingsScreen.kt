package com.swordfish.lemuroid.app.mobile.feature.settings.general

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.documentfile.provider.DocumentFile
import androidx.navigation.NavController
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.mobile.feature.main.MainRoute
import com.swordfish.lemuroid.app.mobile.feature.main.navigateToRoute
import com.swordfish.lemuroid.app.mobile.feature.main.showManual
import com.swordfish.lemuroid.app.mobile.feature.settings.device.DeviceSettingsDetector
import com.swordfish.lemuroid.app.mobile.feature.settings.device.openCleanRom
import com.swordfish.lemuroid.app.mobile.shared.compose.ui.LemuroidScaffold
import com.swordfish.lemuroid.app.shared.library.LibraryIndexScheduler
import com.swordfish.lemuroid.app.shared.saves.SavesImportExportManager
import com.swordfish.lemuroid.app.utils.android.settings.LemuroidSettingsGroup
import com.swordfish.lemuroid.app.utils.android.settings.LemuroidSettingsList
import com.swordfish.lemuroid.app.utils.android.settings.LemuroidSettingsMenuLink
import com.swordfish.lemuroid.app.utils.android.settings.LemuroidSettingsPage
import com.swordfish.lemuroid.app.utils.android.settings.LemuroidSettingsSlider
import com.swordfish.lemuroid.app.utils.android.settings.LemuroidSettingsSwitch
import com.swordfish.lemuroid.app.utils.android.settings.booleanPreferenceState
import com.swordfish.lemuroid.app.utils.android.settings.indexPreferenceState
import com.swordfish.lemuroid.app.utils.android.settings.intPreferenceState
import com.swordfish.lemuroid.app.utils.android.stringListResource
import kotlinx.coroutines.launch
import timber.log.Timber

@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    commonActions: @Composable RowScope.() -> Unit,
    viewModel: SettingsViewModel,
    navController: NavController,
) {
    LemuroidScaffold(
        modifier = modifier,
        navController = navController,
        title = { Text(stringResource(R.string.title_settings)) },
        actions = commonActions,
        content = { padding ->
            SettingsScreenContent(Modifier.padding(padding), viewModel, navController)
        },
    )
}

@Composable
private fun SettingsScreenContent(
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel,
    navController: NavController,
) {
    val state =
        viewModel.uiState
            .collectAsState(SettingsViewModel.State())
            .value

    val scanInProgress =
        viewModel.directoryScanInProgress
            .collectAsState(false)
            .value

    val indexingInProgress =
        viewModel.indexingInProgress
            .collectAsState(false)
            .value

    val manualContext = LocalContext.current
    val showSources = remember { mutableStateOf(false) }
    if (showSources.value) {
        com.swordfish.lemuroid.app.mobile.feature.main
            .ProviderSettings { showSources.value = false }
    }
    LemuroidSettingsPage(modifier = modifier) {
        LemuroidSettingsGroup {
            com.swordfish.lemuroid.app.mobile.feature.launcher
                .FrontendSelector()
            com.swordfish.lemuroid.app.mobile.feature.main
                .FileAccessSettings()
        }
        LemuroidSettingsGroup {
            LemuroidSettingsMenuLink(
                title = { Text("Manual do Jolven") },
                subtitle = { Text("Pesquisar ajuda mesmo sem internet") },
                onClick = { manualContext.showManual() },
            )
            LemuroidSettingsMenuLink(
                title = { Text("Fontes de jogos e capas") },
                subtitle = { Text("IGDB, TheGamesDB e SteamGridDB") },
                onClick = { showSources.value = true },
            )
        }
        RomsSettings(
            state = state,
            onChangeFolder = { viewModel.changeLocalStorageFolder() },
            indexingInProgress = indexingInProgress,
            scanInProgress = scanInProgress,
        )
        GeneralSettings()
        InputSettings(navController = navController)
        TouchControlsSettings()
        MiscSettings(
            indexingInProgress = indexingInProgress,
            isSaveSyncSupported = state.isSaveSyncSupported,
            navController = navController,
        )
        SavesImportExportSettings(viewModel = viewModel)
    }
}

@Composable
private fun SavesImportExportSettings(viewModel: SettingsViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val exportLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/zip"),
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val message =
                    runCatching {
                        viewModel.exportSaves(uri)
                        context.getString(R.string.saves_backup_export_success)
                    }.getOrElse {
                        Timber.e(it, "Failed to export saves")
                        context.getString(R.string.saves_backup_export_failure)
                    }
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }

    val importFileLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val message =
                    runCatching {
                        val name = viewModel.importSaveFile(uri)
                        context.getString(R.string.saves_backup_import_file_success, name)
                    }.getOrElse {
                        Timber.e(it, "Failed to import save file")
                        context.getString(R.string.saves_backup_import_failure)
                    }
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }

    val importZipLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val message =
                    runCatching {
                        viewModel.importSaves(uri)
                        context.getString(R.string.saves_backup_import_success)
                    }.getOrElse {
                        Timber.e(it, "Failed to import saves")
                        context.getString(R.string.saves_backup_import_failure)
                    }
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }

    val showZipInfo = remember { mutableStateOf(false) }

    if (showZipInfo.value) {
        AlertDialog(
            onDismissRequest = { showZipInfo.value = false },
            title = { Text(text = stringResource(id = R.string.saves_backup_zip_structure_title)) },
            text = { Text(text = stringResource(id = R.string.saves_backup_zip_structure_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showZipInfo.value = false
                        importZipLauncher.launch(
                            arrayOf(
                                "application/zip",
                                "application/octet-stream",
                                "application/x-zip-compressed",
                            ),
                        )
                    },
                ) {
                    Text(text = stringResource(id = R.string.saves_backup_action_continue))
                }
            },
            dismissButton = {
                TextButton(onClick = { showZipInfo.value = false }) {
                    Text(text = stringResource(id = R.string.saves_backup_action_cancel))
                }
            },
        )
    }

    LemuroidSettingsGroup(
        title = { Text(text = stringResource(id = R.string.settings_category_saves_backup)) },
    ) {
        LemuroidSettingsMenuLink(
            title = { Text(text = stringResource(id = R.string.settings_title_export_saves)) },
            subtitle = { Text(text = stringResource(id = R.string.settings_description_export_saves)) },
            onClick = {
                scope.launch {
                    if (viewModel.hasSavesToExport()) {
                        exportLauncher.launch(SavesImportExportManager.defaultExportFileName())
                    } else {
                        val message = context.getString(R.string.saves_backup_export_empty)
                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    }
                }
            },
        )
        LemuroidSettingsMenuLink(
            title = { Text(text = stringResource(id = R.string.settings_title_import_save_file)) },
            subtitle = { Text(text = stringResource(id = R.string.settings_description_import_save_file)) },
            onClick = { importFileLauncher.launch(arrayOf("*/*")) },
        )
        LemuroidSettingsMenuLink(
            title = { Text(text = stringResource(id = R.string.settings_title_import_saves)) },
            subtitle = { Text(text = stringResource(id = R.string.settings_description_import_saves)) },
            onClick = { showZipInfo.value = true },
        )
    }
}

@Composable
private fun MiscSettings(
    indexingInProgress: Boolean,
    isSaveSyncSupported: Boolean,
    navController: NavController,
) {
    LemuroidSettingsGroup(
        title = { Text(text = stringResource(id = R.string.settings_category_misc)) },
    ) {
        if (isSaveSyncSupported) {
            LemuroidSettingsMenuLink(
                title = { Text(text = stringResource(id = R.string.settings_title_save_sync)) },
                subtitle = {
                    Text(text = stringResource(id = R.string.settings_description_save_sync))
                },
                onClick = { navController.navigateToRoute(MainRoute.SETTINGS_SAVE_SYNC) },
            )
        }
        LemuroidSettingsMenuLink(
            title = { Text(text = stringResource(id = R.string.settings_title_open_cores_selection)) },
            subtitle = {
                Text(text = stringResource(id = R.string.settings_description_open_cores_selection))
            },
            onClick = { navController.navigateToRoute(MainRoute.SETTINGS_CORES_SELECTION) },
        )
        LemuroidSettingsMenuLink(
            title = { Text(text = stringResource(id = R.string.settings_title_display_bios_info)) },
            subtitle = {
                Text(text = stringResource(id = R.string.settings_description_display_bios_info))
            },
            enabled = !indexingInProgress,
            onClick = { navController.navigateToRoute(MainRoute.SETTINGS_BIOS) },
        )
        LemuroidSettingsMenuLink(
            title = { Text(text = stringResource(id = R.string.settings_title_advanced_settings)) },
            subtitle = {
                Text(text = stringResource(id = R.string.settings_description_advanced_settings))
            },
            onClick = { navController.navigateToRoute(MainRoute.SETTINGS_ADVANCED) },
        )
        if (DeviceSettingsDetector().isGpdXdPlusCleanRom()) {
            LemuroidSettingsMenuLink(
                title = { Text(text = stringResource(id = R.string.device_settings_title)) },
                subtitle = {
                    Text(text = stringResource(id = R.string.device_settings_category_cleanrom))
                },
                onClick = { navController.navigateToRoute(MainRoute.SETTINGS_DEVICE) },
            )
            val deviceContext = LocalContext.current
            LemuroidSettingsMenuLink(
                title = { Text(stringResource(R.string.device_settings_title_open_cleanrom)) },
                subtitle = { Text(stringResource(R.string.cleanrom_native)) },
                onClick = { deviceContext.openCleanRom { deviceContext.startActivity(it) } },
            )
        }
    }
}

@Composable
private fun InputSettings(navController: NavController) {
    LemuroidSettingsGroup(
        title = { Text(text = stringResource(id = R.string.settings_category_input)) },
    ) {
        LemuroidSettingsList(
            state =
                indexPreferenceState(
                    R.string.pref_key_haptic_feedback_mode,
                    "press",
                    stringListResource(R.array.pref_key_haptic_feedback_mode_values),
                ),
            title = {
                Text(text = stringResource(id = R.string.settings_title_enable_touch_feedback))
            },
            items = stringListResource(R.array.pref_key_haptic_feedback_mode_display_names),
        )
        LemuroidSettingsMenuLink(
            title = { Text(text = stringResource(id = R.string.settings_title_gamepad_settings)) },
            subtitle = {
                Text(text = stringResource(id = R.string.settings_description_gamepad_settings))
            },
            onClick = { navController.navigateToRoute(MainRoute.SETTINGS_INPUT_DEVICES) },
        )
    }
}

@Composable
private fun GeneralSettings() {
    val performanceMode = booleanPreferenceState(R.string.pref_key_performance_mode, false)
    val hdMode = booleanPreferenceState(R.string.pref_key_hd_mode, false)
    val immersiveMode = booleanPreferenceState(R.string.pref_key_enable_immersive_mode, false)

    LemuroidSettingsGroup(
        title = { Text(text = stringResource(id = R.string.settings_category_general)) },
    ) {
        LemuroidSettingsSwitch(
            state = booleanPreferenceState(R.string.pref_key_autosave, true),
            title = { Text(text = stringResource(id = R.string.settings_title_enable_autosave)) },
            subtitle = { Text(text = stringResource(id = R.string.settings_description_enable_autosave)) },
        )
        LemuroidSettingsSwitch(
            state = performanceMode,
            title = { Text(text = stringResource(id = R.string.settings_title_performance_mode)) },
            subtitle = { Text(text = stringResource(id = R.string.settings_description_performance_mode)) },
        )
        LemuroidSettingsSwitch(
            enabled = !performanceMode.value,
            state = immersiveMode,
            title = { Text(text = stringResource(id = R.string.settings_title_immersive_mode)) },
            subtitle = { Text(text = stringResource(id = R.string.settings_description_immersive_mode)) },
        )
        LemuroidSettingsSwitch(
            enabled = !performanceMode.value,
            state = hdMode,
            title = { Text(text = stringResource(id = R.string.settings_title_hd_mode)) },
            subtitle = { Text(text = stringResource(id = R.string.settings_description_hd_mode)) },
        )
        LemuroidSettingsSlider(
            enabled = !performanceMode.value && hdMode.value,
            state =
                intPreferenceState(
                    key = stringResource(id = R.string.pref_key_hd_mode_quality),
                    default = 2,
                ),
            steps = 1,
            valueRange = 0f..2f,
            title = { Text(text = stringResource(R.string.settings_title_hd_quality)) },
            subtitle = { Text(text = stringResource(id = R.string.settings_description_hd_quality)) },
        )
        LemuroidSettingsList(
            enabled = !performanceMode.value && !hdMode.value,
            state =
                indexPreferenceState(
                    R.string.pref_key_shader_filter,
                    "auto",
                    stringListResource(R.array.pref_key_shader_filter_values).toList(),
                ),
            title = { Text(text = stringResource(id = R.string.display_filter)) },
            items = stringListResource(R.array.pref_key_shader_filter_display_names),
        )
    }
}

@Composable
private fun RomsSettings(
    state: SettingsViewModel.State,
    onChangeFolder: () -> Unit,
    indexingInProgress: Boolean,
    scanInProgress: Boolean,
) {
    val context = LocalContext.current

    val currentDirectory = state.currentDirectory
    val emptyDirectory = stringResource(R.string.none)

    val currentDirectoryName =
        remember(state.currentDirectory) {
            runCatching {
                DocumentFile.fromTreeUri(context, Uri.parse(currentDirectory))?.name
            }.getOrNull() ?: emptyDirectory
        }

    LemuroidSettingsGroup(title = { Text(text = stringResource(id = R.string.roms)) }) {
        LemuroidSettingsMenuLink(
            title = { Text(text = stringResource(id = R.string.directory)) },
            subtitle = { Text(text = currentDirectoryName) },
            onClick = { onChangeFolder() },
            enabled = !indexingInProgress,
        )
        if (scanInProgress) {
            LemuroidSettingsMenuLink(
                title = { Text(text = stringResource(id = R.string.stop)) },
                onClick = { LibraryIndexScheduler.cancelLibrarySync(context) },
            )
        } else {
            LemuroidSettingsMenuLink(
                title = { Text(text = stringResource(id = R.string.rescan)) },
                onClick = { LibraryIndexScheduler.scheduleLibrarySync(context) },
                enabled = !indexingInProgress,
            )
        }
    }
}
