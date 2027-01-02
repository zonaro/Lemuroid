package com.swordfish.lemuroid.app.shared.savesync

import android.content.Context
import android.content.ContextWrapper
import androidx.core.content.edit
import androidx.test.platform.app.InstrumentationRegistry
import com.swordfish.lemuroid.lib.storage.smb.SmbConfig
import com.swordfish.lemuroid.lib.storage.smb.SmbConfigStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SmbSaveConsentTest {
    @Test
    fun indexingIsNotConsentAndChangingTheShareRequiresANewOptIn() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "smb-test-${UUID.randomUUID()}"
        val preferenceFiles = mutableSetOf<String>()
        val context =
            object : ContextWrapper(app) {
                override fun getApplicationContext(): Context = this

                override fun getSharedPreferences(
                    name: String,
                    mode: Int,
                ) = app.getSharedPreferences("$prefix-$name".also { preferenceFiles.add(it) }, mode)
            }
        val store = SmbConfigStore(context)
        val share = SmbConfig("Test NAS", "127.0.0.1", "/games/roms", false, "", "")
        try {
            store.save(share)
            store.librarySource = SmbConfigStore.LibrarySource.SMB
            assertFalse(store.saveSyncEnabled)
            assertEquals("Test NAS", store.saveSyncLabel)
            store.saveSyncPreferences.edit {
                putBoolean(SmbConfigStore.KEY_SAVE_SYNC, true)
                putString("saves/quest.srm", "common version")
            }
            store.save(share)
            assertTrue(SmbConfigStore(context).saveSyncEnabled)
            val oldProfile = store.saveSyncPreferences
            store.save(share.copy(path = "/games/other"))
            assertTrue(oldProfile.all.isEmpty())
            oldProfile.edit {
                putBoolean(SmbConfigStore.KEY_SAVE_SYNC, true)
                putString("saves/quest.srm", "late worker")
            }
            assertFalse(store.saveSyncEnabled)
            assertFalse(store.saveSyncPreferences.contains("saves/quest.srm"))
            store.saveSyncPreferences.edit { putBoolean(SmbConfigStore.KEY_SAVE_SYNC, true) }
            assertFalse(store.isSaveSyncEnabledFor(oldProfile))
            assertTrue(store.isSaveSyncEnabledFor(SmbConfigStore(context).saveSyncPreferences))
            store.forget()
            assertFalse(store.saveSyncEnabled)
            assertNull(store.saveSyncLabel)
            assertTrue(store.saveSyncPreferences.all.isEmpty())
        } finally {
            preferenceFiles.forEach { app.deleteSharedPreferences(it) }
        }
    }
}
