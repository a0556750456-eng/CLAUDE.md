package com.manul.lock

private val nfcToken = Regex("(?i)(^|[^\\p{L}\\p{N}])nfc([^\\p{L}\\p{N}]|$)")

internal fun isNfcControlLabel(label: String): Boolean =
    nfcToken.containsMatchIn(label) ||
        label.contains("near field communication", ignoreCase = true) ||
        label.contains("תקשורת שדה קרוב")
