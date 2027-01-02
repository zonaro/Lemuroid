package com.swordfish.lemuroid.app.mobile.feature.main

import android.app.AlertDialog
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.lifecycleScope
import com.swordfish.lemuroid.app.shared.library.LibraryIndexScheduler
import com.swordfish.lemuroid.lib.game.PatchSession
import com.swordfish.lemuroid.lib.library.GameSystem
import com.swordfish.lemuroid.lib.library.SystemID
import com.swordfish.lemuroid.lib.library.db.entity.Game
import com.swordfish.lemuroid.lib.preferences.SharedPreferencesHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.tukaani.xz.XZInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile

internal fun safeName(raw: String): String =
    raw
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .replace(Regex("""[\p{C}:*?"<>|]"""), "_")
        .trim()
        .trim('.')
        .takeLast(140)
        .ifBlank { "download.bin" }

internal fun InputStream.copyLimited(
    out: OutputStream,
    limit: Long,
    progress: ((Long) -> Unit)? = null,
): Long {
    val buffer = ByteArray(32768)
    var total = 0L
    while (true) {
        val n = read(buffer)
        if (n < 0) return total
        total += n
        require(total <= limit) { "Arquivo excede o limite de importação" }
        out.write(buffer, 0, n)
        progress?.invoke(total)
    }
}

internal class GameImports(
    private val host: ImportActivity,
) {
    private val resolver get() = host.contentResolver
    private val limit = 512L * 1024 * 1024
    private val archives = setOf("7z", "zip", "gz", "tgz", "txz", "tbz", "tbz2", "tar", "xz", "bz2")

    private fun ext(name: String) =
        if (name.endsWith(".p8.png", true)) "p8.png" else name.substringAfterLast('.', "").lowercase()

    private fun systems(name: String) =
        GameSystem.all().filter { system ->
            (ext(name) in system.supportedExtensions || ext(name) in system.uniqueExtensions) &&
                (
                    android.os.Process.is64Bit() ||
                        system.id.dbname !in listOf("dc", "saturn", "wii", "tic80", "pico8", "j2me")
                )
        }

    private fun accepts(name: String) = ext(name) in RomPatch.extensions || systems(name).isNotEmpty()

    private fun temp() = File.createTempFile("import-", ".part", host.cacheDir)

    private data class Entry(
        val name: String,
        val index: Int,
    )

    // Only the selected entry is written, to a random file independent of archive paths.
    private fun scan(
        file: File,
        name: String,
        selected: Int? = null,
        output: OutputStream? = null,
    ): List<Entry> {
        val matches = mutableListOf<Entry>()
        var count = 0

        fun entry(
            raw: String,
            size: Long,
            input: () -> InputStream,
        ): Boolean {
            require(++count <= 4096) { "Arquivo com entradas demais" }
            val leaf = safeName(raw)
            if (size > limit || !accepts(leaf)) return false
            if (selected == count) {
                input().copyLimited(requireNotNull(output), limit)
                return true
            }
            matches += Entry(leaf, count)
            return false
        }
        when (ext(name)) {
            "zip" ->
                ZipFile(file).use { zip ->
                    require(zip.size() <= 4096)
                    for (e in zip.entries()) {
                        if (!e.isDirectory && entry(e.name, e.size) { zip.getInputStream(e) }) return matches
                    }
                }
            "7z" ->
                SevenZFile.builder().setFile(file).setMaxMemoryLimitKiB(32768).get().use { archive ->
                    var expanded = 0L
                    while (true) {
                        val e = archive.nextEntry ?: break
                        require(e.size in 0..(limit - expanded))
                        expanded += e.size
                        if (!e.isDirectory &&
                            entry(e.name ?: "unknown", e.size) {
                                object : InputStream() {
                                    override fun read() = archive.read()

                                    override fun read(
                                        b: ByteArray,
                                        off: Int,
                                        len: Int,
                                    ) = archive.read(b, off, len)
                                }
                            }
                        ) {
                            return matches
                        }
                    }
                }
            else ->
                file.inputStream().buffered().use { raw ->
                    val inner =
                        when (ext(name)) {
                            "gz", "tgz" -> GZIPInputStream(raw)
                            "xz", "txz" -> XZInputStream(raw, 32768)
                            "bz2", "tbz", "tbz2" -> BZip2CompressorInputStream(raw)
                            else -> raw
                        }
                    inner.use { stream ->
                        if (ext(name) in listOf("tar", "tgz", "txz", "tbz", "tbz2") ||
                            name.substringBeforeLast('.').endsWith(".tar", true)
                        ) {
                            TarArchiveInputStream(stream).use { tar ->
                                var total = 0L
                                while (true) {
                                    val e = tar.nextEntry ?: break
                                    require(e.size in 0..(limit - total))
                                    total += e.size
                                    if (e.isFile &&
                                        !e.isLink &&
                                        !e.isSymbolicLink &&
                                        entry(e.name, e.size) { tar }
                                    ) {
                                        return matches
                                    }
                                }
                            }
                        } else if (entry(name.substringBeforeLast('.'), -1) { stream }) {
                            return matches
                        }
                    }
                }
        }
        require(selected == null) { "Entrada não encontrada" }
        return matches
    }

    private fun identify(
        file: File,
        suggested: String,
    ): String {
        val header = ByteArray(8)
        file.inputStream().use { it.read(header) }
        val magic = String(header, Charsets.ISO_8859_1)
        val type =
            when {
                magic.startsWith("BPS1") -> "bps"
                magic.startsWith("UPS1") -> "ups"
                magic.startsWith("PATCH") -> "ips"
                magic.startsWith("\u00d6\u00c3\u00c4\u0000") -> "xdelta"
                ext(suggested) == "jar" || ext(suggested) in archives -> return suggested
                magic.startsWith("PK\u0003\u0004") -> "zip"
                magic.startsWith("7z\u00bc\u00af\u0027\u001c") -> "7z"
                magic.startsWith("\u001f\u008b") -> "gz"
                magic.startsWith("BZh") -> "bz2"
                magic.startsWith("\u00fd7zXZ") -> "xz"
                else -> return suggested
            }
        return if (ext(suggested) == type) suggested else suggested.substringBeforeLast('.') + "." + type
    }

    fun offer(
        file: File,
        suggested: String,
    ) {
        host.work {
            val name = withContext(Dispatchers.IO) { identify(file, suggested) }
            val entries =
                withContext(Dispatchers.IO) {
                    if (ext(name) in archives) {
                        runCatching { scan(file, name) }.getOrElse {
                            withContext(Dispatchers.Main) {
                                host.toast("Não foi possível ler o arquivo compactado. Você pode salvá-lo sem extrair.")
                            }
                            emptyList()
                        }
                    } else {
                        emptyList()
                    }
                }
            val options = mutableListOf("Salvar arquivo original…")
            if (accepts(name)) options += if (ext(name) in RomPatch.extensions) "Aplicar patch…" else "Importar $name"
            val start = options.size
            options += entries.map { "Extrair · " + it.name }
            host.choose(name, options) { index ->
                when {
                    index == 0 -> host.export(file, name)
                    index < start -> route(file, name)
                    else -> {
                        val picked = entries[index - start]
                        host.work {
                            val result =
                                withContext(Dispatchers.IO) {
                                    temp().also { f -> f.outputStream().use { scan(file, name, picked.index, it) } }
                                }
                            route(result, picked.name)
                        }
                    }
                }
            }
        }
    }

    private fun route(
        file: File,
        name: String,
    ) {
        if (ext(name) !in RomPatch.extensions) {
            destination(file, name, systems(name))
            return
        }
        host.work {
            val expected =
                withContext(Dispatchers.IO) {
                    require(file.length() in 1..(12L * 1024 * 1024))
                    RomPatch.source(file.readBytes())
                }
            val games =
                host.db
                    .gameDao()
                    .observeCarousel()
                    .first()
            val matches =
                if (expected == null) {
                    emptyList()
                } else {
                    withContext(Dispatchers.IO) {
                        games.filter { game ->
                            runCatching {
                                resolver.openAssetFileDescriptor(Uri.parse(game.fileUri), "r")?.use { fd ->
                                    if (fd.length != expected.size.toLong() ||
                                        fd.length > RomPatch.LIMIT
                                    ) {
                                        return@use false
                                    }
                                    val crc = CRC32()
                                    val buffer = ByteArray(65536)
                                    fd.createInputStream().use { input ->
                                        while (true) {
                                            val n = input.read(buffer)
                                            if (n < 0) break
                                            crc.update(buffer, 0, n)
                                        }
                                    }
                                    crc.value == expected.crc
                                } == true
                            }.getOrDefault(false)
                        }
                    }
                }
            val patchKey = withContext(Dispatchers.IO) { PatchSession.hash(file.readBytes()) }
            val remembered = host.getSharedPreferences("patch-base", 0).getString(patchKey, null)
            val automatic =
                matches.singleOrNull() ?: if (expected == null) {
                    games.singleOrNull { it.fileUri == remembered }
                } else {
                    null
                }
            if (automatic != null) {
                applyPatch(file, name, Uri.parse(automatic.fileUri), automatic.fileName, automatic, true)
                return@work
            }
            val candidates = matches.ifEmpty { games }
            val label = if (matches.isEmpty()) "Escolher ROM base" else "ROMs compatíveis por CRC"
            host.choose(
                label,
                listOf("Escolher arquivo…", "Salvar patch…") + candidates.map { it.title + " · " + it.systemId },
            ) { i ->
                when (i) {
                    0 -> host.pickRom { uri, title -> applyPatch(file, name, uri, title, null) }
                    1 -> destination(file, name, emptyList(), "patches")
                    else -> candidates[i - 2].let { applyPatch(file, name, Uri.parse(it.fileUri), it.fileName, it) }
                }
            }
        }
    }

    private fun applyPatch(
        file: File,
        patchName: String,
        uri: Uri,
        title: String,
        game: Game?,
        automatic: Boolean = false,
    ) {
        val platforms = if (game == null) systems(title) else listOf(GameSystem.findById(game.systemId))
        val prefs = host.getSharedPreferences("frontend", 0)
        val keep =
            android.widget.CheckBox(host).apply {
                text = "Manter ROMs com patch na coleção"
                isChecked = prefs.getBoolean("keepPatches", false)
                setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("keepPatches", checked).apply() }
            }

        fun execute(
            system: GameSystem?,
            export: Boolean,
            slots: Boolean,
        ) {
            val retain = keep.isChecked && !export
            host.work {
                val (bytes, name, key) =
                    withContext(Dispatchers.IO) {
                        require(file.length() in 1..(12L * 1024 * 1024))
                        val patch = file.readBytes()
                        val buffer = ByteArrayOutputStream()
                        requireNotNull(
                            resolver.openInputStream(uri),
                        ).use { it.copyLimited(buffer, RomPatch.LIMIT.toLong()) }
                        val base = buffer.toByteArray()
                        val baseHash = PatchSession.hash(base)
                        val patchHash = PatchSession.hash(patch)
                        val remembered = host.getSharedPreferences("patch-base", 0)
                        if (automatic && RomPatch.source(patch) == null) {
                            require(remembered.getString("hash.$patchHash", null) == baseHash) {
                                "A ROM mudou. Use Trocar ROM base para confirmar a revisão."
                            }
                        }
                        val output = if (slots) byteArrayOf() else RomPatch.apply(base, patch)
                        val identity = PatchSession.key(system?.id?.dbname.orEmpty(), baseHash, patchHash)
                        val names = host.getSharedPreferences("patch-names", 0)
                        val extension =
                            ext(
                                title,
                            ).filter { it in 'a'..'z' || it in '0'..'9' }.take(12).ifBlank { "bin" }
                        val stableName =
                            names.getString(identity, null) ?: PatchSession.fileName(patchName, identity, extension)
                        names.edit().putString(identity, stableName).apply()
                        if (!export && !slots) {
                            val archive = File(host.filesDir, "saved-patches").apply { mkdirs() }
                            val original = File(archive, patchHash)
                            if (!original.exists() || PatchSession.hash(original.readBytes()) != patchHash) {
                                val pending = File.createTempFile("patch", ".part", archive)
                                try {
                                    pending.writeBytes(patch)
                                    check(pending.renameTo(original))
                                } finally {
                                    pending.delete()
                                }
                            }
                            host
                                .getSharedPreferences("patch-links", 0)
                                .edit()
                                .putString(stableName, patchHash)
                                .putString("label.$patchHash", safeName(patchName))
                                .apply()
                        }
                        if (!slots && game != null) {
                            remembered
                                .edit()
                                .putString(
                                    patchHash,
                                    uri.toString(),
                                ).putString("hash.$patchHash", baseHash)
                                .apply()
                        }
                        Triple(output, stableName, identity)
                    }
                if (slots && system != null) {
                    val variant =
                        Game(
                            id = -1,
                            fileName = name,
                            fileUri = "",
                            title = name.substringBeforeLast('.'),
                            systemId = system.id.dbname,
                            developer = null,
                            coverFrontUrl = null,
                            lastIndexedAt = 0L,
                        )
                    val sharing = GameSharing(host, host.lifecycleScope)
                    host.choose("Partidas • $name", listOf("Selecionar ou criar", "Compartilhar save")) {
                        sharing.slots(variant, it == 1)
                    }
                    return@work
                }
                if (export || system == null) {
                    val copy = withContext(Dispatchers.IO) { temp().apply { writeBytes(bytes) } }
                    host.export(copy, name)
                    return@work
                }
                if (retain) {
                    keepInCollection(bytes, name, system)
                } else {
                    play(bytes, name, key, system)
                }
            }
        }

        fun selectSystem(
            export: Boolean,
            slots: Boolean = false,
        ) {
            if (platforms.size > 1) {
                host.choose("Escolher plataforma", platforms.map { host.getString(it.titleResId) }) {
                    execute(platforms[it], export, slots)
                }
            } else {
                execute(platforms.firstOrNull(), export, slots)
            }
        }

        val dialog =
            AlertDialog
                .Builder(host)
                .setTitle(patchName)
                .setMessage("ROM base: $title\nA original será preservada. Exportar cria uma cópia avulsa.")
                .setView(
                    android.widget.LinearLayout(host).apply {
                        orientation = android.widget.LinearLayout.VERTICAL
                        if (platforms.isNotEmpty() && platforms.none { it.id == SystemID.J2ME }) {
                            addView(keep)
                            addView(
                                android.widget.Button(host).apply {
                                    text = "Partidas salvas"
                                    setOnClickListener { selectSystem(false, true) }
                                },
                            )
                        }
                    },
                ).setNegativeButton("Exportar cópia") { _, _ -> selectSystem(true) }
                .setNeutralButton("Trocar ROM base") { _, _ ->
                    host.pickRom { other, label -> applyPatch(file, patchName, other, label, null) }
                }
        if (platforms.isNotEmpty() && platforms.none { it.id == SystemID.J2ME }) {
            dialog.setPositiveButton("Jogar com patch") { _, _ -> selectSystem(false) }
        }
        dialog.show()
    }

    private suspend fun play(
        bytes: ByteArray,
        name: String,
        key: String,
        system: GameSystem,
    ) {
        val session =
            withContext(Dispatchers.IO) {
                PatchSession.prune(host.cacheDir, System.currentTimeMillis())
                PatchSession.create(host.cacheDir, name, bytes)
            }
        host.launchPatch(
            Game(
                id = -1 - key.take(7).toInt(16),
                fileName = name,
                fileUri = session,
                title = name.substringBeforeLast('.'),
                systemId = system.id.dbname,
                developer = null,
                coverFrontUrl = null,
                lastIndexedAt = 0L,
            ),
        )
    }

    private fun keepInCollection(
        bytes: ByteArray,
        name: String,
        system: GameSystem,
    ) {
        fun save(root: Uri) {
            host.work {
                val doc =
                    withContext(Dispatchers.IO) {
                        val tree = requireNotNull(DocumentFile.fromTreeUri(host, root))
                        val dir = system.id.dbname
                        val folder = requireNotNull(tree.findFile(dir) ?: tree.createDirectory(dir))
                        val existing = folder.findFile(name)
                        if (existing != null) {
                            val saved = ByteArrayOutputStream()
                            requireNotNull(resolver.openInputStream(existing.uri)).use {
                                it.copyLimited(saved, bytes.size.toLong())
                            }
                            require(saved.toByteArray().contentEquals(bytes)) { "Já existe outra ROM com esse nome" }
                            existing
                        } else {
                            val created = requireNotNull(folder.createFile("application/octet-stream", name))
                            try {
                                check(created.name == name) { "O provedor alterou o nome da ROM" }
                                requireNotNull(resolver.openOutputStream(created.uri)).use { it.write(bytes) }
                                created
                            } catch (failure: Exception) {
                                created.delete()
                                throw failure
                            }
                        }
                    }
                host.toast("Cópia salva em ${system.id.dbname}/$name")
                LibraryIndexScheduler.scheduleLibrarySync(host.applicationContext)
                host.launchPatch(
                    Game(
                        id = -1,
                        fileName = name,
                        fileUri = doc.uri.toString(),
                        title = name.substringBeforeLast('.'),
                        systemId = system.id.dbname,
                        developer = null,
                        coverFrontUrl = null,
                        lastIndexedAt = 0L,
                    ),
                )
            }
        }
        val root =
            SharedPreferencesHelper
                .getLegacySharedPreferences(host)
                .getString(host.getString(com.swordfish.lemuroid.lib.R.string.pref_key_extenral_folder), null)
        if (root != null &&
            resolver.persistedUriPermissions.any { it.uri.toString() == root && it.isWritePermission }
        ) {
            save(Uri.parse(root))
        } else {
            host.toast("Selecione a raiz da biblioteca do Jolven")
            host.pickRoot(::save)
        }
    }

    private fun destination(
        file: File,
        name: String,
        choices: List<GameSystem>,
        folder: String? = null,
    ) {
        if (choices.size > 1) {
            host.choose("Escolher plataforma", choices.map { host.getString(it.titleResId) }) { i ->
                destination(file, name, listOf(choices[i]))
            }
            return
        }
        val dir = folder ?: choices.firstOrNull()?.id?.dbname ?: return host.export(file, name)
        val root =
            SharedPreferencesHelper
                .getLegacySharedPreferences(host)
                .getString(host.getString(com.swordfish.lemuroid.lib.R.string.pref_key_extenral_folder), null)
        AlertDialog
            .Builder(host)
            .setTitle("Importar em $dir?")
            .setMessage("$name\nSerá criada uma cópia. O arquivo original será mantido.")
            .setNegativeButton("Cancelar", null)
            .setNeutralButton("Salvar como…") { _, _ -> host.export(file, name) }
            .setPositiveButton("Importar") { _, _ ->
                fun write(uri: Uri) {
                    host.work {
                        withContext(Dispatchers.IO) {
                            val tree = requireNotNull(DocumentFile.fromTreeUri(host, uri))
                            val target = requireNotNull(tree.findFile(dir) ?: tree.createDirectory(dir))
                            check(target.findFile(name) == null) { "Nome já existe. Escolha Salvar como…" }
                            val created = requireNotNull(target.createFile("application/octet-stream", name))
                            try {
                                requireNotNull(resolver.openOutputStream(created.uri)).use { out ->
                                    file.inputStream().use { it.copyTo(out) }
                                }
                            } catch (e: Exception) {
                                created.delete()
                                throw e
                            }
                        }
                        if (root == uri.toString()) LibraryIndexScheduler.scheduleLibrarySync(host.applicationContext)
                        host.toast("Cópia salva em $dir/$name")
                    }
                }
                if (root != null &&
                    resolver.persistedUriPermissions.any { it.uri.toString() == root && it.isWritePermission }
                ) {
                    write(Uri.parse(root))
                } else {
                    host.pickRoot(::write)
                }
            }.show()
    }
}
