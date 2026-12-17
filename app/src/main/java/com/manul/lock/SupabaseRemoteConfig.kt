package com.manul.lock

/**
 * Centralized public client configuration for the Manul Supabase backend.
 *
 * Only the Supabase project URL and publishable client key belong in the app.
 * Never use a Supabase secret/service_role key in an Android application.
 */
internal object SupabaseRemoteConfig {
    val projectUrl: String
        get() = BuildConfig.SUPABASE_URL.trim().trimEnd('/')

    val publishableKey: String
        get() = BuildConfig.SUPABASE_PUBLISHABLE_KEY.trim()

    val isConfigured: Boolean
        get() = projectUrl.startsWith("https://") &&
            projectUrl.endsWith(".supabase.co") &&
            publishableKey.startsWith("sb_publishable_")

    fun missingConfigurationMessage(hebrew: Boolean): String =
        if (hebrew) {
            "חיבור Supabase עדיין לא הוגדר. יש להוסיף את המפתח הציבורי (Publishable key) להגדרות הבנייה."
        } else {
            "Supabase is not configured. Add the public publishable key to the Gradle build properties."
        }
}
