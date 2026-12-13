package com.manul.lock

import android.security.KeyChain
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

data class NetFreeNetworkStatus(
    val connected: Boolean?,
    val detail: String? = null,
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

    fun checkNetworkStatus(): NetFreeNetworkStatus {
        return try {
            val responseCode = requestStatus(STATUS_URL)
            NetFreeNetworkStatus(
                connected = responseCode in 200..299,
                detail = "HTTP $responseCode",
            )
        } catch (httpsError: IOException) {
            try {
                val responseCode = requestStatus(STATUS_URL.replaceFirst("https://", "http://"))
                NetFreeNetworkStatus(
                    connected = responseCode in 200..299,
                    detail = "HTTP $responseCode",
                )
            } catch (httpError: IOException) {
                NetFreeNetworkStatus(
                    connected = null,
                    detail = httpError.localizedMessage ?: httpsError.localizedMessage,
                )
            }
        }
    }

    fun isCertificateInstalled(): Boolean {
        val trustStore = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        val aliases = trustStore.aliases()
        while (aliases.hasMoreElements()) {
            val alias = aliases.nextElement()
            val certificate = trustStore.getCertificate(alias) as? X509Certificate ?: continue
            if (
                alias.contains("netfree", ignoreCase = true) ||
                certificate.subjectX500Principal.name.contains("netfree", ignoreCase = true) ||
                certificate.issuerX500Principal.name.contains("netfree", ignoreCase = true)
            ) {
                return true
            }
        }
        return false
    }

    fun downloadCertificate(): NetFreeCertificate {
        return try {
            downloadCertificateFrom(CERTIFICATE_URL)
        } catch (httpsError: IOException) {
            if (checkNetworkStatus().connected != true) {
                throw IOException(
                    "HTTPS download failed (${httpsError.localizedMessage}); HTTP fallback is limited to a verified NetFree network",
                    httpsError,
                )
            }
            try {
                downloadCertificateFrom(CERTIFICATE_URL.replaceFirst("https://", "http://"))
            } catch (httpError: IOException) {
                throw IOException(
                    "HTTPS download failed (${httpsError.localizedMessage}); HTTP fallback failed (${httpError.localizedMessage})",
                    httpError,
                )
            }
        }
    }

    private fun requestStatus(initialUrl: String): Int {
        val connection = openConnection(initialUrl, allowHttpFallback = true)
        return try {
            connection.responseCode
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadCertificateFrom(initialUrl: String): NetFreeCertificate {
        val connection = openConnection(initialUrl, allowHttpFallback = initialUrl.startsWith("http://"))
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
            val certificate = try {
                CertificateFactory.getInstance("X.509")
                    .generateCertificate(bytes.inputStream()) as X509Certificate
            } catch (error: Exception) {
                throw IOException("NetFree did not return a valid X.509 certificate", error)
            }
            certificate.checkValidity()
            val subject = certificate.subjectX500Principal.name
            if (!subject.contains("netfree", ignoreCase = true)) {
                throw IOException("The downloaded certificate subject is not a NetFree CA")
            }
            val fingerprint = java.security.MessageDigest.getInstance("SHA-256")
                .digest(certificate.encoded)
                .joinToString(":") { "%02X".format(it) }
            return NetFreeCertificate(bytes, subject, fingerprint)
        } finally {
            connection.disconnect()
        }
    }

    private fun openConnection(initialUrl: String, allowHttpFallback: Boolean): HttpURLConnection {
        var url = URL(initialUrl)
        val trustedHost = url.host
        repeat(5) {
            if (
                url.host != trustedHost ||
                (url.protocol != "https" && !(allowHttpFallback && url.protocol == "http"))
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
            val status = connection.responseCode
            if (status in 300..399) {
                val location = connection.getHeaderField("Location")
                    ?: throw IOException("NetFree redirect had no destination")
                val redirectedUrl = URL(url, location)
                connection.disconnect()
                if (url.protocol == "https" && redirectedUrl.protocol != "https") {
                    throw IOException("NetFree attempted to downgrade an HTTPS connection")
                }
                url = redirectedUrl
            } else {
                return connection
            }
        }
        throw IOException("NetFree request exceeded the redirect limit")
    }

    fun createInstallIntent(certificate: NetFreeCertificate) =
        KeyChain.createInstallIntent().apply {
            putExtra(KeyChain.EXTRA_CERTIFICATE, certificate.bytes)
            putExtra(KeyChain.EXTRA_NAME, "NetFree CA")
        }
}
