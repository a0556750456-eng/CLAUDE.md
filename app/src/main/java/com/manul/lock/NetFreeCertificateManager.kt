package com.manul.lock

import android.security.KeyChain
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Date
import org.json.JSONException
import org.json.JSONObject

data class NetFreeNetworkStatus(
    val connected: Boolean?,
    val detail: String? = null,
    val provider: String? = null,
    val sector: String? = null,
)

data class InstalledNetFreeCertificate(
    val sha256: String,
    val expiresAt: Date,
    val currentlyValid: Boolean,
    val alias: String = "",
    val subject: String = "",
)

data class NetFreeCertificate(
    val bytes: ByteArray,
    val subject: String,
    val sha256: String,
)

object NetFreeCertificateManager {
    private const val CERTIFICATE_URL = "https://netfree.link/netfree-ca.crt"
    private const val STATUS_URL = "https://api.internal.netfree.link/user/0"
    private const val MAX_CERTIFICATE_BYTES = 1024L * 1024L
    private const val MAX_STATUS_BYTES = 32 * 1024

    fun checkNetworkStatus(): NetFreeNetworkStatus {
        return try {
            val connection = (URL(STATUS_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12_000
                readTimeout = 15_000
                requestMethod = "GET"
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/json")
            }
            try {
                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    NetFreeNetworkStatus(false, "HTTP ${connection.responseCode}")
                } else {
                    val bytes = connection.inputStream.use { input ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(4096)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (output.size() + count > MAX_STATUS_BYTES) {
                                throw IOException("NetFree status response is too large")
                            }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                    parseNetworkStatus(bytes.toString(Charsets.UTF_8))
                }
            } finally {
                connection.disconnect()
            }
        } catch (error: IOException) {
            NetFreeNetworkStatus(false, error.localizedMessage ?: "NetFree status endpoint is unavailable")
        }
    }

    internal fun parseNetworkStatus(body: String): NetFreeNetworkStatus {
        val response = try {
            JSONObject(body)
        } catch (error: JSONException) {
            return NetFreeNetworkStatus(false, "NetFree status response is not valid JSON")
        }
        val provider = (response.opt("provider") as? String)?.trim()?.take(128)?.ifBlank { null }
        val sector = (response.opt("sector") as? String)?.trim()?.take(128)?.ifBlank { null }
        val userId = response.opt("userId")
        val hasUser = (userId is Number || (userId is String && userId.isNotBlank())) ||
            response.optJSONObject("user")?.length()?.let { it > 0 } == true
        val connected = if (response.has("isNetFree")) {
            response.optBoolean("isNetFree", false)
        } else {
            provider != null || hasUser
        }
        return NetFreeNetworkStatus(
            connected = connected,
            detail = if (connected) null else "Response did not identify a NetFree network",
            provider = provider,
            sector = sector,
        )
    }

    fun installedCertificate(): InstalledNetFreeCertificate? {
        val trustStore = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        val aliases = trustStore.aliases()
        var invalidCertificate: InstalledNetFreeCertificate? = null
        while (aliases.hasMoreElements()) {
            val alias = aliases.nextElement()
            val certificate = trustStore.getCertificate(alias) as? X509Certificate ?: continue
            if (
                alias.contains("netfree", ignoreCase = true) ||
                certificate.subjectX500Principal.name.contains("netfree", ignoreCase = true) ||
                certificate.issuerX500Principal.name.contains("netfree", ignoreCase = true)
            ) {
                val valid = try {
                    certificate.checkValidity()
                    true
                } catch (_: CertificateException) {
                    false
                }
                val found = InstalledNetFreeCertificate(
                    sha256 = fingerprint(certificate),
                    expiresAt = certificate.notAfter,
                    currentlyValid = valid,
                )
                if (valid) return found
                if (invalidCertificate == null) invalidCertificate = found
            }
        }
        return invalidCertificate
    }

    fun installedCertificates(): List<InstalledNetFreeCertificate> {
        val trustStore = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        val aliases = trustStore.aliases()
        val result = mutableListOf<InstalledNetFreeCertificate>()
        while (aliases.hasMoreElements()) {
            val alias = aliases.nextElement()
            val certificate = trustStore.getCertificate(alias) as? X509Certificate ?: continue
            if (
                alias.contains("netfree", ignoreCase = true) ||
                certificate.subjectX500Principal.name.contains("netfree", ignoreCase = true) ||
                certificate.issuerX500Principal.name.contains("netfree", ignoreCase = true)
            ) {
                val valid = try { certificate.checkValidity(); true } catch (_: CertificateException) { false }
                result += InstalledNetFreeCertificate(
                    sha256 = fingerprint(certificate),
                    expiresAt = certificate.notAfter,
                    currentlyValid = valid,
                    alias = alias,
                    subject = certificate.subjectX500Principal.name,
                )
            }
        }
        return result
    }

    fun downloadCertificate(): NetFreeCertificate {
        return downloadCertificateFrom(CERTIFICATE_URL)
    }

    private fun downloadCertificateFrom(initialUrl: String): NetFreeCertificate {
        val connection = openConnection(initialUrl)
        try {
            val status = connection.responseCode
            if (status !in 200..299) {
                throw IOException("NetFree returned HTTP $status")
            }
            if (connection.contentLengthLong > MAX_CERTIFICATE_BYTES) {
                throw IOException("NetFree certificate exceeds the 1 MB limit")
            }
            val output = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size().toLong() + count > MAX_CERTIFICATE_BYTES) {
                        throw IOException("NetFree certificate exceeds the 1 MB limit")
                    }
                    output.write(buffer, 0, count)
                }
            }
            val bytes = output.toByteArray()
            return parseCertificate(bytes)
        } finally {
            connection.disconnect()
        }
    }

    internal fun parseCertificate(bytes: ByteArray): NetFreeCertificate {
        val certificate = try {
            CertificateFactory.getInstance("X.509")
                .generateCertificate(bytes.inputStream()) as X509Certificate
        } catch (error: java.security.cert.CertificateException) {
            throw IOException("NetFree did not return a valid X.509 certificate", error)
        }
        try {
            certificate.checkValidity()
        } catch (error: java.security.cert.CertificateException) {
            throw IOException("NetFree certificate is not valid", error)
        }
        val subject = certificate.subjectX500Principal.name
        if (!subject.contains("netfree", ignoreCase = true)) {
            throw IOException("The downloaded certificate subject is not a NetFree CA")
        }
        return NetFreeCertificate(certificate.encoded, subject, fingerprint(certificate))
    }

    private fun fingerprint(certificate: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
            .joinToString(":") { "%02X".format(it) }

    private fun openConnection(initialUrl: String): HttpURLConnection {
        var url = URL(initialUrl)
        repeat(5) {
            if (
                !isNetFreeHost(url.host) ||
                url.protocol != "https"
            ) {
                throw IOException("NetFree request redirected to an untrusted destination")
            }
            val connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 12_000
                readTimeout = 15_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Manul-Android/${BuildConfig.VERSION_NAME}")
                instanceFollowRedirects = false
            }
            val status = try {
                connection.responseCode
            } catch (error: IOException) {
                connection.disconnect()
                throw error
            }
            if (status in 300..399) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location == null) throw IOException("NetFree redirect had no destination")
                val redirectedUrl = URL(url, location)
                if (redirectedUrl.protocol != "https") {
                    throw IOException("NetFree attempted to downgrade an HTTPS connection")
                }
                url = redirectedUrl
            } else {
                return connection
            }
        }
        throw IOException("NetFree request exceeded the redirect limit")
    }

    private fun isNetFreeHost(host: String): Boolean {
        val normalized = host.lowercase().removeSuffix(".")
        return normalized == "netfree.link" || normalized.endsWith(".netfree.link")
    }

    fun createInstallIntent(certificate: NetFreeCertificate) =
        KeyChain.createInstallIntent().apply {
            putExtra(KeyChain.EXTRA_CERTIFICATE, certificate.bytes)
            putExtra(KeyChain.EXTRA_NAME, "NetFree CA")
        }
}
