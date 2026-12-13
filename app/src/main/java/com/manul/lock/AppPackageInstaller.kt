package com.manul.lock

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.content.pm.PackageInstaller
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

fun installSelectedApk(context: Context, apkUri: Uri) {
    installSelectedPackageArchive(context, apkUri)
}

fun installSelectedPackageArchive(context: Context, uri: Uri) {
    val name = uri.lastPathSegment.orEmpty().lowercase()
    val isArchive = name.endsWith(".apks") || name.endsWith(".xapk") || name.endsWith(".apkm")
    val mimeType = context.contentResolver.getType(uri)
        ?: if (isArchive) "application/octet-stream" else "application/vnd.android.package-archive"

    if (isArchive || mimeType == "application/octet-stream" && name.endsWith(".apk").not()) {
        installArchive(context, uri)
    } else {
        installSingleApk(context, uri)
    }
}

private fun installSingleApk(context: Context, apkUri: Uri) {
    val installer = context.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
    configureSessionParams(context, params)

    val sessionId = installer.createSession(params)
    try {
        installer.openSession(sessionId).use { session ->
            val input = context.contentResolver.openInputStream(apkUri)
                ?: throw IllegalStateException("Could not read the selected APK")
            input.use {
                session.openWrite("selected-app.apk", 0, -1).use { output ->
                    it.copyTo(output)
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

private fun installArchive(context: Context, archiveUri: Uri) {
    val installer = context.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
    configureSessionParams(context, params)
    val sessionId = installer.createSession(params)
    try {
        installer.openSession(sessionId).use { session ->
            context.contentResolver.openInputStream(archiveUri)?.use { input ->
                ZipInputStream(input).use { zip ->
                    var entry: ZipEntry? = zip.nextEntry
                    var apkCount = 0
                    while (entry != null) {
                        if (!entry.isDirectory && entry.name.lowercase().endsWith(".apk")) {
                            val fileName = entry.name.substringAfterLast('/').ifBlank { "split-$apkCount.apk" }
                            session.openWrite(fileName, 0, -1).use { output ->
                                zip.copyTo(output)
                                session.fsync(output)
                            }
                            apkCount++
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                    if (apkCount == 0) {
                        throw IllegalStateException("הארכיון לא מכיל קבצי APK.")
                    }
                }
            } ?: throw IllegalStateException("לא ניתן לקרוא את הארכיון.")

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

private fun configureSessionParams(context: Context, params: PackageInstaller.SessionParams) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val owner = dpm.isDeviceOwnerApp(context.packageName)
        params.setRequireUserAction(
            if (owner) {
                PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
            } else {
                PackageInstaller.SessionParams.USER_ACTION_REQUIRED
            },
        )
    }
}
