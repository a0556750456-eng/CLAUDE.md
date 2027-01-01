package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSyncAndRootGateTest {
    @Test
    fun sameSyncFailureReportedOnceUntilSuccess() {
        val gate = RemoteSyncErrorGate()
        assertTrue(gate.shouldReport("boom"))
        assertFalse(gate.shouldReport("boom"))
        assertTrue(gate.shouldReport("other"))
        gate.clear()
        assertTrue(gate.shouldReport("other"))
    }

    @Test
    fun optedOutDevicePairsDirectly() {
        assertEquals(
            RootAdminGate.DIRECT_PAIRING,
            rootAdminGate(false, false, null, null, 1_000L),
        )
    }

    @Test
    fun rootAdminRequesterPairsDirectly() {
        assertEquals(
            RootAdminGate.DIRECT_PAIRING,
            rootAdminGate(true, true, null, null, 1_000L),
        )
    }

    @Test
    fun optedInWithoutRequestAsksRootAdminFirst() {
        assertEquals(
            RootAdminGate.REQUEST_ROOT_ADMIN,
            rootAdminGate(true, false, null, null, 1_000L),
        )
        assertEquals(
            RootAdminGate.REQUEST_ROOT_ADMIN,
            rootAdminGate(true, false, "REJECTED", null, 1_000L),
        )
    }

    @Test
    fun pendingRequestWaitsAndApprovedPairs() {
        assertEquals(
            RootAdminGate.WAIT_ROOT_ADMIN,
            rootAdminGate(true, false, "PENDING", null, 1_000L),
        )
        assertEquals(
            RootAdminGate.PAIRING_APPROVED,
            rootAdminGate(true, false, "APPROVED", 2_000L, 1_000L),
        )
    }

    @Test
    fun expiredApprovalAsksAgain() {
        assertEquals(
            RootAdminGate.REQUEST_ROOT_ADMIN,
            rootAdminGate(true, false, "APPROVED", 500L, 1_000L),
        )
    }

    @Test
    fun approvalWithoutExpiryIsNotPermanent() {
        // Fail closed: APPROVED with no expires_at must ask again,
        // never pair forever on a grant with no end.
        assertEquals(
            RootAdminGate.REQUEST_ROOT_ADMIN,
            rootAdminGate(true, false, "APPROVED", null, 1_000L),
        )
    }
}
