package com.swordfish.lemuroid.app.mobile.feature.main

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.swordfish.lemuroid.app.shared.game.BaseGameActivity
import com.swordfish.lemuroid.app.shared.game.GameLauncher
import com.swordfish.lemuroid.app.shared.main.GameLaunchTaskHandler
import com.swordfish.lemuroid.lib.android.RetrogradeComponentActivity
import com.swordfish.lemuroid.lib.game.PatchSession
import com.swordfish.lemuroid.lib.library.db.RetrogradeDatabase
import com.swordfish.lemuroid.lib.library.db.entity.Game
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

abstract class ImportActivity : RetrogradeComponentActivity() {
    @Inject lateinit var patchLauncher: GameLauncher

    @Inject lateinit var patchTasks: GameLaunchTaskHandler

    internal fun launchPatch(game: Game) {
        val pending = getSharedPreferences("patch-running", MODE_PRIVATE)
        if (patchLauncher.launchGameAsync(this, game, true, false)) {
            pending
                .edit()
                .putString("uri", game.fileUri)
                .putString("name", game.fileName)
                .apply()
        } else {
            PatchSession.remove(cacheDir, game.fileUri, game.fileName)
        }
    }

    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?,
    ) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == BaseGameActivity.REQUEST_PLAY_GAME) {
            val pending = getSharedPreferences("patch-running", MODE_PRIVATE)
            PatchSession.remove(
                cacheDir,
                pending.getString("uri", "").orEmpty(),
                pending.getString("name", "").orEmpty(),
            )
            pending.edit().clear().apply()
            work { patchTasks.handleGameFinish(false, this@ImportActivity, resultCode, data) }
        }
    }

    @Inject lateinit var db: RetrogradeDatabase
    private var pendingExport: File? = null
    private var romCallback: ((Uri, String) -> Unit)? = null
    private var rootCallback: ((Uri) -> Unit)? = null
    private val rootPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            val callback = rootCallback
            rootCallback = null
            if (uri != null) {
                runCatching {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                }
                callback?.invoke(uri)
            }
        }
    private val picker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val callback = romCallback
            romCallback = null
            if (uri != null) {
                work {
                    val name =
                        withContext(Dispatchers.IO) {
                            androidx.documentfile.provider.DocumentFile
                                .fromSingleUri(this@ImportActivity, uri)
                                ?.name
                        }
                    callback?.invoke(uri, name ?: "rom.bin")
                }
            }
        }
    private val save =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            val file = pendingExport
            pendingExport = null
            if (uri != null && file != null) {
                work {
                    withContext(Dispatchers.IO) {
                        requireNotNull(contentResolver.openOutputStream(uri)).use { out ->
                            file.inputStream().use { it.copyTo(out) }
                        }
                    }
                    toast("Arquivo salvo")
                }
            }
        }

    internal fun export(
        file: File,
        name: String,
    ) {
        pendingExport = file
        save.launch(safeName(name))
    }

    internal fun pickRoot(action: (Uri) -> Unit) {
        rootCallback = action
        AlertDialog
            .Builder(this)
            .setTitle("Selecione a raiz da biblioteca de jogos")
            .setMessage("O aplicativo criará uma subpasta para a plataforma.")
            .setPositiveButton("Escolher") { _, _ -> rootPicker.launch(null) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    internal fun pickRom(action: (Uri, String) -> Unit) {
        romCallback = action
        picker.launch(arrayOf("*/*"))
    }

    internal fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    internal fun work(action: suspend () -> Unit) {
        lifecycleScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(e.message?.take(160) ?: "Não foi possível concluir a operação")
            }
        }
    }

    internal fun choose(
        title: String,
        options: List<String>,
        select: (Int) -> Unit,
    ) {
        if (options.isEmpty()) return toast("Nenhum item disponível")
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val list = ListView(this)
        val indices = options.indices.toMutableList()
        val dialog =
            AlertDialog
                .Builder(this)
                .setTitle(title.take(120))
                .setView(column)
                .setNegativeButton("Cancelar", null)
                .create()

        fun filter(s: String) {
            indices.clear()
            indices.addAll(options.indices.filter { options[it].contains(s, ignoreCase = true) })
            list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, indices.map { options[it] })
        }
        if (options.size > 10) {
            val search =
                EditText(this).apply {
                    hint = "Filtrar"
                    setSingleLine()
                }
            column.addView(search)
            search.addTextChangedListener(
                object : android.text.TextWatcher {
                    override fun beforeTextChanged(
                        s: CharSequence?,
                        start: Int,
                        count: Int,
                        after: Int,
                    ) = Unit

                    override fun afterTextChanged(s: android.text.Editable?) = Unit

                    override fun onTextChanged(
                        s: CharSequence?,
                        start: Int,
                        before: Int,
                        count: Int,
                    ) = filter(s.toString())
                },
            )
        }
        column.addView(list)
        filter("")
        list.setOnItemClickListener { _, _, pos, _ ->
            dialog.dismiss()
            select(indices[pos])
        }
        dialog.show()
    }
}

@SuppressLint("SetJavaScriptEnabled")
internal fun android.content.Context.showManual(topic: String = "") {
    val page = WebView(this)
    // Only the bundled HTML runs here. External links leave this WebView.
    page.settings.apply {
        allowFileAccess = false
        allowContentAccess = false
        blockNetworkLoads = true
        javaScriptEnabled = true
        setSupportZoom(true)
        builtInZoomControls = true
        displayZoomControls = false
    }
    val origin = "https://appassets.androidplatform.net/guia/"
    page.webViewClient =
        object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean {
                val uri = request.url
                if (uri.toString().substringBefore('#') == origin) return false
                if (request.isForMainFrame && request.hasGesture() && uri.scheme == "https") {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                        .onFailure {
                            Toast
                                .makeText(
                                    this@showManual,
                                    "Abra o link pelo site do Jolven",
                                    Toast.LENGTH_LONG,
                                ).show()
                        }
                }
                return true
            }
        }
    val html = assets.open("index.html").bufferedReader().use { it.readText() }
    val content =
        if (topic in
            setOf("arquivos", "navegador")
        ) {
            html.replace("<body ", "<body data-topic=\"$topic\" ")
        } else {
            html
        }
    page.loadDataWithBaseURL(origin, content, "text/html", "UTF-8", null)
    val dialog =
        AlertDialog
            .Builder(this)
            .setView(page)
            .setPositiveButton("Fechar", null)
            .create()
    dialog.setOnDismissListener {
        (page.parent as? ViewGroup)?.removeView(page)
        page.destroy()
    }
    dialog.show()
    dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
}
