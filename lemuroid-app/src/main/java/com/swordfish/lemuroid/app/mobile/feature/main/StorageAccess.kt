package com.swordfish.lemuroid.app.mobile.feature.main

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import com.swordfish.lemuroid.app.utils.android.ComposableLifecycle
import com.swordfish.lemuroid.app.utils.android.settings.LemuroidSettingsMenuLink
import java.io.File

class ExplorerFileProvider : FileProvider()

internal object StorageAccess {
    val legacy = arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)

    fun enabled(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) {
            Environment.isExternalStorageManager()
        } else {
            legacy.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        }

    fun settings(context: Context) {
        val app = Uri.fromParts("package", context.packageName, null)
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)
        val choices =
            if (Build.VERSION.SDK_INT >= 30) {
                listOf(
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, app),
                    Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                    details,
                )
            } else {
                listOf(details)
            }
        for (intent in choices) {
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }
        Toast.makeText(context, "Abra Configurações → Aplicativos → Acesso especial", Toast.LENGTH_LONG).show()
    }

    @Suppress("DEPRECATION")
    fun volumes(context: Context): List<File> {
        if (!enabled(context)) return emptyList()
        val primary = Environment.getExternalStorageDirectory()
        val others =
            if (Build.VERSION.SDK_INT >= 30) {
                context
                    .getSystemService(StorageManager::class.java)
                    ?.storageVolumes
                    .orEmpty()
                    .mapNotNull { it.directory }
            } else {
                context.getExternalFilesDirs(null).mapNotNull {
                    it
                        ?.parentFile
                        ?.parentFile
                        ?.parentFile
                        ?.parentFile
                }
            }
        return (listOf(primary) + others)
            .mapNotNull { runCatching { it.canonicalFile }.getOrNull() }
            .distinct()
            .filter { it.isDirectory && it.canRead() && it.path.startsWith("/storage/") }
    }

    fun sharedUri(
        context: Context,
        uri: Uri,
    ): Uri {
        if (uri.scheme != "file") return uri
        val file = File(requireNotNull(uri.path)).canonicalFile
        require(volumes(context).any { file.path.startsWith(it.path + "/") })
        return FileProvider.getUriForFile(context, context.packageName + ".explorer", file)
    }
}

@Composable
internal fun FileAccessSettings() {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(StorageAccess.enabled(context)) }
    val request =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            granted = StorageAccess.enabled(context)
            if (!granted) StorageAccess.settings(context)
        }
    ComposableLifecycle { _, event ->
        if (event == Lifecycle.Event.ON_RESUME) granted = StorageAccess.enabled(context)
    }
    LemuroidSettingsMenuLink(
        title = { Text("Acesso a todos os arquivos") },
        subtitle = {
            Text(
                if (granted) {
                    "Ativado • gerenciar nas configurações do Android"
                } else {
                    "Desativado • permitir leitura e escrita no armazenamento compartilhado"
                },
            )
        },
        onClick = {
            if (Build.VERSION.SDK_INT < 30 && !granted) {
                request.launch(StorageAccess.legacy)
            } else {
                StorageAccess.settings(context)
            }
        },
    )
}
