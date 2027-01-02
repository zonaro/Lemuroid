package com.swordfish.lemuroid.app.mobile.feature.settings.device

import android.os.Build

/**
 * Informações de build do dispositivo, separadas para permitir testes unitários.
 */
interface BuildInfo {
    val manufacturer: String
    val model: String
    val display: String
}

/**
 * Implementação real que lê de [android.os.Build].
 */
class RealBuildInfo : BuildInfo {
    override val manufacturer: String = Build.MANUFACTURER
    override val model: String = Build.MODEL
    override val display: String = Build.DISPLAY
}

/**
 * Detecta se o app está rodando em um GPD XD Plus com firmware CleanROM,
 * sem exigir root.
 *
 * Critério (todas as condições devem ser verdadeiras):
 *  - fabricante == GPD
 *  - modelo contém "XD Plus"
 *  - build.display contém "CleanROM"
 */
class DeviceSettingsDetector(
    private val buildInfo: BuildInfo = RealBuildInfo(),
) {
    fun isGpdXdPlusCleanRom(): Boolean =
        "GPD".equals(buildInfo.manufacturer, ignoreCase = true) &&
            buildInfo.model.contains("XD Plus", ignoreCase = true) &&
            buildInfo.display.contains("CleanROM", ignoreCase = true)
}
