// Adapted from soujoaomoraes/Cartridge (GPL-3.0), see CARTRIDGE.md
package com.swordfish.lemuroid.app.mobile.feature.launcher

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.swordfish.lemuroid.lib.library.covers.CustomCoverManager
import com.swordfish.lemuroid.lib.library.covers.FolderArtworkScanner
import com.swordfish.lemuroid.lib.library.db.entity.Game

/**
 * Deriva a tela de título e a tela de jogo a partir da URL da capa do libretro-thumbnails.
 * Capas escolhidas pela pessoa (file:, content:) ficam como estão.
 *
 * Para jogos com arte na própria pasta (cover/screen em png/jpg/webp), a arte local tem
 * precedência sobre a derivada da URL, e a edição manual continua no topo da prioridade.
 */
object LauncherArt {
    private const val HOST = "://thumbnails.libretro.com/"
    private const val BOXARTS = "/Named_Boxarts/"

    @Composable
    fun forGame(game: Game): List<String> {
        val context = LocalContext.current
        val local = rememberLocalArt(context, game)
        val manual = game.coverFrontUrl?.takeIf { isManualCover(it, context) }
        val background =
            com.swordfish.lemuroid.app.mobile.feature.main
                .backgroundUrl(game)
        return listOfNotNull(background) + bigArtCandidates(game.coverFrontUrl, local, manual)
    }

    @Composable
    fun bigArtForGame(game: Game?): List<String> {
        val context = LocalContext.current
        val local = game?.let { rememberLocalArt(context, it) } ?: FolderArtworkScanner.FolderArt()
        val manual = game?.coverFrontUrl?.takeIf { isManualCover(it, context) }
        return bigArtCandidates(game?.coverFrontUrl, local, manual)
    }

    @Composable
    fun tileArtForGame(game: Game?): List<String> {
        val context = LocalContext.current
        val local = game?.let { rememberLocalArt(context, it) } ?: FolderArtworkScanner.FolderArt()
        val manual = game?.coverFrontUrl?.takeIf { isManualCover(it, context) }
        return tileArtCandidates(game?.coverFrontUrl, local, manual)
    }

    fun cover(url: String?): String? = url?.takeIf { it.isNotBlank() }

    fun title(url: String?): String? = swap(url, "/Named_Titles/")

    fun snap(url: String?): String? = swap(url, "/Named_Snaps/")

    /**
     * Arte grande: tela de título; se ela não existir (404), a própria capa. Nada para o ícone de um jogo
     * Java (32 px, ficava quadriculado ampliado): o tema mostra o fundo do bloco (o wallpaper do console;
     * no ★ Favoritos, a arte dos Favoritos).
     */
    fun bigArt(url: String?): List<String> {
        if (url?.contains("/cartridge-java-icones/") == true) return emptyList()
        return listOfNotNull(title(url), cover(url)).distinct()
    }

    /** Bloco da fileira: tela de jogo; se ela não existir, a própria capa. */
    fun tileArt(url: String?): List<String> = listOfNotNull(snap(url), cover(url)).distinct()

    internal fun bigArtCandidates(
        url: String?,
        local: FolderArtworkScanner.FolderArt,
        manualCover: String? = null,
    ): List<String> {
        if (url?.contains("/cartridge-java-icones/") == true) return emptyList()
        if (manualCover != null) return listOf(manualCover)
        if (local.cover != null) return listOfNotNull(local.screen, local.cover).distinct()
        if (local.screen != null) return listOfNotNull(local.screen, title(url), cover(url)).distinct()
        return bigArt(url)
    }

    internal fun tileArtCandidates(
        url: String?,
        local: FolderArtworkScanner.FolderArt,
        manualCover: String? = null,
    ): List<String> {
        if (manualCover != null) return listOf(manualCover)
        if (local.cover != null) return listOfNotNull(local.screen, local.cover).distinct()
        if (local.screen != null) return listOfNotNull(local.screen, snap(url), cover(url)).distinct()
        return tileArt(url)
    }

    internal fun isManualCover(
        url: String?,
        context: Context,
    ): Boolean = CustomCoverManager.isCustomCoverUri(url, context)

    @Composable
    private fun rememberLocalArt(
        context: Context,
        game: Game,
    ): FolderArtworkScanner.FolderArt {
        val cover = game.coverFrontUrl
        return remember(game.id, game.fileUri, game.fileName, cover) {
            if (isManualCover(cover, context)) {
                FolderArtworkScanner.FolderArt()
            } else {
                FolderArtworkScanner.find(context, game)
            }
        }
    }

    private fun swap(
        url: String?,
        folder: String,
    ): String? {
        val clean = cover(url) ?: return null
        if (!clean.contains(HOST) || !clean.contains(BOXARTS)) return clean
        return clean.replace(BOXARTS, folder)
    }
}
