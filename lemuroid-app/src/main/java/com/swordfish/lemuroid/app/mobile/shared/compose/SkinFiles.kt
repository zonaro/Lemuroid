package com.swordfish.lemuroid.app.mobile.shared.compose

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.swordfish.touchinput.radial.PadSkin
import com.swordfish.touchinput.radial.settings.TouchControllerSettingsManager.Appearance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.InputStream

@Serializable
internal data class SkinPreset(
    val version: Int,
    val base: String,
    val accent: String,
    val scale: Float,
    val opacity: Float,
    val transparentBackground: Boolean,
) {
    init {
        require(version == 1)
        require(listOf(base, accent).all { it.matches(Regex("#[0-9a-fA-F]{6}")) })
        require(!base.equals(accent, ignoreCase = true))
        require(scale in 0f..1f && opacity in 0.1f..1f)
    }

    fun appearance(): Appearance {
        val id =
            if (base.equals("#ffffff", true) && accent.equals("#000000", true)) {
                "default"
            } else {
                "rgb:" + base.drop(1) + ":" + accent.drop(1)
            }
        return Appearance(scale, opacity, transparentBackground, id)
    }

    fun encode() = Json.encodeToString(serializer(), this)

    companion object {
        fun read(input: InputStream): SkinPreset {
            val data = ByteArray(16385)
            var used = 0
            while (used < data.size) {
                val count = input.read(data, used, data.size - used)
                if (count < 0) break
                require(count > 0)
                used += count
            }
            require(used in 1..16384)
            return Json.decodeFromString(serializer(), data.decodeToString(0, used, throwOnInvalidSequence = true))
        }

        fun from(value: Appearance): SkinPreset {
            val preset = PadSkin.values().firstOrNull { it.id == value.skin }

            fun hex(color: Color) = "#%06X".format(color.toArgb() and 0xffffff)
            val parts = value.skin.split(':')
            val base = preset?.let { hex(it.base) } ?: "#" + parts[1]
            val accent = preset?.let { hex(it.accent) } ?: "#" + parts[2]
            return SkinPreset(1, base, accent, value.scale, value.opacity, value.transparentBackground)
        }
    }
}

@Composable
internal fun SkinFiles(
    value: Appearance,
    enabled: Boolean,
    change: (Appearance) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    var candidate by remember { mutableStateOf<SkinPreset?>(null) }
    var graphic by remember { mutableStateOf<Pair<String, OverlayArt>?>(null) }
    var page by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    val zipPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    loading = true
                    message = ""
                    val result =
                        withContext(Dispatchers.IO) {
                            runCatching {
                                requireNotNull(
                                    context.contentResolver.openInputStream(uri),
                                ).use { OverlayZip.install(context, it) }
                            }
                        }
                    result
                        .onSuccess {
                            page = 0
                            graphic = it
                        }.onFailure {
                            message =
                                "ZIP incompatível. Use um CFG com imagens PNG e coordenadas válidas (até 12 MiB)."
                        }
                    loading = false
                }
            }
        }
    graphic?.let { (id, art) ->
        AlertDialog(
            onDismissRequest = { graphic = null },
            title = { Text("Overlay · " + art.page.name) },
            text = {
                androidx.compose.foundation.layout.Column {
                    GraphicPad(art, Modifier.fillMaxWidth().height(145.dp)) { _, _ -> }
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        art.names.forEachIndexed { i, name ->
                            FilterChip(selected = i == page, enabled = !loading, label = { Text(name) }, onClick = {
                                scope.launch {
                                    loading = true
                                    val result =
                                        withContext(
                                            Dispatchers.IO,
                                        ) { runCatching { OverlayZip.load(OverlayZip.file(context, id), i) } }
                                    result
                                        .onSuccess {
                                            page = i
                                            graphic = id to it
                                        }.onFailure {
                                            message = "Layout inválido ou muito grande."
                                            graphic = null
                                        }
                                    loading = false
                                }
                            })
                        }
                    }
                    Text("Botões digitais, combinações e direcional. Use Voltar para acessar o menu.")
                }
            },
            confirmButton = {
                TextButton(enabled = enabled && !loading, onClick = {
                    change(value.copy(overlay = "$id:$page"))
                    graphic = null
                }) { Text("Aplicar") }
            },
            dismissButton = { TextButton(onClick = { graphic = null }) { Text("Cancelar") } },
        )
    }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    val result =
                        withContext(Dispatchers.IO) {
                            runCatching {
                                requireNotNull(
                                    context.contentResolver.openInputStream(uri),
                                ).use { SkinPreset.read(it) }
                            }
                        }
                    message = ""
                    result
                        .onSuccess {
                            candidate = it
                        }.onFailure { message = "Skin inválida. Selecione JSON v1 de até 16 KiB." }
                }
            }
        }
    val writer =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) {
                scope.launch {
                    message =
                        withContext(Dispatchers.IO) {
                            runCatching {
                                val bytes = SkinPreset.from(value).encode().toByteArray()
                                requireNotNull(
                                    context.contentResolver.openOutputStream(uri, "wt"),
                                ).use { it.write(bytes) }
                                "Skin exportada."
                            }.getOrDefault("Não foi possível salvar a skin.")
                        }
                }
            }
        }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        TextButton(
            enabled = enabled && !loading,
            onClick = { zipPicker.launch(arrayOf("*/*")) },
        ) { Text("Overlay ZIP") }
        if (value.overlay.isNotEmpty()) {
            TextButton(enabled = enabled && !loading, onClick = {
                change(value.copy(overlay = ""))
            }) { Text("Remover overlay") }
        }
        TextButton(enabled = enabled, onClick = {
            picker.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
        }) { Text("Importar skin") }
        TextButton(enabled = enabled, onClick = { candidate = SkinPreset.from(value) }) { Text("Editar cores") }
        TextButton(onClick = { writer.launch("Jolven-skin.json") }) { Text("Exportar cores") }
    }
    if (message.isNotBlank()) Text(message)
    candidate?.let { skin ->
        var base by remember(skin) { mutableStateOf(skin.base) }
        var accent by remember(skin) { mutableStateOf(skin.accent) }
        val edited = runCatching { skin.copy(base = base, accent = accent) }.getOrNull()
        AlertDialog(
            onDismissRequest = { candidate = null },
            title = { Text("Prévia da skin") },
            text = {
                androidx.compose.foundation.layout.Column {
                    OutlinedTextField(base, { base = it.take(7) }, label = { Text("Fundo #RRGGBB") }, singleLine = true)
                    OutlinedTextField(
                        accent,
                        { accent = it.take(7) },
                        label = { Text("Botões #RRGGBB") },
                        singleLine = true,
                    )
                    if (edited != null) {
                        Surface(color = Color(0xFF000000L or base.drop(1).toLong(16))) {
                            Text(
                                "   ✚     ◉   A    B   ",
                                color = Color(0xFF000000L or accent.drop(1).toLong(16)),
                                style = MaterialTheme.typography.headlineMedium,
                            )
                        }
                        Text("Escala ${(75 + 75 * skin.scale).toInt()}% · Opacidade ${(100 * skin.opacity).toInt()}%")
                    } else {
                        Text("Escolha duas cores diferentes em hexadecimal.")
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = enabled && edited != null, onClick = {
                    edited?.let { change(it.appearance()) }
                    candidate = null
                }) { Text("Aplicar") }
            },
            dismissButton = { TextButton(onClick = { candidate = null }) { Text("Cancelar") } },
        )
    }
}
