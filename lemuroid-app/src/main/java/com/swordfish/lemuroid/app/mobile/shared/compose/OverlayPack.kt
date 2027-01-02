package com.swordfish.lemuroid.app.mobile.shared.compose

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlin.math.abs

internal data class Hit(
    val keys: String,
    val x: Float,
    val y: Float,
    val rx: Float,
    val ry: Float,
    val radial: Boolean,
    val image: String?,
) {
    fun contains(
        px: Float,
        py: Float,
    ): Boolean {
        val dx = (px - x) / rx
        val dy = (py - y) / ry
        return if (radial) dx * dx + dy * dy <= 1 else abs(dx) <= 1 && abs(dy) <= 1
    }
}

internal data class OverlayPage(
    val name: String,
    val image: String?,
    val hits: List<Hit>,
)

internal object OverlayZip {
    fun read(input: InputStream): Map<String, ByteArray> {
        val files = mutableMapOf<String, ByteArray>()
        val buffer = ByteArray(16384)
        var remaining = 20 * 1024 * 1024
        var count = 0
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(++count <= 256)
                val path = entry.name.removePrefix("./").trimEnd('/')
                require(
                    path.length in 1..240 &&
                        '\\' !in path &&
                        ':' !in path &&
                        '\u0000' !in path &&
                        path.split('/').none { it == "." || it == ".." || it.isBlank() },
                )
                require(path !in files)
                val bytes = ByteArrayOutputStream()
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    remaining -= n
                    require(remaining >= 0)
                    bytes.write(buffer, 0, n)
                }
                if (!entry.isDirectory && (path.endsWith(".cfg", true) || path.endsWith(".png", true))) {
                    files[path] = bytes.toByteArray()
                }
            }
        }
        return files
    }

    fun pages(
        files: Map<String, ByteArray>,
        dimensions: (String) -> Pair<Int, Int>,
    ): List<OverlayPage> {
        val cfg = files.keys.single { it.endsWith(".cfg", true) }
        val folder = cfg.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val text = files.getValue(cfg).also { require(it.size <= 262144) }.decodeToString(throwOnInvalidSequence = true)
        val pairs =
            text
                .lineSequence()
                .map { it.substringBefore('#').trim() }
                .filter { '=' in it }
                .associate {
                    it
                        .substringBefore(
                            '=',
                        ).trim() to it.substringAfter('=').trim().trim('"')
                }

        fun image(key: String): String? =
            pairs[key]?.takeIf { it.isNotBlank() }?.let {
                val path = folder + it.removePrefix("./")
                require(path.endsWith(".png", true) && path in files)
                path
            }
        val count = pairs.getValue("overlays").toInt()
        require(count in 1..16)
        return (0 until count)
            .map { i ->
                val prefix = "overlay$i"
                val bg = image("${prefix}_overlay")
                val size = bg?.let(dimensions)
                val number = pairs.getValue("${prefix}_descs").toInt()
                require(number in 0..128)
                val hits =
                    (0 until number).map { j ->
                        val key = "${prefix}_desc$j"
                        val fields = pairs.getValue(key).split(',').map { it.trim() }
                        require(fields.size >= 6 && fields[3] in listOf("rect", "radial"))
                        val normalized = (pairs["${key}_normalized"] ?: pairs["${prefix}_normalized"]).toBoolean()

                        fun coord(
                            k: Int,
                            horizontal: Boolean,
                        ): Float {
                            val divisor =
                                if (normalized) {
                                    1
                                } else if (horizontal) {
                                    requireNotNull(size).first
                                } else {
                                    requireNotNull(size).second
                                }
                            return (fields[k].toFloat() / divisor).also { require(it in 0f..1f && (k < 4 || it > 0f)) }
                        }
                        Hit(
                            fields[0],
                            coord(1, true),
                            coord(2, false),
                            coord(4, true),
                            coord(5, false),
                            fields[3] == "radial",
                            image("${key}_overlay"),
                        )
                    }
                OverlayPage(pairs["${prefix}_name"] ?: "Layout ${i + 1}", bg, hits)
            }.filter { page ->
                page.hits.any { h -> h.keys.split('|').any { it in buttons || it == "dpad_area" } } &&
                    (page.image != null || page.hits.any { it.image != null })
            }.also { require(it.isNotEmpty()) }
    }

    val buttons =
        mapOf(
            "a" to KeyEvent.KEYCODE_BUTTON_A,
            "b" to KeyEvent.KEYCODE_BUTTON_B,
            "x" to KeyEvent.KEYCODE_BUTTON_X,
            "y" to KeyEvent.KEYCODE_BUTTON_Y,
            "l" to KeyEvent.KEYCODE_BUTTON_L1,
            "r" to KeyEvent.KEYCODE_BUTTON_R1,
            "l2" to KeyEvent.KEYCODE_BUTTON_L2,
            "r2" to KeyEvent.KEYCODE_BUTTON_R2,
            "l3" to KeyEvent.KEYCODE_BUTTON_THUMBL,
            "r3" to KeyEvent.KEYCODE_BUTTON_THUMBR,
            "start" to KeyEvent.KEYCODE_BUTTON_START,
            "select" to KeyEvent.KEYCODE_BUTTON_SELECT,
            "menu_toggle" to KeyEvent.KEYCODE_BUTTON_MODE,
            "left" to KeyEvent.KEYCODE_DPAD_LEFT,
            "right" to KeyEvent.KEYCODE_DPAD_RIGHT,
            "up" to KeyEvent.KEYCODE_DPAD_UP,
            "down" to KeyEvent.KEYCODE_DPAD_DOWN,
        )

    fun file(
        context: Context,
        id: String,
    ): File {
        require(id.matches(Regex("[a-f0-9]{64}")))
        return File(context.filesDir, "overlay-$id.zip")
    }

    fun load(
        source: File,
        index: Int,
    ): OverlayArt {
        val files = read(source.inputStream())
        val sizes = mutableMapOf<String, Pair<Int, Int>>()

        fun size(path: String) =
            sizes.getOrPut(path) {
                val data = files.getValue(path)
                require(data.size >= 8 && data[0] == 0x89.toByte() && data.decodeToString(1, 4) == "PNG")
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(data, 0, data.size, opts)
                require(opts.outWidth in 1..4096 && opts.outHeight in 1..4096)
                opts.outWidth to opts.outHeight
            }
        val pages = pages(files, ::size)
        val page = pages[index]
        var pixels = 0L
        val art =
            (listOfNotNull(page.image) + page.hits.mapNotNull { it.image }).distinct().associateWith { path ->
                val (w, h) = size(path)
                pixels += w.toLong() * h
                require(pixels <= 6000000)
                val data = files.getValue(path)
                requireNotNull(BitmapFactory.decodeByteArray(data, 0, data.size))
            }
        return OverlayArt(page, art, pages.map { it.name })
    }

    fun install(
        context: Context,
        input: InputStream,
    ): Pair<String, OverlayArt> {
        val tmp = File.createTempFile("skin-", ".zip", context.filesDir)
        try {
            val hash = java.security.MessageDigest.getInstance("SHA-256")
            tmp.outputStream().use { out ->
                val buffer = ByteArray(16384)
                var total = 0
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    require(total <= 12 * 1024 * 1024)
                    hash.update(buffer, 0, n)
                    out.write(buffer, 0, n)
                }
            }
            val id = hash.digest().joinToString("") { "%02x".format(it) }
            val art = load(tmp, 0)
            val target = file(context, id)
            check(target.exists() || tmp.renameTo(target))
            return id to art
        } finally {
            tmp.delete()
        }
    }
}

internal data class OverlayArt(
    val page: OverlayPage,
    val images: Map<String, Bitmap>,
    val names: List<String>,
)

internal class OverlayView(
    context: Context,
    private val art: OverlayArt,
    private val send: (Int, Boolean) -> Unit,
) : View(context) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var held = emptySet<Int>()

    override fun onDraw(canvas: Canvas) {
        fun draw(
            path: String?,
            rect: RectF,
        ) {
            if (path != null) canvas.drawBitmap(art.images.getValue(path), null, rect, paint)
        }
        draw(art.page.image, RectF(0f, 0f, width.toFloat(), height.toFloat()))
        for (h in art.page.hits) {
            draw(
                h.image,
                RectF((h.x - h.rx) * width, (h.y - h.ry) * height, (h.x + h.rx) * width, (h.y + h.ry) * height),
            )
        }
    }

    private fun update(next: Set<Int>) {
        (held - next).forEach { send(it, false) }
        (next - held).forEach { send(it, true) }
        held = next
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val next = mutableSetOf<Int>()
        if (event.actionMasked != MotionEvent.ACTION_CANCEL && event.actionMasked != MotionEvent.ACTION_UP) {
            for (i in 0 until event.pointerCount) {
                if (event.actionMasked == MotionEvent.ACTION_POINTER_UP && event.actionIndex == i) continue
                val x = event.getX(i) / width
                val y = event.getY(i) / height
                for (h in art.page.hits) {
                    if (h.contains(x, y)) {
                        h.keys.split('|').forEach { OverlayZip.buttons[it]?.let(next::add) }
                        if (h.keys == "dpad_area") {
                            val dx = (x - h.x) / h.rx
                            val dy = (y - h.y) / h.ry
                            if (abs(dx) > 0.25f &&
                                abs(dx) >= abs(dy) * 0.45f
                            ) {
                                next +=
                                    if (dx > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                            }
                            if (abs(dy) > 0.25f &&
                                abs(dy) >= abs(dx) * 0.45f
                            ) {
                                next +=
                                    if (dy > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
                            }
                        }
                    }
                }
            }
        }
        update(next)
        return true
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) update(emptySet())
    }

    override fun onDetachedFromWindow() {
        update(emptySet())
        super.onDetachedFromWindow()
    }
}

@Composable
internal fun rememberOverlay(ref: String): OverlayArt? {
    val context = LocalContext.current
    return key(ref) {
        produceState<OverlayArt?>(null) {
            if (ref.isNotEmpty()) {
                value =
                    withContext(Dispatchers.IO) {
                        runCatching {
                            OverlayZip.load(
                                OverlayZip.file(context, ref.substringBefore(':')),
                                ref.substringAfter(':').toInt(),
                            )
                        }.getOrNull()
                    }
            }
        }.value
    }
}

@Composable
internal fun GraphicPad(
    art: OverlayArt,
    modifier: Modifier,
    send: (Int, Boolean) -> Unit,
) {
    val current by rememberUpdatedState(send)
    key(art) {
        AndroidView(factory = { OverlayView(it, art) { code, pressed -> current(code, pressed) } }, modifier = modifier)
    }
}
