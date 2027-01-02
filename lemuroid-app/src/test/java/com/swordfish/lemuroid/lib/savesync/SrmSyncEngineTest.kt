package com.swordfish.lemuroid.lib.savesync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SrmSyncEngineTest {
    private fun save(
        name: String,
        localModified: Long = 0L,
        remoteModified: Long = 0L,
        localSize: Long = 10L,
        lastSyncedLocal: Long = 0L,
        lastSyncedRemote: Long = 0L,
    ) = SrmSave(
        name = name,
        localModified = localModified,
        remoteModified = remoteModified,
        localSize = localSize,
        lastSyncedLocalModified = lastSyncedLocal,
        lastSyncedRemoteModified = lastSyncedRemote,
    )

    private val options = SrmSyncOptions(enabled = true)

    @Test
    fun `sync disabled by default keeps everything untouched`() {
        val plan =
            SrmSyncEngine.planSync(
                listOf(save("Game.srm", localModified = 100L)),
                listOf(save("Game.srm", remoteModified = 200L)),
                SrmSyncOptions(),
            )

        assertTrue(plan.uploads.isEmpty())
        assertTrue(plan.pulls.isEmpty())
        assertEquals(SrmAction.SKIP_DISABLED, plan.skipped["Game.srm"])
    }

    @Test
    fun `scope limits syncing to app created sram files`() {
        val local =
            listOf(
                save("Game.srm", localModified = 100L),
                save("Game.srm.bak", localModified = 100L),
                save("Game.srm.sync-conflict-abc", localModified = 100L),
                save("Game.png", localModified = 100L),
                save("saves-previous/Game.srm", localModified = 100L),
                save("save-sync-trash/Game.srm", localModified = 100L),
            )

        val plan = SrmSyncEngine.planSync(local, emptyList(), options)

        assertEquals(listOf("Game.srm"), plan.uploads)
        assertTrue(
            plan.skipped.keys.containsAll(
                listOf(
                    "Game.srm.bak",
                    "Game.srm.sync-conflict-abc",
                    "Game.png",
                    "saves-previous/Game.srm",
                    "save-sync-trash/Game.srm",
                ),
            ),
        )
        assertEquals(SrmAction.SKIP_PRIVATE, plan.skipped["saves-previous/Game.srm"])
    }

    @Test
    fun `local newer uploads and remote newer pulls`() {
        val localOnly =
            SrmSyncEngine.planSync(
                listOf(save("Game.srm", localModified = 200L)),
                emptyList(),
                options,
            )
        assertEquals(listOf("Game.srm"), localOnly.uploads)

        val remoteOnly =
            SrmSyncEngine.planSync(
                emptyList(),
                listOf(save("Game.srm", remoteModified = 200L)),
                options,
            )
        assertEquals(listOf("Game.srm"), remoteOnly.pulls)
    }

    @Test
    fun `both sides changed is a conflict and writes nothing`() {
        val plan =
            SrmSyncEngine.planSync(
                listOf(save("Game.srm", localModified = 200L, lastSyncedLocal = 100L)),
                listOf(save("Game.srm", remoteModified = 300L, lastSyncedRemote = 100L)),
                options,
            )

        assertTrue(plan.uploads.isEmpty())
        assertTrue(plan.pulls.isEmpty())
        assertEquals(listOf("Game.srm"), plan.conflicts)
        assertEquals(SrmAction.CONFLICT, plan.skipped["Game.srm"])
    }

    @Test
    fun `exit sync never pulls a newer remote and skips conflicts`() {
        val plan =
            SrmSyncEngine.planUploadOnExit(
                listOf(
                    save("Local.srm", localModified = 300L, lastSyncedLocal = 100L),
                    save(
                        "Remote.srm",
                        localModified = 100L,
                        remoteModified = 300L,
                        lastSyncedLocal = 100L,
                        lastSyncedRemote = 100L,
                    ),
                    save(
                        "Conflict.srm",
                        localModified = 300L,
                        remoteModified = 400L,
                        lastSyncedLocal = 100L,
                        lastSyncedRemote = 100L,
                    ),
                ),
                listOf(
                    save("Remote.srm", remoteModified = 300L),
                    save("Conflict.srm", remoteModified = 400L),
                ),
                options,
            )

        assertEquals(listOf("Local.srm"), plan.uploads)
        assertTrue(plan.pulls.isEmpty())
        assertEquals(listOf("Conflict.srm"), plan.conflicts)
        assertEquals(SrmAction.UNCHANGED, plan.skipped["Remote.srm"])
    }

    @Test
    fun `version check reports the newest side and conflicts`() {
        val conflict =
            save(
                "Game.srm",
                localModified = 200L,
                remoteModified = 300L,
                lastSyncedLocal = 100L,
                lastSyncedRemote = 100L,
            )
        assertEquals(SrmVersionCheck.CONFLICT, SrmSyncEngine.versionCheck(conflict, options))
        assertEquals(
            SrmVersionCheck.LOCAL_NEWER,
            SrmSyncEngine.versionCheck(save("Game.srm", localModified = 200L), options),
        )
        assertEquals(
            SrmVersionCheck.REMOTE_NEWER,
            SrmSyncEngine.versionCheck(save("Game.srm", remoteModified = 300L), options),
        )
        assertEquals(SrmVersionCheck.UP_TO_DATE, SrmSyncEngine.versionCheck(save("Game.srm"), options))
        assertEquals(SrmVersionCheck.DISABLED, SrmSyncEngine.versionCheck(save("Game.srm"), SrmSyncOptions()))
    }

    @Test
    fun `blank saves are never uploaded or pulled`() {
        val plan =
            SrmSyncEngine.planSync(
                listOf(save("Game.srm", localModified = 0L, localSize = 0L)),
                emptyList(),
                options,
            )

        assertTrue(plan.uploads.isEmpty())
        assertEquals(SrmAction.SKIP_BLANK, plan.skipped["Game.srm"])
    }
}
