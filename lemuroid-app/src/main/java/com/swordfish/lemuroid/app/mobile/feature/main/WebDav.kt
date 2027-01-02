package com.swordfish.lemuroid.app.mobile.feature.main

import android.app.AlertDialog
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.util.concurrent.TimeUnit

internal fun davChild(
    parent: HttpUrl,
    href: String,
): HttpUrl? {
    val child = parent.resolve(href) ?: return null
    if (child.scheme != "https" ||
        child.host != parent.host ||
        child.port != parent.port ||
        child.username.isNotEmpty() ||
        child.password.isNotEmpty() ||
        child.query != null ||
        child.fragment != null
    ) {
        return null
    }
    val prefix = parent.pathSegments.dropLastWhile { it.isEmpty() }
    val parts = child.pathSegments.dropLastWhile { it.isEmpty() }
    if (parts.size != prefix.size + 1 || parts.dropLast(1) != prefix || !validLeaf(parts.last())) return null
    return child
}

private data class DavItem(
    val url: HttpUrl,
    val name: String,
    val folder: Boolean,
)

private class Dav(
    private val auth: String?,
) {
    private val client =
        OkHttpClient
            .Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(5, TimeUnit.MINUTES)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

    private fun execute(request: Request.Builder): okhttp3.Response {
        if (auth != null) request.header("Authorization", auth)
        val response = client.newCall(request.build()).execute()
        if (!response.isSuccessful) {
            response.close()
            error(if (response.code == 412) "Nome em uso" else "WebDAV HTTP ${response.code}")
        }
        return response
    }

    suspend fun list(url: HttpUrl): List<DavItem> {
        val body = """<propfind xmlns="DAV:"><prop><resourcetype/></prop></propfind>"""
        val request =
            Request
                .Builder()
                .url(url)
                .header("Depth", "1")
                .method("PROPFIND", body.toRequestBody("application/xml".toMediaType()))
        return execute(request).use { response ->
            val buffer = java.io.ByteArrayOutputStream()
            requireNotNull(response.body).byteStream().copyLimited(buffer, 4L * 1024 * 1024)
            val xml = buffer.toString("UTF-8")
            require(!xml.contains("<!DOCTYPE", ignoreCase = true))
            val parser = android.util.Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            parser.setInput(xml.reader())
            val result = mutableListOf<DavItem>()
            var child: HttpUrl? = null
            var folder = false
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.namespace != "DAV:") continue
                if (parser.eventType == XmlPullParser.START_TAG) {
                    when (parser.name) {
                        "response" -> {
                            child = null
                            folder = false
                        }
                        "href" -> if (parser.depth == 3) child = davChild(url, parser.nextText())
                        "collection" -> folder = true
                    }
                } else if (parser.eventType == XmlPullParser.END_TAG && parser.name == "response") {
                    child?.let { path ->
                        val name = path.pathSegments.last { it.isNotEmpty() }
                        val target =
                            if (folder) {
                                path
                                    .newBuilder()
                                    .encodedPath(
                                        path.encodedPath.trimEnd('/') + "/",
                                    ).build()
                            } else {
                                path
                            }
                        result.add(DavItem(target, name, folder))
                    }
                }
            }
            result.distinctBy { it.url }.sortedWith(
                compareByDescending<DavItem> { it.folder }.thenBy { it.name.lowercase() },
            )
        }
    }

    suspend fun download(
        url: HttpUrl,
        file: File,
    ) {
        execute(Request.Builder().url(url)).use { response ->
            val body = requireNotNull(response.body)
            val count = file.outputStream().use { body.byteStream().copyLimited(it, 512L * 1024 * 1024) }
            check(body.contentLength() < 0 || count == body.contentLength())
        }
    }

    fun upload(
        parent: HttpUrl,
        name: String,
        file: File,
    ) {
        require(validLeaf(name))
        val url = parent.newBuilder().addPathSegment(name).build()
        execute(
            Request
                .Builder()
                .url(url)
                .header("If-None-Match", "*")
                .put(file.asRequestBody("application/octet-stream".toMediaType())),
        ).close()
    }
}

internal fun ExplorerActivity.openDav(local: DocumentFile?) {
    val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    fun field(label: String) =
        EditText(this).apply {
            hint = label
            setSingleLine()
            isSaveEnabled = false
            form.addView(this)
        }
    val address = field("https://servidor/pasta/")
    val login = field("Usuário (opcional)")
    val password = field("Senha de aplicativo · só nesta sessão")
    password.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    AlertDialog
        .Builder(this)
        .setTitle("WebDAV")
        .setView(form)
        .setNegativeButton("Cancelar", null)
        .setPositiveButton("Conectar") { _, _ ->
            work {
                val root =
                    (
                        address.text
                            .toString()
                            .trim()
                            .trimEnd('/') + "/"
                    ).toHttpUrl()
                require(
                    root.isHttps &&
                        root.username.isEmpty() &&
                        root.password.isEmpty() &&
                        root.query == null &&
                        root.fragment == null,
                ) {
                    "Use uma URL HTTPS sem credenciais, parâmetros ou fragmentos."
                }
                val auth =
                    if (login.text.isEmpty()) {
                        null
                    } else {
                        Credentials.basic(
                            login.text.toString(),
                            password.text.toString(),
                            Charsets.UTF_8,
                        )
                    }
                password.text.clear()
                browseDav(Dav(auth), listOf(root), local)
            }
        }.show()
}

private fun ExplorerActivity.browseDav(
    dav: Dav,
    stack: List<HttpUrl>,
    local: DocumentFile?,
) {
    work {
        val url = stack.last()
        val entries = withContext(Dispatchers.IO) { dav.list(url) }
        val labels =
            listOf(if (stack.size > 1) "↑ Voltar" else "Desconectar", "Enviar da pasta local…") +
                entries.map { (if (it.folder) "📁 " else "") + it.name }
        choose(url.host + url.encodedPath, labels) { index ->
            when (index) {
                0 -> if (stack.size > 1) browseDav(dav, stack.dropLast(1), local)
                1 ->
                    work {
                        val files =
                            withContext(Dispatchers.IO) {
                                requireNotNull(local) { "Abra uma pasta local primeiro" }
                                    .listFiles()
                                    .filter { it.isFile && validLeaf(it.name.orEmpty()) }
                                    .sortedBy { it.name }
                            }
                        check(files.isNotEmpty()) { "Pasta sem arquivos" }
                        choose("Enviar sem substituir", files.map { it.name.orEmpty() }) { i ->
                            work {
                                withContext(Dispatchers.IO) {
                                    val tmp = File.createTempFile("upload-", ".part", cacheDir)
                                    try {
                                        val source = files[i]
                                        requireNotNull(contentResolver.openInputStream(source.uri)).use { input ->
                                            tmp.outputStream().use { input.copyLimited(it, 512L * 1024 * 1024) }
                                        }
                                        dav.upload(url, requireNotNull(source.name), tmp)
                                    } finally {
                                        tmp.delete()
                                    }
                                }
                                browseDav(dav, stack, local)
                            }
                        }
                    }
                else -> {
                    val entry = entries[index - 2]
                    if (entry.folder) {
                        browseDav(dav, stack + entry.url, local)
                    } else {
                        choose(entry.name, listOf("Salvar cópia…", "Analisar ROM ou patch")) { action ->
                            work {
                                val tmp =
                                    withContext(Dispatchers.IO) {
                                        val file = File.createTempFile("import-", ".part", cacheDir)
                                        try {
                                            dav.download(entry.url, file)
                                            file
                                        } catch (
                                            e: Exception,
                                        ) {
                                            file.delete()
                                            throw e
                                        }
                                    }
                                if (action == 0) export(tmp, entry.name) else GameImports(this).offer(tmp, entry.name)
                            }
                        }
                    }
                }
            }
        }
    }
}
