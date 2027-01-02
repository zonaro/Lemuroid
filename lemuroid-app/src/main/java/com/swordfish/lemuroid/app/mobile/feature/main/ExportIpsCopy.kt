package com.swordfish.lemuroid.app.mobile.feature.main

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.swordfish.lemuroid.lib.library.db.entity.Game
import com.swordfish.lemuroid.lib.patch.IpsPatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

@Composable
internal fun ExportIpsCopy(game: Game) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var patch by rememberSaveable(game.id) { mutableStateOf<Uri?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun read(
        uri: Uri,
        max: Int,
    ): ByteArray =
        requireNotNull(resolver.openInputStream(uri)).use { input ->
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(16384)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(bytes.size() + count <= max) { "Arquivo grande demais para IPS" }
                bytes.write(buffer, 0, count)
            }
            bytes.toByteArray()
        }

    val save =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream"),
        ) { output ->
            val source = patch
            if (source != null && output != null) {
                busy = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            val rom = Uri.parse(game.fileUri)
                            require(output != rom && output != source)
                            val bytes = read(source, 8 * 1024 * 1024)
                            require(IpsPatcher.isValidIps(bytes)) { "Patch IPS inválido" }
                            val result = IpsPatcher.applyPatch(read(rom, 24 * 1024 * 1024), bytes)
                            requireNotNull(resolver.openOutputStream(output, "w")).use { it.write(result) }
                        }
                        Toast.makeText(context, "Cópia criada. Reescaneie a pasta de jogos.", Toast.LENGTH_LONG).show()
                    } catch (failure: Exception) {
                        Toast.makeText(context, failure.message ?: "Falha ao aplicar IPS", Toast.LENGTH_LONG).show()
                    } finally {
                        busy = false
                        patch = null
                    }
                }
            }
        }
    val select =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                patch = uri
                save.launch("IPS-" + game.fileName.substringAfterLast('/'))
            }
        }
    if (game.fileName.substringAfterLast('.').lowercase() in
        setOf("nes", "sfc", "smc", "gba", "gb", "gbc", "md", "gen", "sms", "gg", "pce")
    ) {
        TextButton(enabled = !busy, onClick = { select.launch(arrayOf("*/*")) }) { Text("Criar cópia IPS") }
    }
}
