package com.swordfish.lemuroid.lib.savesync

import com.swordfish.lemuroid.lib.storage.smb.SmbFiles
import com.swordfish.lemuroid.lib.storage.smb.SmbShare
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Syncs favorites and "Continue Playing" (last access + order) between devices over the SMB/NAS
 * path. Uses a single JSON document per share with a deterministic merge rule:
 *
 *  - Favorites are unioned (a game favorited on any device stays favorited).
 *  - lastPlayedAt is the maximum of the two sides.
 *  - Continue Playing order is rebuilt from lastPlayedAt (most recent first), de-duplicated by key.
 *
 * This avoids duplicates after offline edits and reconnection: entries are keyed by a stable
 * game key (systemId/fileName) and merged instead of overwritten.
 */
@ExperimentalSerializationApi
class SmbFavoritesSync(
    private val share: SmbFiles,
    private val folder: String,
    private val stateFile: java.io.File,
) {
    private val json: Json =
        Json {
            ignoreUnknownKeys = true
            prettyPrint = true
        }

    private val remotePath = SmbShare.join(SmbShare.join(folder, ".jolven"), "library-state.json")

    @Serializable
    data class Entry(
        val key: String,
        val isFavorite: Boolean = false,
        val lastPlayedAt: Long? = null,
        val updatedAt: Long = 0L,
    )

    @Serializable
    data class State(
        val entries: List<Entry> = emptyList(),
    )

    fun sync(): Int {
        if (!share.folderExists(folder)) throw java.io.IOException("SMB folder unavailable")
        val local = loadLocalState()
        val remote = loadRemoteState()
        val merged = mergeStates(local, remote)
        val changed = if (merged != local) 1 else 0
        val remoteChanged = if (merged != remote) 1 else 0
        saveLocalState(merged)
        writeRemoteState(merged)
        return changed + remoteChanged
    }

    fun loadLocalState(): State = readLocal()

    fun loadRemoteState(): State = readRemote()

    fun saveLocalState(state: State) {
        writeLocal(state)
    }

    fun writeRemoteState(state: State) {
        writeRemote(state)
    }

    fun mergeStates(
        a: State,
        b: State,
    ): State = merge(a, b)

    private fun readLocal(): State {
        if (!stateFile.exists()) return State()
        val text = stateFile.readText()
        return runCatching { json.decodeFromString(State.serializer(), text) }.getOrDefault(State())
    }

    private fun readRemote(): State {
        val jolven = SmbShare.join(folder, ".jolven")
        if (!share.folderExists(jolven)) return State()
        val entry = share.list(jolven).firstOrNull { it.name == "library-state.json" } ?: return State()
        return try {
            val text = share.openRead(remotePath).use { it.bufferedReader().readText() }
            json.decodeFromString(State.serializer(), text)
        } catch (e: Exception) {
            State()
        }
    }

    private fun writeLocal(state: State) {
        stateFile.parentFile?.mkdirs()
        stateFile.writeText(json.encodeToString(state))
    }

    private fun writeRemote(state: State) {
        val jolven = SmbShare.join(folder, ".jolven")
        share.makeDirectories(jolven)
        val bytes = json.encodeToString(state).toByteArray()
        val write: (java.io.OutputStream) -> Unit = { output -> output.write(bytes) }
        share.replaceFile(
            remotePath,
            bytes.size.toLong(),
            share.info(remotePath),
            mutableSetOf(),
            {},
            write,
        )
    }

    private fun merge(
        a: State,
        b: State,
    ): State {
        val grouped = LinkedHashMap<String, MutableList<Entry>>()
        for (entry in a.entries + b.entries) {
            grouped.getOrPut(entry.key) { mutableListOf() }.add(entry)
        }
        val ordered =
            grouped
                .map { (key, entries) ->
                    val newest = entries.maxByOrNull { it.updatedAt } ?: entries.first()
                    val tie = entries.count { it.updatedAt == newest.updatedAt } > 1
                    Entry(
                        key = key,
                        isFavorite = if (tie) entries.any { it.isFavorite } else newest.isFavorite,
                        lastPlayedAt = entries.mapNotNull { it.lastPlayedAt }.maxOrNull(),
                        updatedAt = entries.maxOf { it.updatedAt },
                    )
                }.sortedByDescending { it.lastPlayedAt ?: 0L }
        return State(ordered)
    }
}
