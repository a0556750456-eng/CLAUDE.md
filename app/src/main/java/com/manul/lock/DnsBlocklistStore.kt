package com.manul.lock

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import java.io.File
import java.io.IOException

/** Durable offline blocklists and the in-memory snapshot used by the DNS packet path. */
internal object DnsBlocklistStore {
    private const val DIRECTORY = "blocklists"

    /** Hard cap per category: a corrupt/oversized file must never OOM the VPN (issues #75/#76). */
    internal const val MAX_DOMAINS_PER_CATEGORY = 600_000

    private fun listFile(context: Context, categoryId: String): File =
        File(File(context.filesDir, DIRECTORY), "$categoryId.txt")

    /**
     * Saves a downloaded list and returns how many domains were written.
     * That number is stored by the caller as the display counter, so the
     * UI never has to scan/count the list just to show a number.
     */
    @Throws(IOException::class)
    fun save(context: Context, categoryId: String, domains: Set<String>): Int {
        val directory = File(context.filesDir, DIRECTORY)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Could not create local blocklist directory.")
        }
        // Stream to disk line by line. Building one giant joined string
        // (plus a sorted copy) of up to a million domains OOM-crashed
        // low-memory phones during refresh (issues #75/#76).
        val target = listFile(context, categoryId)
        val temporary = File(directory, "$categoryId.txt.tmp")
        var written = 0
        try {
            temporary.bufferedWriter(Charsets.UTF_8).use { writer ->
                val seen = HashSet<String>()
                for (domain in domains) {
                    val normalized = DnsFilterPolicy.normalizeDomain(domain)
                    if (normalized.isBlank() || !seen.add(normalized)) continue
                    if (written >= MAX_DOMAINS_PER_CATEGORY) {
                        // Never silently truncate: a partial list
                        // reported as a successful refresh leaves the
                        // tail domains unblocked with no sign. Fail
                        // the save so the previous list stays and the
                        // refresh is visibly partial/failed.
                        throw IOException(
                            "DNS list $categoryId exceeds the " +
                                "$MAX_DOMAINS_PER_CATEGORY-domain limit; " +
                                "previous list kept instead of truncating.",
                        )
                    }
                    writer.write(normalized)
                    writer.newLine()
                    written++
                }
            }
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                if (!temporary.delete()) temporary.deleteOnExit()
            }
        } catch (error: IOException) {
            temporary.delete()
            throw error
        } catch (error: OutOfMemoryError) {
            temporary.delete()
            throw IOException("Not enough memory to save the $categoryId list; previous list kept.", error)
        }
        return written
    }

    /** Cheap file-metadata check only; never reads or counts the list. */
    fun hasStoredList(context: Context, categoryId: String): Boolean {
        val file = listFile(context, categoryId)
        return file.isFile && file.length() > 0
    }

    fun read(context: Context, categoryId: String, fallback: Set<String>): HashSet<String> {
        // Single streaming pass into one presized set. The old code built
        // lines.toSet() and then a second normalized HashSet copy of the
        // whole list, doubling peak memory (issues #75/#76).
        val result = HashSet<String>(1024)
        forEachDomain(context, categoryId, fallback) { result.add(it) }
        return result
    }

    /**
     * Streams normalized domains of one category to [consumer] without
     * materializing the list. Empty/corrupt offline file falls back to
     * the bundled seed, which must never be wiped. Capped so a corrupt
     * or oversized file cannot exhaust memory.
     */
    fun forEachDomain(
        context: Context,
        categoryId: String,
        fallback: Set<String>,
        consumer: (String) -> Unit,
    ) {
        val file = listFile(context, categoryId)
        var emitted = 0
        if (file.isFile && file.length() > 0) {
            try {
                file.bufferedReader(Charsets.UTF_8).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        val normalized = DnsFilterPolicy.normalizeDomain(line)
                        if (normalized.isBlank()) continue
                        if (emitted >= MAX_DOMAINS_PER_CATEGORY) {
                            // A list file from an older build can
                            // exceed today's cap. Loading a prefix is
                            // the memory-safe choice, but it must be
                            // visible, never a silent truncation.
                            Log.w(
                                "DnsBlocklistStore",
                                "DNS list $categoryId exceeds the " +
                                    "$MAX_DOMAINS_PER_CATEGORY-domain limit; " +
                                    "only the first part is loaded. " +
                                    "Refresh the list to repair it.",
                            )
                            break
                        }
                        consumer(normalized)
                        emitted++
                    }
                }
            } catch (error: Exception) {
                emitted = 0
            } catch (error: OutOfMemoryError) {
                // Keep whatever was already emitted; caller keeps old index on failure paths.
                if (emitted == 0) throw error
                return
            }
        }
        if (emitted == 0) {
            for (domain in fallback) {
                val normalized = DnsFilterPolicy.normalizeDomain(domain)
                if (normalized.isNotBlank()) consumer(normalized)
            }
        }
    }

    /**
     * Streams every enabled category straight into [consumer] as
     * (categoryId, domain), one category at a time, so building the
     * merged index never holds per-category sets plus the merged map
     * plus the previous index all at once (issues #75/#76).
     */
    fun streamEnabled(
        context: Context,
        preferences: SharedPreferences,
        consumer: (String, String) -> Unit,
    ) {
        for (category in DnsFilterPolicy.categories) {
            if (!preferences.getBoolean(category.preferenceKey, false)) continue
            forEachDomain(context, category.id, DnsFilterPolicy.domainsForCategory(preferences, category)) { domain ->
                consumer(category.id, domain)
            }
        }
    }

    fun loadEnabled(context: Context, preferences: SharedPreferences): Map<String, HashSet<String>> =
        DnsFilterPolicy.categories.asSequence()
            .filter { preferences.getBoolean(it.preferenceKey, false) }
            .associate { category ->
                category.id to read(context, category.id, DnsFilterPolicy.domainsForCategory(preferences, category))
            }

    fun domains(context: Context, categoryId: String, fallback: Set<String>): List<String> =
        read(context, categoryId, fallback).sorted()

    /**
     * Display counter only: the number stored when the list was loaded.
     * Returns null when a downloaded list exists but no number was stored
     * yet (list saved by an older version; the next refresh stores it).
     * With no downloaded list, the tiny bundled seed size is the number.
     * Never reads, scans or counts list contents.
     */
    fun storedCount(context: Context, preferences: SharedPreferences, category: DnsFilterPolicy.Category): Int? {
        val key = DnsFilterPolicy.listCountKey(category.id)
        if (preferences.contains(key)) return preferences.getInt(key, 0)
        return if (hasStoredList(context, category.id)) null else category.domains.size
    }
}

