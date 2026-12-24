import java.util.Properties

fun manulConfigValue(name: String, defaultValue: String = ""): String =
    providers.gradleProperty(name).orNull
        ?: providers.environmentVariable(name).orNull
        ?: defaultValue

fun manulQuotedBuildConfig(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

val supabaseUrl = manulConfigValue("MANUL_SUPABASE_URL", "https://gzhtftejgothblhahkqo.supabase.co")
val supabasePublishableKey = manulConfigValue("MANUL_SUPABASE_PUBLISHABLE_KEY", "sb_publishable_6hrpc2sccwvBUf7kNtBeqQ_Lm4T_xuq")
// NTAG 424 DNA SUN verifier endpoint (HTTPS). Empty = not deployed yet;
// NFC unlock then fails closed. Never put tag AES keys in the app.
val nfcSunVerifyUrl = manulConfigValue("MANUL_NFC_SUN_VERIFY_URL", "")

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    // FCM: processes app/google-services.json (Firebase project Manul).
    // Version pinned here so no root build file change is needed; the
    // plugin marker is published to Google Maven / Gradle Plugin Portal.
    id("com.google.gms.google-services") version "4.4.2"
}

val signingProperties = Properties().apply {
    val propertiesFile = rootProject.file("keystore.properties")
    if (propertiesFile.exists()) {
        propertiesFile.inputStream().use { load(it) }
    }
}
fun signingValue(name: String): String? =
    providers.gradleProperty(name).orNull
        ?: providers.environmentVariable(name).orNull
        ?: signingProperties.getProperty(name)
val releaseStoreFile = signingValue("MANUL_STORE_FILE")
val releaseStorePassword = signingValue("MANUL_STORE_PASSWORD")
val releaseKeyAlias = signingValue("MANUL_KEY_ALIAS")
val releaseKeyPassword = signingValue("MANUL_KEY_PASSWORD")
val signingValues = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
)
val hasReleaseSigning = signingValues.all { !it.isNullOrBlank() }
check(signingValues.none { !it.isNullOrBlank() } || hasReleaseSigning) {
    "Set MANUL_STORE_FILE, MANUL_STORE_PASSWORD, MANUL_KEY_ALIAS, and MANUL_KEY_PASSWORD together."
}

android {
    namespace = "com.manul.lock"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.manul.lock"
        minSdk = 26
        targetSdk = 35
        versionCode = manulConfigValue("manulVersionCode", "2200").toInt()
        versionName = manulConfigValue("manulVersionName", "1.4.0")
        buildConfigField("String", "SUPABASE_URL", manulQuotedBuildConfig(supabaseUrl))
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", manulQuotedBuildConfig(supabasePublishableKey))
        buildConfigField("String", "NFC_SUN_VERIFY_URL", manulQuotedBuildConfig(nfcSunVerifyUrl))
        buildConfigField("boolean", "REMOTE_MANAGEMENT_UI_ENABLED", manulConfigValue("manulRemoteManagementUiEnabled", "false").toBoolean().toString())
    }

    signingConfigs {
        create("release") {
            enableV1Signing = true
            enableV2Signing = true
            if (hasReleaseSigning) {
                storeFile = file(requireNotNull(releaseStoreFile))
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    androidResources {
        noCompress += "arsc"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.activity:activity-compose:1.10.0")
    // Lint InvalidFragmentVersionForActivityResult: a transitive dependency
    // resolves fragment 1.2.5, but registerForActivityResult /
    // rememberLauncherForActivityResult (used across the app) require
    // fragment >= 1.3.0. Pin a current fragment explicitly so the old
    // transitive version is upgraded; aligned with activity 1.10 /
    // lifecycle 2.8.7 above. The app itself uses ComponentActivity only.
    implementation("androidx.fragment:fragment:1.8.5")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.kosherjava:zmanim:2.3.0")
    implementation("com.auroraoss:gplayapi:3.3.1")
    implementation("com.google.protobuf:protobuf-javalite:3.25.3")
    implementation("com.google.android.gms:play-services-location:21.3.0")
    // FCM wake-up for remote management (data-only push, no polling).
    // google-services.json + plugin are in place; tokens are issued once
    // the app runs with Google Play services. See REMOTE_PUSH_FCM.md.
    implementation("com.google.firebase:firebase-messaging:24.1.0")

    // On-demand remote control (WebRTC). Maintained prebuilt fork keeping the
    // org.webrtc package; the old org.webrtc:google-webrtc artifact is gone
    // from reachable repositories. Note the AAR is large (~47 MB) — revisit
    // with the stripped/prefixed variant if APK size becomes a problem.
    implementation("io.github.webrtc-sdk:android:150.7871.10")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.4")

    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    implementation("com.github.MuntashirAkon:sun-security-android:1.1")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1")
    implementation("org.conscrypt:conscrypt-android:2.5.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
