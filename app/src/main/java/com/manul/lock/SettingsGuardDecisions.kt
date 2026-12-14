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

internal fun shouldBlockSettingsGear(
    enabled: Boolean,
    clicked: Boolean,
    sourceId: String,
    sourceClass: String,
    sourceLabels: List<String>,
): Boolean = enabled && clicked && (
    sourceId in setOf("settings_button", "settings_button_container", "settings_gear") ||
        (sourceClass.endsWith("ImageButton") && sourceLabels.any {
            it.equals("settings", ignoreCase = true) || it == "הגדרות"
        })
    )

internal fun matchesSettingsSection(label: String, names: List<String>): Boolean {
    fun normalize(value: String) = value.lowercase().filter(Char::isLetterOrDigit)
    val normalized = normalize(label)
    return normalized.isNotEmpty() && names.any { normalize(it) == normalized }
}
