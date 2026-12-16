package com.manul.lock

import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.JsonReader
import android.util.JsonToken
import com.aurora.gplayapi.GooglePlayApi
import com.aurora.gplayapi.data.models.AuthData
import com.aurora.gplayapi.data.models.App
import com.aurora.gplayapi.data.providers.DeviceInfoProvider
import com.aurora.gplayapi.helpers.AppDetailsHelper
import com.aurora.gplayapi.helpers.AuthHelper
import com.aurora.gplayapi.helpers.PurchaseHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.InputStreamReader
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.Properties
import java.util.UUID
import java.util.jar.JarInputStream

enum class AppUpdateSource {
    GOOGLE_PLAY,
    FDROID,
    GITHUB,
}

data class AppUpdate(
    val packageName: String,
    val appName: String,
    val installedVersion: String,
    val availableVersion: String,
    val availableVersionCode: Long,
    val source: AppUpdateSource,
    val sizeBytes: Long,
    val changelog: String,
    val playOfferType: Int = 0,
    val fdroidApkName: String? = null,
    val fdroidSha256: String? = null,
)

data class UpdateScanResult(
    val updates: List<AppUpdate>,
    val sourceErrors: List<String>,
    val successfulSources: Int,
)

private data class ScanEvent(val result: UpdateScanResult, val sourceComplete: Boolean)

object UpdateCenterManager {
    private const val FDROID_INDEX_URL = "https://f-droid.org/repo/index-v1.jar"
    private const val AURORA_DISPENSER_URL = "https://auroraoss.com/api/auth"
    private const val MAX_INDEX_BYTES = 128L * 1024L * 1024L
    private const val MAX_APK_BYTES = 250L * 1024L * 1024L

    suspend fun scanInstalledApps(
        context: Context,
        preferences: SharedPreferences,
        onPartialResult: suspend (UpdateScanResult) -> Unit = {},
    ): UpdateScanResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val packageManager = appContext.packageManager
        val installed = packageManager.getInstalledPackages(0)
            .asSequence()
            .filter { it.packageName != appContext.packageName && isUpdatablePackage(it.applicationInfo?.flags) }
            .associateBy { it.packageName }
        coroutineScope {
            val results = kotlinx.coroutines.channels.Channel<ScanEvent>(kotlinx.coroutines.channels.Channel.UNLIMITED)
            val google = async {
                val result = scanGooglePlay(appContext, preferences, installed, packageManager) { batch ->
                    results.send(ScanEvent(UpdateScanResult(batch, emptyList(), 0), false))
                }
                results.send(ScanEvent(result, true))
            }
            val fdroid = async {
                val result = try {
                    UpdateScanResult(scanFdroidIndex(installed, packageManager), emptyList(), 1)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    android.util.Log.w("UpdateCenter", "F-Droid scan failed.", error)
                    UpdateScanResult(emptyList(), listOf("F-Droid scan failed; check the network connection."), 0)
                }
                results.send(ScanEvent(result, true))
            }
            val updates = mutableMapOf<String, AppUpdate>()
            val errors = mutableListOf<String>()
            var successfulSources = 0
            var completedSources = 0
            while (completedSources < 2) {
                val event = results.receive()
                val result = event.result
                if (event.sourceComplete) completedSources++
                result.updates.forEach { candidate ->
                    val previous = updates[candidate.packageName]
                    if (previous == null || candidate.availableVersionCode > previous.availableVersionCode) {
                        updates[candidate.packageName] = candidate
                    }
                }
                errors += result.sourceErrors
                successfulSources += result.successfulSources
                onPartialResult(UpdateScanResult(updates.values.sortedBy { it.appName.lowercase(Locale.ROOT) }, errors.toList(), successfulSources))
            }
            google.await()
            fdroid.await()
            results.close()
            UpdateScanResult(updates.values.sortedBy { it.appName.lowercase(Locale.ROOT) }, errors, successfulSources)
        }
    }

    private suspend fun scanGooglePlay(
        appContext: Context,
        preferences: SharedPreferences,
        installed: Map<String, PackageInfo>,
        packageManager: PackageManager,
        onBatch: suspend (List<AppUpdate>) -> Unit,
    ): UpdateScanResult {
        return try {
            val authData = if (preferences.getString(GOOGLE_ACCOUNT_MODE, MODE_ANONYMOUS) == MODE_GOOGLE) {
                val email = preferences.getString(GOOGLE_ACCOUNT_EMAIL, null)
                    ?.takeIf(String::isNotBlank)
                    ?: throw IllegalStateException("Google account email is missing.")
                val aasToken = preferences.getString(GOOGLE_ACCOUNT_AAS_TOKEN, null)
                    ?.takeIf(String::isNotBlank)
                    ?: throw IllegalStateException("Google AAS token is missing.")
                buildGoogleAuthData(appContext, email, aasToken)
            } else {
                buildAnonymousAuthData(appContext)
            }
            val batches = installed.keys.toList().chunked(25)
            val limiter = Semaphore(4)
            val batchResults = coroutineScope {
                batches.map { packageBatch ->
                    async {
                        limiter.withPermit {
                            try {
                                val details = AppDetailsHelper(authData).getAppByPackageName(packageBatch)
                                val updates = details.mapNotNull { app ->
                                    val packageInfo = installed[app.packageName]
                                    if (packageInfo != null && app.versionCode.toLong() > packageInfo.versionCodeLong()) {
                                        app.toUpdate(packageInfo, packageManager)
                                    } else null
                                }
                                onBatch(updates)
                                updates
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                android.util.Log.w("UpdateCenter", "A Google Play package batch failed (${error.javaClass.simpleName}).")
                                null
                            }
                        }
                    }
                }.awaitAll()
            }
            val failedBatches = batchResults.count { it == null }
            UpdateScanResult(
                batchResults.filterNotNull().flatten(),
                if (failedBatches > 0) listOf("Google Play could not scan $failedBatches package groups.") else emptyList(),
                if (failedBatches < batches.size || batches.isEmpty()) 1 else 0,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            android.util.Log.w("UpdateCenter", "Google Play scan failed (${error.javaClass.simpleName}).")
            UpdateScanResult(emptyList(), listOf("Google Play scan failed; check the account and network connection."), 0)
        }
    }

    fun installUpdate(
        context: Context,
        update: AppUpdate,
        preferences: SharedPreferences,
        onProgress: (Int?) -> Unit = {},
        onInstalling: () -> Unit = {},
    ) {
        val sessionFolder = File(context.cacheDir, "app-update-${UUID.randomUUID()}")
        check(sessionFolder.mkdirs()) { "Could not create an app update cache directory." }
        try {
            val apks = when (update.source) {
                AppUpdateSource.FDROID -> listOf(downloadFdroidApk(update, sessionFolder, onProgress))
                AppUpdateSource.GOOGLE_PLAY -> downloadGooglePlayApks(context, update, preferences, sessionFolder, onProgress)
                AppUpdateSource.GITHUB -> error("GitHub updates must use the Manul self-updater.")
            }
            require(apks.isNotEmpty()) { "The update source returned no APK files." }
            onInstalling()
            installApkFiles(context, update.packageName, apks)
        } finally {
            sessionFolder.listFiles()?.forEach { file ->
                if (!file.delete()) file.deleteOnExit()
            }
            if (!sessionFolder.delete()) sessionFolder.deleteOnExit()
        }
    }

    internal fun isUpdatablePackage(applicationFlags: Int?): Boolean {
        if (applicationFlags == null) return false
        return applicationFlags and ApplicationInfo.FLAG_SYSTEM == 0 ||
            applicationFlags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0
    }

    private fun PackageInfo.versionCodeLong(): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) longVersionCode else versionCode.toLong()

    private fun App.toUpdate(packageInfo: PackageInfo, packageManager: PackageManager): AppUpdate {
        val label = packageManager.getApplicationLabel(
            requireNotNull(packageInfo.applicationInfo) { "Installed package metadata is unavailable." },
        ).toString()
        return AppUpdate(
            packageName = packageName,
            appName = displayName.ifBlank { label },
            installedVersion = packageInfo.versionName.orEmpty().ifBlank { packageInfo.versionCodeLong().toString() },
            availableVersion = versionName.ifBlank { versionCode.toString() },
            availableVersionCode = versionCode.toLong(),
            source = AppUpdateSource.GOOGLE_PLAY,
            sizeBytes = size,
            changelog = changes,
            playOfferType = offerType,
        )
    }

    private fun loadDeviceProperties(context: Context): Properties =
        Properties().apply {
            context.resources.openRawResource(com.aurora.gplayapi.R.raw.gplayapi_px_3a).use { load(it) }
        }

    private fun buildGoogleAuthData(context: Context, email: String, aasToken: String): AuthData {
        val locale = Locale.getDefault()
        val device = DeviceInfoProvider(loadDeviceProperties(context), locale.toString())
        val data = AuthData(email, aasToken).apply {
            this.locale = locale
            deviceInfoProvider = device
        }
        val api = GooglePlayApi(data)
        val deviceId = api.generateGsfId(device)
        if (deviceId.isBlank() || deviceId == "0") throw IOException("Google Play device check-in failed.")
        data.deviceConfigToken = api.uploadDeviceConfig(device).uploadDeviceConfigToken
        if (data.deviceConfigToken.isBlank()) throw IOException("Google Play device configuration failed.")
        data.authToken = api.generateToken(aasToken, GooglePlayApi.Service.GOOGLE_PLAY)
        if (data.authToken.isBlank()) throw IOException("Google Play authentication failed.")
        return data
    }

    private fun buildAnonymousAuthData(context: Context): AuthData {
        val properties = loadDeviceProperties(context)
        val deviceJson = JSONObject().apply {
            properties.stringPropertyNames().forEach { key ->
                put(key, properties.getProperty(key))
            }
        }.toString()
        val locale = Locale.getDefault()
        val device = DeviceInfoProvider(properties, locale.toString())
        try {
            val bundle = JSONObject(postJson(AURORA_DISPENSER_URL, deviceJson))
            val email = bundle.getString("email").takeIf(String::isNotBlank)
                ?: throw IOException("Aurora dispenser did not return an account email.")
            val token = bundle.getString("authToken").takeIf(String::isNotBlank)
                ?: throw IOException("Aurora dispenser did not return an auth token.")
            val gsfId = bundle.getString("gsfId").takeIf(String::isNotBlank)
                ?: throw IOException("Aurora dispenser did not return a device ID.")
            val config = bundle.getString("deviceConfigToken").takeIf(String::isNotBlank)
                ?: throw IOException("Aurora dispenser did not return a device configuration.")
            return AuthData(email, token, true).apply {
                this.locale = locale
                deviceInfoProvider = device
                this.gsfId = gsfId
                deviceConfigToken = config
                deviceCheckInConsistencyToken = bundle.optString("deviceCheckInConsistencyToken")
                dfeCookie = bundle.optString("dfeCookie")
                isAnonymous = true
            }
        } catch (postError: Exception) {
            try {
                val tokenResponse = JSONObject(getJson(AURORA_DISPENSER_URL))
                val email = tokenResponse.getString("email").takeIf(String::isNotBlank)
                    ?: throw IOException("Aurora dispenser did not return an account email.")
                val token = tokenResponse.getString("auth").takeIf(String::isNotBlank)
                    ?: throw IOException("Aurora dispenser did not return an auth token.")
                return AuthHelper.buildInsecure(email, token, locale, device)
            } catch (getError: Exception) {
                getError.addSuppressed(postError)
                throw IOException("Anonymous Google Play authentication failed.", getError)
            }
        }
    }

    private fun postJson(url: String, body: String): String = dispenserRequest(url, body)

    private fun getJson(url: String): String = dispenserRequest(url, null)

    private fun dispenserRequest(url: String, body: String?): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            requestMethod = if (body == null) "GET" else "POST"
            doOutput = body != null
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("User-Agent", "Manul-Android/${BuildConfig.VERSION_NAME}")
        }
        try {
            if (body != null) connection.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(body) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                throw IOException("Aurora dispenser returned HTTP $status.")
            }
            return response
        } finally {
            connection.disconnect()
        }
    }

    private fun scanFdroidIndex(
        installed: Map<String, PackageInfo>,
        packageManager: PackageManager,
    ): List<AppUpdate> {
        val connection = openTrustedDownloadConnection(URL(FDROID_INDEX_URL), "f-droid.org")
        try {
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("F-Droid index returned HTTP ${connection.responseCode}.")
            }
            val expectedLength = connection.contentLengthLong
            if (expectedLength > MAX_INDEX_BYTES) {
                throw IllegalStateException("F-Droid index exceeds the 128 MB size limit.")
            }
            JarInputStream(connection.inputStream).use { jar ->
                var entry = jar.nextJarEntry
                while (entry != null) {
                    if (entry.name == "index-v1.json") {
                        val reader = JsonReader(
                            InputStreamReader(BoundedInputStream(jar, MAX_INDEX_BYTES), Charsets.UTF_8),
                        )
                        return readFdroidPackages(reader, installed, packageManager)
                    }
                    entry = jar.nextJarEntry
                }
            }
            throw IllegalStateException("F-Droid index archive does not contain index-v1.json.")
        } finally {
            connection.disconnect()
        }
    }

    private fun readFdroidPackages(
        reader: JsonReader,
        installed: Map<String, PackageInfo>,
        packageManager: PackageManager,
    ): List<AppUpdate> {
        val updates = mutableListOf<AppUpdate>()
        reader.use {
            reader.beginObject()
            while (reader.hasNext()) {
                val name = reader.nextName()
                if (name != "packages") {
                    reader.skipValue()
                    continue
                }
                reader.beginObject()
                while (reader.hasNext()) {
                    val packageName = reader.nextName()
                    val installedPackage = installed[packageName]
                    if (installedPackage == null) {
                        reader.skipValue()
                        continue
                    }
                    val candidate = readFdroidVersions(reader, packageName, installedPackage, packageManager)
                    if (candidate != null) updates += candidate
                }
                reader.endObject()
            }
            reader.endObject()
        }
        return updates
    }

    private fun readFdroidVersions(
        reader: JsonReader,
        packageName: String,
        installedPackage: PackageInfo,
        packageManager: PackageManager,
    ): AppUpdate? {
        var best: FdroidVersion? = null
        reader.beginArray()
        while (reader.hasNext()) {
            var versionCode = -1L
            var versionName = ""
            var apkName = ""
            var sizeBytes = 0L
            var hash = ""
            var hashType = ""
            var changelog = ""
            reader.beginObject()
            while (reader.hasNext()) {
                val field = reader.nextName()
                if (reader.peek() == JsonToken.NULL) {
                    reader.nextNull()
                    continue
                }
                when (field) {
                    "versionCode" -> versionCode = reader.nextLong()
                    "versionName" -> versionName = reader.nextString()
                    "apkName" -> apkName = reader.nextString()
                    "size" -> sizeBytes = reader.nextLong()
                    "hash" -> hash = reader.nextString()
                    "hashType" -> hashType = reader.nextString()
                    "whatsNew" -> if (reader.peek() == JsonToken.STRING) {
                        changelog = reader.nextString()
                    } else {
                        reader.skipValue()
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            if (
                versionCode > installedPackage.versionCodeLong() &&
                (best == null || versionCode > best.versionCode)
            ) {
                best = FdroidVersion(versionCode, versionName, apkName, sizeBytes, hash, hashType, changelog)
            }
        }
        reader.endArray()
        val latest = best ?: return null
        val safeApkName = latest.apkName.takeIf {
            it.isNotBlank() && '/' !in it && '\\' !in it && it != "." && it != ".."
        } ?: throw IllegalStateException("F-Droid returned an invalid APK name for $packageName.")
        val sha256 = latest.hash.takeIf {
            latest.hashType.equals("sha256", ignoreCase = true) && it.matches(Regex("[a-fA-F0-9]{64}"))
        } ?: throw IllegalStateException("F-Droid did not provide a valid SHA-256 for $packageName.")
        val label = packageManager.getApplicationLabel(
            requireNotNull(installedPackage.applicationInfo) { "Installed package metadata is unavailable." },
        ).toString()
        return AppUpdate(
            packageName = packageName,
            appName = label,
            installedVersion = installedPackage.versionName.orEmpty()
                .ifBlank { installedPackage.versionCodeLong().toString() },
            availableVersion = latest.versionName.ifBlank { latest.versionCode.toString() },
            availableVersionCode = latest.versionCode,
            source = AppUpdateSource.FDROID,
            sizeBytes = latest.sizeBytes,
            changelog = latest.changelog,
            fdroidApkName = safeApkName,
            fdroidSha256 = sha256.lowercase(Locale.ROOT),
        )
    }

    private data class FdroidVersion(
        val versionCode: Long,
        val versionName: String,
        val apkName: String,
        val sizeBytes: Long,
        val hash: String,
        val hashType: String,
        val changelog: String,
    )

    private fun downloadFdroidApk(update: AppUpdate, folder: File, onProgress: (Int?) -> Unit): File {
        val apkName = requireNotNull(update.fdroidApkName)
        val expectedHash = requireNotNull(update.fdroidSha256)
        val url = URL("https://f-droid.org/repo/$apkName")
        val downloaded = downloadFiles(listOf(url to File(folder, "base.apk")), "f-droid.org", onProgress).single()
        val digest = MessageDigest.getInstance("SHA-256")
        downloaded.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
        check(actualHash.equals(expectedHash, ignoreCase = true)) {
            "F-Droid APK checksum did not match the index."
        }
        return downloaded
    }

    private fun downloadGooglePlayApks(
        context: Context,
        update: AppUpdate,
        preferences: SharedPreferences,
        folder: File,
        onProgress: (Int?) -> Unit,
    ): List<File> {
        val email = preferences.getString(GOOGLE_ACCOUNT_EMAIL, null)
        val authData = if (preferences.getString(GOOGLE_ACCOUNT_MODE, MODE_ANONYMOUS) == MODE_GOOGLE) {
            val accountEmail = email?.takeIf(String::isNotBlank)
                ?: throw IllegalStateException("Google account email is missing.")
            val aasToken = preferences.getString(GOOGLE_ACCOUNT_AAS_TOKEN, null)
                ?.takeIf(String::isNotBlank)
                ?: throw IllegalStateException("Google AAS token is missing.")
            buildGoogleAuthData(context, accountEmail, aasToken)
        } else {
            buildAnonymousAuthData(context)
        }
        val files = PurchaseHelper(authData)
            .purchase(update.packageName, update.availableVersionCode.toInt(), update.playOfferType)
            .filter { it.type == com.aurora.gplayapi.data.models.File.FileType.BASE ||
                it.type == com.aurora.gplayapi.data.models.File.FileType.SPLIT }
        require(files.any { it.type == com.aurora.gplayapi.data.models.File.FileType.BASE }) {
            "Google Play did not return a base APK."
        }
        val downloads = files.mapIndexed { index, file ->
            val name = if (file.type == com.aurora.gplayapi.data.models.File.FileType.BASE) {
                "base.apk"
            } else {
                "split-$index.apk"
            }
            URL(file.url) to File(folder, name)
        }
        return downloadFiles(downloads, null, onProgress)
    }

    private fun downloadFiles(downloads: List<Pair<URL, File>>, allowedHost: String?, onProgress: (Int?) -> Unit): List<File> {
        val connections = mutableListOf<HttpURLConnection>()
        try {
            downloads.forEach { (url, _) ->
                val connection = openTrustedDownloadConnection(url, allowedHost)
                connections.add(connection)
                if (connection.responseCode !in 200..299) {
                    throw IllegalStateException("APK download returned HTTP ${connection.responseCode}.")
                }
                if (connection.contentLengthLong > MAX_APK_BYTES) {
                    throw IllegalStateException("APK exceeds the 250 MB download limit.")
                }
            }
            val lengths = connections.map { it.contentLengthLong }
            val total = if (lengths.all { it > 0 }) lengths.sum() else null
            var completed = 0L
            onProgress(downloadPercentage(0, total))
            connections.forEachIndexed { index, connection ->
                val destination = downloads[index].second
                val contentLength = lengths[index]
                var bytes = 0L
                connection.inputStream.use { input ->
                    FileOutputStream(destination).use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            bytes += read
                            if (bytes > MAX_APK_BYTES) {
                                throw IllegalStateException("APK exceeds the 250 MB download limit.")
                            }
                            output.write(buffer, 0, read)
                            onProgress(downloadPercentage(completed + bytes, total))
                        }
                        output.fd.sync()
                    }
                }
                if (bytes == 0L || contentLength >= 0 && bytes != contentLength) {
                    throw IllegalStateException("APK download was incomplete.")
                }
                completed += bytes
            }
            return downloads.map { it.second }
        } finally {
            connections.forEach { it.disconnect() }
        }
    }

    private fun openTrustedDownloadConnection(initialUrl: URL, allowedHost: String?): HttpURLConnection {
        var url = initialUrl
        repeat(5) {
            val host = url.host.lowercase(Locale.ROOT)
            val isGoogleHost = host == "google.com" || host.endsWith(".google.com") ||
                host == "googleusercontent.com" || host.endsWith(".googleusercontent.com") ||
                host == "googleapis.com" || host.endsWith(".googleapis.com") ||
                host.endsWith(".gvt1.com")
            if (url.protocol != "https" || (allowedHost != null && host != allowedHost) ||
                (allowedHost == null && !isGoogleHost)
            ) {
                throw IllegalStateException("APK download redirected to an untrusted host.")
            }
            val connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                requestMethod = "GET"
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Manul-Android/${BuildConfig.VERSION_NAME}")
            }
            val status = connection.responseCode
            if (status in 300..399) {
                val location = connection.getHeaderField("Location")
                    ?: throw IllegalStateException("APK redirect had no destination.")
                url = URL(url, location)
                connection.disconnect()
            } else {
                return connection
            }
        }
        throw IllegalStateException("APK download exceeded the redirect limit.")
    }

    private fun installApkFiles(context: Context, packageName: String, files: List<File>) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(packageName)
        val devicePolicyManager = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val deviceOwner = devicePolicyManager.isDeviceOwnerApp(context.packageName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(
                if (deviceOwner) PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
                else PackageInstaller.SessionParams.USER_ACTION_REQUIRED,
            )
        }
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                files.forEachIndexed { index, file ->
                    require(file.isFile && file.length() > 0) { "Downloaded APK file is missing or empty." }
                    session.openWrite("update-$index.apk", 0, file.length()).use { output ->
                        file.inputStream().use { input -> input.copyTo(output) }
                        session.fsync(output)
                    }
                }
                val statusIntent = Intent(context, UpdateInstallReceiver::class.java)
                    .setAction(UpdateInstallReceiver.ACTION_INSTALL_STATUS)
                    .putExtra(UpdateInstallReceiver.EXTRA_INSTALL_KIND, UpdateInstallReceiver.KIND_APP)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val callback = PendingIntent.getBroadcast(context, sessionId, statusIntent, flags)
                session.commit(callback.intentSender)
            }
        } catch (error: Exception) {
            installer.abandonSession(sessionId)
            throw error
        }
    }

    private class BoundedInputStream(input: InputStream, private val maxBytes: Long) : FilterInputStream(input) {
        private var bytesRead = 0L

        override fun read(): Int {
            val value = super.read()
            if (value >= 0) countBytes(1)
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = super.read(buffer, offset, length)
            if (count > 0) countBytes(count.toLong())
            return count
        }

        private fun countBytes(count: Long) {
            bytesRead += count
            if (bytesRead > maxBytes) throw IOException("F-Droid index entry exceeds the 128 MB size limit.")
        }
    }

    const val GOOGLE_ACCOUNT_MODE = "gplay_account_mode"
    const val GOOGLE_ACCOUNT_EMAIL = "gplay_account_email"
    const val GOOGLE_ACCOUNT_NAME = "gplay_account_name"
    const val GOOGLE_ACCOUNT_AAS_TOKEN = "gplay_account_aas_token"
    const val MODE_ANONYMOUS = "ANONYMOUS"
    const val MODE_GOOGLE = "GOOGLE"
}
