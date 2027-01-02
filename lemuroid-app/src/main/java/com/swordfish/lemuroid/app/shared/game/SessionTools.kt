package com.swordfish.lemuroid.app.shared.game

import android.content.Context
import android.widget.Toast
import com.swordfish.lemuroid.app.shared.game.netplay.CartridgeNetplay
import com.swordfish.libretrodroid.session.LibretroDroidSession
import kotlinx.coroutines.CancellationException
import java.util.ArrayDeque

/** Per-process, offline tools. Never write snapshots to the save directory. */
object SessionTools {
    const val REWIND = "session.rewind"
    const val CHEAT = "session.cheat"
    private const val MAX_BYTES = 16 * 1024 * 1024
    private val history = ArrayDeque<ByteArray>()
    private var bytes = 0
    var enabled = false
    var currentCode = ""
        private set
    val seconds get() = history.size

    fun clear() {
        bytes = 0
        history.clear()
    }

    fun finish() {
        clear()
        enabled = false
        currentCode = ""
    }

    suspend fun capture(context: Context) {
        if (CartridgeNetplay.blocksStateChanges) return clear()
        if (!enabled) return
        try {
            val snapshot = LibretroDroidSession.serializeState()
            if (CartridgeNetplay.blocksStateChanges || !enabled) return clear()
            require(snapshot.size in 1..MAX_BYTES)
            while (history.size >= 30 || bytes + snapshot.size > MAX_BYTES) bytes -= history.removeFirst().size
            history.addLast(snapshot)
            bytes += snapshot.size
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            enabled = false
            clear()
            Toast
                .makeText(
                    context,
                    "Retrocesso indisponível para este núcleo ou estado acima de 16 MiB",
                    Toast.LENGTH_LONG,
                ).show()
        }
    }

    suspend fun restore(context: Context) {
        if (CartridgeNetplay.blocksStateChanges || history.isEmpty()) return
        val target = (history.size - 5).coerceAtLeast(0)
        val data = history.elementAt(target)
        try {
            check(LibretroDroidSession.unserializeState(data))
            while (history.size > target) bytes -= history.removeLast().size
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Toast.makeText(context, "Não foi possível retroceder", Toast.LENGTH_LONG).show()
        }
    }

    suspend fun cheat(
        context: Context,
        code: String,
    ) {
        if (CartridgeNetplay.blocksStateChanges) return
        try {
            require(code.length <= 1024 && code.none { it.code < 32 })
            LibretroDroidSession.setCheat(0, code.isNotBlank(), code.ifBlank { currentCode })
            currentCode = code
            clear()
            Toast.makeText(context, "Comando enviado ao núcleo", Toast.LENGTH_SHORT).show()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Toast.makeText(context, "O núcleo não aceitou o código", Toast.LENGTH_LONG).show()
        }
    }
}
