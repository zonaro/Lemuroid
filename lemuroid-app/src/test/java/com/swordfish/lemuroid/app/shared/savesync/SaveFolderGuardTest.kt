package com.swordfish.lemuroid.app.shared.savesync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SaveFolderGuardTest {
    @Test
    fun `waiting on the first sync checks again before starting with the synced saves`() =
        runBlocking {
            val events = mutableListOf<String>()
            var empty = true
            val launch =
                checkSaveFolderBeforePlay(
                    isEmpty = {
                        events += "check"
                        empty
                    },
                    choose = {
                        assertEquals(SaveFolderWarning.EMPTY, it)
                        events += "warn"
                        SaveFolderChoice.WAIT
                    },
                    waitForRetry = {
                        events += "wait"
                        empty = false
                        true
                    },
                )
            assertEquals(listOf("check", "warn", "wait", "check"), events)
            assertEquals(SaveFolderLaunch.NORMAL, launch)
        }

    @Test
    fun `waiting on a still empty folder warns again before launching`() =
        runBlocking {
            val events = mutableListOf<String>()
            val launch =
                checkSaveFolderBeforePlay(
                    isEmpty = {
                        events += "check"
                        true
                    },
                    choose = {
                        events += "warn"
                        if (events.count { it == "warn" } == 1) SaveFolderChoice.WAIT else SaveFolderChoice.PLAY
                    },
                    waitForRetry = {
                        events += "wait"
                        true
                    },
                )
            assertEquals(listOf("check", "warn", "wait", "check", "warn"), events)
            assertEquals(SaveFolderLaunch.LOCAL_ONLY, launch)
        }

    @Test
    fun `a populated folder starts without prompting`() =
        runBlocking {
            val launch =
                checkSaveFolderBeforePlay(
                    isEmpty = { false },
                    choose = { error("Unexpected warning") },
                    waitForRetry = { error("Unexpected wait") },
                )
            assertEquals(SaveFolderLaunch.NORMAL, launch)
        }

    @Test
    fun `retry after access denial reads again and still warns if the folder is empty`() =
        runBlocking {
            val warnings = mutableListOf<SaveFolderWarning>()
            val launch =
                checkSaveFolderBeforePlay(
                    isEmpty = {
                        if (warnings.isEmpty()) throw SecurityException("Permission revoked")
                        true
                    },
                    choose = {
                        warnings += it
                        if (warnings.size == 1) SaveFolderChoice.RETRY else SaveFolderChoice.PLAY
                    },
                    waitForRetry = { error("Retry should be immediate") },
                )
            assertEquals(listOf(SaveFolderWarning.UNAVAILABLE, SaveFolderWarning.EMPTY), warnings)
            assertEquals(SaveFolderLaunch.LOCAL_ONLY, launch)
        }

    @Test
    fun `a failed provider query offers local play without treating the folder as empty`() =
        runBlocking {
            val launch =
                checkSaveFolderBeforePlay(
                    isEmpty = { error("Unable to list sync directory") },
                    choose = {
                        assertEquals(SaveFolderWarning.UNAVAILABLE, it)
                        SaveFolderChoice.PLAY
                    },
                    waitForRetry = { error("Unexpected wait") },
                )
            assertEquals(SaveFolderLaunch.LOCAL_ONLY, launch)
        }

    @Test
    fun `dismissing the warning or cancelling a wait never launches the game`() =
        runBlocking {
            for (choice in listOf(SaveFolderChoice.CANCEL, SaveFolderChoice.WAIT)) {
                var checks = 0
                val launch =
                    checkSaveFolderBeforePlay(
                        isEmpty = { ++checks == 1 },
                        choose = { choice },
                        waitForRetry = { false },
                    )
                assertEquals(SaveFolderLaunch.CANCEL, launch)
                assertEquals(1, checks)
            }
        }

    @Test(expected = CancellationException::class)
    fun `activity cancellation is never reported as a folder error`() {
        runBlocking {
            checkSaveFolderBeforePlay(
                isEmpty = { throw CancellationException() },
                choose = { error("Unexpected warning") },
                waitForRetry = { error("Unexpected wait") },
            )
        }
    }
}
