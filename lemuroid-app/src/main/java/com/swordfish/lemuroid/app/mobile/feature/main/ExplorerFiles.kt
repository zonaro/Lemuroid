package com.swordfish.lemuroid.app.mobile.feature.main

import android.content.ContentResolver
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

internal fun decodeStream(
    source: InputStream,
    ext: String,
): InputStream =
    when (ext) {
        "tar" -> source
        "gz", "gzip", "tgz" -> GZIPInputStream(source)
        "xz", "txz" -> org.tukaani.xz.XZInputStream(source, 65536)
        "bz2", "tbz2" ->
            org.apache.commons.compress.compressors.bzip2
                .BZip2CompressorInputStream(source, true)
        else -> error("Formato desconhecido")
    }

internal fun tarPath(entry: org.apache.commons.compress.archivers.tar.TarArchiveEntry): String? {
    require(
        entry.isCheckSumOK &&
            !entry.isSparse &&
            !entry.isLink &&
            !entry.isSymbolicLink &&
            !entry.isBlockDevice &&
            !entry.isCharacterDevice &&
            !entry.isFIFO &&
            (entry.isDirectory || entry.isFile),
    ) { "Tipo de entrada TAR inválido ou não suportado" }
    val name = entry.name.removePrefix("./")
    if (entry.isDirectory && name in listOf("", ".")) return null
    return requireNotNull(ArchiveEntryPathPolicy.normalizeEntryName(name)) { "Caminho TAR inválido" }
}

internal data class ExplorerEntry(
    val doc: DocumentFile,
    val name: String,
    val folder: Boolean,
    val size: Long,
    val modified: Long,
    val mime: String,
) {
    val uri get() = doc.uri
    val ext get() = name.substringAfterLast('.', "").lowercase()
}

internal fun validLeaf(name: String): Boolean =
    name.isNotBlank() &&
        name !in listOf(".", "..") &&
        name.toByteArray().size <= 240 &&
        name.none { it == '/' || it == '\\' || it.code < 32 }

internal fun availableName(
    name: String,
    existing: Set<String>,
): String {
    if (name.lowercase() !in existing) return name
    val index = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    val stem = name.substring(0, index)
    val suffix = name.substring(index)
    for (number in 1..10000) {
        val result = "$stem ($number)$suffix"
        if (result.lowercase() !in existing) return result
    }
    error("Nomes demais em conflito")
}

internal class ExplorerFiles(
    private val resolver: ContentResolver,
) {
    fun entry(doc: DocumentFile) =
        ExplorerEntry(
            doc,
            doc.name ?: "Arquivo",
            doc.isDirectory,
            doc.length(),
            doc.lastModified(),
            doc.type ?: "application/octet-stream",
        )

    fun input(file: DocumentFile) = requireNotNull(resolver.openInputStream(file.uri))

    fun output(file: DocumentFile) = requireNotNull(resolver.openOutputStream(file.uri, "w"))

    fun create(
        parent: DocumentFile,
        name: String,
        folder: Boolean,
        mime: String = "application/octet-stream",
    ): DocumentFile {
        require(validLeaf(name)) { "Nome inválido" }
        check(parent.findFile(name) == null) { "Já existe $name" }
        if (parent.uri.scheme == "file") {
            val root = File(requireNotNull(parent.uri.path)).canonicalFile
            val child = File(root, name)
            check(child.canonicalFile.parentFile == root)
            check(if (folder) child.mkdir() else child.createNewFile()) { "Não foi possível criar $name" }
            return DocumentFile.fromFile(child)
        }
        return requireNotNull(if (folder) parent.createDirectory(name) else parent.createFile(mime, name)) {
            "Não foi possível criar $name. Verifique a permissão de escrita."
        }
    }

    suspend fun digest(
        file: DocumentFile,
        algorithm: String = "SHA-256",
    ): String {
        val hash = MessageDigest.getInstance(algorithm)
        input(file).use { stream ->
            val buffer = ByteArray(65536)
            while (true) {
                coroutineContext.ensureActive()
                val n = stream.read(buffer)
                if (n < 0) break
                hash.update(buffer, 0, n)
            }
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }

    // Snapshot the source tree before creating any destination, including on providers
    // where document IDs are opaque and a parent cannot be inferred from the URI.
    suspend fun walk(roots: List<ExplorerEntry>): List<Pair<String, ExplorerEntry>> {
        val result = mutableListOf<Pair<String, ExplorerEntry>>()
        val visited = mutableSetOf<Uri>()

        suspend fun visit(
            path: String,
            node: ExplorerEntry,
            depth: Int,
        ) {
            coroutineContext.ensureActive()
            require(
                depth <= 48 && result.size < 10000 && visited.add(node.uri),
            ) { "Pasta muito grande, repetida ou cíclica" }
            result.add(path to node)
            if (node.folder) {
                for (child in node.doc.listFiles()) {
                    val next = entry(child)
                    visit(path + "/" + next.name, next, depth + 1)
                }
            }
        }
        for (root in roots) visit(root.name, root, 0)
        return result
    }

    suspend fun transfer(
        items: List<ExplorerEntry>,
        destination: DocumentFile,
        move: Boolean,
    ) {
        require(!move || items.none { it.folder }) { "Para pastas, use Copiar" }
        val names = destination.listFiles().mapNotNull { it.name?.lowercase() }.toMutableSet()
        for (root in items) {
            val entries = walk(listOf(root))
            if (root.folder && root.uri.scheme == "file" && destination.uri.scheme == "file") {
                val source = File(requireNotNull(root.uri.path)).canonicalFile
                val target = File(requireNotNull(destination.uri.path)).canonicalFile
                require(target != source && !target.path.startsWith(source.path + "/")) { "Destino dentro da origem" }
            }
            require(entries.none { it.second.uri == destination.uri }) { "Destino dentro da origem" }
            val dirs = mutableMapOf<String, DocumentFile>()
            for ((path, source) in entries) {
                coroutineContext.ensureActive()
                val parent = if (source == root) destination else dirs.getValue(path.substringBeforeLast('/'))
                val name = if (source == root) availableName(source.name, names) else source.name
                val made = create(parent, name, source.folder, source.mime)
                if (source == root) names += name.lowercase()
                if (source.folder) {
                    dirs[path] = made
                    continue
                }
                check(made.uri != source.uri)
                val hash = MessageDigest.getInstance("SHA-256")
                try {
                    val count =
                        input(source.doc).use { stream ->
                            output(made).use { out ->
                                val buffer = ByteArray(65536)
                                var total = 0L
                                while (true) {
                                    coroutineContext.ensureActive()
                                    val n = stream.read(buffer)
                                    if (n < 0) break
                                    hash.update(buffer, 0, n)
                                    out.write(buffer, 0, n)
                                    total += n
                                }
                                total
                            }
                        }
                    check(source.size <= 0 || count == source.size) { "Tamanho da origem alterado" }
                    val expected = hash.digest().joinToString("") { "%02x".format(it) }
                    check(expected == digest(made)) { "A cópia não pôde ser verificada" }
                    if (move) check(digest(source.doc) == expected) { "Origem alterada durante a cópia" }
                } catch (e: Exception) {
                    made.delete()
                    throw e
                }
                if (move) {
                    coroutineContext.ensureActive()
                    check(source.doc.delete()) { "Cópia concluída. Não foi possível excluir a origem." }
                }
            }
        }
    }

    suspend fun zip(
        items: List<ExplorerEntry>,
        target: DocumentFile,
        name: String,
    ) {
        val snapshot = walk(items)
        val archive = create(target, name, false, "application/zip")
        try {
            ZipOutputStream(output(archive).buffered()).use { zip ->
                for ((path, node) in snapshot) {
                    coroutineContext.ensureActive()
                    require(ArchiveEntryPathPolicy.normalizeEntryName(path) == path)
                    zip.putNextEntry(ZipEntry(if (node.folder) "$path/" else path))
                    if (!node.folder) input(node.doc).use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        } catch (e: Exception) {
            archive.delete()
            throw e
        }
    }

    suspend fun decompress(
        item: ExplorerEntry,
        parent: DocumentFile,
        name: String,
    ) {
        val target = create(parent, name, false)
        try {
            input(item.doc).buffered().use { source ->
                val decoded = decodeStream(source, item.ext)
                decoded.use { stream ->
                    output(target).buffered().use { out ->
                        val buffer = ByteArray(65536)
                        var total = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = stream.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= 2L * 1024 * 1024 * 1024) { "Limite de 2 GiB excedido" }
                            out.write(buffer, 0, count)
                        }
                    }
                }
            }
        } catch (failure: Throwable) {
            runCatching { target.delete() }
            throw failure
        }
    }

    suspend fun unzip(
        item: ExplorerEntry,
        parent: DocumentFile,
        name: String,
    ) {
        val root = create(parent, name, true)
        val dirs = mutableMapOf("" to root)
        val budget = ArchiveExtractionBudget()
        try {
            val bytes = ByteArray(65536)
            var entries = 0

            suspend fun extract(
                stream: InputStream,
                path: String,
                size: Long,
                directory: Boolean,
            ) {
                budget.register(path, size)
                entries++
                var current = root
                var key = ""
                val parts = path.split('/')
                for (part in parts.dropLast(if (directory) 0 else 1)) {
                    key += "/$part"
                    current = dirs.getOrPut(key) { create(current, part, true) }
                }
                require(!directory || stream.read() == -1)
                if (!directory) {
                    val file = create(current, parts.last(), false)
                    output(file).use { out ->
                        var total = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = stream.read(bytes)
                            if (n < 0) break
                            total += n
                            budget.consume(path, total, size, n)
                            out.write(bytes, 0, n)
                        }
                        budget.finish(path, total, size)
                    }
                }
            }

            input(item.doc).buffered().use { source ->
                if (item.ext == "zip") {
                    ZipInputStream(source).use { zip ->
                        while (true) {
                            val e = zip.nextEntry ?: break
                            val path =
                                requireNotNull(
                                    ArchiveEntryPathPolicy.normalizeEntryName(e.name),
                                ) { "Caminho ZIP inválido" }
                            extract(zip, path, e.size, e.isDirectory)
                            zip.closeEntry()
                        }
                    }
                } else {
                    org.apache.commons.compress.archivers.tar
                        .TarArchiveInputStream(
                            decodeStream(source, item.ext),
                        ).use { tar ->
                            while (true) {
                                coroutineContext.ensureActive()
                                val e = tar.nextTarEntry ?: break
                                val path = tarPath(e) ?: continue
                                extract(tar, path, e.size, e.isDirectory)
                            }
                        }
                }
                check(entries > 0) { "Arquivo vazio ou inválido" }
            }
        } catch (e: Exception) {
            root.delete()
            throw e
        }
    }
}
