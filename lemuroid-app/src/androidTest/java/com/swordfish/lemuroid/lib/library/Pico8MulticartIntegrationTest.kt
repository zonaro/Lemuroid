package com.swordfish.lemuroid.lib.library

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.util.Log
import androidx.core.content.FileProvider
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.swordfish.lemuroid.lib.bios.BiosManager
import com.swordfish.lemuroid.lib.library.covers.CustomCoverManager
import com.swordfish.lemuroid.lib.library.db.RetrogradeDatabase
import com.swordfish.lemuroid.lib.library.metadata.GameMetadata
import com.swordfish.lemuroid.lib.library.metadata.GameMetadataProvider
import com.swordfish.lemuroid.lib.storage.BaseStorageFile
import com.swordfish.lemuroid.lib.storage.DirectoriesManager
import com.swordfish.lemuroid.lib.storage.RomFiles
import com.swordfish.lemuroid.lib.storage.StorageFile
import com.swordfish.lemuroid.lib.storage.StorageProvider
import com.swordfish.lemuroid.lib.storage.StorageProviderRegistry
import com.swordfish.lemuroid.lib.storage.local.StorageAccessFrameworkProvider
import com.swordfish.libretrodroid.LibretroDroid
import dagger.Lazy
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID

class Pico8MulticartIntegrationTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun scanRescanStageAndSwitch() =
        runBlocking {
            assumeTrue(android.os.Process.is64Bit())
            val root = File(app.cacheDir, "shared-game/pico8-${UUID.randomUUID()}").apply { mkdirs() }
            val prefs = app.getSharedPreferences(root.name, Context.MODE_PRIVATE)
            prefs.edit().putBoolean("smb", false).apply()
            val context =
                object : ContextWrapper(app) {
                    override fun getCacheDir() = File(root, "cache").apply { mkdirs() }

                    override fun getFilesDir() = File(root, "files").apply { mkdirs() }

                    override fun getSharedPreferences(
                        name: String,
                        mode: Int,
                    ) = prefs
                }
            val db = Room.inMemoryDatabaseBuilder(app, RetrogradeDatabase::class.java).build()
            try {
                val folder = File(root, "Flight").apply { mkdirs() }
                val header = "pico-8 cartridge // http://www.pico-8.com\nversion 29\n__lua__\n"
                File(folder, "flight_0.p8").writeText(header + lua(8, "flight_1.p8"))
                pngCart(File(folder, "flight_1.p8.png"), lua(11, "flight_2.p8"))
                File(folder, "flight_2.p8").writeText(header + "#include blue.lua\n")
                File(folder, "blue.lua").writeText(lua(12, null))
                File(folder, "flight2.p8").writeText(header + lua(10, null))
                val files =
                    folder.listFiles()!!.sortedByDescending { it.name }.map {
                        val uri = FileProvider.getUriForFile(app, app.packageName + ".explorer", it)
                        BaseStorageFile(it.name, it.length(), uri, uri.path)
                    }
                var hasStart = false
                val provider =
                    object : StorageProvider by StorageAccessFrameworkProvider(context) {
                        override fun listBaseStorageFiles() =
                            flowOf(files.filter { hasStart || it.name != "flight_0.p8" })
                    }
                val lookups = mutableListOf<String>()
                val metadata =
                    object : GameMetadataProvider {
                        override suspend fun retrieveMetadata(storageFile: StorageFile): GameMetadata {
                            lookups += storageFile.name
                            return GameMetadata(storageFile.extensionlessName, "pico8", storageFile.name, null, null)
                        }
                    }
                val library =
                    LemuroidLibrary(
                        context,
                        db,
                        Lazy { StorageProviderRegistry(context, setOf(provider)) },
                        Lazy { metadata },
                        BiosManager(DirectoriesManager(context)),
                        CustomCoverManager(context),
                    )
                assertEquals(3, library.indexLibrary().last().gamesFound)
                val independent = db.gameDao().selectByFileName("flight2.p8").single()
                db.gameDao().update(independent.copy(isFavorite = true))
                lookups.clear()
                hasStart = true
                repeat(2) { assertEquals(2, library.indexLibrary().last().gamesFound) }
                assertEquals(listOf("flight_0.p8"), lookups)
                assertTrue(requireNotNull(db.gameDao().selectById(independent.id)).isFavorite)
                val initial = db.gameDao().selectByFileName("flight_0.p8").single()
                assertEquals("flight_0", initial.title)
                assertTrue(db.gameDao().selectByFileName("flight_1.p8.png").isEmpty())
                val auxiliary = db.dataFileDao().selectDataFilesForGame(initial.id)
                assertEquals(
                    listOf("blue.lua", "flight_1.p8.png", "flight_2.p8"),
                    auxiliary.map { it.fileName }.sorted(),
                )
                val config = GameSystem.findById(initial.systemId).systemCoreConfigs.single()
                val roms = library.getGameFiles(initial, auxiliary, config.supportsLibretroVFS)
                val staged = (roms as RomFiles.Standard).files
                assertEquals(initial.fileName, staged.first().name)
                assertEquals(1, staged.map { it.parentFile }.distinct().size)
                assertTrue(staged.all { it.readBytes().contentEquals(File(folder, it.name).readBytes()) })
                assertEquals(
                    staged.map { it.name }.toSet(),
                    staged
                        .first()
                        .parentFile!!
                        .list()!!
                        .toSet(),
                )
                Log.i("Jolven42", "3 scans, new metadata=$lookups staged=${staged.map { it.name }}")
                folder.deleteRecursively()
                verifyFrames(staged.first(), root, config.coreID.libretroFileName)
            } finally {
                db.close()
                root.deleteRecursively()
                app.deleteSharedPreferences(root.name)
            }
        }

    private fun lua(
        color: Int,
        target: String?,
    ) = "t=0\nfunction _draw()\ncls($color)\nt+=1\n" +
        (target?.let { "if t==12 then load(\"$it\") end\n" } ?: "") + "end\n"

    private fun pngCart(
        output: File,
        lua: String,
    ) {
        val data = ByteArray(160 * 205)
        lua.toByteArray().copyInto(data, 0x4300)
        data[0x8000] = 29
        val pixels =
            IntArray(data.size) {
                val b = data[it].toInt() and 255
                Color.argb(252 + (b shr 6), (b shr 4) and 3, (b shr 2) and 3, b and 3)
            }
        val image = Bitmap.createBitmap(pixels, 160, 205, Bitmap.Config.ARGB_8888)
        output.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        image.recycle()
    }

    private fun verifyFrames(
        initial: File,
        root: File,
        coreName: String,
    ) {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(EGL14.eglInitialize(display, IntArray(2), 0, IntArray(2), 0))
        val attributes =
            intArrayOf(
                EGL14.EGL_SURFACE_TYPE,
                EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RENDERABLE_TYPE,
                EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_RED_SIZE,
                8,
                EGL14.EGL_GREEN_SIZE,
                8,
                EGL14.EGL_BLUE_SIZE,
                8,
                EGL14.EGL_NONE,
            )
        val configs = arrayOfNulls<EGLConfig>(1)
        check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, IntArray(1), 0))
        val config = requireNotNull(configs.single())
        val context =
            EGL14.eglCreateContext(
                display,
                config,
                EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
                0,
            )
        val surface =
            EGL14.eglCreatePbufferSurface(
                display,
                config,
                intArrayOf(EGL14.EGL_WIDTH, 128, EGL14.EGL_HEIGHT, 128, EGL14.EGL_NONE),
                0,
            )
        check(EGL14.eglMakeCurrent(display, surface, surface, context))
        try {
            val core = File(app.applicationInfo.nativeLibraryDir, coreName)
            check(core.isFile)
            Fake08Probe.create(core.path, root.path)
            LibretroDroid.setAudioEnabled(false)
            LibretroDroid.loadGameFromPath(initial.path)
            LibretroDroid.onContextCreated()
            LibretroDroid.onSurfaceChanged(128, 128)
            LibretroDroid.resume()
            val seen = mutableListOf<String>()
            val pixel = ByteBuffer.allocateDirect(4)
            try {
                for (frame in 1..160) {
                    if (!LibretroDroid.step { _, _, _ -> }) continue
                    GLES20.glReadPixels(64, 64, 1, 1, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixel)
                    val rgb = (0..2).map { pixel.get(it).toInt() and 255 }
                    val color =
                        when {
                            rgb[0] > 200 && rgb[1] < 60 && rgb[2] in 40..115 -> "red"
                            rgb[0] < 50 && rgb[1] > 175 && rgb[2] < 110 -> "green"
                            rgb[0] < 80 && rgb[1] in 115..200 && rgb[2] > 205 -> "blue"
                            else -> null
                        }
                    if (color != null && seen.lastOrNull() != color) {
                        Log.i("Jolven42", "frame=$frame rgb=$rgb color=$color")
                        seen += color
                    }
                    if (seen.size == 3) break
                }
                assertEquals(listOf("red", "green", "blue"), seen)
            } finally {
                LibretroDroid.pause()
                LibretroDroid.destroy()
            }
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
        }
    }
}
