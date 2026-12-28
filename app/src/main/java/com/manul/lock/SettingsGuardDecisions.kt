package com.manul.lock

internal fun shouldBlockSettingsSearch(
    enabled: Boolean,
    intelligencePackage: Boolean,
    searchActivity: Boolean,
    clicked: Boolean,
    focused: Boolean,
    searchNode: Boolean,
    editable: Boolean,
): Boolean = enabled && (
    intelligencePackage || searchActivity || (clicked && searchNode) ||
        (focused && searchNode && editable)
)

private fun normalizeGuardToken(value: String): String =
    value.lowercase().filter(Char::isLetterOrDigit)

internal fun shouldBlockSettingsGear(
    enabled: Boolean,
    clicked: Boolean,
    sourceIds: List<String>,
    sourceClasses: List<String>,
    sourceLabels: List<String>,
    clickable: Boolean,
): Boolean {
    if (!enabled || !clicked) return false
    val gearIds = setOf(
        "settings_button", "settings_button_container", "settings_gear",
        "quick_settings_gear", "qs_settings", "settings_icon", "gear",
        "gear_button", "gear_icon", "btn_settings",
    ).map(::normalizeGuardToken)
    val idMatch = sourceIds.any { raw ->
        val id = normalizeGuardToken(raw.substringAfterLast('/'))
        id in gearIds || gearIds.any { token -> id.endsWith(token) }
    }
    val labelMatch = sourceLabels.any { raw ->
        val label = normalizeGuardToken(raw)
        label in setOf(
            "settings", "systemsettings", "phonesettings", "הגדרות",
            "הגדרותמערכת", "הגדרותטלפון",
        )
    }
    val imageButton = sourceClasses.any {
        it.endsWith("ImageButton") || it.endsWith("ImageView")
    }
    return idMatch || (clickable && labelMatch) || (imageButton && labelMatch)
}

internal fun shouldBlockQuickSettingsEdit(
    enabled: Boolean,
    clicked: Boolean,
    sourceIds: List<String>,
    sourceLabels: List<String>,
    windowClass: String,
    screenText: String,
    viewIds: List<String>,
): Boolean {
    if (!enabled) return false
    val editScreenClass = normalizeGuardToken(windowClass)
    if (listOf("qscustomizer", "edittiles", "tileedit", "qseditmode").any {
        editScreenClass.contains(it)
    }) return true

    val screenIds = viewIds.map { normalizeGuardToken(it.substringAfterLast('/')) }
    if (screenIds.any { id ->
        listOf("qscustomizer", "editmode", "tileedit", "customizer")
            .any(id::contains)
    }) return true

    val normalizedScreen = normalizeGuardToken(screenText)
    if (listOf(
        "dragtoaddtiles", "holdanddrag", "availabletiles", "addtiles",
        "customizequicksettings", "reorderquicksettings",
        "גרורלהוספה", "החזקוגרור", "אריחיםזמינים", "סידוראריחים",
    ).any(normalizedScreen::contains)) return true

    if (!clicked) return false
    val clickIds = sourceIds.map { normalizeGuardToken(it.substringAfterLast('/')) }
    if (clickIds.any { id ->
        id in setOf("edit", "editbutton", "edittiles", "tileedit", "qsedit", "customize")
    }) return true
    return sourceLabels.any { raw ->
        normalizeGuardToken(raw) in setOf(
            "edit", "edittiles", "customize", "customizetiles",
            "עריכה", "עריכתאריחים", "התאמהאישית",
        )
    }
}

internal fun matchesSettingsSection(label: String, names: List<String>): Boolean {
    val normalized = normalizeGuardToken(label)
    return normalized.isNotEmpty() && names.any { normalizeGuardToken(it) == normalized }
}
