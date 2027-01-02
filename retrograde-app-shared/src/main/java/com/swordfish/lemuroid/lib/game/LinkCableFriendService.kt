package com.swordfish.lemuroid.lib.game

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import java.util.UUID

@Serializable
enum class InviteStatus { PENDING, ACCEPTED, DECLINED, CANCELLED }

@Serializable
data class Friend(
    val id: String,
    val name: String,
    val pairedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class Invite(
    val id: String = UUID.randomUUID().toString(),
    val from: String,
    val to: String,
    val status: InviteStatus = InviteStatus.PENDING,
    val createdAt: Long = System.currentTimeMillis(),
)

class LinkCableServiceUnavailableException : RuntimeException("Link Cable friend service unavailable")

@Serializable
private data class LinkCableState(
    val friends: List<Friend> = emptyList(),
    val invites: List<Invite> = emptyList(),
)

/**
 * Persistent friends / calendar / invite layer on top of Link Cable.
 * Designed to be independent from the local cable connection: when [available] is false,
 * friend/invite operations throw [LinkCableServiceUnavailableException] but the local
 * cable keeps working untouched.
 *
 * State is serialized to JSON through [loadState]/[saveState] (typically the app's
 * SharedPreferences or a file) so friends and invites survive process restarts.
 */
class LinkCableFriendService(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val loadState: () -> String? = { null },
    private val saveState: (String) -> Unit = {},
) {
    private val friends = linkedMapOf<String, Friend>()
    private val invites = linkedMapOf<String, Invite>()
    private val consentTokens = mutableSetOf<String>()
    private val json = Json { ignoreUnknownKeys = true }

    var available: Boolean = true

    init {
        load()
    }

    private fun load() {
        val stored = runCatching { loadState() }.getOrNull() ?: return
        val state = runCatching { json.decodeFromString(LinkCableState.serializer(), stored) }.getOrNull()
        if (state == null) return
        state.friends.forEach { friends[it.id] = it }
        state.invites.forEach { invites[it.id] = it }
    }

    private fun persist() {
        val state = LinkCableState(friends.values.toList(), invites.values.toList())
        runCatching { saveState(json.encodeToString(LinkCableState.serializer(), state)) }
    }

    private fun requireAvailable() {
        if (!available) throw LinkCableServiceUnavailableException()
    }

    /** Consent-based pairing: both sides must register the same token. */
    fun requestPairing(token: String): Boolean {
        requireAvailable()
        consentTokens.add(token)
        return consentTokens.contains(token)
    }

    fun confirmPairing(
        token: String,
        friendId: String,
        friendName: String,
    ): Boolean {
        requireAvailable()
        if (!consentTokens.contains(token)) return false
        consentTokens.remove(token)
        friends[friendId] = Friend(friendId, friendName, clock())
        persist()
        return true
    }

    fun addFriend(
        friendId: String,
        friendName: String,
    ): Friend {
        requireAvailable()
        val f = Friend(friendId, friendName, clock())
        friends[friendId] = f
        persist()
        return f
    }

    fun removeFriend(friendId: String): Boolean {
        requireAvailable()
        val removed = friends.remove(friendId) != null
        persist()
        return removed
    }

    fun friends(): List<Friend> = friends.values.toList()

    fun isFriend(friendId: String): Boolean = friends.containsKey(friendId)

    fun sendInvite(
        from: String,
        to: String,
    ): Invite {
        requireAvailable()
        val invite = Invite(from = from, to = to, createdAt = clock())
        invites[invite.id] = invite
        persist()
        return invite
    }

    fun acceptInvite(inviteId: String): Invite? {
        requireAvailable()
        val inv = invites[inviteId] ?: return null
        if (inv.status != InviteStatus.PENDING) return inv
        val updated = inv.copy(status = InviteStatus.ACCEPTED)
        invites[inviteId] = updated
        persist()
        return updated
    }

    fun declineInvite(inviteId: String): Invite? {
        requireAvailable()
        val inv = invites[inviteId] ?: return null
        if (inv.status != InviteStatus.PENDING) return inv
        val updated = inv.copy(status = InviteStatus.DECLINED)
        invites[inviteId] = updated
        persist()
        return updated
    }

    fun cancelInvite(inviteId: String): Invite? {
        requireAvailable()
        val inv = invites[inviteId] ?: return null
        if (inv.status != InviteStatus.PENDING) return inv
        val updated = inv.copy(status = InviteStatus.CANCELLED)
        invites[inviteId] = updated
        persist()
        return updated
    }

    fun invites(): List<Invite> = invites.values.toList()

    fun pendingInvitesFor(user: String): List<Invite> =
        invites.values.filter { it.to == user && it.status == InviteStatus.PENDING }
}
