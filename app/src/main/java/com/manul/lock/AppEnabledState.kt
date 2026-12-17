package com.manul.lock

/**
 * Resolve the Android enabled-setting value remembered for a package.
 * Older persisted records do not contain an exact value and retain the legacy fallback.
 */
internal fun resolveRememberedEnabledSetting(disabled: Boolean, exactSetting: Int?): Int =
    exactSetting ?: if (disabled) 3 else 0
