package com.manul.lock

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Weekly cleanup of Manul's own cache directories.
 *
 * Android does not let an app clear other apps' caches, so this only
 * removes stale files Manul itself created (downloaded update APKs,
 * temporary installer sessions and similar). Files touched in the last
 * day are kept so an in-progress download/install is never disturbed.
 */
class CacheCleanupWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        val app = applicationContext as ManulApplication
        if (!app.securePreferences.getBoolean(PREF_WEEKLY_CACHE_CLEANUP, true)) {
            return Result.success()
        }
        val cutoff = System.currentTimeMillis() - KEEP_RECENT_MILLIS
        var removedFiles = 0
        var removedBytes = 0L
        listOfNotNull(applicationContext.cacheDir, applicationContext.externalCacheDir)
            .distinctBy { it.absolutePath }
            .forEach { root ->
                root.listFiles()?.forEach { child ->
                    val (files, bytes) = deleteStale(child, cutoff)
                    removedFiles += files
                    removedBytes += bytes
                }
            }
        if (removedFiles > 0) {
            Log.i(TAG, "Weekly cache cleanup removed $removedFiles files ($removedBytes bytes)")
            app.recordLog(
                "INFO",
                "ניקוי מטמון שבועי: נמחקו $removedFiles קבצים ישנים של מנעול (${removedBytes / 1024} KB)",
            )
        }
        return Result.success()
    }

    /** Returns (files removed, bytes removed). */
    private fun deleteStale(file: File, cutoffMillis: Long): Pair<Int, Long> {
        if (file.isDirectory) {
            var files = 0
            var bytes = 0L
            file.listFiles()?.forEach { child ->
                val (childFiles, childBytes) = deleteStale(child, cutoffMillis)
                files += childFiles
                bytes += childBytes
            }
            if (file.listFiles().isNullOrEmpty() && file.lastModified() < cutoffMillis) {
                file.delete()
            }
            return files to bytes
        }
        if (file.lastModified() >= cutoffMillis) return 0 to 0L
        val size = file.length()
        return if (file.delete()) 1 to size else 0 to 0L
    }

    companion object {
        const val PREF_WEEKLY_CACHE_CLEANUP = "weekly_cache_cleanup"
        private const val TAG = "CacheCleanup"
        private const val WORK_NAME = "manul-weekly-cache-cleanup"
        private val KEEP_RECENT_MILLIS = TimeUnit.DAYS.toMillis(1)

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<CacheCleanupWorker>(7, TimeUnit.DAYS, 1, TimeUnit.DAYS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiresBatteryNotLow(true)
                        .setRequiresDeviceIdle(true)
                        .build(),
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}
