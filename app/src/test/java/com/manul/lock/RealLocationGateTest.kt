package com.manul.lock

import android.location.LocationManager
import org.junit.Assert.assertEquals
import org.junit.Test

class RealLocationGateTest {
    private fun decide(
        provider: String? = LocationManager.GPS_PROVIDER,
        isMock: Boolean = false,
        fixAgeMs: Long = 5_000,
        accuracyMeters: Float = 20f,
        distanceMeters: Float = 40f,
        radiusMeters: Float = 500f,
    ) = RealLocationGate.decide(provider, isMock, fixAgeMs, accuracyMeters, distanceMeters, radiusMeters)

    @Test
    fun wifiNetworkLocationNeverActivatesOrExits() {
        assertEquals(RealLocationGate.Verdict.UNKNOWN, decide(provider = LocationManager.NETWORK_PROVIDER))
        assertEquals(RealLocationGate.Verdict.UNKNOWN, decide(provider = "fused"))
        // Even far away, a network location is not proof of exit.
        assertEquals(
            RealLocationGate.Verdict.UNKNOWN,
            decide(provider = LocationManager.NETWORK_PROVIDER, distanceMeters = 5_000f),
        )
    }

    @Test
    fun freshGpsInsideActivates() {
        assertEquals(RealLocationGate.Verdict.INSIDE, decide())
    }

    @Test
    fun freshGpsClearlyOutsideIsProvenExit() {
        assertEquals(RealLocationGate.Verdict.OUTSIDE, decide(distanceMeters = 900f))
        // Just past the edge plus the fix error is already proof.
        assertEquals(RealLocationGate.Verdict.OUTSIDE, decide(distanceMeters = 530f))
    }

    @Test
    fun edgeBandIsUnknownInBothDirections() {
        // Hard entry: touching the edge within the fix error does
        // not enter yet.
        assertEquals(RealLocationGate.Verdict.UNKNOWN, decide(distanceMeters = 490f))
        assertEquals(RealLocationGate.Verdict.INSIDE, decide(distanceMeters = 470f))
        // No exit without proof: just past the edge within the fix
        // error does not leave yet.
        assertEquals(RealLocationGate.Verdict.UNKNOWN, decide(distanceMeters = 510f))
    }

    @Test
    fun legacyRadiusBelow500UsesTheFloor() {
        // Stored 100 m is raised to 500 m: 300 m away is inside.
        assertEquals(
            RealLocationGate.Verdict.INSIDE,
            decide(distanceMeters = 300f, radiusMeters = 100f),
        )
    }

    @Test
    fun staleMockOrInaccurateGpsIsUnknown() {
        assertEquals(RealLocationGate.Verdict.UNKNOWN, decide(fixAgeMs = 10 * 60 * 1000))
        assertEquals(RealLocationGate.Verdict.UNKNOWN, decide(isMock = true))
        assertEquals(RealLocationGate.Verdict.UNKNOWN, decide(accuracyMeters = 300f))
    }

    @Test
    fun unknownNeverErasesOrInventsProvenState() {
        // Shelter / no fix while proven inside: stays inside.
        assertEquals(
            setOf("zone"),
            ZonePresenceState.apply(setOf("zone"), "zone", RealLocationGate.Verdict.UNKNOWN),
        )
        // No fix while outside: stays outside, no Wi-Fi entry.
        assertEquals(
            emptySet<String>(),
            ZonePresenceState.apply(emptySet(), "zone", RealLocationGate.Verdict.UNKNOWN),
        )
        assertEquals(
            setOf("zone"),
            ZonePresenceState.apply(emptySet(), "zone", RealLocationGate.Verdict.INSIDE),
        )
        assertEquals(
            emptySet<String>(),
            ZonePresenceState.apply(setOf("zone"), "zone", RealLocationGate.Verdict.OUTSIDE),
        )
    }
}
