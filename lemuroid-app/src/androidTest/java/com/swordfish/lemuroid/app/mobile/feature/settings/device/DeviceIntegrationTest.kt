package com.swordfish.lemuroid.app.mobile.feature.settings.device

import android.content.Intent
import android.provider.Settings
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.swordfish.lemuroid.common.kotlin.committedSaveInfo
import com.swordfish.lemuroid.common.kotlin.readBytesUncompressedAtomic
import com.swordfish.lemuroid.common.kotlin.readCommittedSave
import com.swordfish.lemuroid.common.kotlin.writeBytesCompressedAtomic
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DeviceIntegrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext

    @Test
    fun deviceGateAndNativeShortcut() {
        val detector = DeviceSettingsDetector()
        val model = DeviceSettingsViewModel(app, detector)
        val expected = InstrumentationRegistry.getArguments().getString("expectCleanRom")
        if (expected != null) assertEquals(expected.toBoolean(), model.isSupported)
        model.refresh()
        if (!model.isSupported) {
            assertTrue(model.values.value.isEmpty())
            assertFalse(model.canWriteSystemSettings())
            assertFalse(model.toggle(DRIVING_MODE, "0"))
            var called = false
            app.openCleanRom { called = true }
            assertFalse(called)
            Log.i("JolvenTest", "Non-GPD: settings and shortcut disabled")
            return
        }
        assertEquals(13, model.values.value.size)
        assertEquals(Settings.System.canWrite(app), model.canWriteSystemSettings())
        val readable =
            model.values.value
                .values
                .count { it != null }
        Log.i(
            "JolvenTest",
            "CleanROM: readable=$readable, resolves=${app.cleanRomAvailable()}",
        )
        var launched = false
        instrumentation.runOnMainSync {
            app.openCleanRom { intent ->
                app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                launched = intent.action != Settings.ACTION_SETTINGS
            }
        }
        assertTrue("Only generic Android settings available", launched)
    }

    @Test
    fun refusesWriteWithoutPermission() {
        val model = DeviceSettingsViewModel(app, DeviceSettingsDetector())
        if (!model.isSupported) {
            assertFalse(model.canWriteSystemSettings())
            return
        }
        if (model.canWriteSystemSettings()) {
            // Com a permissão concedida, a gravação é feita pelo próprio app. O teste de
            // instrumentação roda no processo do runner, então a lógica de escrita é
            // validada em DeviceSettingsWriteTest com leituras/escritas controladas.
            Log.i("JolvenTest", "WRITE_SETTINGS granted; write logic covered by unit test")
            return
        }
        for (key in listOf(DRIVING_MODE, "hdmi_enable_status")) {
            val original = Settings.System.getString(app.contentResolver, key) ?: continue
            if (isSwitch(key, original)) {
                assertFalse("write must be refused without WRITE_SETTINGS: $key", model.toggle(key, original))
                assertEquals(original, Settings.System.getString(app.contentResolver, key))
            }
        }
    }

    @Test
    fun recoveryAfterInterruptedWrite() {
        val folder = File(app.cacheDir, "recovery-test-" + System.nanoTime())
        assertTrue(folder.mkdir())
        try {
            val sram = File(folder, "test.srm")
            val data = byteArrayOf(4, 8, 15, 16, 23, 42)
            File(folder, "test.srm.bak").writeBytes(data)
            assertArrayEquals(data, sram.readCommittedSave())
            assertTrue(sram.committedSaveInfo().first)
            val slot = File(folder, "test.slot1")
            slot.writeBytesCompressedAtomic(data)
            assertTrue(slot.renameTo(File(folder, "test.slot1.bak")))
            slot.writeBytes(byteArrayOf(0))
            assertTrue(slot.committedSaveInfo().first)
            assertArrayEquals(data, slot.readBytesUncompressedAtomic())
        } finally {
            folder.deleteRecursively()
        }
    }
}
