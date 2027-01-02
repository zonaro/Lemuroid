package com.swordfish.lemuroid.lib.library

import com.swordfish.lemuroid.lib.library.db.entity.Game
import com.swordfish.lemuroid.lib.storage.local.GameCacheUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class Pico8MulticartTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun exactFolderNameTakesPrecedenceOverZeroRegardlessOfScanOrder() {
        val names = listOf("orbit_0.p8", "ORBIT_menu.P8.PNG", "Orbit.p8.png", "orbit_1.p8")
        for (order in listOf(names, names.reversed())) {
            val games = merge("/games/Orbit", order)
            assertEquals(setOf("Orbit.p8.png"), games.keys)
            assertEquals(setOf("orbit_0.p8", "ORBIT_menu.P8.PNG", "orbit_1.p8"), games.getValue("Orbit.p8.png").toSet())
        }
    }

    @Test
    fun zeroStartsTheNumberedSetAndIncludesScriptsWithTheirOriginalNames() {
        val games =
            merge(
                "/tree/primary:My_Game/document/primary:My_Game",
                listOf("my_game_2.p8.png", "HUD.lua", "my_game_0.P8", "my_game_1.p8", "main.LUA"),
            )
        assertEquals(setOf("my_game_0.P8"), games.keys)
        assertEquals(setOf("my_game_1.p8", "my_game_2.p8.png", "HUD.lua", "main.LUA"), games.values.single().toSet())
    }

    @Test
    fun independentGamesSimilarNamesAndOrdinaryImagesStaySeparate() {
        val others = listOf("orbit2.p8", "orbits.p8.png", "other_game.p8", "orbit_2.png", "orbit_3.nes")
        val games = merge("/games/orbit", others + listOf("orbit.p8", "orbit_level.p8.png"))
        assertEquals(others.toSet() + "orbit.p8", games.keys)
        assertEquals(listOf("orbit_level.p8.png"), games.getValue("orbit.p8"))
        others.forEach { assertTrue(games.getValue(it).isEmpty()) }
    }

    @Test
    fun noEntryPointOrAmbiguousEntryPointsLeaveEveryCartVisible() {
        val parts = listOf("orbit_1.p8", "orbit_2.p8")
        val ambiguous = listOf(listOf("orbit.p8", "orbit.p8.png"), listOf("orbit_0.p8", "orbit_0.p8.png"))
        for (starts in listOf(emptyList<String>()) + ambiguous) {
            val names = parts + starts
            assertEquals(names.toSet(), merge("/games/orbit", names).keys)
        }
        val names = parts + "orbit.p8"
        assertEquals(names.toSet(), merge(null, names).keys)
    }

    @Test
    fun sharedFolderAllowsSwitchingBetweenNamedPartsWithoutHidingGames() {
        val names = listOf("Orbit-Part1.p8", "orbit-part2.p8.png", "orbiter.p8", "other.p8")
        val games = merge("/games/pico8", names)
        assertEquals(names.toSet(), games.keys)
        assertEquals(listOf(names[1]), games.getValue(names[0]))
        assertEquals(listOf(names[0]), games.getValue(names[1]))
        assertTrue(games.getValue("other.p8").isEmpty())
    }

    @Test
    fun switchingBackAndForthUsesOnlyTheFilesStagedForThisGame() {
        val source = temp.newFolder("flight")
        File(source, "flight_0.p8").writeText("load(\"flight_1.p8\")")
        File(source, "flight_1.p8").writeText("load(\"flight_0.p8\")")
        File(source, "other.p8").writeText("cls(3)")
        val games = merge(source.path, source.list()!!.toList())
        val game = game(37)
        val cache = File(temp.root, GameCacheUtils.cachePath("saf", game)).apply { mkdirs() }
        val initial = game.fileName
        (listOf(initial) + games.getValue(initial)).forEach { name ->
            File(source, name).copyTo(File(cache, name))
        }

        fun next(cart: File) = File(cart.parentFile, cart.readText().substringAfter('"').substringBefore('"'))
        val start = File(cache, initial)
        assertEquals("flight_1.p8", next(start).name)
        assertEquals(start, next(next(start)))
        assertFalse(File(cache, "other.p8").exists())
        assertEquals(setOf(initial, "other.p8"), games.keys)
        assertEquals("saf/pico8/37", GameCacheUtils.cachePath("saf", game))
        assertEquals("saf/pico8/38", GameCacheUtils.cachePath("saf", game(38)))
    }

    @Test
    fun pathLikeDisplayNamesAreNeverStagedAsCompanions() {
        val names = listOf("orbit.p8", "orbit_1.p8", "../bad.lua", "orbit_../bad.p8", "dir\\bad.lua")
        assertEquals(listOf("orbit_1.p8"), merge("/games/orbit", names).getValue("orbit.p8"))
    }

    @Test
    fun unrelatedDiscGroupsRemainIntact() {
        val files = mutableMapOf("disc.cue" to listOf("track.bin"), "main.lua" to emptyList())
        Pico8Multicart.merge(files, { it }, { "/games/disc/$it" })
        assertEquals(mapOf("disc.cue" to listOf("track.bin"), "main.lua" to emptyList()), files)
    }

    private fun merge(
        folder: String?,
        names: List<String>,
    ): Map<String, List<String>> {
        val files = names.associateWith { emptyList<String>() }.toMutableMap()
        Pico8Multicart.merge(files, { it }, { name -> folder?.let { "$it/$name" } })
        return files
    }

    private fun game(id: Int) =
        Game(
            id = id,
            fileName = "flight_0.p8",
            fileUri = "content://games/$id/flight_0.p8",
            title = "Flight",
            systemId = "pico8",
            developer = null,
            coverFrontUrl = null,
            lastIndexedAt = 0,
        )
}
