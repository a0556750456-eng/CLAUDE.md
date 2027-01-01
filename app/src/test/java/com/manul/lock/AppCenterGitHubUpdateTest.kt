package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun experimentAssetNameIsAcceptedForInAppUpdate() {
        assertEquals(
            "manul-experiment.apk",
            GitHubUpdateManager.selectManulApkAssetName(
                listOf("manul-experiment.apk", "manul-home-experiment.apk"),
            ),
        )
        assertEquals(
            "app-release.apk",
            GitHubUpdateManager.selectManulApkAssetName(
                listOf("manul-experiment.apk", "app-release.apk"),
            ),
        )
        assertNull(GitHubUpdateManager.selectManulApkAssetName(listOf("manul-home-experiment.apk")))
    }

    @Test
    fun experimentBuildsOrderByBuildNumberAndNeedManulAsset() {
        assertTrue(
            GitHubUpdateManager.compareReleaseVersions(
                "1.4.7-experiment.1483", "1.4.7-experiment.1469",
            ) > 0,
        )
        assertTrue(
            GitHubUpdateManager.isNewerRelease("1.4.7-experiment.1483", "1.4.6", 2482),
        )
        assertFalse(
            GitHubUpdateManager.isNewerRelease("1.4.7-experiment.1483", "1.4.7-experiment.1483", 2483),
        )
        // Release filter: home-only/installer releases have no
        // installable Manul APK and must be skipped, not selected.
        assertFalse(GitHubUpdateManager.hasManulApkAsset(listOf("manul-home-experiment.apk")))
        assertFalse(GitHubUpdateManager.hasManulApkAsset(emptyList()))
        assertTrue(GitHubUpdateManager.hasManulApkAsset(listOf("app-release.apk")))
        assertTrue(
            GitHubUpdateManager.hasManulApkAsset(
                listOf("manul-home-experiment.apk", "manul-experiment.apk"),
            ),
        )
    }

    @Test
    fun testBuildsOrderByBuildNumberNotSemverPrefix() {
        // The 2259 loop: old 1.4.4-test.1259 outranked newer 1.3.9-test.1265.
        assertTrue(
            GitHubUpdateManager.compareReleaseVersions("1.3.9-test.1265", "1.4.4-test.1259") > 0,
        )
        assertFalse(
            GitHubUpdateManager.isNewerRelease("1.4.4-test.1259", "1.3.9-test.1265", 2265),
        )
        assertTrue(
            GitHubUpdateManager.isNewerRelease("1.4.4-test.1268", "1.4.3", 2259),
        )
    }

    @Test
    fun cancelledOrFailedUpdateRestoresProtections() {
        assertTrue(updateProtectionRestoreAction(android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED))
        assertTrue(updateProtectionRestoreAction(android.content.pm.PackageInstaller.STATUS_FAILURE))
        assertTrue(updateProtectionRestoreAction(android.content.pm.PackageInstaller.STATUS_SUCCESS))
        assertFalse(updateProtectionRestoreAction(android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION))
    }
}
