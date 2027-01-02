package br.com.redclaw.jolven.remoteplay

import android.content.Context
import com.limelight.LimeLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

internal class SunshineHostStore(private val context: Context) {
    private val hostsFile = File(context.filesDir, "sunshine-hosts.json")

    fun loadHosts(): List<SunshineHost> {
        val bytes = SunshineCryptoProvider.readPrivateFile(hostsFile) ?: return emptyList()
        return try {
            val root = JSONObject(String(bytes, StandardCharsets.UTF_8))
            val array = root.optJSONArray("hosts") ?: return emptyList()
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val address = item.optString("address")
                if (address.isBlank()) return@mapNotNull null
                SunshineHost(
                    address = address,
                    name = item.optString("name", address),
                    httpsPort = item.optInt("httpsPort", 0),
                    serverId = item.optString("serverId").ifEmpty { null },
                    paired = item.optBoolean("paired", false),
                )
            }
        } catch (e: Exception) {
            LimeLog.warning("Stored Sunshine host list is invalid; ignoring it")
            emptyList()
        }
    }

    fun saveHosts(hosts: List<SunshineHost>) {
        val array = JSONArray()
        hosts.forEach { host ->
            array.put(
                JSONObject()
                    .put("address", host.address)
                    .put("name", host.name)
                    .put("httpsPort", host.httpsPort)
                    .put("serverId", host.serverId ?: JSONObject.NULL)
                    .put("paired", host.paired),
            )
        }
        val data = JSONObject().put("hosts", array).toString().toByteArray(StandardCharsets.UTF_8)
        if (!SunshineCryptoProvider.writePrivateFileAtomically(hostsFile, data)) {
            LimeLog.severe("Failed to persist Sunshine host list")
        }
    }

    fun loadServerCert(host: SunshineHost): String? =
        SunshineCryptoProvider.readPrivateFile(certFileFor(host))
            ?.let { String(it, StandardCharsets.UTF_8) }

    fun saveServerCert(host: SunshineHost, certPem: String) {
        if (!SunshineCryptoProvider.writePrivateFileAtomically(
                certFileFor(host),
                certPem.toByteArray(StandardCharsets.UTF_8),
            )
        ) {
            LimeLog.severe("Failed to persist Sunshine server certificate")
        }
    }

    fun deleteServerCert(host: SunshineHost) {
        certFileFor(host).delete()
    }

    private fun certFileFor(host: SunshineHost): File {
        val key = "${host.address.lowercase()}|${host.serverId.orEmpty()}"
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(context.filesDir, "sunshine-cert-$hash.pem")
    }
}
