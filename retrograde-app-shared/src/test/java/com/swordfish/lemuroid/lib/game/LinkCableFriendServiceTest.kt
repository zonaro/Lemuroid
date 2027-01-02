package com.swordfish.lemuroid.lib.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkCableFriendServiceTest {
    @Test
    fun consentPairing() {
        val svc = LinkCableFriendService()
        assertTrue(svc.requestPairing("token-1"))
        assertTrue(svc.confirmPairing("token-1", "friend-a", "Alice"))
        assertTrue(svc.isFriend("friend-a"))
        assertFalse(svc.confirmPairing("token-1", "x", "X")) // token consumed
    }

    @Test
    fun addAndRemoveFriends() {
        val svc = LinkCableFriendService()
        svc.addFriend("f1", "Bob")
        assertTrue(svc.isFriend("f1"))
        assertEquals(1, svc.friends().size)
        assertTrue(svc.removeFriend("f1"))
        assertFalse(svc.isFriend("f1"))
        assertFalse(svc.removeFriend("f1"))
    }

    @Test
    fun inviteAcceptDeclineCancel() {
        val svc = LinkCableFriendService()
        val invite = svc.sendInvite("alice", "bob")
        assertEquals(InviteStatus.PENDING, invite.status)
        val accepted = svc.acceptInvite(invite.id)
        assertEquals(InviteStatus.ACCEPTED, accepted?.status)

        val invite2 = svc.sendInvite("alice", "carol")
        assertEquals(InviteStatus.DECLINED, svc.declineInvite(invite2.id)?.status)

        val invite3 = svc.sendInvite("alice", "dave")
        assertEquals(InviteStatus.CANCELLED, svc.cancelInvite(invite3.id)?.status)
    }

    @Test
    fun serviceUnavailable() {
        val svc = LinkCableFriendService()
        svc.addFriend("before", "Before")
        svc.available = false
        try {
            svc.sendInvite("alice", "bob")
            throw AssertionError("expected unavailable")
        } catch (e: LinkCableServiceUnavailableException) {
            // ok
        }
        assertEquals(listOf("before"), svc.friends().map { it.id })
    }

    @Test
    fun localIndependence() {
        val svc = LinkCableFriendService()
        val local = LinkCableFriendService()
        svc.available = false
        try {
            svc.addFriend("x", "X")
            throw AssertionError("expected unavailable")
        } catch (e: LinkCableServiceUnavailableException) {
            // ok
        }
        local.addFriend("y", "Y")
        assertTrue(local.isFriend("y"))
        assertFalse(svc.isFriend("y"))
    }

    @Test
    fun persistsAcrossInstances() {
        var stored: String? = null
        val svc = LinkCableFriendService(loadState = { stored }, saveState = { stored = it })
        svc.addFriend("f1", "Bob")
        val invite = svc.sendInvite("alice", "bob")
        svc.acceptInvite(invite.id)

        val reloaded = LinkCableFriendService(loadState = { stored })
        assertTrue(reloaded.isFriend("f1"))
        assertEquals(InviteStatus.ACCEPTED, reloaded.invites().single().status)
    }

    @Test
    fun ignoresCorruptState() {
        val svc = LinkCableFriendService(loadState = { "not json" })
        assertTrue(svc.friends().isEmpty())
    }
}
