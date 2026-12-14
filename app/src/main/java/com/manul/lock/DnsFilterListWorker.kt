package com.manul.lock

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

class DnsFilterListWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        val app = applicationContext as ManulApplication
        val preferences = app.securePreferences
        val refreshedDomains = try {
            mapOf(
                "nsfw" to fetchDomains(NSFW_HOSTS_URL),
                "phishing_malware" to fetchDomains(URLHAUS_HOSTS_URL),
            )
        } catch (error: java.io.IOException) {
            Log.e(TAG, "Could not refresh DNS blocklists; bundled lists remain available.", error)
            app.recordLog("WARN", "עדכון רשימות DNS נכשל: ${error.message}")
            return Result.retry()
        } catch (error: IllegalStateException) {
            Log.e(TAG, "Could not refresh DNS blocklists; bundled lists remain available.", error)
            app.recordLog("WARN", "עדכון רשימות DNS נכשל: ${error.message}")
            return Result.retry()
        }

        val editor = preferences.edit()
        for (category in DnsFilterPolicy.categories) {
            val domains = category.domains + (refreshedDomains[category.id] ?: emptySet())
            editor.putStringSet(category.listKey, domains)
        }
        editor.putLong(DnsFilterPolicy.PREF_LIST_UPDATED, System.currentTimeMillis())
        check(editor.commit()) { "Could not save refreshed DNS filter lists." }

        app.database.dnsTrafficLogDao().deleteOlderThan(
            System.currentTimeMillis() - TimeUnit.DAYS.toMillis(30),
        )
        return Result.success()
    }

    private fun fetchDomains(url: String): Set<String> {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 12_000
        connection.readTimeout = 20_000
        connection.requestMethod = "GET"
        connection.setRequestProperty("Accept", "text/plain")
        try {
            check(connection.responseCode in 200..299) { "List server returned HTTP ${connection.responseCode}." }
            check(connection.contentLengthLong <= MAX_LIST_BYTES) { "Downloaded DNS list is too large." }
            val bytes = connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    check(output.size() + read <= MAX_LIST_BYTES) { "Downloaded DNS list is too large." }
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
            val text = bytes.toString(Charsets.UTF_8)
            return text.lineSequence()
                .map { it.substringBefore('#').trim() }
                .flatMap { line ->
                    val fields = line.split(Regex("\\s+"))
                    fields.drop(1).asSequence()
                        .filter { it.matches(DOMAIN_PATTERN) && it != "localhost" && it != "0.0.0.0" }
                        .map { it.lowercase() }
                }
                .distinct()
                .take(MAX_DOMAIN_COUNT)
                .toSet()
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val TAG = "DnsFilterLists"
        private const val NSFW_HOSTS_URL =
            "https://raw.githubusercontent.com/StevenBlack/hosts/master/alternates/porn/hosts"
        private const val URLHAUS_HOSTS_URL = "https://urlhaus.abuse.ch/downloads/hostfile/"
        private const val MAX_LIST_BYTES = 5 * 1024 * 1024
        private const val MAX_DOMAIN_COUNT = 100_000
        private val DOMAIN_PATTERN = Regex("(?=.{1,253}$)(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\\.)+[a-zA-Z]{2,63}")

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<DnsFilterListWorker>(24, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "manul-dns-filter-lists",
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
