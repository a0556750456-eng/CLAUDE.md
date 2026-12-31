package com.manul.lock

import android.content.Context
import android.content.Intent
import android.app.PendingIntent
import android.content.pm.PackageInstaller
import java.io.File
import java.net.URL
import org.json.JSONArray

/**
 * Manul Home download / update inside Manul: no GitHub page is opened.
 * Finds the newest experiment release asset, downloads it to cache and
 * opens the system installer (or installs silently is left to Device
 * Owner policy elsewhere; here the user confirms in the installer).
 */
object HomeUpdater {
    data class Latest(val tag: String, val homeApkUrl: String)

    fun installedHomeVersion(context: Context): String? = runCatching {
        context.packageManager.getPackageInfo("com.manul.home", 0).versionName
    }.getOrNull()

    fun installedHomeVersionCode(context: Context): Long? = runCatching {
        val info = context.packageManager.getPackageInfo("com.manul.home", 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode
        else @Suppress("DEPRECATION") info.versionCode.toLong()
    }.getOrNull()

    fun ownVersionCode(context: Context): Long? = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode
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

    /** Network call: run off the main thread. */
    fun latest(): Latest? = runCatching {
        val text = URL(
            "https://api.github.com/repos/a0556750456-eng/CLAUDE.md/releases?per_page=10",
        ).openStream().bufferedReader().readText()
        val releases = JSONArray(text)
        for (i in 0 until releases.length()) {
            val release = releases.getJSONObject(i)
            val assets = release.optJSONArray("assets") ?: continue
            for (j in 0 until assets.length()) {
                val asset = assets.getJSONObject(j)
                if (asset.optString("name") == "manul-home-experiment.apk") {
                    return Latest(
                        release.optString("tag_name"),
                        asset.optString("browser_download_url"),
                    )
                }
            }
        }
        null
    }.getOrNull()

    /** Network + file IO: run off the main thread. Returns a message. */
    fun downloadAndInstall(context: Context, hebrew: Boolean): String {
        val latest = latest() ?: return if (hebrew) {
            "לא נמצא עדכון למסך הבית כרגע."
        } else "No Manul Home update found."
        return try {
            val file = File(context.cacheDir, "manul-home-update.apk")
            URL(latest.homeApkUrl).openStream().use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
            // PackageInstaller session: installs inside the phone,
            // no GitHub page and no FileProvider authority to guess.
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL,
            )
            params.setAppPackageName("com.manul.home")
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                session.openWrite("manul-home.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val intent = Intent(context, context.javaClass)
                val pending = PendingIntent.getActivity(
                    context, sessionId, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                session.commit(pending.intentSender)
            }
            if (hebrew) {
                "הורד מסך הבית ${latest.tag} ונפתחה ההתקנה בתוך הטלפון."
            } else "Downloaded Manul Home ${latest.tag}; installer opened."
        } catch (failure: Exception) {
            if (hebrew) {
                "ההורדה נכשלה: ${failure.localizedMessage.orEmpty()}"
            } else "Download failed: ${failure.localizedMessage.orEmpty()}"
        }
    }
}
