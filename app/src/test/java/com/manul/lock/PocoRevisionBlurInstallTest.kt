package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PocoRevisionBlurInstallTest {
    @Test
    fun settingsKeysDoNotReloadCatalog() {
        assertEquals(PocoRevisionTarget.SETTINGS, pocoRevisionTarget("poco_columns"))
        assertEquals(
            PocoRevisionTarget.SETTINGS,
            pocoRevisionTarget("stage9_custom_wallpaper_uri"),
        )
        assertEquals(PocoRevisionTarget.SETTINGS, pocoRevisionTarget("poco_wallpaper_mode"))
    }

    @Test
    fun catalogKeysReloadCatalogOnly() {
        assertEquals(
            PocoRevisionTarget.CATALOG,
            pocoRevisionTarget("stage10_scheduled_launcher_apps"),
        )
        assertEquals(PocoRevisionTarget.CATALOG, pocoRevisionTarget("hidden_apps"))
        assertEquals(PocoRevisionTarget.BOTH, pocoRevisionTarget(null))
        assertEquals(PocoRevisionTarget.NONE, pocoRevisionTarget("dns_master"))
    }

    @Test
    fun wallpaperBlurOnlyApi31PlusWithScrimFallback() {
        assertEquals(
            PocoWallpaperBlurMode.BLUR,
            pocoWallpaperBlurMode(31, overlayOpen = true),
        )
        assertEquals(
            PocoWallpaperBlurMode.BLUR,
            pocoWallpaperBlurMode(35, overlayOpen = true),
        )
        assertEquals(
            PocoWallpaperBlurMode.SCRIM_FALLBACK,
            pocoWallpaperBlurMode(30, overlayOpen = true),
        )
        assertEquals(
            PocoWallpaperBlurMode.NONE,
            pocoWallpaperBlurMode(35, overlayOpen = false),
        )
    }

    @Test
    fun appfilterComponentPackageIsExact() {
        assertEquals(
            "com.example.app",
            appfilterComponentPackage(
                "ComponentInfo{com.example.app/com.example.app.Main}",
            ),
        )
        assertNull(appfilterComponentPackage("ComponentInfo{}"))
        assertNull(appfilterComponentPackage("not-a-component"))
    }

    @Test
    fun manulInstallUsesExperimentAssetNeverLatest() {
        assertEquals(
            "manul-experiment.apk",
            manulExperimentAssetName(
                listOf("app-release.apk", "manul-experiment.apk"),
            ),
        )
        assertEquals(
            "app-release.apk",
            manulExperimentAssetName(listOf("manul-home-experiment.apk", "app-release.apk")),
        )
        assertNull(manulExperimentAssetName(listOf("manul-home-experiment.apk")))
    }
}
