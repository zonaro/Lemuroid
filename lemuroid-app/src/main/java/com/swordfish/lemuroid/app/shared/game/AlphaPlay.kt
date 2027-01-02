package com.swordfish.lemuroid.app.shared.game

import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.swordfish.lemuroid.app.mobile.feature.main.CatalogKeys
import com.swordfish.lemuroid.app.mobile.feature.main.achievementSystems
import com.swordfish.lemuroid.app.shared.input.InputKey
import com.swordfish.lemuroid.app.shared.input.RetroKey
import com.swordfish.lemuroid.app.shared.input.TriggerState
import com.swordfish.lemuroid.lib.game.GameLoader
import com.swordfish.lemuroid.lib.library.SystemCoreConfig
import com.swordfish.lemuroid.lib.library.db.entity.Game
import com.swordfish.lemuroid.lib.storage.RomFiles
import com.swordfish.touchinput.radial.layouts.shared.ComposeTouchLayouts
import com.zonaro.alphaengine.GLRetroView
import com.zonaro.alphaengine.GLRetroViewData
import com.zonaro.alphaengine.LibretroDroid
import com.zonaro.alphaengine.RetroAchievementsListener
import com.zonaro.alphaengine.RetroView
import com.zonaro.alphaengine.Variable
import com.zonaro.alphaengine.VulkanRetroView
import gg.padkit.inputevents.InputEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal class AlphaPlay(
    private val host: BaseGameActivity,
    private val game: Game,
    private val core: SystemCoreConfig,
    private val vulkan: Boolean,
    private val achievements: Boolean,
    private val finish: () -> Unit,
    private val fail: (String) -> Unit,
) : RetroAchievementsListener {
    private val scope = host.lifecycleScope
    private val http =
        OkHttpClient
            .Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    private var view: RetroView? = null
    private var ready = false
    private var exiting = false
    private val lock = Mutex()
    private val triggers = TriggerState()
    private var bindings: (android.view.InputDevice?) -> Map<InputKey, RetroKey> = { emptyMap() }
    private var ports: (android.view.InputDevice?) -> Int? = { 0 }

    private fun notice(message: String) {
        host.runOnUiThread { if (!host.isFinishing) Toast.makeText(host, message, Toast.LENGTH_LONG).show() }
    }

    private fun error(message: String) {
        if (exiting) return
        exiting = true
        fail(message)
    }

    fun start() {
        host.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        host.setContentView(android.widget.ProgressBar(host))
        scope.launch { host.inputDeviceManager.getInputBindingsObservable().collect { bindings = it } }
        scope.launch { host.inputDeviceManager.getGamePadsPortMapperObservable().collect { ports = it } }
        scope.launch {
            try {
                val data =
                    host.gameLoader
                        .load(host.applicationContext, game, false, core.copy(supportsLibretroVFS = false))
                        .filterIsInstance<GameLoader.LoadingState.Ready>()
                        .first()
                        .gameData
                val path = (data.gameFiles as RomFiles.Standard).files.first().absolutePath
                val options = data.coreVariables.associate { it.key to it.value }.toMutableMap()
                if (vulkan) {
                    when (core.coreID.coreName) {
                        "ppsspp" -> options["ppsspp_backend"] = "vulkan"
                        "mupen64plus_next_gles3" -> options["mupen64plus-rdp-plugin"] = "parallel"
                        "flycast", "dolphin" -> Unit
                        else -> return@launch error("Este núcleo não oferece Vulkan. Desative Vulkan nos detalhes.")
                    }
                }
                val config =
                    GLRetroViewData(host).apply {
                        coreFilePath = data.coreLibrary
                        gameFilePath = path
                        saveRAMState = data.saveRAMData
                        savesDirectory = data.savesDirectory.absolutePath
                        systemDirectory = data.systemDirectory.absolutePath
                        variables = options.map { Variable(it.key, it.value) }.toTypedArray()
                    }
                val player: RetroView = if (vulkan) VulkanRetroView(host, config) else GLRetroView(host, config)
                view = player
                scope.launch {
                    player.getGLRetroErrors().collect {
                        error(
                            "Falha no motor Alpha ($it). Volte ao motor padrão nos detalhes do jogo.",
                        )
                    }
                }
                scope.launch {
                    player.getGLRetroEvents().first { it == GLRetroView.GLRetroEvents.FrameRendered }
                    ready = true
                    if (achievements) connect(path)
                }
                val controls = core.controllerConfigs[0]?.firstOrNull()
                if (controls != null && host.packageManager.hasSystemFeature("android.hardware.touchscreen")) {
                    host.setContent {
                        com.swordfish.lemuroid.app.mobile.feature.game.AlphaControls(
                            controls,
                            player,
                            ::touch,
                        )
                    }
                } else {
                    host.setContentView(player.surfaceView)
                }
                host.lifecycle.addObserver(player)
                host.lifecycle.addObserver(
                    object : DefaultLifecycleObserver {
                        override fun onPause(owner: LifecycleOwner) {
                            if (!exiting && ready) save(false)
                        }

                        override fun onDestroy(owner: LifecycleOwner) {
                            http.dispatcher.cancelAll()
                            view = null
                        }
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error("Não foi possível abrir o jogo no motor Alpha.")
            } catch (_: LinkageError) {
                error("Motor Alpha indisponível para esta arquitetura.")
            }
        }
    }

    private fun save(close: Boolean) {
        val bytes = if (ready) runCatching { view?.serializeSRAM() }.getOrNull() else null
        scope.launch {
            lock.withLock {
                if (bytes != null && bytes.isNotEmpty()) {
                    try {
                        host.savesManager.setSaveRAM(game, requireNotNull(bytes))
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        notice(host.getString(com.swordfish.lemuroid.R.string.jolven_save_failed))
                    }
                }
            }
            if (close) finish()
        }
    }

    fun exit() {
        if (exiting) return
        exiting = true
        save(true)
    }

    private fun send(
        device: android.view.InputDevice?,
        action: Int,
        code: Int,
    ) {
        val mapped = bindings(device)
        val target = mapped[InputKey(code)]?.keyCode ?: if (RetroKey(code) in mapped.values) return else code
        view?.sendKeyEvent(action, target, ports(device) ?: 0)
    }

    private fun touch(events: List<InputEvent>) {
        fun direction(
            id: Int,
            x: Float,
            y: Float,
        ) {
            when (id) {
                ComposeTouchLayouts.MOTION_SOURCE_DPAD -> view?.sendMotionEvent(0, x, y)
                ComposeTouchLayouts.MOTION_SOURCE_LEFT_STICK -> view?.sendMotionEvent(1, x, y)
                ComposeTouchLayouts.MOTION_SOURCE_RIGHT_STICK -> view?.sendMotionEvent(2, x, y)
                ComposeTouchLayouts.MOTION_SOURCE_DPAD_AND_LEFT_STICK -> {
                    view?.sendMotionEvent(0, x, y)
                    view?.sendMotionEvent(1, x, y)
                }
            }
        }
        events.forEach { event ->
            when (event) {
                is InputEvent.Button ->
                    view?.sendKeyEvent(
                        if (event.pressed) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,
                        event.id,
                    )
                is InputEvent.DiscreteDirection -> direction(event.id, event.direction.x, -event.direction.y)
                is InputEvent.ContinuousDirection -> direction(event.id, event.direction.x, -event.direction.y)
            }
        }
    }

    fun key(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK ||
            !event.isFromSource(android.view.InputDevice.SOURCE_GAMEPAD) &&
            !event.isFromSource(android.view.InputDevice.SOURCE_DPAD)
        ) {
            return false
        }
        if (event.repeatCount == 0) send(event.device, event.action, event.keyCode)
        return true
    }

    fun motion(event: MotionEvent): Boolean {
        if (!event.isFromSource(android.view.InputDevice.SOURCE_JOYSTICK)) return false
        val port = ports(event.device) ?: 0
        view?.sendMotionEvent(
            0,
            event.getAxisValue(MotionEvent.AXIS_HAT_X),
            event.getAxisValue(MotionEvent.AXIS_HAT_Y),
            port,
        )
        view?.sendMotionEvent(1, event.x, event.y, port)
        view?.sendMotionEvent(2, event.getAxisValue(MotionEvent.AXIS_Z), event.getAxisValue(MotionEvent.AXIS_RZ), port)
        triggers.changes(event).forEach { (key, down) ->
            send(event.device, if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, key)
        }
        return true
    }

    private suspend fun connect(path: String) {
        val console = achievementSystems[game.systemId] ?: return
        try {
            val keys = withContext(Dispatchers.IO) { CatalogKeys(host).read() }
            if (keys[4].isBlank() ||
                keys[6].isBlank()
            ) {
                return notice("Configure usuário e token de login do RetroAchievements em Fontes.")
            }
            val hash = withContext(Dispatchers.IO) { LibretroDroid.generateRetroAchievementsHash(console, path, null) }
            if (hash.isNullOrBlank()) return notice("ROM não identificada pelo RetroAchievements.")
            view?.queueRenderEvent {
                LibretroDroid.initRetroAchievements(keys[4], keys[6], false, this)
                LibretroDroid.loadRetroAchievementsGame(console, hash, path)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            notice("Conquistas indisponíveis para esta partida.")
        }
    }

    override fun onServerRequest(
        url: String,
        postData: String?,
        contentType: String?,
        requestId: Long,
    ) {
        scope.launch(Dispatchers.IO) {
            val result =
                runCatching {
                    val request = Request.Builder().url(url)
                    if (postData !=
                        null
                    ) {
                        request.post(postData.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                    }
                    val call = request.header("User-Agent", "Jolven/1.0").build()
                    require(call.url.isHttps && call.url.host == "retroachievements.org" && call.url.port == 443)
                    http.newCall(call).execute().use { it.code to it.body?.string().orEmpty() }
                }.getOrDefault(503 to "")
            withContext(Dispatchers.Main) {
                view?.queueRenderEvent {
                    LibretroDroid.sendRetroAchievementsServerResponse(
                        requestId,
                        result.first,
                        result.second,
                    )
                }
            }
        }
    }

    override fun onLoginSuccess(
        username: String,
        token: String,
    ) = notice("RetroAchievements · $username")

    override fun onLoginFailure(error: String) = notice("Falha de autenticação no RetroAchievements.")

    override fun onGameLoaded(
        gameId: Int,
        title: String,
        unlockedAchievements: Int,
        totalAchievements: Int,
        unlockedPoints: Int,
        totalPoints: Int,
        badgeUrl: String,
    ) = notice("$title · $unlockedAchievements/$totalAchievements")

    override fun onGameLoadFailed(error: String) = notice("Não foi possível carregar as conquistas.")

    override fun onAchievementUnlocked(
        id: Int,
        title: String,
        description: String,
        points: Int,
        badgeName: String,
        badgeUrl: String,
    ) = notice("Conquista · $title (+$points)")

    override fun onAchievementProgress(
        id: Int,
        title: String,
        progress: String,
        percent: Float,
    ) = notice("$title · $progress")

    override fun onGameMastered() = notice("Todas as conquistas desbloqueadas!")
}
