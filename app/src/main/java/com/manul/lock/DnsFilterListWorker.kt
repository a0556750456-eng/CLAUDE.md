package com.manul.lock

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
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
        val refreshedCounts = mutableMapOf<String, Int>()
        val failures = mutableListOf<String>()
        // Nightly work only downloads lists that can actually be used:
        // filtering on (phone or hotspot) and category enabled. A
        // manual refresh forces all lists, as the button promises.
        val force = inputData.getBoolean(INPUT_FORCE, false)
        val filteringWanted = listOf(
            DnsFilterPolicy.PREF_MASTER,
            DnsFilterPolicy.PREF_FILTER_HOTSPOT,
            DnsFilterPolicy.PREF_STRICT_NETFREE,
            DnsFilterPolicy.PREF_ALWAYS_ON,
            DnsFilterPolicy.PREF_FULL_TRAFFIC,
            DnsFilterPolicy.PREF_BLOCK_HOTSPOT,
        ).any { preferences.getBoolean(it, false) }
        val enabledCategoryIds = DnsFilterPolicy.categories
            .filter { preferences.getBoolean(it.preferenceKey, false) }
            .mapTo(mutableSetOf()) { it.id }
        val sources = when {
            force -> LIST_SOURCES
            !filteringWanted || enabledCategoryIds.isEmpty() -> emptyMap()
            else -> LIST_SOURCES.filterKeys { it in enabledCategoryIds }
        }
        if (sources.isEmpty()) {
            preferences.edit()
                .putString(DnsFilterPolicy.PREF_LIST_REFRESH_STATE, "success")
                .putString(DnsFilterPolicy.PREF_LIST_REFRESH_FAILED, "")
                .commit()
            app.database.dnsTrafficLogDao().deleteOlderThan(
                System.currentTimeMillis() - TimeUnit.DAYS.toMillis(30),
            )
            return Result.success()
        }
        preferences.edit()
            .putString(DnsFilterPolicy.PREF_LIST_REFRESH_STATE, "running")
            .putString(DnsFilterPolicy.PREF_LIST_REFRESH_FAILED, "")
            .commit()

        sources.forEach { (categoryId, source) ->
            try {
                val fetched = fetchWithFallback(categoryId, source.primary, source.fallback)
                if (fetched == null) {
                    // 304 Not Modified: keep the saved list and count.
                    refreshedCounts[categoryId] = preferences.getInt(
                        DnsFilterPolicy.listCountKey(categoryId),
                        DnsFilterPolicy.categories.firstOrNull { it.id == categoryId }
                            ?.domains?.size ?: 0,
                    )
                } else {
                    val domains = DnsFilterPolicy.categories
                        .firstOrNull { it.id == categoryId }?.domains.orEmpty() + fetched.domains
                    // The saved count is the display number; the UI only
                    // reads it and never scans/counts the list itself.
                    refreshedCounts[categoryId] =
                        DnsBlocklistStore.save(applicationContext, categoryId, domains)
                    if (!fetched.etag.isNullOrBlank()) {
                        preferences.edit()
                            .putString(etagKey(categoryId, fetched.url), fetched.etag)
                            .apply()
                    }
                }
            } catch (error: IOException) {
                failures += categoryId
                Log.e(TAG, "Could not refresh $categoryId DNS list; bundled/current list remains available.", error)
                app.recordLog("WARN", "עדכון רשימת DNS ($categoryId) נכשל: ${error.message}")
            } catch (error: OutOfMemoryError) {
                failures += categoryId
                Log.e(TAG, "Out of memory refreshing $categoryId DNS list; previous list remains.", error)
                app.recordLog("WARN", "אין מספיק זיכרון לעדכון רשימת DNS ($categoryId), הרשימה הקודמת נשארת")
            } catch (error: IllegalStateException) {
                failures += categoryId
                Log.e(TAG, "Could not refresh $categoryId DNS list; bundled/current list remains available.", error)
                app.recordLog("WARN", "עדכון רשימת DNS ($categoryId) נכשל: ${error.message}")
            }
        }

        if (refreshedCounts.isEmpty()) {
            preferences.edit()
                .putString(DnsFilterPolicy.PREF_LIST_REFRESH_STATE, "failed")
                .putString(DnsFilterPolicy.PREF_LIST_REFRESH_FAILED, failures.joinToString(", "))
                .commit()
            return if (runAttemptCount < 2) Result.retry() else Result.failure()
        }

        val editor = preferences.edit()
        // Blocklists live only as offline files in DnsBlocklistStore. Storing
        // hundreds of thousands of domains in SharedPreferences StringSets
        // made refresh slow/fragile and counters unreliable.
        for ((categoryId, count) in refreshedCounts) {
            val category = DnsFilterPolicy.categories.firstOrNull { it.id == categoryId } ?: continue
            editor.remove(category.listKey)
            editor.putInt(DnsFilterPolicy.listCountKey(categoryId), count)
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
        return if (failures.isEmpty() || runAttemptCount >= 2) {
            Result.success()
        } else {
            Result.retry()
        }
    }

    private data class FetchedList(val domains: Set<String>, val etag: String?, val url: String)

    private fun etagKey(categoryId: String, url: String): String =
        "dns_filter_etag_${categoryId}_${url.hashCode()}"

    /** Null means 304: the saved list is already current. */
    private fun fetchWithFallback(categoryId: String, primary: String, fallback: String): FetchedList? {
        return try {
            fetchDomains(categoryId, primary)
                ?.also { check(it.domains.isNotEmpty()) { "Primary DNS list was empty." } }
        } catch (primaryError: Exception) {
            try {
                fetchDomains(categoryId, fallback)
                    ?.also { check(it.domains.isNotEmpty()) { "Fallback DNS list was empty." } }
            } catch (fallbackError: Exception) {
                throw IOException(
                    "Both DNS list sources failed. Primary: ${primaryError.message}; fallback: ${fallbackError.message}",
                    fallbackError,
                )
            }
        }
    }

    private fun fetchDomains(categoryId: String, url: String): FetchedList? {
        val preferences = (applicationContext as ManulApplication).securePreferences
        // PermanentHttps for Manul's exact list hosts (raw GitHub /
        // jsDelivr mirror): a plain connection stalls behind Manul's
        // own filtering VPN (#193). Non-permanent hosts fall back to a
        // plain connection inside PermanentHttps.open.
        val connection = PermanentHttps.open(URL(url))
        connection.connectTimeout = 12_000
        connection.readTimeout = 30_000
        connection.requestMethod = "GET"
        connection.setRequestProperty("Accept", "text/plain")
        connection.setRequestProperty("User-Agent", "Manul-Android/${BuildConfig.VERSION_NAME}")
        preferences.getString(etagKey(categoryId, url), null)
            ?.takeIf { it.isNotBlank() }
            ?.let { connection.setRequestProperty("If-None-Match", it) }
        try {
            if (connection.responseCode == HttpURLConnection.HTTP_NOT_MODIFIED) return null
            check(connection.responseCode in 200..299) { "List server returned HTTP ${connection.responseCode}." }
            check(connection.contentLengthLong <= MAX_LIST_BYTES) { "Downloaded DNS list is too large." }
            var totalBytes = 0L
            val domains = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                parseDomainLines(generateSequence {
                    val line = reader.readLine()
                    if (line != null) {
                        totalBytes += line.length + 1
                        check(totalBytes <= MAX_LIST_BYTES) { "Downloaded DNS list is too large." }
                    }
                    line
                })
            }
            check(domains.size >= MIN_DOMAIN_COUNT) {
                "Downloaded DNS list had only ${domains.size} domains; keeping previous list."
            }
            return FetchedList(domains, connection.getHeaderField("ETag"), url)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        const val INPUT_FORCE = "force"
        private const val TAG = "DnsFilterLists"
        private const val MAX_LIST_BYTES = 40L * 1024 * 1024
        private const val MAX_DOMAIN_COUNT = 1_000_000
        private const val MIN_DOMAIN_COUNT = 100
        private val DOMAIN_PATTERN = Regex(
            "(?=.{1,253}$)(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\\.)+[a-zA-Z]{2,63}",
        )

        internal data class ListSource(val primary: String, val fallback: String)

        // HaGeZi official lists, plain-domain (wildcard onlydomains) format.
        // Primary: GitHub raw. Fallback: jsDelivr CDN mirror of the same repo.
        // Size-optimized variants (medium/mini) keep offline storage and VPN
        // memory sane on phones; previous mirror returned HTTP 403 and the
        // GitLab fallback path did not serve the lists.
        private fun hagezi(file: String) = ListSource(
            "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/wildcard/$file",
            "https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/wildcard/$file",
        )

        internal val LIST_SOURCES = mapOf(
            "nsfw" to hagezi("nsfw-onlydomains.txt"),
            "gambling" to hagezi("gambling.medium-onlydomains.txt"),
            "social_video" to hagezi("social-onlydomains.txt"),
            "anti_bypass" to hagezi("doh-vpn-proxy-bypass-onlydomains.txt"),
            "phishing_malware" to hagezi("tif.mini-onlydomains.txt"),
            "ads_trackers" to hagezi("pro.mini-onlydomains.txt"),
        )

        internal fun parseDomains(text: String): Set<String> =
            parseDomainLines(text.lineSequence())

        internal fun parseDomainLines(
            lines: Sequence<String>,
            maxDomains: Int = MAX_DOMAIN_COUNT,
        ): Set<String> {
            val result = LinkedHashSet<String>()
            for (rawLine in lines) {
                val line = rawLine.substringBefore('#').trim()
                if (line.isEmpty()) continue
                val fields = line.split(Regex("\\s+"))
                val candidates = if (fields.size > 1 && isAddressToken(fields.first())) {
                    fields.drop(1)
                } else {
                    fields
                }
                for (candidate in candidates) {
                    val domain = candidate.trim().removePrefix("*.").removePrefix("||").removeSuffix("^").trimEnd('.').lowercase()
                    if (domain.matches(DOMAIN_PATTERN) &&
                        domain != "localhost" &&
                        !domain.endsWith(".localhost") &&
                        domain != "local" &&
                        domain !in result
                    ) {
                        if (result.size >= maxDomains) {
                            // Never silently truncate a downloaded
                            // list and report success: fail the
                            // refresh so the previous list stays and
                            // the failure is visible in the UI/log.
                            throw IllegalStateException(
                                "Downloaded DNS list exceeds the " +
                                    "$maxDomains-domain limit; keeping " +
                                    "previous list instead of truncating.",
                            )
                        }
                        result += domain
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

            val request = PeriodicWorkRequestBuilder<DnsFilterListWorker>(24, TimeUnit.HOURS, 6, TimeUnit.HOURS)
                .setInitialDelay(initialDelayMillis, TimeUnit.MILLISECONDS)
                // Result.retry() with the default 30s backoff would
                // re-download all six lists again and again on a server
                // outage; space retries out and skip a nearly-empty battery.
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .setRequiresBatteryNotLow(true)
                        .setRequiresStorageNotLow(true)
                        .build(),
                )
                .build()
            workManager.enqueueUniquePeriodicWork(
                NIGHTLY_PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }

        private const val NIGHTLY_REFRESH_HOUR = 3
        private const val LEGACY_PERIODIC_WORK_NAME = "manul-dns-filter-lists"
        private const val NIGHTLY_PERIODIC_WORK_NAME = "manul-dns-filter-lists-nightly"
    }
}

