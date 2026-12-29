package com.manul.lock

import android.location.LocationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RealLocationGateTest {
    private fun decide(
        provider: String? = LocationManager.GPS_PROVIDER,
        isMock: Boolean = false,
        fixAgeMs: Long = 5_000,
        accuracyMeters: Float = 12f,
        distanceMeters: Float = 40f,
        radiusMeters: Float = 500f,
        previousDistanceMeters: Float? = null,
    ) = RealLocationGate.decide(
        provider, isMock, fixAgeMs, accuracyMeters,
        distanceMeters, radiusMeters, previousDistanceMeters,
    )

    @Test
    fun radiusIsAtLeastHalfKilometreAndOnlyEnlarges() {
        assertEquals(500f, RealLocationGate.normalizeRadius(100f))
        assertEquals(500f, RealLocationGate.normalizeRadius(200f))
        assertEquals(500f, RealLocationGate.normalizeRadius(500f))
        assertEquals(1500f, RealLocationGate.normalizeRadius(1500f))
    }

    @Test
    fun deepAccurateEntryEnters() {
        assertTrue(RealLocationGate.entryEligible(
            LocationManager.GPS_PROVIDER, false, 1_000, 20f, 300f, 500f))
        assertTrue(RealLocationGate.strongEntry(
            LocationManager.GPS_PROVIDER, false, 1_000, 10f, 100f, 500f))
        assertEquals(RealLocationGate.Verdict.INSIDE, decide())
    }

    @Test
    fun standingOutsideBoundaryDoesNotEnter() {
        assertFalse(RealLocationGate.entryEligible(
            LocationManager.GPS_PROVIDER, false, 1_000, 20f, 520f, 500f))
        assertEquals(RealLocationGate.Verdict.UNKNOWN,
            decide(distanceMeters = 520f, accuracyMeters = 20f))
    }

    @Test
    fun greyWindowReadingDoesNotFlap() {
        assertEquals(RealLocationGate.Verdict.UNKNOWN,
            decide(distanceMeters = 420f, accuracyMeters = 60f))
        assertEquals(RealLocationGate.Verdict.UNKNOWN,
            decide(distanceMeters = 490f, accuracyMeters = 25f))
    }

    @Test
    fun goodWindowFixActsImmediately() {
        assertTrue(RealLocationGate.entryEligible(
            LocationManager.GPS_PROVIDER, false, 500, 15f, 200f, 500f))
    }

    @Test
    fun smallReliableExitReleasesImmediately() {
        assertEquals(RealLocationGate.Verdict.OUTSIDE,
            decide(distanceMeters = 540f, accuracyMeters = 20f))
        assertTrue(RealLocationGate.exitProven(
            LocationManager.GPS_PROVIDER, false, 500, 20f, 516f, 500f, 480f))
    }

    @Test
    fun wifiNetworkMockStaleOrInaccurateNeverDecides() {
        assertEquals(RealLocationGate.Verdict.UNKNOWN,
            decide(provider = LocationManager.NETWORK_PROVIDER))
        assertEquals(RealLocationGate.Verdict.UNKNOWN, decide(provider = "fused"))
        assertEquals(RealLocationGate.Verdict.UNKNOWN, decide(isMock = true))
        assertEquals(RealLocationGate.Verdict.UNKNOWN, decide(fixAgeMs = 120_000))
        assertEquals(RealLocationGate.Verdict.UNKNOWN, decide(accuracyMeters = 75f))
    }

    @Test
    fun twoConsistentEntryReadingsAgree() {
        assertTrue(RealLocationGate.entryReadingsAgree(200f, 20f, 220f, 20f, 5_000))
        assertFalse(RealLocationGate.entryReadingsAgree(200f, 20f, 400f, 20f, 5_000))
    }

    @Test
    fun cellularNeverEntersAndDrasticExitNeedsStabilityAndMotion() {
        val learned = setOf("home-cell")
        assertFalse(DrasticCellExit.isDrastic(learned, "home-cell", 0, 3, true, 120_000))
        assertFalse(DrasticCellExit.isDrastic(learned, "far-cell", 0, 1, true, 120_000))
        assertFalse(DrasticCellExit.isDrastic(learned, "far-cell", 0, 2, false, 120_000))
        assertFalse(DrasticCellExit.isDrastic(learned, "far-cell", 0, 2, true, 30_000))
        // Shelter: a few minutes on an unknown indoor cell, motion
        // and repeated checks are not exit proof.
        assertFalse(DrasticCellExit.isDrastic(learned, "shelter-cell", 0, 5, true, 5 * 60_000))
        assertFalse(DrasticCellExit.isDrastic(learned, "shelter-cell", 0, 5, true, 29 * 60_000))
        // Truly drastic: long stable absence of every learned cell.
        assertTrue(DrasticCellExit.isDrastic(
            learned, "far-cell", 0, 3, true, DrasticCellExit.STABLE_MS + 1_000))
    }

    @Test
    fun shelterStayDoesNotExpireOpenZone() {
        // Open permit and suspect grace must cover a normal shelter
        // stay of a few minutes many times over; only exit proof or
        // the long lease ends it.
        assertTrue(GeofenceTransitionReceiver.OPEN_LEASE_MS >= 12 * 60 * 60 * 1000L)
        assertTrue(GeofenceTransitionReceiver.SUSPECT_GRACE_MS >= 60 * 60 * 1000L)
        // Grey reading in a shelter changes nothing.
        assertEquals(RealLocationGate.Verdict.UNKNOWN,
            decide(distanceMeters = 480f, accuracyMeters = 60f))
        // Reliable small GPS exit still releases immediately.
        assertEquals(RealLocationGate.Verdict.OUTSIDE,
            decide(distanceMeters = 540f, accuracyMeters = 20f))
    }

    @Test
    fun learnedServingCellsExpireAndAreCapped() {
        val now = 100L * 24 * 60 * 60 * 1000
        val encoded = (1..30).mapTo(mutableSetOf()) { "cell$it|${now - it * 1000L}" } +
            "old|${now - DrasticCellExit.LEARNED_TTL_MS - 1}"
        val pruned = DrasticCellExit.pruneLearned(encoded, now)
        assertEquals(DrasticCellExit.MAX_LEARNED_CELLS, pruned.size)
        assertFalse(pruned.any { it.startsWith("old|") })
    }
}
