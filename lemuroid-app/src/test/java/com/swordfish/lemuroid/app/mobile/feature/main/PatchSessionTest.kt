package com.swordfish.lemuroid.app.mobile.feature.main

import com.swordfish.lemuroid.lib.game.PatchSession
import com.swordfish.lemuroid.lib.library.db.entity.Game
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class PatchSessionTest {
    @Test
    fun stableSavesWithIsolatedTempFiles() {
        val dir = Files.createTempDirectory("jolven").toFile()
        try {
            val key = PatchSession.key("gba", "rom", "patch")
            val name = PatchSession.fileName("Tradução.bps", key, "gba")
            assertTrue(name.startsWith("Tradução-"))
            assertNotEquals(
                name,
                PatchSession.fileName("Tradução.bps", PatchSession.key("gba", "rom2", "patch"), "gba"),
            )
            val bytes = byteArrayOf(1, 2)
            val a = PatchSession.create(dir, name, bytes)
            val b = PatchSession.create(dir, name, bytes)
            assertNotEquals(a, b)
            PatchSession.remove(dir, a, name)
            assertFalse(PatchSession.resolve(dir, a, name)!!.exists())
            assertArrayEquals(bytes, PatchSession.resolve(dir, b, name)!!.readBytes())
            assertTrue(runCatching { PatchSession.resolve(dir, b, "../bad") }.isFailure)
            assertNull(PatchSession.resolve(dir, "content://library/rom", name))
            val game = Game(1, name, b, "Demo", "gba", null, null, 0L)
            assertEquals(name, game.saveName)
            game.saveSlot = "0123456789abcdef"
            assertNotEquals(name, game.saveName)
            assertEquals(name, game.copy().saveName)
        } finally {
            dir.deleteRecursively()
        }
    }
}
