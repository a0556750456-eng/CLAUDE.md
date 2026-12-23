package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyguardFeatureFlagsTest {
    private val secureNotifications = 1 shl 3
    private val unredactedNotifications = 1 shl 4
    private val notificationFlags = secureNotifications or unredactedNotifications
    private val unrelatedFeature = 1 shl 5

    @Test
    fun enablingLockscreenNotificationBlockSetsBothNotificationFlags() {
        assertEquals(
            notificationFlags or unrelatedFeature,
            resolveKeyguardDisabledFeatures(unrelatedFeature, notificationFlags, true),
        )
    }

    @Test
    fun disablingLockscreenNotificationBlockClearsBothNotificationFlags() {
        assertEquals(
            unrelatedFeature,
            resolveKeyguardDisabledFeatures(
                notificationFlags or unrelatedFeature,
                notificationFlags,
                false,
            ),
        )
    }

    @Test
    fun disablingAnAlreadyClearNotificationBlockPreservesOtherFlags() {
        assertEquals(
            unrelatedFeature,
            resolveKeyguardDisabledFeatures(unrelatedFeature, notificationFlags, false),
        )
    }
}
