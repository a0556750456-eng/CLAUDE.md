package com.manul.lock

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import org.json.JSONArray

/**
 * Manul Home download / update inside Manul: no GitHub page is opened.
 * Finds the newest experiment release asset, verifies it (trusted
 * host/redirects, size, digest, package, versionCode newer than the
 * installed Home, signing certificate matching the installed Home /
 * Manul), and only then submits it to Android's installer. The
 * result message says "submitted", never "installer opened" or
 * "installed": the real outcome arrives via UpdateInstallReceiver.
 */
object HomeUpdater {
    const val HOME_PACKAGE = "com.manul.home"
    private const val HOME_ASSET = "manul-home-experiment.apk"
    private const val MAX_APK_BYTES = 100L * 1024L * 1024L
    private const val PER_PAGE = 100
    private const val MAX_PAGES = 5

    data class Latest(
        val tag: String,
        val homeApkUrl: String,
        /** 1000 + experiment build number, when the tag carries one. */
        val versionCode: Long?,
        val assetSizeBytes: Long = 0L,
        val expectedSha256: String? = null,
    )

    fun installedHomeVersion(context: Context): String? = runCatching {
        context.packageManager.getPackageInfo(HOME_PACKAGE, 0).versionName
    }.getOrNull()

    fun installedHomeVersionCode(context: Context): Long? = runCatching {
        val info = context.packageManager.getPackageInfo(HOME_PACKAGE, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
        else @Suppress("DEPRECATION") info.versionCode.toLong()
    }.getOrNull()

    fun ownVersionCode(context: Context): Long? = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
        else @Suppress("DEPRECATION") info.versionCode.toLong()
    }.getOrNull()

    /**
     * Manul and Manul Home ship with the same versionCode in every
     * experiment build. Updating Manul alone therefore leaves Home
     * behind -- its side menu/drawer code simply is not the new code,
     * however new Manul looks. A lower Home versionCode is a stale
     * Home that needs its own update, detectable without network.
     */
    fun homeIsStale(context: Context): Boolean {
        val home = installedHomeVersionCode(context) ?: return false
        val own = ownVersionCode(context) ?: return false
        return home < own
    }

    /**
     * True only when [latest] can actually install over the current
     * Home: a candidate whose versionCode is not newer (e.g. after
     * switching channels) is never offered as an update.
     */
    fun isUpdateAvailable(context: Context, latest: Latest): Boolean {
        val candidate = latest.versionCode ?: return false
        val installed = installedHomeVersionCode(context) ?: return true
        return candidate > installed
    }

    /** Experiment build number from a tag, or null. */
    internal fun buildNumberFromTag(tag: String): Long? =
        GitHubUpdateManager.testBuildNumber(tag.removePrefix("v").removePrefix("V"))

    internal fun versionCodeFromTag(tag: String): Long? =
        buildNumberFromTag(tag)?.let { 1000 + it }

    /** Network call: run off the main thread. */
    fun latest(): Latest? = runCatching {
        // Paginate and pick the highest build number, not merely the
        // first asset in API order: a re-published older release or a
        // page full of Manul-only releases must not hide or downgrade
        // the real newest Home.
        var best: Latest? = null
        var page = 1
        while (page <= MAX_PAGES) {
            val text = PermanentHttps.open(
                "https://api.github.com/repos/${GitHubUpdateManager.DEFAULT_OWNER}/" +
                    "${GitHubUpdateManager.DEFAULT_REPO}/releases?per_page=$PER_PAGE&page=$page",
            ).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Manul-Android/${BuildConfig.VERSION_NAME}")
            }.inputStream.bufferedReader().use { it.readText() }
            val releases = JSONArray(text)
            for (i in 0 until releases.length()) {
                val release = releases.getJSONObject(i)
                if (release.optBoolean("draft", true)) continue
                val assets = release.optJSONArray("assets") ?: continue
                for (j in 0 until assets.length()) {
                    val asset = assets.getJSONObject(j)
                    if (asset.optString("name") != HOME_ASSET) continue
                    val tag = release.optString("tag_name")
                    val candidate = Latest(
                        tag = tag,
                        homeApkUrl = asset.optString("browser_download_url"),
                        versionCode = versionCodeFromTag(tag)
                            ?: GitHubUpdateManager.parseReleaseVersionCode(
                                release.optString("body"),
                            ),
                        assetSizeBytes = asset.optLong("size", 0L),
                        expectedSha256 = asset.optString("digest")
                            .removePrefix("sha256:")
                            .takeIf { it.matches(Regex("[a-fA-F0-9]{64}")) },
                    )
                    val currentBest = best
                    if (candidate.homeApkUrl.isNotBlank() &&
                        (currentBest == null ||
                            (candidate.versionCode ?: -1) > (currentBest.versionCode ?: -1))
                    ) {
                        best = candidate
                    }
                }
            }
            if (!GitHubUpdateManager.shouldFetchNextReleasePage(
                    pageSize = releases.length(),
                    perPage = PER_PAGE,
                    candidatesFound = best != null,
                    page = page,
                    maxPages = MAX_PAGES,
                )
            ) break
            page++
        }
        best
    }.getOrNull()

    /** Network + file IO: run off the main thread. Returns a message. */
    fun downloadAndInstall(context: Context, hebrew: Boolean): String {
        val latest = latest() ?: return if (hebrew) {
            "לא נמצא עדכון למסך הבית כרגע."
        } else "No Manul Home update found."
        val installedCode = installedHomeVersionCode(context)
        if (installedCode != null && !isUpdateAvailable(context, latest)) {
            return if (hebrew) {
                "מסך הבית המותקן (${installedHomeVersion(context)}) אינו ישן מהגרסה הזמינה (${latest.tag}); לא הותקן דבר."
            } else {
                "Installed Manul Home (${installedHomeVersion(context)}) is not older than ${latest.tag}; nothing was installed."
            }
        }
        val file = File(context.cacheDir, "manul-home-update.apk")
        var sessionId: Int? = null
        return try {
            downloadVerified(context, latest, file)
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL,
            )
            params.setAppPackageName(HOME_PACKAGE)
            configureSilentSessionParams(context, params, silentWhenOwner = true)
            val id = installer.createSession(params)
            sessionId = id
            installer.openSession(id).use { session ->
                session.openWrite("manul-home.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                // Real status receiver: it launches Android's
                // confirmation when needed and logs the outcome.
                val intent = Intent(context, UpdateInstallReceiver::class.java)
                    .setAction(UpdateInstallReceiver.ACTION_INSTALL_STATUS)
                    .putExtra(
                        UpdateInstallReceiver.EXTRA_INSTALL_KIND,
                        UpdateInstallReceiver.KIND_APP,
                    )
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        PendingIntent.FLAG_MUTABLE
                    } else {
                        0
                    }
                val pending = PendingIntent.getBroadcast(context, id, intent, flags)
                session.commit(pending.intentSender)
            }
            sessionId = null
            if (hebrew) {
                "מסך הבית ${latest.tag} הורד, אומת (גרסה וחתימה) ונשלח להתקנה ב-Android. אם יופיע מסך אישור, אשרו אותו; ההתקנה עצמה טרם הסתיימה."
            } else {
                "Manul Home ${latest.tag} was downloaded, verified (version and signature) and submitted to Android for installation. Confirm if Android asks; installation is not finished yet."
            }
        } catch (failure: Exception) {
            sessionId?.let { id ->
                runCatching { context.packageManager.packageInstaller.abandonSession(id) }
            }
            if (hebrew) {
                "הורדת מסך הבית נכשלה ולא הותקן דבר: ${failure.localizedMessage.orEmpty()}"
            } else {
                "Manul Home download failed; nothing was installed: ${failure.localizedMessage.orEmpty()}"
            }
        }
    }

    /**
     * Downloads [latest] to [file] and verifies, before any install
     * session exists: trusted GitHub host + redirects, exact size,
     * SHA-256 digest when GitHub provides one, APK header, package
     * name, versionCode newer than the installed Home (and matching
     * the tag), and signing certificate.
     */
    private fun downloadVerified(context: Context, latest: Latest, file: File) {
        val connection = GitHubUpdateManager.openApkConnection(
            java.net.URL(latest.homeApkUrl),
            GitHubUpdateManager.DEFAULT_OWNER,
            GitHubUpdateManager.DEFAULT_REPO,
            null,
        )
        var valid = false
        try {
            val status = connection.responseCode
            check(status == 200) { "APK download returned HTTP $status" }
            val expectedLength = connection.contentLengthLong
            validateApkLength(expectedLength, latest.assetSizeBytes, MAX_APK_BYTES)
            var downloaded = 0L
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            connection.inputStream.use { input ->
                FileOutputStream(file).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        downloaded += count
                        check(downloaded <= MAX_APK_BYTES) {
                            "APK exceeds the 100 MB download limit"
                        }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            validateDownloadedApkLength(downloaded, expectedLength)
            val header = ByteArray(4)
            file.inputStream().use { input ->
                require(input.read(header) == header.size) {
                    "Downloaded file is not an APK ZIP archive"
                }
                validateApkHeader(header)
            }
            if (latest.expectedSha256 != null) {
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                check(actual.equals(latest.expectedSha256, ignoreCase = true)) {
                    "Downloaded APK checksum does not match the GitHub release digest."
                }
            }
            @Suppress("DEPRECATION")
            val archive = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
                ?: error("Android could not parse the downloaded APK")
            require(archive.packageName == HOME_PACKAGE) {
                "Downloaded APK has the wrong package name: ${archive.packageName}"
            }
            val archiveVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                archive.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                archive.versionCode.toLong()
            }
            if (latest.versionCode != null) {
                require(archiveVersionCode == latest.versionCode) {
                    "Downloaded APK versionCode $archiveVersionCode does not match ${latest.tag}"
                }
            }
            val installedCode = installedHomeVersionCode(context)
            if (installedCode != null) {
                require(archiveVersionCode > installedCode) {
                    "Downloaded APK versionCode $archiveVersionCode is not newer than installed $installedCode"
                }
            }
            require(
                GitHubUpdateManager.verifyArchiveSignature(context, file, HOME_PACKAGE),
            ) { "Downloaded APK signature does not match Manul Home / Manul" }
            valid = true
        } finally {
            connection.disconnect()
            if (!valid && file.exists()) file.delete()
        }
    }
}
