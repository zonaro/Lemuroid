package com.swordfish.lemuroid.lib.game

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class LocalCableSeparationTest {
    private fun gbRom(size: Int = 32768): ByteArray {
        val rom = ByteArray(size) { 0 }
        "TEST".toByteArray(Charsets.US_ASCII).copyInto(rom, 0x134)
        var check = 0
        for (i in 0x134..0x14c) check = check - rom[i] - 1
        rom[0x14d] = check.toByte()
        return rom
    }

    @Test
    fun localCableWorksWhileFriendServiceUnavailable() {
        val rom = gbRom()
        val friends = LinkCableFriendService()
        friends.available = false
        try {
            friends.addFriend("x", "X")
            throw AssertionError("expected friend service unavailable")
        } catch (e: LinkCableServiceUnavailableException) {
            // expected
        }

        // The local cable serialization path is independent and still works.
        LocalCable.validate(rom)
        val packed = LocalCable.packRoms(rom, rom)
        assertEquals(8 + 2 * rom.size, packed.size)
        assertArrayEquals(rom, packed.copyOfRange(8, 8 + rom.size))
        assertNotNull(LocalCable.sessionId)
    }
}
