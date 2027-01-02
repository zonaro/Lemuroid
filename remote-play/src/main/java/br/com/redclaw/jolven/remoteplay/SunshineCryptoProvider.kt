package br.com.redclaw.jolven.remoteplay

import android.content.Context
import android.util.Base64
import com.limelight.LimeLog
import com.limelight.nvstream.http.LimelightCryptoProvider
import com.limelight.nvstream.jni.MoonBridge
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec

class SunshineCryptoProvider(private val context: Context) : LimelightCryptoProvider {
    private val certFile = File(context.filesDir, "sunshine-client.crt")
    private val keyFile = File(context.filesDir, "sunshine-client.key")

    private var cert: X509Certificate? = null
    private var key: PrivateKey? = null
    private var pemCertBytes: ByteArray? = null

    @Synchronized
    override fun getClientCertificate(): X509Certificate? {
        if (cert != null) return cert
        if (loadCertKeyPair() || generateCertKeyPair()) return cert
        return null
    }

    @Synchronized
    override fun getClientPrivateKey(): PrivateKey? {
        if (key != null) return key
        if (loadCertKeyPair() || generateCertKeyPair()) return key
        return null
    }

    @Synchronized
    override fun getPemEncodedClientCertificate(): ByteArray? {
        getClientCertificate()
        return pemCertBytes
    }

    @Synchronized
    override fun getPemEncodedClientPrivateKey(): ByteArray? {
        val privateKey = getClientPrivateKey() ?: return null
        return encodePem("PRIVATE KEY", privateKey.encoded)
    }

    private fun loadCertKeyPair(): Boolean {
        val certBytes = readPrivateFile(certFile) ?: return false
        val keyBytes = readPrivateFile(keyFile) ?: return false
        return try {
            val loadedCert = SunshineCertificates.parsePemCertificate(certBytes)
            val loadedKey =
                KeyFactory.getInstance(loadedCert.publicKey.algorithm)
                    .generatePrivate(PKCS8EncodedKeySpec(keyBytes))
            cert = loadedCert
            key = loadedKey
            pemCertBytes = certBytes
            true
        } catch (e: Exception) {
            LimeLog.warning("Stored Sunshine client credentials are invalid; regenerating")
            false
        }
    }

    private fun generateCertKeyPair(): Boolean {
        val generated = MoonBridge.generateClientKeyPair(null, null, null, 0)
            ?: return false
        val certBytes = generated.clientCertPem?.toByteArray(StandardCharsets.UTF_8) ?: return false
        val keyBytes = decodePem(generated.clientKeyPem ?: return false) ?: return false

        return try {
            val loadedCert = SunshineCertificates.parsePemCertificate(certBytes)
            val loadedKey =
                KeyFactory.getInstance(loadedCert.publicKey.algorithm)
                    .generatePrivate(PKCS8EncodedKeySpec(keyBytes))
            val certOut = writePrivateFileAtomically(certFile, certBytes)
            val keyOut = writePrivateFileAtomically(keyFile, loadedKey.encoded)
            if (!certOut || !keyOut) {
                LimeLog.severe("Failed to persist Sunshine client credentials")
            }
            cert = loadedCert
            key = loadedKey
            pemCertBytes = certBytes
            true
        } catch (e: Exception) {
            LimeLog.severe("Failed to generate Sunshine client key pair")
            false
        }
    }

    companion object {
        internal fun readPrivateFile(file: File): ByteArray? {
            if (!file.exists()) return null
            return try {
                FileInputStream(file).use { input ->
                    val bytes = ByteArray(file.length().toInt())
                    var offset = 0
                    while (offset < bytes.size) {
                        val read = input.read(bytes, offset, bytes.size - offset)
                        if (read < 0) return null
                        offset += read
                    }
                    bytes
                }
            } catch (e: Exception) {
                null
            }
        }

        internal fun writePrivateFileAtomically(file: File, data: ByteArray): Boolean {
            val temp = File(file.parentFile, "${file.name}.tmp")
            return try {
                FileOutputStream(temp).use { output -> output.write(data) }
                if (!temp.renameTo(file)) {
                    temp.delete()
                    return false
                }
                file.setReadable(false, false)
                file.setReadable(true, true)
                file.setWritable(false, false)
                file.setWritable(true, true)
                true
            } catch (e: Exception) {
                temp.delete()
                false
            }
        }

        internal fun decodePem(pem: String): ByteArray? {
            val base64 = buildString {
                pem.lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("-----") }
                    .forEach { append(it) }
            }
            return try {
                Base64.decode(base64, Base64.DEFAULT)
            } catch (e: IllegalArgumentException) {
                null
            }
        }

        internal fun encodePem(type: String, derBytes: ByteArray): ByteArray {
            val base64 = Base64.encodeToString(derBytes, Base64.NO_WRAP)
            val builder = StringBuilder("-----BEGIN $type-----\n")
            for (i in base64.indices step 64) {
                builder.append(base64, i, minOf(i + 64, base64.length)).append('\n')
            }
            builder.append("-----END $type-----\n")
            return builder.toString().toByteArray(StandardCharsets.UTF_8)
        }
    }
}

object SunshineCertificates {
    fun parsePemCertificate(bytes: ByteArray): X509Certificate =
        CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(bytes)) as X509Certificate

    fun parsePemCertificate(pem: String): X509Certificate? =
        try {
            parsePemCertificate(pem.toByteArray(StandardCharsets.UTF_8))
        } catch (e: Exception) {
            null
        }
}
