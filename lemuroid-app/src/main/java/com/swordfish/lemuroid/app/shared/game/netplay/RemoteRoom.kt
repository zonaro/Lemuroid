package com.swordfish.lemuroid.app.shared.game.netplay

import java.io.Closeable
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.concurrent.thread

internal object Invite {
    const val DEFAULT_URL = "https://jolven.redclaw.com.br/relay"

    private fun discovery(value: String) = value == DEFAULT_URL || value == DEFAULT_URL.removePrefix("https://")

    // Discovery can select a port, never redirect game state to a different host.
    fun resolve(value: String): Pair<String, Int> {
        val target = requireNotNull(endpoint(value))
        if (!discovery(value)) return target
        val request = java.net.URL(DEFAULT_URL).openConnection() as javax.net.ssl.HttpsURLConnection
        try {
            request.connectTimeout = 8000
            request.readTimeout = 8000
            request.instanceFollowRedirects = false
            check(request.responseCode == 200)
            val port =
                request.inputStream.bufferedReader().use { reader ->
                    val buffer = CharArray(12)
                    var length = 0
                    while (length < buffer.size) {
                        val count = reader.read(buffer, length, buffer.size - length)
                        if (count < 0) break
                        length += count
                    }
                    require(length < buffer.size)
                    String(buffer, 0, length).trim().toInt()
                }
            require(port in 1..65535)
            return target.first to port
        } finally {
            request.disconnect()
        }
    }

    fun newCode(): String = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    fun valid(code: String) = code.matches(Regex("[a-f0-9]{32}"))

    fun endpoint(value: String): Pair<String, Int>? {
        if (discovery(value)) return "jolven.redclaw.com.br" to 55436
        val host = value.substringBefore(':')
        val port = value.substringAfter(':', "55436").toIntOrNull() ?: return null
        if (port !in 1..65535 || host.length !in 1..253) return null
        if (host.split('.').any {
                it.length !in 1..63 ||
                    it.startsWith('-') ||
                    it.endsWith('-') ||
                    !it.matches(Regex("[a-zA-Z0-9-]+"))
            }
        ) {
            return null
        }
        return host to port
    }
}

/** One native peer, one TLS connection. The server is trusted with the session state. */
internal class RemoteRoom : Closeable {
    private val resources = mutableListOf<Closeable>()

    @Volatile private var closed = false
    private val loopback = InetAddress.getByName("127.0.0.1")

    @Synchronized
    private fun <T : Closeable> track(value: T): T {
        if (closed) {
            value.close()
            error("Closed")
        }
        resources.add(value)
        return value
    }

    @Synchronized
    override fun close() {
        closed = true
        resources.forEach { runCatching { it.close() } }
        resources.clear()
    }

    @Synchronized
    private fun finish(failed: () -> Unit) {
        if (closed) return
        close()
        failed()
    }

    fun connect(
        server: String,
        code: String,
        hostPort: Int?,
        startGuest: (Int) -> Unit,
        failed: () -> Unit,
    ) {
        thread(name = "room-connect", isDaemon = true) {
            try {
                require(Invite.valid(code))
                val (name, port) = Invite.resolve(server)
                val raw = track(Socket())
                raw.tcpNoDelay = true
                raw.connect(InetSocketAddress(name, port), 10000)
                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                val tls = track(factory.createSocket(raw, name, port, true) as SSLSocket)
                tls.soTimeout = 12000
                tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                tls.startHandshake()
                val role = if (hostPort == null) "J" else "H"
                tls.outputStream.write("LR1 $role $code\n".toByteArray(Charsets.US_ASCII))
                tls.outputStream.flush()
                tls.soTimeout = 185000
                check(tls.inputStream.read() == 1)
                tls.soTimeout = 0
                val local =
                    if (hostPort != null) {
                        track(Socket()).apply { connect(InetSocketAddress(loopback, hostPort), 5000) }
                    } else {
                        val listener = track(ServerSocket(0, 1, loopback))
                        listener.soTimeout = 8000
                        startGuest(listener.localPort)
                        track(listener.accept()).also { listener.close() }
                    }
                local.tcpNoDelay = true
                thread(name = "room-upload", isDaemon = true) {
                    try {
                        local.getInputStream().copyTo(tls.outputStream)
                    } catch (_: Exception) {
                        // The native peer reports its own disconnect.
                    } finally {
                        finish(failed)
                    }
                }
                tls.inputStream.copyTo(local.getOutputStream())
            } catch (_: Exception) {
                // Report EOF and transport errors once, except for intentional shutdown.
            } finally {
                finish(failed)
            }
        }
    }
}
