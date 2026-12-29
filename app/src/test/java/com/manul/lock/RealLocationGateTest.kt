package com.manul.lock

import android.location.LocationManager
import org.junit.Assert.assertEquals
import org.junit.Test

class RealLocationGateTest {
    private fun decide(
        provider: String? = LocationManager.GPS_PROVIDER,
        isMock: Boolean = false,
        fixAgeMs: Long = 5_000,
        accuracyMeters: Float = 12f,
        distanceMeters: Float = 40f,
        radiusMeters: Float = 150f,
    ) = RealLocationGate.decide(provider, isMock, fixAgeMs, accuracyMeters, distanceMeters, radiusMeters)

    @Test
    fun wifiNetworkLocationNeverActivates() {
        assertEquals(RealLocationGate.Verdict.UNKNOWN, decide(provider = LocationManager.NETWORK_PROVIDER))
        assertEquals(RealLocationGate.Verdict.UNKNOWN, decide(provider = "fused"))
    }

    @Test
    fun freshGpsInsideActivates() {
        assertEquals(RealLocationGate.Verdict.INSIDE, decide())
    }

    @Test
    fun freshGpsClearlyOutsideRejects() {
        assertEquals(RealLocationGate.Verdict.OUTSIDE, decide(distanceMeters = 900f))
    }

    @Test
    fun staleMockOrInaccurateGpsIsUnknown() {
        assertEquals(RealLocationGate.Verdict.UNKNOWN, decide(fixAgeMs = 10 * 60 * 1000))
        assertEquals(RealLocationGate.Verdict.UNKNOWN, decide(isMock = true))
        assertEquals(RealLocationGate.Verdict.UNKNOWN, decide(accuracyMeters = 300f))
    }
}
