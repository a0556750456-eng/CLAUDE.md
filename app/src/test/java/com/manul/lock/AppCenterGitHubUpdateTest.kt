package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class AppCenterGitHubUpdateTest {
    private val release = GitHubRelease(
        tagName = "v9.0.0",
        versionName = "9.0.0",
        releaseNotes = "Details at https://github.com/example/project/releases/tag/v9.0.0",
        apkUrl = "https://github.com/example/project/releases/download/v9.0.0/app-release.apk",
        hasUpdate = true,
        repositoryOwner = "example",
        repositoryName = "project",
        expectedSha256 = null,
        assetSizeBytes = 1234,
    )

    @Test
    fun newerReleaseBecomesGitHubAppUpdateWithRedactedNotes() {
        val update = requireNotNull(release.toAppCenterUpdate("com.manul.lock", "Manul"))
        assertEquals("com.manul.lock", update.packageName)
        assertEquals("Manul", update.appName)
        assertEquals(BuildConfig.VERSION_NAME, update.installedVersion)
        assertEquals("9.0.0", update.availableVersion)
        assertEquals(AppUpdateSource.GITHUB, update.source)
        assertEquals(1234L, update.sizeBytes)
        assertFalse(update.changelog.contains("example"))
        assertFalse(update.changelog.contains("project"))
    }

    @Test
    fun currentReleaseDoesNotBecomeAppUpdate() {
        assertNull(release.copy(hasUpdate = false).toAppCenterUpdate("com.manul.lock", "Manul"))
    }

    @Test
    fun appUpdateScanIncludesUserAppsAndUpdatedSystemAppsOnly() {
        val system = android.content.pm.ApplicationInfo.FLAG_SYSTEM
        val updatedSystem = android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP

        assertFalse(UpdateCenterManager.isUpdatablePackage(null))
        assertFalse(UpdateCenterManager.isUpdatablePackage(system))
        assertFalse(UpdateCenterManager.isUpdatablePackage(system or android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE))
        assertEquals(true, UpdateCenterManager.isUpdatablePackage(0))
        assertEquals(true, UpdateCenterManager.isUpdatablePackage(system or updatedSystem))
    }
}
