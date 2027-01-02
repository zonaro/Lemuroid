package com.swordfish.lemuroid.lib.library.covers

import com.swordfish.lemuroid.lib.library.db.entity.Game

/**
 * Decide se a capa de um jogo PICO-8 existente deve ser atualizada para a etiqueta do
 * cartucho. Retorna null quando não há atualização: o jogo não é PICO-8, tem capa manual
 * escolhida pelo usuário ou a etiqueta é a mesma capa atual.
 */
fun pico8CoverForUpdate(
    game: Game,
    hasCustomCover: () -> Boolean,
    labelCover: () -> String?,
): Game? {
    if (!Pico8ArtScanner.isPico8Cart(game.fileName) || hasCustomCover()) return null
    val cover = labelCover()
    val previous = game.coverFrontUrl
    if (cover == previous) return null
    // A blank replacement must not leave the old label or the entire cartridge as its fallback.
    if (cover == null && previous != game.fileUri && !isStoredLabel(previous)) return null
    return game.copy(coverFrontUrl = cover)
}

private fun isStoredLabel(uri: String?): Boolean {
    if (uri == null || !uri.startsWith("file:")) return false
    return "/${Pico8ArtScanner.CACHE_DIR}/label-" in uri ||
        ("/${ZipArtworkScanner.CACHE_DIR}/" in uri && uri.endsWith("/label.png"))
}
