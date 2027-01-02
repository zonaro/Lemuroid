package com.swordfish.lemuroid.app.mobile.feature.gamemenu

import com.swordfish.lemuroid.lib.game.InviteStatus
import com.swordfish.lemuroid.lib.game.LinkCableServiceUnavailableException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkCableFriendsControllerTest {
    private class MemoryStore(
        var json: String? = null,
    ) : LinkCableFriendStore {
        override fun load(): String? = json

        override fun save(json: String) {
            this.json = json
        }
    }

    @Test
    fun addRemoveAndInvites() {
        val store = MemoryStore()
        val controller = LinkCableFriendsController(store, "me")
        controller.addFriend("bob", "Bob")
        assertTrue(controller.friends.value.any { it.id == "bob" })
        val invite = controller.sendInvite("bob")
        assertEquals("me", invite.from)
        assertEquals("bob", invite.to)
        assertEquals(InviteStatus.PENDING, invite.status)

        val accepted = controller.acceptInvite(invite.id)
        assertEquals(InviteStatus.ACCEPTED, accepted?.status)
        val declined = controller.sendInvite("carol").let { controller.declineInvite(it.id) }
        assertEquals(InviteStatus.DECLINED, declined?.status)
        val cancelled = controller.sendInvite("dave").let { controller.cancelInvite(it.id) }
        assertEquals(InviteStatus.CANCELLED, cancelled?.status)

        assertTrue(controller.removeFriend("bob"))
        assertFalse(controller.removeFriend("bob"))
    }

    @Test
    fun consentPairing() {
        val controller = LinkCableFriendsController(MemoryStore(), "me")
        assertTrue(controller.requestPairing("token"))
        assertTrue(controller.confirmPairing("token", "alice", "Alice"))
        assertTrue(controller.friends.value.any { it.id == "alice" })
        assertFalse(controller.confirmPairing("token", "x", "X"))
    }

    @Test
    fun unavailableKeepsLocalIndependent() {
        val controller = LinkCableFriendsController(MemoryStore(), "me")
        controller.addFriend("bob", "Bob")
        controller.setAvailable(false)
        try {
            controller.sendInvite("bob")
            throw AssertionError("expected unavailable")
        } catch (e: LinkCableServiceUnavailableException) {
            // expected
        }
        // local cable/other state untouched: friend still present
        assertTrue(controller.friends.value.any { it.id == "bob" })
    }

    @Test
    fun setAvailableFalseThrowsButKeepsFriends() {
        val controller = LinkCableFriendsController(MemoryStore(), "me")
        controller.addFriend("bob", "Bob")
        controller.setAvailable(false)
        assertFalse(controller.available.value)
        try {
            controller.sendInvite("bob")
            throw AssertionError("expected unavailable")
        } catch (e: LinkCableServiceUnavailableException) {
            // expected
        }
        // local data untouched
        assertTrue(controller.friends.value.any { it.id == "bob" })
        assertEquals(0, controller.invites.value.size)
    }

    @Test
    fun persistsAcrossControllers() {
        val store = MemoryStore()
        val first = LinkCableFriendsController(store, "me")
        first.addFriend("bob", "Bob")
        first.sendInvite("bob")

        val second = LinkCableFriendsController(store, "me")
        assertTrue(second.friends.value.any { it.id == "bob" })
        assertEquals(1, second.invites.value.size)
    }

    @Test
    fun unavailableWhenStoreFails() {
        val store =
            object : LinkCableFriendStore {
                override fun load(): String = throw IllegalStateException("io")

                override fun save(json: String) = Unit
            }
        val controller = LinkCableFriendsController(store, "me")
        assertFalse(controller.available.value)
        try {
            controller.addFriend("bob", "Bob")
            throw AssertionError("expected unavailable")
        } catch (e: LinkCableServiceUnavailableException) {
            // expected
        }
    }
}
