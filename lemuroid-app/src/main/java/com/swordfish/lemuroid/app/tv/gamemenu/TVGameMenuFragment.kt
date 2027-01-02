package com.swordfish.lemuroid.app.tv.gamemenu

import android.os.Bundle
import android.view.View
import androidx.leanback.preference.LeanbackPreferenceFragmentCompat
import androidx.lifecycle.Lifecycle
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.shared.coreoptions.CoreOptionsPreferenceHelper
import com.swordfish.lemuroid.app.shared.coreoptions.LemuroidCoreOption
import com.swordfish.lemuroid.app.shared.game.SessionTools
import com.swordfish.lemuroid.app.shared.game.netplay.CartridgeNetplay
import com.swordfish.lemuroid.app.shared.gamemenu.GameMenuHelper
import com.swordfish.lemuroid.app.shared.input.InputDeviceManager
import com.swordfish.lemuroid.common.coroutines.launchOnState
import com.swordfish.lemuroid.common.coroutines.safeCollect
import com.swordfish.lemuroid.lib.library.SystemCoreConfig
import com.swordfish.lemuroid.lib.library.db.entity.Game
import com.swordfish.lemuroid.lib.preferences.SharedPreferencesHelper
import com.swordfish.lemuroid.lib.saves.StatesManager
import com.swordfish.lemuroid.lib.saves.StatesPreviewManager

class TVGameMenuFragment(
    private val statesManager: StatesManager,
    private val statesPreviewManager: StatesPreviewManager,
    private val inputDeviceManager: InputDeviceManager,
    private val game: Game,
    private val systemCoreConfig: SystemCoreConfig,
    private val coreOptions: Array<LemuroidCoreOption>,
    private val advancedCoreOptions: Array<LemuroidCoreOption>,
    private val numDisks: Int,
    private val currentDisk: Int,
    private val audioEnabled: Boolean,
    private val frameSpeed: Int,
    private val fastForwardSupported: Boolean,
) : LeanbackPreferenceFragmentCompat() {
    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        preferenceManager.preferenceDataStore =
            SharedPreferencesHelper.getSharedPreferencesDataStore(requireContext())
        setPreferencesFromResource(R.xml.tv_game_settings, rootKey)
        if (CartridgeNetplay.isSupported(game) && SessionTools.currentCode.isEmpty()) {
            preferenceScreen.addPreference(
                Preference(requireContext()).apply {
                    title =
                        if (CartridgeNetplay.isCable(
                                game,
                            )
                        ) {
                            "Link Cable · Rede"
                        } else {
                            getString(R.string.cartridge_netplay_title)
                        }
                    summary =
                        if (CartridgeNetplay.isCable(game)) {
                            "Mesma dupla na mesma ordem · " +
                                CartridgeNetplay.gameId(game).removePrefix("tgb2/").take(12)
                        } else {
                            null
                        }
                    setOnPreferenceClickListener {
                        showNetwork()
                        true
                    }
                },
            )
        }
    }

    private fun showNetwork() {
        val host = requireActivity()
        val active = CartridgeNetplay.status.value.active
        val options =
            if (active) {
                arrayOf(
                    "Desconectar",
                )
            } else {
                arrayOf("Criar partida na LAN", "Entrar por IPv4", "Internet · convite")
            }
        android.app.AlertDialog
            .Builder(host)
            .setTitle("Jogo em rede · só o anfitrião salva")
            .setItems(options) { _, index ->
                when {
                    active -> {
                        CartridgeNetplay.leave()
                        host.finish()
                    }
                    index == 2 -> {
                        SessionTools.clear()
                        com.swordfish.lemuroid.app.shared.game.netplay
                            .onlineDialog(host, game) { host.finish() }
                    }
                    index == 0 -> {
                        SessionTools.clear()
                        CartridgeNetplay.host(host, game)
                        host.finish()
                    }
                    else -> {
                        val input =
                            android.widget.EditText(host).apply {
                                hint = "192.168.1.10"
                                inputType = android.text.InputType.TYPE_CLASS_PHONE
                            }
                        android.app.AlertDialog
                            .Builder(host)
                            .setTitle("Endereço do anfitrião")
                            .setView(input)
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(android.R.string.ok) { _, _ ->
                                val ip = input.text.toString().trim()
                                if (android.util.Patterns.IP_ADDRESS
                                        .matcher(ip)
                                        .matches() &&
                                    ':' !in ip
                                ) {
                                    SessionTools.clear()
                                    CartridgeNetplay.join(game, ip)
                                    host.finish()
                                } else {
                                    android.widget.Toast
                                        .makeText(
                                            host,
                                            "IPv4 inválido",
                                            android.widget.Toast.LENGTH_SHORT,
                                        ).show()
                                }
                            }.show()
                    }
                }
            }.show()
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)

        GameMenuHelper.setupAudioOption(preferenceScreen, audioEnabled)
        GameMenuHelper.setupFastForwardOption(activity, preferenceScreen, frameSpeed, fastForwardSupported)
        GameMenuHelper.setupSaveOption(preferenceScreen, systemCoreConfig)

        if (numDisks > 1) {
            GameMenuHelper.setupChangeDiskOption(activity, preferenceScreen, currentDisk, numDisks)
        }

        launchOnState(Lifecycle.State.CREATED) {
            initializeLoadAndSave()
        }

        launchOnState(Lifecycle.State.CREATED) {
            initializeControllers()
        }
    }

    private suspend fun initializeControllers() {
        inputDeviceManager
            .getGamePadsObservable()
            .safeCollect { setupCoreOptions(it.size) }
    }

    private fun setupCoreOptions(connectedGamePads: Int) {
        val coreOptionsScreen =
            findPreference<PreferenceScreen>(GameMenuHelper.SECTION_CORE_OPTIONS)
                ?: return

        coreOptionsScreen.removeAll()

        CoreOptionsPreferenceHelper.addPreferences(
            coreOptionsScreen,
            game.systemId,
            coreOptions.toList(),
            advancedCoreOptions.toList(),
        )

        CoreOptionsPreferenceHelper.addControllers(
            coreOptionsScreen,
            game.systemId,
            systemCoreConfig.coreID,
            connectedGamePads,
            systemCoreConfig.controllerConfigs,
        )
    }

    private suspend fun initializeLoadAndSave() {
        val saveScreen = findPreference<PreferenceScreen>(GameMenuHelper.SECTION_SAVE_GAME)
        val loadScreen = findPreference<PreferenceScreen>(GameMenuHelper.SECTION_LOAD_GAME)

        saveScreen?.isEnabled = systemCoreConfig.statesSupported
        loadScreen?.isEnabled = systemCoreConfig.statesSupported

        val slotsInfo = statesManager.getSavedSlotsInfo(game, systemCoreConfig.coreID)

        slotsInfo.forEachIndexed { index, saveInfo ->
            val bitmap =
                GameMenuHelper.getSaveStateBitmap(
                    requireContext(),
                    statesPreviewManager,
                    saveInfo,
                    game,
                    systemCoreConfig.coreID,
                    index,
                )

            if (saveScreen != null) {
                GameMenuHelper.addSavePreference(saveScreen, index, saveInfo, bitmap)
            }

            if (loadScreen != null) {
                GameMenuHelper.addLoadPreference(loadScreen, index, saveInfo, bitmap)
            }
        }
    }

    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        if (GameMenuHelper.onPreferenceTreeClicked(activity, preference)) {
            return true
        }
        return super.onPreferenceTreeClick(preference)
    }

    @dagger.Module
    class Module
}
