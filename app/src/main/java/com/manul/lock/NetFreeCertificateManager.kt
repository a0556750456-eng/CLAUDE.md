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
    // Distinguishes an expired certificate (safe to clean up even
    // without a replacement) from a not-yet-valid one (kept like a
    // valid one when it has no replacement).
    val notBefore: Date = Date(0),
    val publicKeyAlgorithm: String = "",
)

data class NetFreeCertificate(
    val bytes: ByteArray,
    val subject: String,
    val sha256: String,
    val publicKeyAlgorithm: String = "",
)

data class NetFreeCertificateRemovalResult(
    val removed: Int,
    val remainingUserCertificates: Int,
    val remainingSystemCertificates: Int,
    /**
     * Every user-store certificate that was in scope for removal and
     * is still installed afterwards, recomputed from the final scan:
     * including ones that exhausted their attempts, ones that could
     * not be attempted at all (empty encoding), and ones left behind
     * when the pass cap was hit. Intentionally kept certificates are
     * not listed here.
     */
    val failedFingerprints: List<String>,
    /** User-store certificates deliberately kept by the keep predicate. */
    val keptUserCertificates: Int = 0,
)

data class NetFreeCertificateInstallResult(
    /** True only when every new certificate was installed and verified. */
    val installed: Boolean,
    val removedOldCertificates: Int,
    /** All old user-store certificates still installed, kept ones included. */
    val remainingOldUserCertificates: Int,
    val remainingSystemCertificates: Int,
    /** New certificates verified installed (partial success included). */
    val installedCertificates: Int = 0,
    /** New certificates that could not be installed/verified. */
    val failedFingerprints: List<String> = emptyList(),
    /**
     * Old certificates that are still usable (valid or not yet valid)
     * and were deliberately kept because no verified replacement with
     * the same subject was installed for them — for example when
     * their replacement was skipped at download time because this
     * Android version cannot parse it, or failed to install. Cleanup
     * never deletes such a certificate without a replacement.
     */
    val keptOldCertificates: Int = 0,
    /** Old certificates cleanup tried to remove but that remain. */
    val cleanupFailedFingerprints: List<String> = emptyList(),
)

/** Download outcome, including certificates skipped as unparseable here. */
data class NetFreeCertificateDownloadResult(
    val certificates: List<NetFreeCertificate>,
    val skippedUrls: List<String>,
)

object NetFreeCertificateManager {
    // NetFree's official Android wiki lists ten united root CAs in two
    // sets of five: the current ("new version") X2 set, and the united
    // set for RL customers who have not migrated to the new version yet.
    // A given customer needs only their set of five, but Manul cannot
    // tell which set a device's line uses, and the wiki recommends
    // installing the new set anyway ahead of the migration — so an
    // update downloads and installs all ten, covering both. The old
    // single netfree-ca.crt is only for the few remaining legacy
    // customers and is not part of either united set.
    private val CERTIFICATE_URLS = listOf(
        // New version (united X2).
        "https://netfree.link/cacert/united/x2/root_ca_x2_rsa.crt",
        "https://netfree.link/cacert/united/x2/root_ca_x2_ed25519.crt",
        "https://netfree.link/cacert/united/x2/root_ca_x2_prime256v1.crt",
        "https://netfree.link/cacert/united/x2/root_ca_x2_secp384r1.crt",
        "https://netfree.link/cacert/united/x2/root_ca_x2_rsa_2037.crt",
        // RL customers not yet on the new version (united).
        "https://netfree.link/cacert/united/root_ca_rsa.crt",
        "https://netfree.link/cacert/united/root_ca_ed25519.crt",
        "https://netfree.link/cacert/united/root_ca_prime256v1.crt",
        "https://netfree.link/cacert/united/root_ca_secp384r1.crt",
        "https://netfree.link/cacert/united/root_ca_rsa_2037.crt",
    )
    // The four RSA roots (both sets) must download and parse; the other
    // key types may be skipped on Android versions that cannot parse
    // them (e.g. Ed25519 on old versions).
    private val REQUIRED_CERTIFICATE_INDEXES = setOf(0, 4, 5, 9)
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
        } catch (error: Exception) {
            // Callers include the VPN service: a status probe must never
            // crash filtering, whatever the network stack throws.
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
                notBefore = certificate.notBefore,
                publicKeyAlgorithm = certificate.publicKey?.algorithm.orEmpty(),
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
     * [keepFingerprints] exempts certificates (the freshly installed
     * ones during an update) and [keepCertificate] exempts certificates
     * by predicate, re-evaluated on every fresh scan so a certificate
     * that appears mid-cleanup is protected too (update cleanup uses
     * it to spare a still-usable certificate that has no verified
     * replacement). Kept certificates are counted separately and are
     * never reported as failures. [onProgress] reports (current,
     * total) on the caller's dispatcher before each removal.
     */
    suspend fun removeInstalledCertificatesSequentially(
        devicePolicyManager: DevicePolicyManager,
        adminComponent: ComponentName,
        keepFingerprints: Set<String> = emptySet(),
        keepCertificate: (InstalledNetFreeCertificate) -> Boolean = { false },
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> },
    ): NetFreeCertificateRemovalResult {
        fun isKept(certificate: InstalledNetFreeCertificate): Boolean =
            certificate.sha256 in keepFingerprints || keepCertificate(certificate)
        val initial = withContext(Dispatchers.IO) { installedCertificates() }
        val total = initial.count { it.userInstalled && !isKept(it) }
        var removed = 0
        val attempts = mutableMapOf<String, Int>()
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
                    !isKept(it) &&
                    (attempts[it.sha256] ?: 0) < MAX_REMOVAL_ATTEMPTS
            }.minByOrNull { attempts[it.sha256] ?: 0 } ?: break
            attempts[target.sha256] = (attempts[target.sha256] ?: 0) + 1
            onProgress(removed + 1, maxOf(total, removed + 1))
            // The call's Boolean is read, but success is decided by the
            // fresh-scan verification below: a false/throwing call whose
            // certificate is nevertheless gone counts as removed, and
            // an accepted call whose certificate remains is retried.
            try {
                withContext<Boolean>(Dispatchers.IO) {
                    devicePolicyManager.uninstallCaCert(adminComponent, target.encoded)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Decided by the verification scan below.
            }
            // Verify against a fresh scan. If another copy with the same
            // fingerprint is still installed, the next pass removes it too.
            val stillThere: Boolean = withContext<Boolean>(Dispatchers.IO) {
                installedCertificates().any {
                    it.userInstalled && it.sha256 == target.sha256
                }
            }
            when {
                !stillThere -> removed++
                (attempts[target.sha256] ?: 0) < MAX_REMOVAL_ATTEMPTS ->
                    delay(REMOVAL_SETTLE_DELAY_MS)
                else -> Unit // Exhausted; reported from the final scan.
            }
        }
        val remaining = withContext(Dispatchers.IO) { installedCertificates() }
        // Failures are recomputed from the final scan, not only from
        // exhausted attempts: a certificate that could not be attempted
        // (empty encoding), one left behind by the pass cap (duplicate
        // copies), or one that appeared during cleanup is still
        // installed and must be reported as not removed. Kept
        // certificates are excluded and counted separately.
        val failed = remaining.filter { it.userInstalled && !isKept(it) }
        return NetFreeCertificateRemovalResult(
            removed = removed,
            remainingUserCertificates = failed.size,
            remainingSystemCertificates = remaining.count {
                !it.userInstalled && it.sha256 !in keepFingerprints
            },
            failedFingerprints = failed.map { it.sha256 },
            keptUserCertificates = remaining.count {
                it.userInstalled && it.sha256 !in keepFingerprints &&
                    keepCertificate(it)
            },
        )
    }

    /**
     * Installs [certificate] and verifies it first, and only then removes
     * the old NetFree CAs automatically, one after another (see
     * [installCertificatesSequentially] for the cleanup rules). If the
     * installation is not verified, no old certificate is removed, so
     * the device never ends up with no NetFree CA at all. [onProgress]
     * reports (step, totalSteps): step 1 is the installation, the
     * following steps are the old-certificate removals.
     */
    suspend fun installCertificateSequentially(
        devicePolicyManager: DevicePolicyManager,
        adminComponent: ComponentName,
        certificate: NetFreeCertificate,
        onProgress: (step: Int, totalSteps: Int) -> Unit = { _, _ -> },
    ): NetFreeCertificateInstallResult = installCertificatesSequentially(
        devicePolicyManager, adminComponent, listOf(certificate), onProgress,
    )

    /**
     * Installs every certificate in [certificates] one after another,
     * verifying each against a fresh store scan, and only then cleans
     * up old NetFree CAs (see [removeInstalledCertificatesSequentially]).
     *
     * Cleanup never deletes a still-usable old certificate (valid or
     * not yet valid) that has no verified replacement: a replacement
     * is a verified new certificate with the same subject. That covers
     * a certificate whose replacement was skipped at download time
     * (unparseable on this Android version, so it is not even in
     * [certificates]), one whose replacement failed to install, and a
     * legacy certificate with no counterpart in the united sets. Such
     * certificates are kept and counted in
     * [NetFreeCertificateInstallResult.keptOldCertificates]. Expired
     * old certificates and old certificates with a verified same-
     * subject replacement are removed. If no new certificate verified
     * at all, nothing is removed.
     *
     * Partial failure is reported exactly, not as a bare Boolean:
     * verified/failed new certificates, kept old certificates, removed
     * old certificates and cleanup failures are all in the result.
     * [onProgress] reports (step, totalSteps): the first steps are the
     * installations, the following steps are the old-certificate
     * removals (totalSteps is an upper bound when some old
     * certificates turn out to be kept).
     */
    suspend fun installCertificatesSequentially(
        devicePolicyManager: DevicePolicyManager,
        adminComponent: ComponentName,
        certificates: List<NetFreeCertificate>,
        onProgress: (step: Int, totalSteps: Int) -> Unit = { _, _ -> },
    ): NetFreeCertificateInstallResult {
        require(certificates.isNotEmpty()) { "No certificates to install" }
        val keep = certificates.map { it.sha256 }.toSet()
        val oldCount = withContext(Dispatchers.IO) {
            installedCertificates().count {
                it.userInstalled && it.sha256 !in keep
            }
        }
        val totalSteps = oldCount + certificates.size
        val verifiedFingerprints = linkedSetOf<String>()
        val failedFingerprints = mutableListOf<String>()
        for ((index, certificate) in certificates.withIndex()) {
            onProgress(index + 1, totalSteps)
            // Already installed and valid (e.g. re-running an update):
            // nothing to do, and installCaCert on a duplicate is not
            // relied on. An expired copy with the same fingerprint
            // does not count as a verified replacement.
            val alreadyThere = withContext<Boolean>(Dispatchers.IO) {
                installedCertificates().any {
                    it.userInstalled && it.sha256 == certificate.sha256 &&
                        it.currentlyValid
                }
            }
            if (alreadyThere) {
                verifiedFingerprints += certificate.sha256
                continue
            }
            // Same as removal: the verified re-scan below decides
            // success, not the call's Boolean alone.
            val accepted: Boolean = try {
                withContext<Boolean>(Dispatchers.IO) {
                    devicePolicyManager.installCaCert(adminComponent, certificate.bytes)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                false
            }
            // Verify against a fresh scan even when the call reported
            // failure, and re-scan a few times when it reported
            // success because the store can settle late.
            var verified = false
            repeat(if (accepted) MAX_REMOVAL_ATTEMPTS else 1) {
                if (!verified) {
                    verified = withContext<Boolean>(Dispatchers.IO) {
                        installedCertificates().any {
                            it.userInstalled &&
                                it.sha256 == certificate.sha256 &&
                                it.currentlyValid
                        }
                    }
                    if (!verified && accepted) delay(REMOVAL_SETTLE_DELAY_MS)
                }
            }
            if (verified) {
                verifiedFingerprints += certificate.sha256
            } else {
                // Keep installing the rest (e.g. a key type this Android
                // version cannot store). This certificate's old
                // counterpart is protected in cleanup below and the
                // failure is reported by fingerprint.
                failedFingerprints += certificate.sha256
            }
        }
        // A replacement is a verified new certificate with the same
        // subject as the old one. A still-usable old certificate
        // without one — skipped download, failed install, or legacy
        // subject with no united counterpart — is kept, never deleted
        // by cleanup. Only expired old certificates and old
        // certificates with a verified replacement are removed, and
        // only when at least one new certificate verified.
        val replacements = certificates
            .filter { it.sha256 in verifiedFingerprints }
            .map { normalizeSubject(it.subject) to it.publicKeyAlgorithm.lowercase() }
        fun hasReplacement(certificate: InstalledNetFreeCertificate): Boolean =
            replacements.any { (subject, algorithm) ->
                subject == normalizeSubject(certificate.subject) &&
                    (algorithm.isEmpty() ||
                        certificate.publicKeyAlgorithm.isEmpty() ||
                        algorithm == certificate.publicKeyAlgorithm.lowercase())
            }
        fun isKeptOld(certificate: InstalledNetFreeCertificate): Boolean =
            certificate.sha256 !in keep &&
                certificate.expiresAt.time >= System.currentTimeMillis() &&
                !hasReplacement(certificate)
        val cleanup = if (verifiedFingerprints.isEmpty()) {
            null
        } else {
            removeInstalledCertificatesSequentially(
                devicePolicyManager = devicePolicyManager,
                adminComponent = adminComponent,
                keepFingerprints = keep,
                keepCertificate = ::isKeptOld,
            ) { current, _ ->
                onProgress(
                    certificates.size + current,
                    maxOf(totalSteps, certificates.size + current),
                )
            }
        }
        val remaining = withContext(Dispatchers.IO) { installedCertificates() }
        val remainingOld = remaining.filter {
            it.userInstalled && it.sha256 !in keep
        }
        return NetFreeCertificateInstallResult(
            installed = failedFingerprints.isEmpty(),
            removedOldCertificates = cleanup?.removed ?: 0,
            remainingOldUserCertificates = remainingOld.size,
            remainingSystemCertificates = remaining.count {
                !it.userInstalled && it.sha256 !in keep
            },
            installedCertificates = verifiedFingerprints.size,
            failedFingerprints = failedFingerprints,
            keptOldCertificates = remainingOld.count { isKeptOld(it) },
            // Cleanup failures from the final scan: old certificates
            // that were eligible for removal and are still installed.
            // Kept-without-replacement certificates are not failures.
            cleanupFailedFingerprints = if (cleanup == null) {
                emptyList()
            } else {
                remainingOld.filter { !isKeptOld(it) }.map { it.sha256 }
            },
        )
    }

    fun downloadCertificate(): NetFreeCertificate =
        downloadCertificateFrom(CERTIFICATE_URLS.first())

    /**
     * Downloads all ten official NetFree united root CAs (five X2 for
     * the new filtering version, five united for RL customers not yet
     * migrated). A network/HTTP failure on any one fails the whole
     * update (nothing is installed, so a partial set never replaces
     * the old one). A certificate this Android version cannot even
     * parse (e.g. Ed25519 on old versions) is skipped instead of
     * blocking the rest, but all four RSA roots must succeed or the
     * update fails. Skipped certificates are reported in
     * [NetFreeCertificateDownloadResult.skippedUrls]; install cleanup
     * keeps a still-usable old certificate whose replacement was
     * skipped, so a partial set never deletes it without a
     * replacement.
     */
    fun downloadCertificates(): List<NetFreeCertificate> =
        downloadCertificatesWithReport().certificates

    fun downloadCertificatesWithReport(): NetFreeCertificateDownloadResult {
        val skippedUrls = mutableListOf<String>()
        val downloaded = CERTIFICATE_URLS.mapIndexed { index, url ->
            try {
                downloadCertificateFrom(url)
            } catch (error: IOException) {
                if (error.cause is CertificateException &&
                    index !in REQUIRED_CERTIFICATE_INDEXES
                ) {
                    skippedUrls += url
                    null
                } else {
                    throw error
                }
            }
        }.filterNotNull().distinctBy { it.sha256 }
        if (downloaded.size < REQUIRED_CERTIFICATE_INDEXES.size) {
            throw IOException("NetFree certificate download was incomplete")
        }
        return NetFreeCertificateDownloadResult(downloaded, skippedUrls)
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
        if (certificate.basicConstraints < 0) {
            throw IOException("The downloaded NetFree certificate is not a CA certificate")
        }
        return NetFreeCertificate(
            certificate.encoded,
            subject,
            fingerprint(certificate),
            certificate.publicKey?.algorithm.orEmpty(),
        )
    }

    /**
     * Subject comparison for replacement matching: case, spacing and
     * separator spacing must not make the same root subject look like
     * a different certificate with no replacement.
     */
    private fun normalizeSubject(subject: String): String =
        subject.lowercase()
            .replace(Regex("\\s+"), " ")
            .replace(" ,", ",").replace(", ", ",")
            .replace(" =", "=").replace("= ", "=")
            .trim()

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
