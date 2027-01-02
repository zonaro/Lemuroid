package com.swordfish.lemuroid.app.mobile.feature.main

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection

internal val providers = listOf("IGDB", "TheGamesDB", "SteamGridDB")
internal val keyNames =
    listOf(
        "IGDB · Client ID",
        "IGDB · Client Secret",
        "TheGamesDB · API key",
        "SteamGridDB · API key",
        "RetroAchievements · usuário",
        "RetroAchievements · Web API key",
        "RetroAchievements · token de login do emulador",
    )

internal class CatalogKeys(
    context: Context,
) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "catalog-keys.bin"))

    private fun key(): SecretKey {
        val alias = "lemuroid.home.metadata"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec
                .Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    fun read(): List<String> {
        if (!file.baseFile.exists()) return keyNames.map { "" }
        val bytes = file.readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        val data = JSONArray(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
        return keyNames.indices.map { data.optString(it) }
    }

    fun write(values: List<String>) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = cipher.iv + cipher.doFinal(JSONArray(values).toString().toByteArray())
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (e: Throwable) {
            file.failWrite(stream)
            throw e
        }
    }
}

internal data class Match(
    val source: String,
    val title: String,
    val fields: Map<String, String>,
    val covers: List<String>,
    val shots: List<String>,
    val hint: String,
)

private fun JSONArray?.objects() = (0 until (this?.length() ?: 0)).mapNotNull { this?.optJSONObject(it) }

private fun JSONObject.fields() = keys().asSequence().associateWith { opt(it).toString() }

private fun JSONObject.image(size: String) =
    optString(
        "image_id",
    ).takeIf { it.isNotBlank() }?.let { "https://images.igdb.com/igdb/image/upload/t_$size/$it.jpg" }

private fun request(
    url: String,
    token: String = "",
    client: String = "",
    body: String? = null,
    form: Boolean = false,
    limit: Int = 6 * 1024 * 1024,
    redirects: Int = 0,
): ByteArray {
    val target = URL(url)
    require(target.protocol == "https" && target.userInfo == null)
    val connection = target.openConnection() as HttpsURLConnection
    try {
        connection.connectTimeout = 10000
        connection.readTimeout = 16000
        connection.instanceFollowRedirects = false
        if (token.isNotBlank()) connection.setRequestProperty("Authorization", "Bearer $token")
        if (client.isNotBlank()) connection.setRequestProperty("Client-ID", client)
        if (body != null) {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty(
                "Content-Type",
                if (form) "application/x-www-form-urlencoded" else "text/plain",
            )
            connection.outputStream.use { it.write(body.toByteArray()) }
        }
        val status = connection.responseCode
        if (status in 300..399 && redirects > 0 && token.isEmpty() && body == null) {
            return request(
                URL(target, connection.getHeaderField("Location")).toString(),
                limit = limit,
                redirects =
                    redirects - 1,
            )
        }
        if (status !in 200..299) throw CatalogError("HTTP $status")
        return connection.inputStream.use { input ->
            val buffer = ByteArray(32768)
            val output = java.io.ByteArrayOutputStream()
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= limit)
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
    } finally {
        connection.disconnect()
    }
}

internal class CatalogError(
    message: String,
) : Exception(message)

internal fun fetchCover(
    context: Context,
    url: String,
): File {
    val limit = 12 * 1024 * 1024
    val bytes =
        if (url.startsWith("data:image/") && url.substringBefore(',').endsWith(";base64")) {
            require(url.length < limit * 2)
            Base64.decode(url.substringAfter(','), Base64.DEFAULT)
        } else {
            request(url, limit = limit, redirects = 4)
        }
    return normalizeImage(context, bytes)
}

internal fun normalizeImage(
    context: Context,
    bytes: ByteArray,
): File {
    val limit = 12 * 1024 * 1024
    require(bytes.size <= limit)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outWidth.toLong() * bounds.outHeight <= 48000000L)
    val options = BitmapFactory.Options().apply { inSampleSize = 1 }
    while (maxOf(bounds.outWidth, bounds.outHeight) / options.inSampleSize > 2400) options.inSampleSize *= 2
    val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
    val file = File.createTempFile("picked-", ".png", context.cacheDir)
    try {
        file.outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        return file
    } catch (e: Exception) {
        file.delete()
        throw e
    } finally {
        bitmap.recycle()
    }
}

internal class Catalog(
    private val keys: List<String>,
) {
    private var access = ""
    private val grid = "https://www.steamgriddb.com/api/v2"
    private val games = "https://api.thegamesdb.net"

    fun enabled(source: String) =
        when (source) {
            "IGDB" -> keys[0].isNotBlank() && keys[1].isNotBlank()
            "TheGamesDB" -> keys[2].isNotBlank()
            else -> keys[3].isNotBlank()
        }

    fun search(
        source: String,
        term: String,
    ): List<Match> =
        when (source) {
            "IGDB" -> igdb(term)
            "TheGamesDB" -> theGames(term)
            else -> steam(term)
        }

    private fun igdb(term: String): List<Match> {
        if (access.isEmpty()) {
            val body =
                "client_id=" + Uri.encode(keys[0]) + "&client_secret=" + Uri.encode(keys[1]) +
                    "&grant_type=client_credentials"
            access =
                JSONObject(
                    String(request("https://id.twitch.tv/oauth2/token", body = body, form = true)),
                ).getString("access_token")
        }
        val query =
            "search " + JSONObject.quote(term) +
                "; fields *,cover.*,screenshots.*,artworks.*,genres.name,platforms.name," +
                "involved_companies.company.name,involved_companies.developer,involved_companies.publisher," +
                "game_modes.name,themes.name,player_perspectives.name,websites.url,videos.*; limit 12;"
        val data = JSONArray(String(request("https://api.igdb.com/v4/games", access, keys[0], query)))
        return data.objects().map { item ->
            val developer =
                item
                    .optJSONArray("involved_companies")
                    .objects()
                    .filter { it.optBoolean("developer") }
                    .mapNotNull { it.optJSONObject("company")?.optString("name") }
                    .joinToString()
            val platforms = item.optJSONArray("platforms").objects().joinToString { it.optString("name") }
            Match(
                "IGDB",
                item.getString("name"),
                item.fields() + mapOf("description" to item.optString("summary"), "developer" to developer),
                listOfNotNull(item.optJSONObject("cover")?.image("cover_big_2x")) +
                    item.optJSONArray("artworks").objects().mapNotNull { it.image("1080p") },
                item.optJSONArray("screenshots").objects().mapNotNull { it.image("screenshot_big") },
                platforms,
            )
        }
    }

    private fun theGames(term: String): List<Match> {
        val params =
            "players,publishers,genres,overview,last_updated,rating,platform,coop," +
                "youtube,os,processor,ram,hdd,video,sound,alternates"
        val url =
            "$games/v1.1/Games/ByGameName?apikey=" + Uri.encode(keys[2]) + "&name=" + Uri.encode(term) +
                "&fields=$params&include=platform"
        val response = JSONObject(String(request(url)))
        val list =
            response
                .getJSONObject("data")
                .getJSONArray("games")
                .objects()
                .take(15)
        val platforms = response.optJSONObject("include")?.optJSONObject("platform")?.optJSONObject("data")
        return list.map { item ->
            val platform = item.optString("platform")
            val hint = platforms?.optJSONObject(platform)?.optString("name") ?: platform
            Match(
                "TheGamesDB",
                item.getString("game_title"),
                item.fields() + mapOf("description" to item.optString("overview")),
                emptyList(),
                emptyList(),
                listOf(hint, item.optString("release_date")).joinToString(" · "),
            )
        }
    }

    private fun steam(term: String): List<Match> {
        val response = JSONObject(String(request("$grid/search/autocomplete/" + Uri.encode(term), keys[3])))
        return response.getJSONArray("data").objects().take(12).map {
            Match(
                "SteamGridDB",
                it.getString("name"),
                it.fields(),
                emptyList(),
                emptyList(),
                it.optString("release_date"),
            )
        }
    }

    fun enrich(match: Match): Match {
        val id = requireNotNull(match.fields["id"]).toLong()
        if (match.source == "SteamGridDB") {
            val url = "$grid/grids/game/$id?nsfw=false&humor=false"
            val images = JSONObject(String(request(url, keys[3]))).getJSONArray("data").objects()
            return match.copy(covers = images.filterNot { it.optBoolean("nsfw") }.map { it.getString("url") }.take(32))
        }
        if (match.source != "TheGamesDB") return match
        val url = "$games/v1/Games/Images?apikey=" + Uri.encode(keys[2]) + "&games_id=$id"
        val data = JSONObject(String(request(url))).getJSONObject("data")
        val root = data.getJSONObject("base_url").getString("original").trimEnd('/')
        val images = data.optJSONObject("images")?.optJSONArray(id.toString()).objects()

        fun urls(type: String) =
            images
                .filter { it.optString("type") == type }
                .sortedByDescending { it.optString("side") == "front" }
                .map { root + "/" + it.getString("filename") }
        return match.copy(
            covers = urls("boxart") + urls("fanart") + urls("banner") + urls("clearlogo"),
            shots = urls("screenshot") + urls("titlescreen"),
            fields = match.fields + ("images" to images.joinToString(prefix = "[", postfix = "]")),
        )
    }
}

internal data class Award(
    val title: String,
    val description: String,
    val points: Int,
    val date: String,
    val hardcore: Boolean,
)

internal data class AwardList(
    val title: String,
    val awards: List<Award>,
)

internal val achievementSystems =
    mapOf(
        "md" to 1,
        "n64" to 2,
        "snes" to 3,
        "gb" to 4,
        "gba" to 5,
        "gbc" to 6,
        "nes" to 7,
        "pce" to 8,
        "scd" to 9,
        "sms" to 11,
        "psx" to 12,
        "lynx" to 13,
        "ngp" to 14,
        "ngc" to 14,
        "gg" to 15,
        "gcn" to 16,
        "atari7800" to 51,
        "nds" to 18,
        "ps2" to 21,
        "atari2600" to 25,
        "saturn" to 39,
        "psp" to 41,
        "ws" to 53,
        "wsc" to 53,
        "fbneo" to 27,
        "mame2003plus" to 27,
        "dc" to 40,
    )

internal class AwardClient(
    private val context: Context,
) {
    private val credentials = CatalogKeys(context).read()
    private val user = Uri.encode(credentials[4])
    private val key = Uri.encode(credentials[5])

    private fun get(endpoint: String): String {
        if (user.isBlank() ||
            key.isBlank()
        ) {
            throw CatalogError("Configure usuário e Web API key do RetroAchievements em Fontes.")
        }
        return String(request("https://retroachievements.org/API/API_$endpoint&y=$key"), Charsets.UTF_8)
    }

    fun games(system: Int): List<Pair<Int, String>> {
        val cache = File(context.cacheDir, "ra-system-$system.json")
        val list =
            if (cache.exists() && System.currentTimeMillis() - cache.lastModified() in 0L..86400000L) {
                runCatching { JSONArray(cache.readText()) }.getOrNull()
            } else {
                null
            }
        val data =
            list ?: JSONArray(get("GetGameList.php?i=$system&f=1&h=0")).also {
                runCatching { cache.writeText(it.toString()) }
            }
        return data.objects().map { it.getInt("ID") to it.getString("Title") }
    }

    fun progress(id: Int): AwardList {
        require(id > 0)
        val data = JSONObject(get("GetGameInfoAndUserProgress.php?g=$id&u=$user"))
        val all = data.optJSONObject("Achievements")
        val awards =
            all
                ?.keys()
                ?.asSequence()
                ?.map { key ->
                    val item = all.getJSONObject(key)

                    fun date(field: String) = if (item.isNull(field)) "" else item.optString(field)
                    val hard = date("DateEarnedHardcore")
                    Award(
                        item.getString("Title"),
                        item.optString("Description"),
                        item.optInt("Points"),
                        hard.ifBlank { date("DateEarned") },
                        hard.isNotBlank(),
                    )
                }?.sortedBy { it.title }
                ?.toList()
                .orEmpty()
        return AwardList(data.getString("Title"), awards)
    }
}

internal fun loginAwards(
    user: String,
    password: String,
): String {
    require(user.isNotBlank() && password.isNotEmpty())
    val response =
        request(
            "https://retroachievements.org/dorequest.php",
            body = "r=login2&u=" + Uri.encode(user) + "&p=" + Uri.encode(password),
            form = true,
        )
    return JSONObject(String(response)).getString("Token").also { require(it.isNotBlank()) }
}
