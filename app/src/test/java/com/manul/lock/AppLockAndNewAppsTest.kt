package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Test

class AppLockAndNewAppsTest {
    @Test
    fun untilCloseAndExitCapAt24Hours() {
        val now = 1_000_000L
        assertEquals(
            now + 24L * 60 * 60 * 1000,
            appLockDeadlineElapsedMs(AppLockUnlockMode.UNTIL_CLOSE, now, 5),
        )
        assertEquals(
            now + 24L * 60 * 60 * 1000,
            appLockDeadlineElapsedMs(AppLockUnlockMode.UNTIL_EXIT, now, 5),
        )
    }

    @Test
    fun timerKeepsChosenMinutes() {
        assertEquals(
            1_000_000L + 30 * 60_000L,
            appLockDeadlineElapsedMs(AppLockUnlockMode.TIMER, 1_000_000L, 30),
        )
    }

    @Test
    fun onlyGenuinelyNewPackagesAreFresh() {
        assertEquals(
            setOf("new.app"),
            pocoNewPackages(setOf("a", "b"), setOf("a", "b", "new.app")),
        )
        assertEquals(
            emptySet<String>(),
            pocoNewPackages(setOf("a", "b"), setOf("a")),
        )
    }
}
