package com.manul.lock

import java.net.IDN
import java.net.URI
import java.util.Locale

internal fun isExternalVideoEvidence(text: String): Boolean {
    val video = Regex("""(?i)\.(mp4|mkv|avi|mov|webm|3gp)(?:[?#\s]|$)""").containsMatchIn(text)
    val removable = Regex("""(?i)(/storage/[0-9a-f]{4}-[0-9a-f]{4}/|/mnt/media_rw/|content://com\.android\.externalstorage\.documents/[^ ]*?(?:[0-9a-f]{4}-[0-9a-f]{4})(?:%3a|:))""")
        .containsMatchIn(text)
    return video && removable
}

internal fun normalizeBrowserSite(input: String): String? {
    val value = input.trim()
    if (value.isEmpty() || value.any(Char::isWhitespace)) return null
    val uri = try {
        URI(if (value.contains("://")) value else "https://$value")
    } catch (_: IllegalArgumentException) {
        return null
    } catch (_: java.net.URISyntaxException) {
        return null
    }
    if (!uri.scheme.equals("https", true) || uri.userInfo != null || uri.host == null ||
        uri.port != -1 || uri.rawQuery != null || uri.rawFragment != null) return null
    val host = try { IDN.toASCII(uri.host, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT) }
        catch (_: IllegalArgumentException) { return null }
    if (host.isEmpty() || host.endsWith(".") || !host.contains('.')) return null
    return "https://$host${uri.rawPath.orEmpty().ifEmpty { "/" }}"
}

internal fun isBrowserUrlAllowed(url: String, sites: Set<String>): Boolean {
    val uri = try { URI(url) } catch (_: java.net.URISyntaxException) { return false }
    if (!uri.scheme.equals("https", true) || uri.userInfo != null || uri.port !in listOf(-1, 443)) return false
    val host = uri.host?.lowercase(Locale.ROOT) ?: return false
    return sites.any { site ->
        val approved = try { URI(site).host?.lowercase(Locale.ROOT) } catch (_: java.net.URISyntaxException) { null }
        approved != null && (host == approved || host.endsWith(".$approved"))
    }
}
