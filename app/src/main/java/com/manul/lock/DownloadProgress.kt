package com.manul.lock

internal fun downloadPercentage(downloaded: Long, total: Long?): Int? {
    if (total == null || total <= 0) return null
    return ((downloaded.coerceIn(0, total).toDouble() / total) * 100).toInt()
}
