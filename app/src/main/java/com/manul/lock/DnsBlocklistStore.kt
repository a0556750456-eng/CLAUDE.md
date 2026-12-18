package com.manul.lock

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.io.IOException

/** Durable offline blocklists and the in-memory snapshot used by the DNS packet path. */
internal object DnsBlocklistStore {
    private const val DIRECTORY = "blocklists"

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
        val normalized = domains.asSequence().map(DnsFilterPolicy::normalizeDomain)
            .filter(String::isNotBlank).distinct().sorted().toList()
        val target = listFile(context, categoryId)
        val temporary = File(directory, "$categoryId.txt.tmp")
        try {
            temporary.writeText(normalized.joinToString("\n"))
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                if (!temporary.delete()) temporary.deleteOnExit()
            }
        } catch (error: IOException) {
            temporary.delete()
            throw error
        }
        return normalized.size
    }

    /** Cheap file-metadata check only; never reads or counts the list. */
    fun hasStoredList(context: Context, categoryId: String): Boolean {
        val file = listFile(context, categoryId)
        return file.isFile && file.length() > 0
    }

    fun read(context: Context, categoryId: String, fallback: Set<String>): HashSet<String> {
        val file = listFile(context, categoryId)
        val stored = if (file.isFile && file.length() > 0) {
            runCatching { file.useLines { lines -> lines.toSet() } }.getOrDefault(emptySet())
        } else {
            emptySet()
        }
        // Empty/corrupt offline file must never wipe the bundled seed list.
        val source = stored.ifEmpty { fallback }
        return source.asSequence()
            .map(DnsFilterPolicy::normalizeDomain)
            .filter(String::isNotBlank)
            .toHashSet()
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

