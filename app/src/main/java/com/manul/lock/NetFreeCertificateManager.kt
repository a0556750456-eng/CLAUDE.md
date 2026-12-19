package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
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
    val encoded: ByteArray = ByteArray(0),
    val userInstalled: Boolean = false,
)

data class NetFreeCertificate(
    val bytes: ByteArray,
    val subject: String,
    val sha256: String,
)

data class NetFreeCertificateRemovalResult(
    val removed: Int,
    val remainingUserCertificates: Int,
    val remainingSystemCertificates: Int,
    val failedFingerprints: List<String>,
)

data class NetFreeCertificateInstallResult(
    val installed: Boolean,
    val removedOldCertificates: Int,
    val remainingOldUserCertificates: Int,
    val remainingSystemCertificates: Int,
)

object NetFreeCertificateManager {
    private const val CERTIFICATE_URL = "https://netfree.link/netfree-ca.crt"
    private const val STATUS_URL = "https://api.internal.netfree.link/user/0"
    private const val MAX_CERTIFICATE_BYTES = 1024L * 1024L
    private const val MAX_STATUS_BYTES = 32 * 1024
    private const val MAX_REMOVAL_ATTEMPTS = 5
    private const val REMOVAL_SETTLE_DELAY_MS = 250L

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

    fun installedCertificate(): InstalledNetFreeCertificate? =
        installedCertificates().firstOrNull { it.currentlyValid }
            ?: installedCertificates().firstOrNull()

    /**
     * AndroidCAStore exposes the same CA under both system: and user: aliases.
     * Dedupe by SHA-256 fingerprint and prefer the user copy, which is the one
     * DevicePolicyManager.uninstallCaCert(admin, encodedBytes) can remove.
     */
    fun installedCertificates(): List<InstalledNetFreeCertificate> {
        val trustStore = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        val byFingerprint = linkedMapOf<String, InstalledNetFreeCertificate>()
        val aliases = trustStore.aliases()
        while (aliases.hasMoreElements()) {
            val alias = aliases.nextElement()
            val certificate = trustStore.getCertificate(alias) as? X509Certificate ?: continue
            val subject = certificate.subjectX500Principal.name
            val issuer = certificate.issuerX500Principal.name
            if (!subject.contains("netfree", ignoreCase = true) &&
                !issuer.contains("netfree", ignoreCase = true)
            ) continue
            val valid = try { certificate.checkValidity(); true } catch (_: CertificateException) { false }
            val found = InstalledNetFreeCertificate(
                sha256 = fingerprint(certificate),
                expiresAt = certificate.notAfter,
                currentlyValid = valid,
                alias = alias,
                subject = subject,
                encoded = certificate.encoded,
                userInstalled = alias.startsWith("user:", ignoreCase = true),
            )
            val existing = byFingerprint[found.sha256]
            if (existing == null || (found.userInstalled && !existing.userInstalled)) {
                byFingerprint[found.sha256] = found
            }
        }
        return byFingerprint.values.sortedWith(
            compareByDescending<InstalledNetFreeCertificate> { it.currentlyValid }
                .thenByDescending { it.userInstalled }
                .thenBy { it.expiresAt },
        )
    }

    /**
     * Removes every removable (user-store) NetFree CA automatically, one
     * after another, in a single call. The caller must be Device Owner or
     * Profile Owner; without that, Android allows no automatic removal at
     * all and [DevicePolicyManager.uninstallCaCert] rejects every attempt.
     *
     * The store is re-scanned before and after each removal instead of
     * trusting one snapshot: duplicate copies hidden by the fingerprint
     * dedupe in [installedCertificates], a stale UI list, or a store that
     * settles late are all picked up on the next pass. The Boolean result
     * of each removal is checked and verified against a fresh scan. One
     * failing certificate never stops the rest: it is retried up to
     * [MAX_REMOVAL_ATTEMPTS] times, then reported in
     * [NetFreeCertificateRemovalResult.failedFingerprints] while the
     * remaining certificates are still processed. System-store copies
     * cannot be removed by any app and are only counted.
     * [keepFingerprint] exempts one certificate (the freshly installed
     * one during an update). [onProgress] reports (current, total) on the
     * caller's dispatcher before each removal.
     */
    suspend fun removeInstalledCertificatesSequentially(
        devicePolicyManager: DevicePolicyManager,
        adminComponent: ComponentName,
        keepFingerprint: String? = null,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> },
    ): NetFreeCertificateRemovalResult {
        val initial = withContext(Dispatchers.IO) { installedCertificates() }
        val total = initial.count { it.userInstalled && it.sha256 != keepFingerprint }
        var removed = 0
        val attempts = mutableMapOf<String, Int>()
        val failed = linkedSetOf<String>()
        // Hard cap so a store that never settles cannot loop forever: each
        // pass either removes one copy or burns one attempt of one cert.
        var passes = 0
        val maxPasses = (total + 1) * (MAX_REMOVAL_ATTEMPTS + 1)
        while (passes < maxPasses) {
            passes++
            val current = withContext(Dispatchers.IO) { installedCertificates() }
            // Fewest attempts first, so one stubborn certificate is retried
            // only after the others have had their turn.
            val target = current.filter {
                it.userInstalled && it.encoded.isNotEmpty() &&
                    it.sha256 != keepFingerprint &&
                    (attempts[it.sha256] ?: 0) < MAX_REMOVAL_ATTEMPTS
            }.minByOrNull { attempts[it.sha256] ?: 0 } ?: break
            attempts[target.sha256] = (attempts[target.sha256] ?: 0) + 1
            onProgress(removed + 1, maxOf(total, removed + 1))
            // Do not rely on the call's return type: success is decided by
            // the fresh-scan verification below, not by this Boolean.
            val accepted: Boolean = try {
                withContext<Boolean>(Dispatchers.IO) {
                    devicePolicyManager.uninstallCaCert(adminComponent, target.encoded)
                    true
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                false
            }
            // Verify against a fresh scan. If another copy with the same
            // fingerprint is still installed, the next pass removes it too.
            val stillThere: Boolean = if (!accepted) {
                false
            } else {
                withContext<Boolean>(Dispatchers.IO) {
                    installedCertificates().any {
                        it.userInstalled && it.sha256 == target.sha256
                    }
                }
            }
            when {
                accepted && !stillThere -> {
                    removed++
                    failed.remove(target.sha256)
                }
                (attempts[target.sha256] ?: 0) >= MAX_REMOVAL_ATTEMPTS ->
                    failed += target.sha256
                else -> delay(REMOVAL_SETTLE_DELAY_MS)
            }
        }
        val remaining = withContext(Dispatchers.IO) { installedCertificates() }
        return NetFreeCertificateRemovalResult(
            removed = removed,
            remainingUserCertificates = remaining.count {
                it.userInstalled && it.sha256 != keepFingerprint
            },
            remainingSystemCertificates = remaining.count {
                !it.userInstalled && it.sha256 != keepFingerprint
            },
            failedFingerprints = failed.toList(),
        )
    }

    /**
     * Installs [certificate] and verifies it first, and only then removes
     * the old NetFree CAs automatically, one after another (see
     * [removeInstalledCertificatesSequentially]). If the installation is
     * not verified, the old certificates are left untouched, so the device
     * never ends up with no NetFree CA at all. [onProgress] reports
     * (step, totalSteps): step 1 is the installation, the following steps
     * are the old-certificate removals.
     */
    suspend fun installCertificateSequentially(
        devicePolicyManager: DevicePolicyManager,
        adminComponent: ComponentName,
        certificate: NetFreeCertificate,
        onProgress: (step: Int, totalSteps: Int) -> Unit = { _, _ -> },
    ): NetFreeCertificateInstallResult {
        val oldCount = withContext(Dispatchers.IO) {
            installedCertificates().count {
                it.userInstalled && it.sha256 != certificate.sha256
            }
        }
        val totalSteps = oldCount + 1
        onProgress(1, totalSteps)
        // Same as removal: the verified re-scan below decides success.
        val accepted: Boolean = try {
            withContext<Boolean>(Dispatchers.IO) {
                devicePolicyManager.installCaCert(adminComponent, certificate.bytes)
                true
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            false
        }
        var verified = false
        if (accepted) {
            // The store can settle late; re-scan a few times before
            // deciding the installation did not take.
            repeat(MAX_REMOVAL_ATTEMPTS) {
                if (!verified) {
                    verified = withContext<Boolean>(Dispatchers.IO) {
                        installedCertificates().any {
                            it.userInstalled && it.sha256 == certificate.sha256
                        }
                    }
                    if (!verified) delay(REMOVAL_SETTLE_DELAY_MS)
                }
            }
        }
        if (!verified) {
            val remaining = withContext(Dispatchers.IO) { installedCertificates() }
            return NetFreeCertificateInstallResult(
                installed = false,
                removedOldCertificates = 0,
                remainingOldUserCertificates = remaining.count {
                    it.userInstalled && it.sha256 != certificate.sha256
                },
                remainingSystemCertificates = remaining.count {
                    !it.userInstalled && it.sha256 != certificate.sha256
                },
            )
        }
        val cleanup = removeInstalledCertificatesSequentially(
            devicePolicyManager = devicePolicyManager,
            adminComponent = adminComponent,
            keepFingerprint = certificate.sha256,
        ) { current, _ ->
            onProgress(current + 1, maxOf(totalSteps, current + 1))
        }
        return NetFreeCertificateInstallResult(
            installed = true,
            removedOldCertificates = cleanup.removed,
            remainingOldUserCertificates = cleanup.remainingUserCertificates,
            remainingSystemCertificates = cleanup.remainingSystemCertificates,
        )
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
