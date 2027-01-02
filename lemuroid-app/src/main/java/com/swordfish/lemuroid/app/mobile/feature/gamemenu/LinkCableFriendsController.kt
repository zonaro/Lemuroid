package com.swordfish.lemuroid.app.mobile.feature.gamemenu

import android.content.Context
import com.swordfish.lemuroid.lib.game.Friend
import com.swordfish.lemuroid.lib.game.Invite
import com.swordfish.lemuroid.lib.game.LinkCableFriendService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

class SharedPreferencesFriendStore(
    context: Context,
) : LinkCableFriendStore {
    private val prefs = context.getSharedPreferences("link-cable-friends", Context.MODE_PRIVATE)

    override fun load(): String? = prefs.getString("state", null)

    override fun save(json: String) {
        prefs.edit().putString("state", json).apply()
    }
}

/** Stable local identity for invites, persisted so it survives restarts. */
fun linkCableFriendUserId(context: Context): String =
    context
        .getSharedPreferences("link-cable-friends", Context.MODE_PRIVATE)
        .ensureUserId()

private fun android.content.SharedPreferences.ensureUserId(): String =
    getString("user_id", null)
        ?: UUID.randomUUID().toString().also { edit().putString("user_id", it).apply() }

interface LinkCableFriendStore {
    fun load(): String?

    fun save(json: String)
}

/**
 * App-facing controller over [LinkCableFriendService]. Keeps the service (and its JSON state)
 * behind a small store so it can be tested without Android, and exposes state as flows for Compose.
 */
class LinkCableFriendsController(
    private val store: LinkCableFriendStore,
    private val userId: String,
    clock: () -> Long = { System.currentTimeMillis() },
) {
    private val initialAvailable =
        runCatching { store.load() }.isSuccess

    private val service =
        LinkCableFriendService(
            clock = clock,
            loadState = { store.load() },
            saveState = { store.save(it) },
        ).also { it.available = initialAvailable }

    private val _friends = MutableStateFlow(service.friends())
    private val _invites = MutableStateFlow(service.invites())
    private val _available = MutableStateFlow(service.available)

    val friends: StateFlow<List<Friend>> = _friends
    val invites: StateFlow<List<Invite>> = _invites
    val available: StateFlow<Boolean> = _available

    val myId: String get() = userId

    private fun refresh() {
        _friends.value = service.friends()
        _invites.value = service.invites()
        _available.value = service.available
    }

    fun requestPairing(token: String): Boolean = service.requestPairing(token)

    fun confirmPairing(
        token: String,
        friendId: String,
        friendName: String,
    ): Boolean {
        val ok = service.confirmPairing(token, friendId, friendName)
        refresh()
        return ok
    }

    fun addFriend(
        friendId: String,
        friendName: String,
    ): Friend {
        val friend = service.addFriend(friendId, friendName)
        refresh()
        return friend
    }

    fun removeFriend(friendId: String): Boolean {
        val removed = service.removeFriend(friendId)
        refresh()
        return removed
    }

    fun sendInvite(to: String): Invite {
        val invite = service.sendInvite(myId, to)
        refresh()
        return invite
    }

    fun acceptInvite(inviteId: String): Invite? {
        val invite = service.acceptInvite(inviteId)
        refresh()
        return invite
    }

    fun declineInvite(inviteId: String): Invite? {
        val invite = service.declineInvite(inviteId)
        refresh()
        return invite
    }

    fun cancelInvite(inviteId: String): Invite? {
        val invite = service.cancelInvite(inviteId)
        refresh()
        return invite
    }

    fun setAvailable(available: Boolean) {
        service.available = available
        refresh()
    }
}
