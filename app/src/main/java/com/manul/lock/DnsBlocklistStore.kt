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

    @Throws(IOException::class)
    fun save(context: Context, categoryId: String, domains: Set<String>) {
        val directory = File(context.filesDir, DIRECTORY)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Could not create local blocklist directory.")
        }
        val target = listFile(context, categoryId)
        val temporary = File(directory, "$categoryId.txt.tmp")
        try {
            temporary.writeText(
                domains.asSequence().map(DnsFilterPolicy::normalizeDomain)
                    .filter(String::isNotBlank).distinct().sorted().joinToString("\n"),
            )
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                if (!temporary.delete()) temporary.deleteOnExit()
            }
        } catch (error: IOException) {
            temporary.delete()
            throw error
        }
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

    fun count(context: Context, categoryId: String, fallback: Set<String>): Int =
        read(context, categoryId, fallback).size

    fun countUniqueEnabled(context: Context, preferences: SharedPreferences, masterEnabled: Boolean): Int {
        if (!masterEnabled) return 0
        return DnsFilterPolicy.categories.asSequence()
            .filter { preferences.getBoolean(it.preferenceKey, false) }
            .flatMap { category ->
                read(context, category.id, DnsFilterPolicy.domainsForCategory(preferences, category)).asSequence()
            }
            .toSet()
            .size
    }
}

