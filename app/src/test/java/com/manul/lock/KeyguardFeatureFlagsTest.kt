package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyguardFeatureFlagsTest {
    private val secureNotifications = 1 shl 3
    private val unrelatedFeature = 1 shl 5

    @Test
    fun enablingSecureNotificationsBlockPreservesOtherFlags() {
        assertEquals(
            secureNotifications or unrelatedFeature,
            resolveKeyguardDisabledFeatures(unrelatedFeature, secureNotifications, true),
        )
    }

    @Test
    fun disablingSecureNotificationsBlockPreservesOtherFlags() {
        assertEquals(
            unrelatedFeature,
            resolveKeyguardDisabledFeatures(
                secureNotifications or unrelatedFeature,
                secureNotifications,
                false,
            ),
        )
    }

    @Test
    fun disablingAnAlreadyClearFlagDoesNotChangeOtherFlags() {
        assertEquals(
            unrelatedFeature,
            resolveKeyguardDisabledFeatures(unrelatedFeature, secureNotifications, false),
        )
    }
}
