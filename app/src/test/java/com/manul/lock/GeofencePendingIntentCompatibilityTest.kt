package com.manul.lock

import android.app.PendingIntent
import org.junit.Assert.assertEquals
import org.junit.Test

class GeofencePendingIntentCompatibilityTest {
    @Test
    fun androidNineThroughElevenUseUpdateCurrentWithoutMutabilityFlag() {
        listOf(28, 29, 30).forEach { apiLevel ->
            assertEquals(
                "Unexpected PendingIntent flags for API $apiLevel",
                PendingIntent.FLAG_UPDATE_CURRENT,
                GeofenceAutomation.pendingIntentFlagsForSdk(apiLevel),
            )
        }
    }

    @Test
    fun androidTwelveThroughSeventeenUseMutableGeofencePendingIntent() {
        listOf(31, 32, 33, 34, 35, 36, 37).forEach { apiLevel ->
            assertEquals(
                "Unexpected PendingIntent flags for API $apiLevel",
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                GeofenceAutomation.pendingIntentFlagsForSdk(apiLevel),
            )
        }
    }
}
