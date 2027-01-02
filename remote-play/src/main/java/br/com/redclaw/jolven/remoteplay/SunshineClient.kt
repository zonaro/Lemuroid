package br.com.redclaw.jolven.remoteplay

import android.content.Context
import com.limelight.nvstream.NvConnection
import com.limelight.nvstream.StreamConfiguration
import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.NvApp
import com.limelight.nvstream.http.NvHTTP
import com.limelight.nvstream.http.PairingManager
import com.limelight.nvstream.jni.MoonBridge
import org.xmlpull.v1.XmlPullParserException
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.cert.X509Certificate

data class SunshineServerInfo(
    val name: String,
    val appVersion: String,
    val httpsPort: Int,
    val paired: Boolean,
    val serverId: String?,
)

enum class SunshinePairResult {
    PAIRED,
    PIN_WRONG,
    ALREADY_IN_PROGRESS,
    FAILED,
}

/** Jolven-facing entry point for the Moonlight/Sunshine protocol core. */
class SunshineClient(context: Context) {
    private val appContext = context.applicationContext
    private val cryptoProvider = SunshineCryptoProvider(appContext)
    private val store = SunshineHostStore(appContext)

    fun loadHosts(): List<SunshineHost> = store.loadHosts()

    fun saveHost(host: SunshineHost) {
        val hosts = store.loadHosts().filterNot { it.sameHost(host) } + host
        store.saveHosts(hosts)
    }

    fun removeHost(host: SunshineHost) {
        if (host.paired) {
            runCatching { createHttp(host).unpair() }
        }
        store.deleteServerCert(host)
        store.saveHosts(store.loadHosts().filterNot { it.sameHost(host) })
    }

    @Throws(IOException::class, XmlPullParserException::class)
    fun fetchServerInfo(address: String, httpsPort: Int = 0): SunshineServerInfo {
        val http = createHttp(address, httpsPort, null)
        val xml = http.getServerInfo(true)
        val details = http.getComputerDetails(xml)
        val port = details.httpsPort.takeIf { it != 0 } ?: http.httpsPort
        return SunshineServerInfo(
            name = details.name,
            appVersion = http.getServerVersion(xml),
            httpsPort = port,
            paired = details.pairState == PairingManager.PairState.PAIRED,
            serverId = fetchServerId(address, port),
        )
    }

    @Throws(IOException::class, XmlPullParserException::class)
    fun pair(address: String, pin: String, httpsPort: Int = 0): Pair<SunshineHost, SunshinePairResult> {
        val http = createHttp(address, httpsPort, null)
        val serverInfo = http.getServerInfo(true)
        val details = http.getComputerDetails(serverInfo)
        val port = details.httpsPort.takeIf { it != 0 } ?: http.httpsPort
        val expectedServerId = fetchServerId(address, port)

        val state = http.getPairingManager().pair(serverInfo, pin, expectedServerId)
        val result =
            when (state) {
                PairingManager.PairState.PAIRED -> SunshinePairResult.PAIRED
                PairingManager.PairState.PIN_WRONG -> SunshinePairResult.PIN_WRONG
                PairingManager.PairState.ALREADY_IN_PROGRESS -> SunshinePairResult.ALREADY_IN_PROGRESS
                else -> SunshinePairResult.FAILED
            }
        if (result != SunshinePairResult.PAIRED) {
            return Pair(details.toHost(address, port, expectedServerId, false), result)
        }

        val pairedCert = http.getPairingManager().pairedCert
        val host = details.toHost(address, port, expectedServerId, true)
        saveHost(host)
        if (pairedCert != null) {
            store.saveServerCert(host, encodeCertificatePem(pairedCert))
        }
        return Pair(host, result)
    }

    @Throws(IOException::class, XmlPullParserException::class)
    fun unpair(host: SunshineHost) {
        createHttp(host).unpair()
        store.deleteServerCert(host)
        val updated = host.copy(paired = false)
        saveHost(updated)
    }

    @Throws(IOException::class, XmlPullParserException::class)
    fun listApps(host: SunshineHost): List<SunshineApp> =
        createHttp(host).appList.map { SunshineApp(it.appId, it.appName) }

    @Throws(IOException::class, XmlPullParserException::class)
    fun getPairState(host: SunshineHost): PairingManager.PairState = createHttp(host).pairState

    /** Creates a protocol-level connection for the streaming session (see #198). */
    fun createConnection(
        host: SunshineHost,
        app: SunshineApp,
        configBuilder: StreamConfiguration.Builder,
    ): NvConnection {
        val serverCert = store.loadServerCert(host)?.let { SunshineCertificates.parsePemCertificate(it) }
        val configured = configBuilder.setApp(NvApp(app.name, app.id, false)).build()
        return NvConnection(
            appContext,
            ComputerDetails.AddressTuple(host.address, NvHTTP.DEFAULT_HTTP_PORT),
            host.httpsPort,
            MOONLIGHT_UNIQUE_ID,
            configured,
            cryptoProvider,
            serverCert,
        )
    }

    private fun createHttp(address: String, httpsPort: Int, cert: X509Certificate?): NvHTTP =
        NvHTTP(
            ComputerDetails.AddressTuple(address, NvHTTP.DEFAULT_HTTP_PORT),
            httpsPort,
            MOONLIGHT_UNIQUE_ID,
            cert,
            cryptoProvider,
        )

    private fun createHttp(host: SunshineHost): NvHTTP {
        val cert = store.loadServerCert(host)?.let { SunshineCertificates.parsePemCertificate(it) }
        return createHttp(host.address, host.httpsPort, cert)
    }

    private fun fetchServerId(address: String, httpsPort: Int): String? {
        val certPem = cryptoProvider.pemEncodedClientCertificate ?: return null
        val keyPem = cryptoProvider.pemEncodedClientPrivateKey ?: return null
        val identity =
            MoonBridge.fetchServerIdentity(
                address,
                httpsPort,
                SERVER_IDENTITY_TIMEOUT_MS,
                String(certPem, StandardCharsets.UTF_8),
                String(keyPem, StandardCharsets.UTF_8),
            ) ?: return null
        return identity.serverId?.takeIf { identity.status == MoonBridge.LI_SID_OK && it.isNotEmpty() }
    }

    private fun ComputerDetails.toHost(
        address: String,
        httpsPort: Int,
        serverId: String?,
        paired: Boolean,
    ): SunshineHost =
        SunshineHost(
            address = address,
            name = name?.takeIf { it.isNotBlank() } ?: address,
            httpsPort = httpsPort,
            serverId = serverId,
            paired = paired,
        )

    private fun encodeCertificatePem(cert: X509Certificate): String {
        val base64 = android.util.Base64.encodeToString(cert.encoded, android.util.Base64.NO_WRAP)
        return buildString {
            append("-----BEGIN CERTIFICATE-----\n")
            for (i in base64.indices step 64) {
                append(base64, i, minOf(i + 64, base64.length)).append('\n')
            }
            append("-----END CERTIFICATE-----\n")
        }
    }

    private fun SunshineHost.sameHost(other: SunshineHost): Boolean =
        address.equals(other.address, ignoreCase = true) &&
            serverId == other.serverId

    companion object {
        // Shared Moonlight UID allows quitting streams started by another Moonlight client.
        private const val MOONLIGHT_UNIQUE_ID = "0123456789ABCDEF"
        private const val SERVER_IDENTITY_TIMEOUT_MS = 5000
    }
}
