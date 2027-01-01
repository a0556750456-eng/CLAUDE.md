package com.manul.lock

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class GitHubRelease(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val apkUrl: String,
    val hasUpdate: Boolean,
    val repositoryOwner: String,
    val repositoryName: String,
    val expectedSha256: String?,
    val assetSizeBytes: Long,
    /** Parsed from the release notes ("versionCode N"), when present. */
    val candidateVersionCode: Long? = null,
)

object GitHubUpdateManager {
    private const val MAX_APK_BYTES = 100L * 1024L * 1024L
    const val DEFAULT_OWNER = "a0556750456-eng"
    const val DEFAULT_REPO = "CLAUDE.md"

    fun checkForUpdate(
        channel: UpdateChannel,
        owner: String = DEFAULT_OWNER,
        repo: String = DEFAULT_REPO,
        token: String? = null,
    ): GitHubRelease {
        require(isValidRepositoryPart(owner) && isValidRepositoryPart(repo)) {
            "GitHub owner or repository name is invalid."
        }
        // One retry on a network failure only: a transient resolver
        // or connection failure on a working network must not fail
        // the whole update check. HTTP/version errors are answers,
        // not transients, and are never retried.
        var firstFailure: IOException? = null
        repeat(2) { attempt ->
            try {
                return checkForUpdateOnce(channel, owner, repo, token)
            } catch (error: IOException) {
                if (attempt == 1) {
                    firstFailure?.let { error.addSuppressed(it) }
                    throw error
                }
                firstFailure = error
                runCatching { Thread.sleep(700L) }
            }
        }
        throw firstFailure ?: IOException("Update check failed.")
    }

    private fun checkForUpdateOnce(
        channel: UpdateChannel,
        owner: String,
        repo: String,
        token: String?,
    ): GitHubRelease {
        val versionTag = Regex("""[vV]?\d+(\.\d+)*(-[0-9A-Za-z.-]+)?""")
        // Paginate: after many experiment/test releases the newest
        // Stable fell off the first page (per_page=30) and the Stable
        // check reported "no stable release" / missed it entirely.
        // Pages are newest-first; stop once the channel has a
        // candidate, the pages run out, or the cap is hit.
        val channelReleases = mutableListOf<org.json.JSONObject>()
        var page = 1
        while (true) {
            val releases = fetchReleasesPage(owner, repo, token, page)
            val eligible = (0 until releases.length())
                .map { releases.getJSONObject(it) }
                .filter { !it.optBoolean("draft", true) }
                // Skip non-version tags (e.g. installer releases) instead of
                // failing the whole check while comparing versions.
                .filter { versionTag.matches(it.optString("tag_name")) }
                // A newest release without a Manul APK asset
                // (home-only / installer) must not block updating
                // from the newest release that actually has one.
                .filter { release ->
                    val assets = release.optJSONArray("assets")
                    assets != null && hasManulApkAsset(
                        (0 until assets.length()).map {
                            assets.getJSONObject(it).optString("name")
                        },
                    )
                }
            // Keep channels strictly separate. A prerelease channel must
            // never silently install a stable release, or the selected mode
            // would not match the user's expectation.
            channelReleases += if (channel == UpdateChannel.PREBUILD) {
                eligible.filter { it.optBoolean("prerelease", false) }
            } else {
                eligible.filterNot { it.optBoolean("prerelease", false) }
            }
            if (!shouldFetchNextReleasePage(
                    pageSize = releases.length(),
                    perPage = RELEASES_PER_PAGE,
                    candidatesFound = channelReleases.isNotEmpty(),
                    page = page,
                    maxPages = MAX_RELEASE_PAGES,
                )
            ) break
            page++
        }
        val release = channelReleases.maxWithOrNull { left, right ->
            compareReleaseVersions(
                left.getString("tag_name").removePrefix("v").removePrefix("V"),
                right.getString("tag_name").removePrefix("v").removePrefix("V"),
            )
        }
            ?: throw IllegalStateException(
                if (channel == UpdateChannel.PREBUILD) {
                    "No prerelease build is available. Switch to the Stable channel or wait for a test build."
                } else {
                    "No stable Manul release is published yet"
                },
            )
        val tagName = release.getString("tag_name")
        val versionName = tagName.removePrefix("v").removePrefix("V")
        val assets = release.getJSONArray("assets")
        val assetList = (0 until assets.length()).map { assets.getJSONObject(it) }
        // Experiment prereleases named the Manul APK manul-experiment.apk;
        // accept it as a fallback so in-app update works on those too.
        val apkAssetName = selectManulApkAssetName(assetList.map { it.optString("name") })
            ?: throw IllegalStateException("Release $tagName has no Manul APK asset")
        val apkAsset = assetList.first { it.optString("name") == apkAssetName }
        val apkUrl = apkAsset.optString("browser_download_url").takeIf(String::isNotBlank)
            ?: throw IllegalStateException("Release $tagName has no Manul APK download URL")
        val assetUrl = URL(apkUrl)
        if (
            assetUrl.protocol != "https" ||
            assetUrl.host != "github.com" ||
            !assetUrl.path.startsWith("/$owner/$repo/releases/download/")
        ) {
            throw IllegalStateException("Release APK URL is not a trusted GitHub HTTPS URL")
        }
        val digest = apkAsset.optString("digest")
            .removePrefix("sha256:")
            .takeIf { it.matches(Regex("[a-fA-F0-9]{64}")) }
        val candidateVersionCode = parseReleaseVersionCode(release.optString("body"))
        return GitHubRelease(
            tagName = tagName,
            versionName = versionName,
            releaseNotes = release.optString("body").ifBlank { "ללא הערות לגרסה זו." },
            apkUrl = apkUrl,
            hasUpdate = isNewerRelease(
                versionName, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE,
                candidateVersionCode,
            ),
            repositoryOwner = owner,
            repositoryName = repo,
            expectedSha256 = digest,
            assetSizeBytes = apkAsset.optLong("size", 0L),
            candidateVersionCode = candidateVersionCode,
        )
    }

    private fun fetchReleasesPage(
        owner: String,
        repo: String,
        token: String?,
        page: Int,
    ): JSONArray {
        val releasesUrl =
            "https://api.github.com/repos/$owner/$repo/releases?per_page=$RELEASES_PER_PAGE&page=$page"
        val connection = PermanentHttps.open(releasesUrl).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Manul-Android/${BuildConfig.VERSION_NAME}")
            token?.takeIf(String::isNotBlank)?.let { setRequestProperty("Authorization", "Bearer $it") }
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) {
                throw IllegalStateException("GitHub API returned HTTP $status")
            }
            return JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    internal const val RELEASES_PER_PAGE = 100
    internal const val MAX_RELEASE_PAGES = 10

    internal fun shouldFetchNextReleasePage(
        pageSize: Int,
        perPage: Int,
        candidatesFound: Boolean,
        page: Int,
        maxPages: Int,
    ): Boolean =
        !candidatesFound && pageSize >= perPage && page < maxPages

    /** CI writes "versionCode N" into every release's notes. */
    internal fun parseReleaseVersionCode(body: String?): Long? =
        body?.let { Regex("""versionCode\s+(\d+)""").find(it) }
            ?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }

    fun downloadApk(
        context: Context,
        release: GitHubRelease,
        destination: File,
        token: String? = null,
        onProgress: (Int) -> Unit = {},
    ): File {
        val connection = openApkConnection(
            URL(release.apkUrl),
            release.repositoryOwner,
            release.repositoryName,
            token,
        )
        var valid = false
        try {
            val status = connection.responseCode
            if (status != 200) {
                throw IllegalStateException("APK download returned HTTP $status")
            }
            val expectedLength = connection.contentLengthLong
            validateApkLength(expectedLength, release.assetSizeBytes, MAX_APK_BYTES)
            var downloaded = 0L
            var lastProgress = -1
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            connection.inputStream.use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        downloaded += count
                        if (downloaded > MAX_APK_BYTES) {
                            throw IllegalStateException("APK exceeds the 100 MB download limit")
                        }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        val progress = (downloaded * 100 / expectedLength).toInt().coerceIn(0, 100)
                        if (progress != lastProgress) {
                            lastProgress = progress
                            onProgress(progress)
                        }
                    }
                    output.fd.sync()
                }
            }
            validateDownloadedApkLength(downloaded, expectedLength)
            val header = ByteArray(4)
            destination.inputStream().use { input ->
                require(input.read(header) == header.size) { "Downloaded file is not an APK ZIP archive" }
                validateApkHeader(header)
            }
            @Suppress("DEPRECATION")
            val archive = context.packageManager.getPackageArchiveInfo(destination.absolutePath, 0)
                ?: throw IllegalStateException("Android could not parse the downloaded APK")
            require(archive.packageName == context.packageName) { "Downloaded APK has the wrong package name" }
            // A newer tag with a same/lower versionCode cannot update the
            // installed app (Android rejects it, or it reinstalls and the
            // update prompt loops). Fail here with a clear reason instead.
            val archiveVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                archive.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                archive.versionCode.toLong()
            }
            require(archiveVersionCode > BuildConfig.VERSION_CODE) {
                "Downloaded APK versionCode $archiveVersionCode is not newer than installed ${BuildConfig.VERSION_CODE}"
            }
            require(
                verifyArchiveSignature(context, destination, context.packageName),
            ) { "Downloaded APK signature does not match the installed app" }
            if (release.expectedSha256 != null) {
                val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualSha256.equals(release.expectedSha256, ignoreCase = true)) {
                    throw IllegalStateException("Downloaded APK checksum does not match the GitHub release digest.")
                }
            }
            valid = true
            return destination
        } finally {
            connection.disconnect()
            if (!valid && destination.exists() && !destination.delete()) {
                android.util.Log.w("GitHubUpdate", "Could not delete invalid APK download")
            }
        }
    }

    internal fun openApkConnection(
        initialUrl: URL,
        owner: String,
        repo: String,
        token: String?,
    ): HttpURLConnection {
        val allowedHosts = setOf("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com")
        var url = initialUrl
        repeat(5) {
            if (
                url.protocol != "https" ||
                url.host !in allowedHosts ||
                (url.host == "github.com" && !url.path.startsWith("/$owner/$repo/releases/download/"))
            ) {
                throw IllegalStateException("APK download redirected to an untrusted host")
            }
            val connection = PermanentHttps.open(url).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Manul-Android/${BuildConfig.VERSION_NAME}")
                instanceFollowRedirects = false
                if (url.host == "github.com") {
                    token?.takeIf(String::isNotBlank)?.let { setRequestProperty("Authorization", "Bearer $it") }
                }
            }
            val status = connection.responseCode
            if (status in 300..399) {
                val location = connection.getHeaderField("Location")
                    ?: throw IllegalStateException("APK redirect had no destination")
                url = URL(url, location)
                connection.disconnect()
            } else {
                return connection
            }
        }
        throw IllegalStateException("APK download exceeded the redirect limit")
    }

    private fun isValidRepositoryPart(value: String): Boolean =
        value.length in 1..100 && value.matches(Regex("[A-Za-z0-9_.-]+"))

    /**
     * Test builds are ordered by their build number (versionCode =
     * 1000 + number), never by the semver prefix: an old
     * 1.4.4-test.1259 must not outrank a newer 1.3.9-test.1265, or the
     * updater loops offering versionCode 2259 that cannot install.
     */
    internal fun testBuildNumber(version: String): Long? =
        Regex("""(?:test|experiment)\.(\d+)""")
            .find(version)?.groupValues?.get(1)?.toLongOrNull()

    internal fun compareReleaseVersions(left: String, right: String): Int {
        val leftBuild = testBuildNumber(left)
        val rightBuild = testBuildNumber(right)
        if (leftBuild != null && rightBuild != null) {
            val byBuild = leftBuild.compareTo(rightBuild)
            if (byBuild != 0) return byBuild
        }
        return compareVersions(left, right)
    }

    internal fun selectManulApkAssetName(assetNames: List<String>): String? =
        listOf("app-release.apk", "manul-experiment.apk").firstOrNull { it in assetNames }

    internal fun hasManulApkAsset(assetNames: List<String>): Boolean =
        selectManulApkAssetName(assetNames) != null

    internal fun isNewerRelease(
        candidateVersion: String,
        installedVersion: String,
        installedVersionCode: Int,
        candidateVersionCode: Long? = null,
    ): Boolean {
        val candidateBuild = testBuildNumber(candidateVersion)
        if (candidateBuild != null) return 1000 + candidateBuild > installedVersionCode
        // Exact installability when the notes carry the code: an
        // experiment install (code 1000+run) offered a Stable whose
        // versionName compared newer but whose versionCode was lower
        // could never install -- Android rejects the downgrade after
        // the download. Never offer what cannot install.
        if (candidateVersionCode != null) {
            return candidateVersionCode > installedVersionCode
        }
        // Stable candidate with unknown code on a test/experiment
        // install: installability cannot be proven from the tag, so
        // do not offer it.
        if (testBuildNumber(installedVersion) != null) return false
        return compareVersions(candidateVersion, installedVersion) > 0
    }

    /**
     * True only when the archive's signing certificate(s) exactly
     * match the installed [expectedPackage] (or Manul itself when
     * that package is not installed yet -- Manul Home shares Manul's
     * signing key). Checked before any install session is opened, so
     * a wrong-key APK is rejected with a clear reason instead of
     * failing inside the system installer. No key rotation lineage
     * is used by this project; equality is the correct rule here.
     */
    internal fun verifyArchiveSignature(
        context: Context,
        archiveFile: File,
        expectedPackage: String,
    ): Boolean {
        val archiveCerts = signingCertificateDigests(
            context, archiveFile.absolutePath, archive = true,
        ) ?: return false
        if (archiveCerts.isEmpty()) return false
        val installedCerts = signingCertificateDigests(context, expectedPackage, archive = false)
            ?: signingCertificateDigests(context, context.packageName, archive = false)
            ?: return false
        return archiveCerts == installedCerts
    }

    private fun signingCertificateDigests(
        context: Context,
        pathOrPackage: String,
        archive: Boolean,
    ): Set<String>? = runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val flags = android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
            if (archive) {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(pathOrPackage, flags)
            } else {
                pm.getPackageInfo(pathOrPackage, flags)
            }
        } else {
            @Suppress("DEPRECATION")
            val flags = android.content.pm.PackageManager.GET_SIGNATURES
            if (archive) {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(pathOrPackage, flags)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pathOrPackage, flags)
            }
        } ?: return@runCatching null
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners.orEmpty()
        } else {
            @Suppress("DEPRECATION")
            info.signatures.orEmpty()
        }
        signatures.map { signature ->
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(signature.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }.toSet()
    }.getOrNull()

    private fun compareVersions(left: String, right: String): Int {
        fun parse(value: String): Pair<List<Long>, List<String>?> {
            val parts = value.substringBefore('+').split('-', limit = 2)
            val numbers = parts[0].split('.').map { it.toLongOrNull() ?: throw IllegalStateException("Invalid release version: $value") }
            val preRelease = parts.getOrNull(1)?.split('.')
            return numbers to preRelease
        }
        val (leftNumbers, leftPreRelease) = parse(left)
        val (rightNumbers, rightPreRelease) = parse(right)
        for (index in 0 until leftNumbers.size.coerceAtLeast(rightNumbers.size)) {
            val comparison = (leftNumbers.getOrElse(index) { 0 }).compareTo(rightNumbers.getOrElse(index) { 0 })
            if (comparison != 0) return comparison
        }
        return when {
            leftPreRelease == null && rightPreRelease != null -> 1
            leftPreRelease != null && rightPreRelease == null -> -1
            leftPreRelease == null && rightPreRelease == null -> 0
            else -> {
                val leftParts = requireNotNull(leftPreRelease)
                val rightParts = requireNotNull(rightPreRelease)
                for (index in 0 until leftParts.size.coerceAtLeast(rightParts.size)) {
                    if (index >= leftParts.size) return -1
                    if (index >= rightParts.size) return 1
                    val leftPart = leftParts[index]
                    val rightPart = rightParts[index]
                    val leftNumber = leftPart.toLongOrNull()
                    val rightNumber = rightPart.toLongOrNull()
                    val comparison = when {
                        leftNumber != null && rightNumber != null -> leftNumber.compareTo(rightNumber)
                        leftNumber != null -> -1
                        rightNumber != null -> 1
                        else -> leftPart.compareTo(rightPart)
                    }
                    if (comparison != 0) return comparison
                }
                0
            }
        }
    }
}

enum class UpdateChannel {
    STABLE,
    PREBUILD,
}

internal fun updateProtectionRestoreAction(status: Int): Boolean =
    status != PackageInstaller.STATUS_PENDING_USER_ACTION

fun restoreUpdateProtections(context: Context) {
    runCatching {
        val app = context.applicationContext as? ManulApplication ?: return
        val dpm = context.getSystemService(android.app.admin.DevicePolicyManager::class.java)
        if (dpm.isDeviceOwnerApp(context.packageName) || dpm.isProfileOwnerApp(context.packageName)) {
            dpm.setUninstallBlocked(
                manulAdminComponent(context), context.packageName,
                app.securePreferences.getBoolean("self_protection_consent", false),
            )
        }
        SettingPolicyEnforcementManager.reconcileNow(context)
        app.securePreferences.edit().remove("update_protections_lifted").commit()
    }
}

fun installUpdate(context: Context, apkFile: File, silentWhenDeviceOwner: Boolean) {
    // Manul's own uninstall/install blocks must not block updating
    // Manul itself over the installed version (no uninstall, data kept).
    // The new version re-applies protection from saved settings on launch;
    // on failure the receiver restores the blocks.
    runCatching {
        val dpm = context.getSystemService(android.app.admin.DevicePolicyManager::class.java)
        val admin = manulAdminComponent(context)
        if (dpm.isDeviceOwnerApp(context.packageName)) {
            (context.applicationContext as? ManulApplication)?.securePreferences
                ?.edit()?.putBoolean("update_protections_lifted", true)?.commit()
            dpm.setUninstallBlocked(admin, context.packageName, false)
            listOf(
                android.os.UserManager.DISALLOW_UNINSTALL_APPS,
                android.os.UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
                android.os.UserManager.DISALLOW_INSTALL_APPS,
            ).filter { SettingPolicyEnforcementManager.isRestrictionRequested(context, it) }
                .forEach { dpm.clearUserRestriction(admin, it) }
        }
    }
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
    params.setAppPackageName(context.packageName)
    configureSilentSessionParams(context, params, silentWhenOwner = silentWhenDeviceOwner)

    val installer = context.packageManager.packageInstaller
    val sessionId = installer.createSession(params)
    try {
        installer.openSession(sessionId).use { session ->
            apkFile.inputStream().use { input ->
                session.openWrite("manul-update.apk", 0, apkFile.length()).use { output ->
                    input.copyTo(output)
                    session.fsync(output)
                }
            }
            val intent = Intent(context, UpdateInstallReceiver::class.java)
                .setAction(UpdateInstallReceiver.ACTION_INSTALL_STATUS)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val statusIntent = PendingIntent.getBroadcast(context, sessionId, intent, flags)
            session.commit(statusIntent.intentSender)
        }
    } catch (error: Exception) {
        // Like the other installers: never leak an orphan session
        // (it holds the staged APK) when writing/committing fails.
        installer.abandonSession(sessionId)
        restoreUpdateProtections(context)
        throw error
    }
}

class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(
            PackageInstaller.EXTRA_STATUS,
            PackageInstaller.STATUS_FAILURE,
        )
        // Logging is best-effort; the confirmation launch below
        // must still run even if the Application is unexpected.
        val app = context.applicationContext as? ManulApplication
        val isAppInstall = intent.getStringExtra(EXTRA_INSTALL_KIND) == KIND_APP
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> app?.recordLog(
                "INFO",
                if (isAppInstall) "התקנת האפליקציה הושלמה בהצלחה." else "התקנת העדכון הושלמה בהצלחה.",
            )
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                app?.recordLog(
                    "INFO",
                    if (isAppInstall) "נדרש אישור משתמש להשלמת התקנת אפליקציה."
                    else "נדרשת אישור משתמש להשלמת התקנת העדכון.",
                )
                val confirmation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                confirmation?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (confirmation != null) context.startActivity(confirmation)
            }
            else -> {
                val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                app?.recordLog(
                    "ERROR",
                    "${if (isAppInstall) "התקנת האפליקציה" else "התקנת העדכון"} נכשלה: ${detail ?: "קוד מצב $status"}",
                )
            }
        }
        if (!isAppInstall && updateProtectionRestoreAction(status)) {
            restoreUpdateProtections(context)
        }
        if (isAppInstall) {
            context.sendBroadcast(
                Intent(ACTION_APP_RESULT)
                    .setPackage(context.packageName)
                    .putExtra(PackageInstaller.EXTRA_STATUS, status)
                    .putExtra(
                        PackageInstaller.EXTRA_STATUS_MESSAGE,
                        intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE),
                    ),
            )
        }
    }

    companion object {
        const val ACTION_INSTALL_STATUS = "com.manul.lock.UPDATE_INSTALL_STATUS"
        const val EXTRA_INSTALL_KIND = "install_kind"
        const val KIND_APP = "app"
        const val ACTION_APP_RESULT = "com.manul.lock.APP_INSTALL_RESULT"
    }
}
