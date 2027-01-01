import java.util.Properties

fun homeConfigValue(name: String, defaultValue: String): String =
    providers.gradleProperty(name).orNull
        ?: providers.environmentVariable(name).orNull
        ?: defaultValue

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Separate Home app: own package, name, icon and version, signed with
// the same Manul signing key so the signature-level HOME_STATE
// permission only ever connects Manul <-> Manul Home.
val signingProperties = Properties().apply {
    val propertiesFile = rootProject.file("keystore.properties")
    if (propertiesFile.exists()) propertiesFile.inputStream().use { load(it) }
}
fun signingValue(name: String): String? =
    providers.gradleProperty(name).orNull
        ?: providers.environmentVariable(name).orNull
        ?: signingProperties.getProperty(name)
val releaseStoreFile = signingValue("MANUL_STORE_FILE")
val releaseStorePassword = signingValue("MANUL_STORE_PASSWORD")
val releaseKeyAlias = signingValue("MANUL_KEY_ALIAS")
val releaseKeyPassword = signingValue("MANUL_KEY_PASSWORD")
val hasReleaseSigning = listOf(
    releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword,
).all { !it.isNullOrBlank() }

android {
    namespace = "com.manul.home"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.manul.home"
        minSdk = 26
        targetSdk = 35
        versionCode = homeConfigValue("manulHomeVersionCode", "1").toInt()
        versionName = homeConfigValue("manulHomeVersionName", "1.0.0")
    }

    androidResources {
        noCompress += "arsc"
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

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }

    sourceSets {
        getByName("main") {
            // The full launcher UI/model is shared source with Manul's
            // built-in fallback launcher (synced below at build time);
            // this app adds its own HOME activity and standalone
            // catalog/launch implementations.
            java.srcDirs("src/main/java", layout.buildDirectory.dir("generated/shared-launcher"))
            assets.srcDirs("src/main/assets", layout.buildDirectory.dir("generated/shared-assets"))
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
}

val syncSharedLauncher = tasks.register<Copy>("syncSharedLauncher") {
    from(rootProject.file("app/src/main/java/com/manul/lock/PocoLauncherModel.kt"))
    from(rootProject.file("app/src/main/java/com/manul/lock/PocoLauncherScreen.kt"))
    from(rootProject.file("app/src/main/java/com/manul/lock/PermanentHttps.kt"))
    into(layout.buildDirectory.dir("generated/shared-launcher/com/manul/lock"))
}
tasks.named("preBuild") { dependsOn(syncSharedLauncher) }

val syncWallpaperAssets = tasks.register<Copy>("syncWallpaperAssets") {
    from(rootProject.file("app/src/main/assets/wallpapers")) {
        into("wallpapers")
    }
    into(layout.buildDirectory.dir("generated/shared-assets"))
}
tasks.named("preBuild") { dependsOn(syncWallpaperAssets) }
