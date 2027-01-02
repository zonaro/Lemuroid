package com.swordfish.lemuroid.app.shared.game.netplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InviteTest {
    @Test
    fun endpointAndCode() {
        assertEquals("example.org" to 55436, Invite.endpoint("example.org"))
        assertEquals("relay.example.org" to 8443, Invite.endpoint("relay.example.org:8443"))
        listOf("http://host", "host:0", "host:65536", "a@host", "example.org/foo", ".host", "-host").forEach {
            assertNull(Invite.endpoint(it))
        }
        assertEquals("jolven.redclaw.com.br" to 55436, Invite.endpoint(Invite.DEFAULT_URL))
        assertEquals(Invite.endpoint(Invite.DEFAULT_URL), Invite.endpoint("jolven.redclaw.com.br/relay"))
        assertNull(Invite.endpoint("https://other.test/relay"))
        assertTrue(Invite.valid(Invite.newCode()))
        assertFalse(Invite.valid("short"))
    }
}
