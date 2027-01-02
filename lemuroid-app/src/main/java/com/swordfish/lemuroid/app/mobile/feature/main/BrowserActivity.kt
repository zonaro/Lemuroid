package com.swordfish.lemuroid.app.mobile.feature.main

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.WallpaperManager
import android.app.role.RoleManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.swordfish.lemuroid.lib.library.LemuroidLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import javax.inject.Inject

/** Browser integration inspired by aanneion/feather_browser and zonaro/Mopivo.
 * The exported activity only accepts web URLs. No JS interface or local file access. */
class BrowserActivity : ImportActivity() {
    @Inject lateinit var library: LemuroidLibrary
    private val profiles by lazy { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }
    private val global by lazy { getSharedPreferences("web-profile", MODE_PRIVATE) }
    private val profile by lazy { if (profiles) global.getInt("active", 0) else 0 }
    private val prefs by lazy { getSharedPreferences(if (profile == 0) "web" else "web-$profile", MODE_PRIVATE) }
    private val jar get() =
        if (profiles) {
            WebViewCompat
                .getProfile(
                    current,
                ).cookieManager
        } else {
            CookieManager.getInstance()
        }
    private val imports by lazy { GameImports(this) }
    private val tabs = mutableListOf<WebView>()
    private lateinit var current: WebView
    private lateinit var frame: FrameLayout
    private lateinit var address: EditText
    private lateinit var progress: ProgressBar
    private lateinit var count: Button
    private var fullscreen: View? = null
    private var videoCallback: WebChromeClient.CustomViewCallback? = null
    private var upload: ValueCallback<Array<Uri>>? = null
    private val files =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
            upload?.onReceiveValue(it.takeIf { list -> list.isNotEmpty() }?.toTypedArray())
            upload = null
        }

    private fun urls(key: String): List<String> {
        val array = JSONArray(prefs.getString(key, "[]") ?: "[]")
        return List(array.length()) { array.getString(it) }
    }

    private fun rememberUrl(
        key: String,
        url: String?,
    ) {
        if (url == null || !web(url) || url.length > 4096) return
        prefs.edit().putString(key, JSONArray((listOf(url) + urls(key)).distinct().take(300)).toString()).apply()
    }

    private fun web(url: String) =
        runCatching {
            val parsed = URI(url)
            parsed.scheme?.lowercase() in listOf("https", "http") && parsed.host != null && parsed.userInfo == null
        }.getOrDefault(false)

    private fun navigate(
        input: String,
        view: WebView = current,
    ) {
        val s = input.trim()
        val url =
            when {
                web(s) -> s
                s.contains('.') && web("https://$s") -> "https://$s"
                else -> "https://www.google.com/search?q=" + Uri.encode(s)
            }
        view.loadUrl(if (url.startsWith("http:", true)) "https:" + url.drop(5) else url)
        view.requestFocus()
    }

    private fun incoming(intent: Intent) = intent.dataString?.takeIf { intent.action == Intent.ACTION_VIEW && web(it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ViewCompat.setOnApplyWindowInsetsListener(layout) { view, insets ->
            val padding = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(padding.left, padding.top, padding.right, padding.bottom)
            insets
        }
        val row = LinearLayout(this)

        fun button(
            label: String,
            action: () -> Unit,
        ): Button {
            val button =
                Button(this).apply {
                    text = label
                    minWidth = 0
                    minimumWidth = 0
                    setPadding(8, 0, 8, 0)
                    setOnClickListener { action() }
                }
            row.addView(button, (48 * resources.displayMetrics.density).toInt(), -2)
            return button
        }
        button("‹") { back() }.contentDescription = "Voltar"
        address =
            EditText(this).apply {
                setSingleLine()
                setSelectAllOnFocus(true)
                hint = "Pesquisar ou digitar endereço"
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
                imeOptions = EditorInfo.IME_ACTION_GO
                setOnEditorActionListener { _, _, _ ->
                    navigate(text.toString())
                    true
                }
            }
        row.addView(address, LinearLayout.LayoutParams(0, -2, 1f))
        count = button("1") { tabsMenu() }
        count.contentDescription = "Abas"
        button("⋮") { menu() }.contentDescription = "Menu"
        layout.addView(row)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        layout.addView(progress, -1, -2)
        frame = FrameLayout(this)
        layout.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(layout)
        lifecycleScope.launch(Dispatchers.IO) {
            val cutoff = System.currentTimeMillis() - 86400000L
            for (directory in listOf(cacheDir)) {
                directory
                    .listFiles()
                    ?.filter { f ->
                        f.isFile &&
                            f.lastModified() < cutoff &&
                            (
                                f.name.startsWith(
                                    "import-",
                                ) ||
                                    f.name.startsWith("web-image-") ||
                                    f.name.startsWith(".fetch-")
                            ) &&
                            (f.name.endsWith(".tmp") || f.name.endsWith(".part"))
                    }?.forEach { it.delete() }
            }
        }
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = back()
            },
        )
        val restored =
            savedInstanceState
                ?.takeIf {
                    it.getInt(
                        "profile",
                    ) == profile
                }?.getStringArrayList("tabs")
                .orEmpty()
        restored.filter(::web).take(10).forEach { newTab(it) }
        if (tabs.isEmpty()) {
            newTab(
                if (savedInstanceState ==
                    null
                ) {
                    incoming(intent) ?: "https://www.google.com/"
                } else {
                    "https://www.google.com/"
                },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        incoming(intent)?.let { newTab(it) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("profile", profile)
        outState.putStringArrayList("tabs", ArrayList((tabs - current + current).mapNotNull { it.url?.take(4096) }))
    }

    private fun back() {
        when {
            fullscreen != null -> hideVideo()
            current.canGoBack() -> current.goBack()
            tabs.size > 1 -> closeTab(current)
            else -> finish()
        }
    }

    private fun hideVideo() {
        fullscreen?.let { (it.parent as? ViewGroup)?.removeView(it) }
        fullscreen = null
        videoCallback?.onCustomViewHidden()
        videoCallback = null
    }

    private fun activate(view: WebView) {
        if (::current.isInitialized) current.onPause()
        frame.removeAllViews()
        current = view
        frame.addView(view, -1, -1)
        view.onResume()
        address.setText(view.url.orEmpty())
        count.text = tabs.size.toString()
        progress.visibility = View.INVISIBLE
    }

    private fun closeTab(view: WebView) {
        if (view !in tabs) return
        if (tabs.size <= 1) return finish()
        tabs.remove(view)
        if (view == current) activate(tabs.last())
        view.destroy()
        count.text = tabs.size.toString()
    }

    private fun tabsMenu() {
        choose("Abas", listOf("+ Nova aba", "Fechar aba atual") + tabs.map { it.title ?: it.url.orEmpty() }) { index ->
            when (index) {
                0 -> newTab("https://www.google.com/")
                1 -> closeTab(current)
                else -> activate(tabs[index - 2])
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun newTab(url: String?): WebView {
        val view = WebView(this)
        if (profile != 0) WebViewCompat.setProfile(view, "lemuroid-$profile")
        view.settings.apply {
            javaScriptEnabled = prefs.getBoolean("js", true)
            domStorageEnabled = true
            allowContentAccess = false
            allowFileAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportMultipleWindows(true)
        }
        val manager = if (profiles) WebViewCompat.getProfile(view).cookieManager else CookieManager.getInstance()
        manager.setAcceptThirdPartyCookies(view, prefs.getBoolean("cookies", false))
        view.webViewClient =
            object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    v: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                    val link = request.url.toString()
                    if (!web(link)) return true
                    if (request.isForMainFrame && request.url.scheme == "http") {
                        navigate(link, v)
                        return true
                    }
                    return false
                }

                override fun onPageStarted(
                    v: WebView,
                    link: String,
                    icon: android.graphics.Bitmap?,
                ) {
                    if (v == current) address.setText(link)
                }

                override fun onPageFinished(
                    v: WebView,
                    link: String,
                ) {
                    if (v == current && !address.hasFocus()) address.setText(link)
                    rememberUrl("history", link)
                }
            }
        view.webChromeClient =
            object : WebChromeClient() {
                override fun onProgressChanged(
                    v: WebView,
                    value: Int,
                ) {
                    if (v == current) {
                        progress.progress = value
                        progress.visibility = if (value == 100) View.INVISIBLE else View.VISIBLE
                    }
                }

                override fun onCreateWindow(
                    v: WebView,
                    dialog: Boolean,
                    gesture: Boolean,
                    result: Message,
                ): Boolean {
                    if (!gesture || tabs.size >= 10) return false
                    (result.obj as WebView.WebViewTransport).webView = newTab(null)
                    result.sendToTarget()
                    return true
                }

                override fun onCloseWindow(v: WebView) = closeTab(v)

                override fun onShowCustomView(
                    v: View,
                    callback: WebChromeClient.CustomViewCallback,
                ) {
                    fullscreen = v
                    videoCallback = callback
                    addContentView(v, ViewGroup.LayoutParams(-1, -1))
                }

                override fun onHideCustomView() = hideVideo()

                override fun onShowFileChooser(
                    v: WebView,
                    cb: ValueCallback<Array<Uri>>,
                    params: WebChromeClient.FileChooserParams,
                ): Boolean {
                    upload?.onReceiveValue(null)
                    upload = cb
                    files.launch(
                        params.acceptTypes
                            .filter { it.contains('/') }
                            .ifEmpty { listOf("*/*") }
                            .toTypedArray(),
                    )
                    return true
                }
            }
        view.setDownloadListener { link, _, disposition, mime, _ ->
            download(link, URLUtil.guessFileName(link, disposition, mime))
        }
        view.setOnLongClickListener {
            val hit = view.hitTestResult
            when (hit.type) {
                WebView.HitTestResult.IMAGE_TYPE -> hit.extra?.let { imageMenu(it) } != null
                WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                    view.requestFocusNodeHref(
                        android.os
                            .Handler(mainLooper) { msg ->
                                msg.data.getString("src")?.let { imageMenu(it) }
                                true
                            }.obtainMessage(),
                    )
                    true
                }
                WebView.HitTestResult.SRC_ANCHOR_TYPE ->
                    hit.extra?.takeIf(::web)?.let { link ->
                        choose(link, listOf("Abrir em nova aba", "Baixar arquivo", "Compartilhar")) {
                            when (it) {
                                0 -> newTab(link)
                                1 -> download(link, URLUtil.guessFileName(link, null, null))
                                else -> share(link)
                            }
                        }
                        true
                    } ?: false
                else -> false
            }
        }
        if (tabs.size >= 10) closeTab(tabs.first { it != current })
        tabs += view
        activate(view)
        if (url != null) navigate(url)
        return view
    }

    private fun share(url: String) {
        startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url),
                "Compartilhar",
            ),
        )
    }

    private fun menu() {
        val js = current.settings.javaScriptEnabled
        val cookies = jar.acceptThirdPartyCookies(current)
        val desktop = current.settings.userAgentString.contains("X11; Linux x86_64")
        val links =
            listOf(
                "Avançar",
                "Atualizar",
                "Adicionar aos favoritos",
                "Favoritos",
                "Histórico",
                "Localizar na página",
                "Compartilhar",
                "Definir como navegador padrão",
                "Importar arquivo local",
                "Downloads",
                if (desktop) "Versão móvel" else "Versão para computador",
                if (js) "Desativar JavaScript" else "Ativar JavaScript",
                if (cookies) "Bloquear cookies de terceiros" else "Permitir cookies de terceiros",
                "Limpar dados de navegação",
                "Fechar navegador",
                "Perfis de navegação",
                "Manual do Jolven",
            )
        choose("Navegador", links) { index ->
            when (index) {
                0 -> if (current.canGoForward()) current.goForward()
                1 -> current.reload()
                2 -> {
                    rememberUrl("bookmarks", current.url)
                    toast("Adicionado aos favoritos")
                }
                3, 4 -> {
                    val key = if (index == 3) "bookmarks" else "history"
                    val list = urls(key)
                    choose(links[index], list) { i ->
                        choose(list[i], listOf("Abrir", "Remover")) {
                            if (it == 0) {
                                navigate(list[i])
                            } else {
                                prefs.edit().putString(key, JSONArray(list - list[i]).toString()).apply()
                            }
                        }
                    }
                }
                5 -> {
                    val input = EditText(this)
                    AlertDialog
                        .Builder(this)
                        .setTitle("Localizar")
                        .setView(input)
                        .setPositiveButton("Buscar") { _, _ ->
                            current.findAllAsync(input.text.toString())
                            val bar = LinearLayout(this)
                            val popup = PopupWindow(bar, -2, -2, false)
                            listOf("Anterior", "Próximo", "Fechar").forEachIndexed { i, label ->
                                bar.addView(
                                    Button(this).apply {
                                        text = label
                                        setOnClickListener {
                                            if (i ==
                                                2
                                            ) {
                                                current.clearMatches()
                                                popup.dismiss()
                                            } else {
                                                current.findNext(i == 1)
                                            }
                                        }
                                    },
                                )
                            }
                            popup.showAsDropDown(address)
                        }.show()
                }
                6 -> current.url?.let(::share)
                7 -> {
                    val settings = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
                    val role =
                        if (android.os.Build.VERSION.SDK_INT >=
                            29
                        ) {
                            getSystemService(RoleManager::class.java)
                        } else {
                            null
                        }
                    if (android.os.Build.VERSION.SDK_INT >= 29 &&
                        role != null &&
                        role.isRoleAvailable(RoleManager.ROLE_BROWSER) &&
                        !role.isRoleHeld(RoleManager.ROLE_BROWSER)
                    ) {
                        startActivity(role.createRequestRoleIntent(RoleManager.ROLE_BROWSER))
                    } else {
                        runCatching {
                            startActivity(
                                settings,
                            )
                        }.onFailure { toast("Abra os apps padrão nas configurações do Android") }
                    }
                }
                8 ->
                    pickRom { uri, name ->
                        work {
                            val file =
                                withContext(Dispatchers.IO) {
                                    File.createTempFile("import-", ".part", cacheDir).also { f ->
                                        requireNotNull(contentResolver.openInputStream(uri)).use { input ->
                                            f.outputStream().use { input.copyLimited(it, 512L * 1024 * 1024) }
                                        }
                                    }
                                }
                            imports.offer(file, safeName(name))
                        }
                    }
                9 -> downloads()
                10 -> {
                    current.settings.userAgentString =
                        if (desktop) {
                            WebSettings.getDefaultUserAgent(this)
                        } else {
                            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
                        }
                    current.reload()
                }
                11 -> {
                    prefs.edit().putBoolean("js", !js).apply()
                    tabs.forEach { it.settings.javaScriptEnabled = !js }
                    current.reload()
                }
                12 -> {
                    prefs.edit().putBoolean("cookies", !cookies).apply()
                    tabs.forEach { jar.setAcceptThirdPartyCookies(it, !cookies) }
                    current.reload()
                }
                13 ->
                    AlertDialog
                        .Builder(this)
                        .setTitle("Apagar histórico, cookies, cache e dados de sites?")
                        .setMessage("As abas serão fechadas e as sessões dos sites serão encerradas.")
                        .setPositiveButton("Apagar") { _, _ ->
                            prefs.edit().remove("history").apply()
                            jar.removeAllCookies(null)
                            if (profiles) {
                                WebViewCompat
                                    .getProfile(
                                        current,
                                    ).webStorage
                                    .deleteAllData()
                            } else {
                                WebStorage.getInstance().deleteAllData()
                            }
                            current.clearCache(true)
                            finish()
                        }.setNegativeButton("Cancelar", null)
                        .show()
                14 -> finish()
                16 -> this@BrowserActivity.showManual("navegador")
                15 -> {
                    if (!profiles) {
                        toast("Atualize o Android System WebView para usar perfis")
                    } else {
                        choose("Perfil • trocar fecha as abas", listOf("Pessoal", "Jogos", "Trabalho")) { target ->
                            if (target != profile) {
                                global.edit().putInt("active", target).apply()
                                setIntent(Intent(this, BrowserActivity::class.java))
                                recreate()
                            }
                        }
                    }
                }
            }
        }
    }

    private val downloadDir get() =
        File(
            noBackupFilesDir,
            if (profile ==
                0
            ) {
                "downloads"
            } else {
                "downloads-$profile"
            },
        ).apply { mkdirs() }

    private fun downloads() {
        val list =
            downloadDir
                .listFiles()
                .orEmpty()
                .filter {
                    it.isFile && !it.name.startsWith(".")
                }.sortedByDescending { it.lastModified() }
        choose("Downloads", list.map { it.name }) { i ->
            val file = list[i]
            choose(file.name, listOf("Analisar e importar", "Salvar como…", "Excluir do navegador", "Ver SHA-256")) {
                when (it) {
                    0 -> imports.offer(file, file.name)
                    1 -> export(file, file.name)
                    3 ->
                        work {
                            val hash =
                                withContext(Dispatchers.IO) {
                                    val digest = java.security.MessageDigest.getInstance("SHA-256")
                                    file.inputStream().use { stream ->
                                        val buffer = ByteArray(65536)
                                        while (true) {
                                            currentCoroutineContext().ensureActive()
                                            val n = stream.read(buffer)
                                            if (n < 0) break
                                            digest.update(buffer, 0, n)
                                        }
                                    }
                                    digest.digest().joinToString("") { byte -> "%02x".format(byte) }
                                }
                            val value =
                                TextView(this@BrowserActivity).apply {
                                    text = hash
                                    setTextIsSelectable(true)
                                    setPadding(40, 32, 40, 32)
                                }
                            AlertDialog
                                .Builder(this@BrowserActivity)
                                .setTitle("SHA-256")
                                .setView(value)
                                .setPositiveButton("Fechar", null)
                                .show()
                        }
                    2 ->
                        AlertDialog
                            .Builder(this)
                            .setTitle("Excluir ${file.name}?")
                            .setNegativeButton("Cancelar", null)
                            .setPositiveButton("Excluir") { _, _ -> file.delete() }
                            .show()
                }
            }
        }
    }

    private suspend fun fetch(
        link: String,
        file: File,
        max: Long,
        progress: ((Long, Long) -> Unit)? = null,
    ) {
        val ua = current.settings.userAgentString
        val cookieJar = jar
        withContext(Dispatchers.IO) {
            var url = link
            repeat(6) {
                require(web(url) && url.startsWith("https://", true)) { "O download exige HTTPS" }
                val connection = URI(url).toURL().openConnection() as HttpURLConnection
                try {
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = 15000
                    connection.readTimeout = 45000
                    connection.setRequestProperty("User-Agent", ua)
                    cookieJar.getCookie(url)?.let { connection.setRequestProperty("Cookie", it) }
                    val code = connection.responseCode
                    if (code in listOf(301, 302, 303, 307, 308)) {
                        url = URI(url).resolve(requireNotNull(connection.getHeaderField("Location"))).toString()
                    } else {
                        require(code == 200) { "Falha HTTP $code" }
                        require(connection.contentLengthLong <= max) { "Download grande demais" }
                        connection.inputStream.use { input ->
                            file.outputStream().use { output ->
                                val total = connection.contentLengthLong
                                val buffer = ByteArray(65536)
                                var count = 0L
                                var nextUpdate = 0L
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    count += read
                                    require(count <= max) { "Download grande demais" }
                                    output.write(buffer, 0, read)
                                    val now = android.os.SystemClock.elapsedRealtime()
                                    if (progress != null && now >= nextUpdate) {
                                        withContext(Dispatchers.Main) { progress(count, total) }
                                        nextUpdate = now + 150
                                    }
                                }
                                require(total < 0 || total == count) { "Download incompleto. Tente novamente." }
                            }
                        }
                        return@withContext
                    }
                } finally {
                    connection.disconnect()
                }
            }
            error("Muitos redirecionamentos")
        }
    }

    private fun download(
        url: String,
        suggested: String,
    ) {
        if (!web(url)) return toast("É necessário um link de download HTTPS direto")
        val original = Uri.parse(url).lastPathSegment.orEmpty()
        val name = safeName(if (suggested == "$original.bin" && original.contains('.')) original else suggested)
        AlertDialog
            .Builder(this)
            .setTitle("Baixar $name?")
            .setMessage(Uri.parse(url).host)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Baixar") { _, _ ->
                work {
                    val tmp = File.createTempFile(".fetch-", ".part", downloadDir)
                    try {
                        val transfer = currentCoroutineContext()[Job]
                        val status =
                            AlertDialog
                                .Builder(this@BrowserActivity)
                                .setTitle(name)
                                .setMessage("Conectando…")
                                .setNegativeButton("Cancelar") { _, _ -> transfer?.cancel() }
                                .setOnCancelListener { transfer?.cancel() }
                                .show()
                        try {
                            fetch(url, tmp, 512L * 1024 * 1024) { count, total ->
                                val size =
                                    android.text.format.Formatter.formatShortFileSize(
                                        this@BrowserActivity,
                                        count,
                                    )
                                status.setMessage(if (total > 0) "$size · ${100 * count / total}%" else size)
                            }
                            currentCoroutineContext().ensureActive()
                        } finally {
                            status.dismiss()
                        }
                        val file =
                            File(downloadDir, name).let {
                                if (it.exists()) File(downloadDir, "${System.currentTimeMillis()}-$name") else it
                            }
                        check(tmp.renameTo(file))
                        imports.offer(file, file.name)
                    } finally {
                        tmp.delete()
                    }
                }
            }.show()
    }

    private fun imageMenu(link: String) {
        val options =
            listOf(
                "Definir como papel de parede",
                "Aplicar como capa de jogo",
                "Aplicar como plano de fundo de jogo",
                "Salvar imagem…",
            )
        choose("Imagem", options) { index ->
            fun applyImage(game: com.swordfish.lemuroid.lib.library.db.entity.Game?) {
                work {
                    val image =
                        if (link.startsWith("data:image/")) {
                            withContext(Dispatchers.IO) { fetchCover(this@BrowserActivity, link) }
                        } else {
                            val raw = File.createTempFile("web-image-", ".tmp", cacheDir)
                            try {
                                fetch(link, raw, 12L * 1024 * 1024)
                                withContext(Dispatchers.IO) { normalizeImage(this@BrowserActivity, raw.readBytes()) }
                            } finally {
                                raw.delete()
                            }
                        }
                    val preview =
                        ImageView(this@BrowserActivity).apply {
                            adjustViewBounds = true
                            maxHeight = resources.displayMetrics.heightPixels / 2
                            setImageURI(Uri.fromFile(image))
                        }
                    AlertDialog
                        .Builder(this@BrowserActivity)
                        .setTitle(game?.title ?: options[index])
                        .setView(preview)
                        .setOnCancelListener { image.delete() }
                        .setNegativeButton("Cancelar") { _, _ -> image.delete() }
                        .setPositiveButton("Confirmar") { _, _ ->
                            if (index == 3) {
                                export(image, "imagem.png")
                            } else {
                                work {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            when (index) {
                                                0 ->
                                                    image.inputStream().use {
                                                        WallpaperManager
                                                            .getInstance(
                                                                this@BrowserActivity,
                                                            ).setStream(it)
                                                    }
                                                1 -> {
                                                    val selected =
                                                        requireNotNull(db.gameDao().selectById(requireNotNull(game).id))
                                                    library.updateGamePresentation(
                                                        selected,
                                                        selected,
                                                        Uri.fromFile(image),
                                                    )
                                                }
                                                2 -> {
                                                    val selected = requireNotNull(game)
                                                    val dir = File(filesDir, "game-backgrounds").apply { mkdirs() }
                                                    val target = File.createTempFile("bg-", ".png", dir)
                                                    image.copyTo(target, overwrite = true)
                                                    val key = selected.systemId + "|" + selected.fileUri
                                                    val store = getSharedPreferences("game-backgrounds", MODE_PRIVATE)
                                                    val previous = store.getString(key, null)
                                                    check(store.edit().putString(key, target.name).commit())
                                                    if (previous != null) File(dir, previous).delete()
                                                }
                                            }
                                        }
                                        toast("Imagem aplicada")
                                    } finally {
                                        image.delete()
                                    }
                                }
                            }
                        }.show()
                }
            }
            if (index == 0 || index == 3) {
                applyImage(null)
            } else {
                work {
                    val games =
                        db
                            .gameDao()
                            .observeCarousel()
                            .first()
                            .sortedBy { it.title.lowercase() }
                    choose(
                        "Escolha o jogo",
                        games.map { it.title + " · " + it.systemId + " · " + it.fileName },
                    ) { applyImage(games[it]) }
                }
            }
        }
    }

    override fun onPause() {
        if (::current.isInitialized) current.onPause()
        if (::current.isInitialized) jar.flush()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (::current.isInitialized) current.onResume()
    }

    override fun onDestroy() {
        upload?.onReceiveValue(null)
        if (::frame.isInitialized) frame.removeAllViews()
        tabs.forEach { it.destroy() }
        super.onDestroy()
    }
}
