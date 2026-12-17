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
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

class DnsFilterListWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        val app = applicationContext as ManulApplication
        val preferences = app.securePreferences
        val refreshedDomains = mutableMapOf<String, Set<String>>()
        val failures = mutableListOf<String>()
        preferences.edit()
            .putString(DnsFilterPolicy.PREF_LIST_REFRESH_STATE, "running")
            .putString(DnsFilterPolicy.PREF_LIST_REFRESH_FAILED, "")
            .commit()

        LIST_SOURCES.forEach { (categoryId, source) ->
            try {
                val domains = DnsFilterPolicy.categories.firstOrNull { it.id == categoryId }?.domains.orEmpty() +
                    fetchWithFallback(source.primary, source.fallback)
                DnsBlocklistStore.save(applicationContext, categoryId, domains)
                refreshedDomains[categoryId] = domains
            } catch (error: IOException) {
                failures += categoryId
                Log.e(TAG, "Could not refresh $categoryId DNS list; bundled/current list remains available.", error)
                app.recordLog("WARN", "עדכון רשימת DNS ($categoryId) נכשל: ${error.message}")
            } catch (error: IllegalStateException) {
                failures += categoryId
                Log.e(TAG, "Could not refresh $categoryId DNS list; bundled/current list remains available.", error)
                app.recordLog("WARN", "עדכון רשימת DNS ($categoryId) נכשל: ${error.message}")
            }
        }

        if (refreshedDomains.isEmpty()) {
            preferences.edit()
                .putString(DnsFilterPolicy.PREF_LIST_REFRESH_STATE, "failed")
                .putString(DnsFilterPolicy.PREF_LIST_REFRESH_FAILED, failures.joinToString(", "))
                .commit()
            return Result.retry()
        }

        val editor = preferences.edit()
        for ((categoryId, domains) in refreshedDomains) {
            val category = DnsFilterPolicy.categories.firstOrNull { it.id == categoryId } ?: continue
            editor.putStringSet(category.listKey, category.domains + domains)
        }
        if (failures.isEmpty()) {
            editor.putLong(DnsFilterPolicy.PREF_LIST_UPDATED, System.currentTimeMillis())
        }
        editor.putString(
            DnsFilterPolicy.PREF_LIST_REFRESH_STATE,
            if (failures.isEmpty()) "success" else "partial",
        )
        editor.putString(DnsFilterPolicy.PREF_LIST_REFRESH_FAILED, failures.joinToString(", "))
        check(editor.commit()) { "Could not save refreshed DNS filter lists." }

        app.database.dnsTrafficLogDao().deleteOlderThan(
            System.currentTimeMillis() - TimeUnit.DAYS.toMillis(30),
        )
        return if (failures.isEmpty()) Result.success() else Result.retry()
    }

    private fun fetchWithFallback(primary: String, fallback: String): Set<String> {
        return try {
            fetchDomains(primary).also { check(it.isNotEmpty()) { "Primary DNS list was empty." } }
        } catch (primaryError: Exception) {
            try {
                fetchDomains(fallback).also { check(it.isNotEmpty()) { "Fallback DNS list was empty." } }
            } catch (fallbackError: Exception) {
                throw IOException(
                    "Both DNS list sources failed. Primary: ${primaryError.message}; fallback: ${fallbackError.message}",
                    fallbackError,
                )
            }
        }
    }

    private fun fetchDomains(url: String): Set<String> {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 12_000
        connection.readTimeout = 25_000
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
            return parseDomains(bytes.toString(Charsets.UTF_8))
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val TAG = "DnsFilterLists"
        private const val MAX_LIST_BYTES = 15 * 1024 * 1024
        private const val MAX_DOMAIN_COUNT = 250_000
        private val DOMAIN_PATTERN = Regex(
            "(?=.{1,253}$)(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\\.)+[a-zA-Z]{2,63}",
        )

        internal data class ListSource(val primary: String, val fallback: String)

        internal val LIST_SOURCES = mapOf(
            "nsfw" to ListSource(
                "https://hagezi-mirror.dnsbunker.org/domains/nsfw.txt",
                "https://gitlab.com/hagezi/mirror/-/raw/main/dns-blocklists/domains/nsfw.txt",
            ),
            "gambling" to ListSource(
                "https://hagezi-mirror.dnsbunker.org/domains/gambling.txt",
                "https://gitlab.com/hagezi/mirror/-/raw/main/dns-blocklists/domains/gambling.txt",
            ),
            "social_video" to ListSource(
                "https://hagezi-mirror.dnsbunker.org/domains/social.txt",
                "https://gitlab.com/hagezi/mirror/-/raw/main/dns-blocklists/domains/social.txt",
            ),
            "anti_bypass" to ListSource(
                "https://hagezi-mirror.dnsbunker.org/domains/doh-vpn-proxy-bypass.txt",
                "https://gitlab.com/hagezi/mirror/-/raw/main/dns-blocklists/domains/doh-vpn-proxy-bypass.txt",
            ),
            "phishing_malware" to ListSource(
                "https://hagezi-mirror.dnsbunker.org/domains/tif.medium.txt",
                "https://gitlab.com/hagezi/mirror/-/raw/main/dns-blocklists/domains/tif.medium.txt",
            ),
            "ads_trackers" to ListSource(
                "https://hagezi-mirror.dnsbunker.org/domains/pro.txt",
                "https://gitlab.com/hagezi/mirror/-/raw/main/dns-blocklists/domains/pro.txt",
            ),
        )

        internal fun parseDomains(text: String): Set<String> {
            val result = LinkedHashSet<String>()
            for (rawLine in text.lineSequence()) {
                val line = rawLine.substringBefore('#').trim()
                if (line.isEmpty()) continue
                val fields = line.split(Regex("\\s+"))
                val candidates = if (fields.size > 1 && isAddressToken(fields.first())) {
                    fields.drop(1)
                } else {
                    fields
                }
                for (candidate in candidates) {
                    val domain = candidate.trim().trimEnd('.').lowercase()
                    if (domain.matches(DOMAIN_PATTERN) &&
                        domain != "localhost" &&
                        !domain.endsWith(".localhost") &&
                        domain != "local"
                    ) {
                        result += domain
                        if (result.size >= MAX_DOMAIN_COUNT) return result
                    }
                }
            }
            return result
        }

        private fun isAddressToken(value: String): Boolean =
            value == "0.0.0.0" || value == "127.0.0.1" || value == "::1" ||
                value.matches(Regex("[0-9]{1,3}(?:\\.[0-9]{1,3}){3}"))

        fun schedule(context: Context) {
            val now = System.currentTimeMillis()
            val nextNightlyRun = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.HOUR_OF_DAY, NIGHTLY_REFRESH_HOUR)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
                if (timeInMillis <= now) add(java.util.Calendar.DAY_OF_YEAR, 1)
            }
            val initialDelayMillis = (nextNightlyRun.timeInMillis - now).coerceAtLeast(0L)
            val workManager = WorkManager.getInstance(context)

            // Remove the previous rolling 24-hour schedule when upgrading to the nightly schedule.
            workManager.cancelUniqueWork(LEGACY_PERIODIC_WORK_NAME)

            val request = PeriodicWorkRequestBuilder<DnsFilterListWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(initialDelayMillis, TimeUnit.MILLISECONDS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .build()
            workManager.enqueueUniquePeriodicWork(
                NIGHTLY_PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }

        private const val NIGHTLY_REFRESH_HOUR = 3
        private const val LEGACY_PERIODIC_WORK_NAME = "manul-dns-filter-lists"
        private const val NIGHTLY_PERIODIC_WORK_NAME = "manul-dns-filter-lists-nightly"
    }
}
