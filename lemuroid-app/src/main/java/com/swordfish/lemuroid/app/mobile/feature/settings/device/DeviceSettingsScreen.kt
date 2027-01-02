package com.swordfish.lemuroid.app.mobile.feature.settings.device

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.mobile.shared.compose.ui.LemuroidScaffold

@Composable
fun DeviceSettingsScreen(
    viewModel: DeviceSettingsViewModel,
    navController: NavController,
) {
    if (!viewModel.isSupported) return
    val context = LocalContext.current
    val values by viewModel.values.collectAsState()
    var writable by remember { mutableStateOf(false) }

    fun notifyUser(message: Int) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    fun refresh() {
        writable = viewModel.canWriteSystemSettings()
        viewModel.refresh()
    }
    androidx.compose.runtime.LaunchedEffect(viewModel) { refresh() }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            refresh()
            if (!writable) notifyUser(R.string.cleanrom_read_only)
        }
    val native = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    LemuroidScaffold(
        navController = navController,
        title = { Text(stringResource(R.string.device_settings_title)) },
    ) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp)) {
            TextButton(onClick = {
                context.openCleanRom { native.launch(it) }
            }) { Text(stringResource(R.string.device_settings_title_open_cleanrom)) }
            if (!context.cleanRomAvailable()) Text(stringResource(R.string.cleanrom_fallback))
            if (!writable) {
                Text(stringResource(R.string.cleanrom_read_only))
                TextButton(onClick = {
                    runCatching { permission.launch(viewModel.requestWriteSystemSettings()) }
                        .onFailure { notifyUser(R.string.cleanrom_read_only) }
                }) { Text(stringResource(R.string.device_settings_title_grant_write_settings)) }
            }
            values.forEach { (key, raw) ->
                val label =
                    when (key) {
                        "hdmi_enable_status" -> R.string.device_settings_title_hdmi_enable
                        "hdmi_cable_plugged" -> R.string.cleanrom_cable
                        "hdmi_deep_color" -> R.string.cleanrom_depth
                        "hdmi_color_space" -> R.string.cleanrom_space
                        "hdmi_video_scale" -> R.string.cleanrom_scale
                        "hdmi_video_resolution" -> R.string.device_settings_title_hdmi_video_resolution
                        "show_netspeed" -> R.string.device_settings_title_net_speed
                        "show_percentage" -> R.string.device_settings_title_battery_percentage
                        "display_density_forced" -> R.string.device_settings_title_display_density
                        "ui_night_mode" -> R.string.device_settings_title_night_mode
                        "double_tap_to_wake" -> R.string.device_settings_title_double_tap_wake
                        "wake_gesture_enabled" -> R.string.device_settings_title_wake_gesture
                        DRIVING_MODE -> R.string.cleanrom_driving
                        else -> null
                    }
                Text(
                    if (label == null) key.replace('_', ' ') else stringResource(label),
                    Modifier.fillMaxWidth().padding(top = 14.dp),
                )
                if (raw != null && isSwitch(key, raw)) {
                    Switch(
                        checked = raw == "1",
                        enabled = writable,
                        onCheckedChange = {
                            if (!viewModel.toggle(key, raw)) {
                                writable = viewModel.canWriteSystemSettings()
                                notifyUser(R.string.cleanrom_failed)
                            }
                        },
                    )
                } else {
                    Text(raw ?: stringResource(R.string.cleanrom_missing))
                }
            }
        }
    }
}
